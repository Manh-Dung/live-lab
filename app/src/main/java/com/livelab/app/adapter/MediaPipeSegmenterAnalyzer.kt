package com.livelab.app.adapter

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class SegmentationMaskSnapshot(
    val width: Int,
    val height: Int,
    val maskBytes: ByteArray,
    val sessionId: Long,
    val sourceGeneration: Long,
    val submittedRealtimeNs: Long,
) {
    fun isCurrentFor(activeSessionId: Long, activeSourceGeneration: Long): Boolean =
        sessionId == activeSessionId && sourceGeneration == activeSourceGeneration

    fun ageMs(nowRealtimeNs: Long): Long =
        ((nowRealtimeNs - submittedRealtimeNs) / 1_000_000L).coerceAtLeast(0L)
}

/**
 * Asynchronous, bounded MediaPipe Selfie Segmenter branch using the bundled
 * Apache-2.0 `selfie_segmenter.tflite` model (244 KB).
 *
 * Guarantees:
 * - Never blocks or retains the camera TextureBuffer.
 * - Shares the single async AI slot budget with Face/Pose analyzers.
 * - Tags each mask with sessionId + sourceGeneration and discards stale results.
 */
class MediaPipeSegmenterAnalyzer(
    private val context: Context,
    private val modelAssetPath: String = DEFAULT_MODEL_ASSET,
    initialMinIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val useGpuDelegate: Boolean = DEFAULT_USE_GPU_DELEGATE,
) {
    @Volatile
    private var minIntervalMs: Long = initialMinIntervalMs

    private val busy = AtomicBoolean(false)
    private val droppedFrames = AtomicLong(0L)
    private val lastSubmittedRealtimeMs = AtomicLong(0L)
    private val lastTimestampMs = AtomicLong(0L)
    private val lastLogRealtimeMs = AtomicLong(0L)
    private val masksSinceLastLog = AtomicLong(0L)
    private val inferSumMsSinceLastLog = AtomicLong(0L)

    @Volatile
    private var gpuFailed: Boolean = false

    @Volatile
    private var activeDelegate: String = "CPU"

    private var prevMask: FloatArray? = null

    @Volatile
    private var activeSessionId: Long = 0L

    @Volatile
    private var activeSourceGeneration: Long = 0L

    @Volatile
    private var enabled: Boolean = false

    @Volatile
    private var released: Boolean = false

    @Volatile
    private var executor: ExecutorService? = null

    @Volatile
    private var segmenter: ImageSegmenter? = null

    private val latestSnapshotRef = AtomicReference<SegmentationMaskSnapshot?>(null)
    val latestSnapshot: SegmentationMaskSnapshot?
        get() = latestSnapshotRef.get()

    fun setMinIntervalMs(intervalMs: Long) {
        minIntervalMs = intervalMs.coerceAtLeast(50L)
    }

    fun currentSessionId(): Long = activeSessionId

    fun currentSourceGeneration(): Long = activeSourceGeneration

    fun updateSessionContext(sessionId: Long, sourceGeneration: Long) {
        activeSessionId = sessionId
        activeSourceGeneration = sourceGeneration
        latestSnapshotRef.set(null)
        prevMask = null
    }

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        if (!enabled) {
            latestSnapshotRef.set(null)
            prevMask = null
        }
    }

    fun tryAcquireSlot(): Boolean {
        if (!enabled || released || activeSessionId == 0L) return false
        val now = SystemClock.elapsedRealtime()
        if (now - lastSubmittedRealtimeMs.get() < minIntervalMs) return false
        if (!busy.compareAndSet(false, true)) {
            droppedFrames.incrementAndGet()
            return false
        }
        lastSubmittedRealtimeMs.set(now)
        return true
    }

    fun releaseUnusedSlot() {
        busy.set(false)
    }

    fun submitBitmap(
        bitmap: Bitmap,
        frameTimestampNs: Long,
        sessionId: Long = activeSessionId,
        sourceGeneration: Long = activeSourceGeneration,
    ) {
        val worker = synchronized(this) {
            if (released || !enabled) {
                bitmap.recycle()
                busy.set(false)
                return
            }
            executor ?: Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "livelab-seg-ai").apply { isDaemon = true }
            }.also { executor = it }
        }
        val submittedRealtimeNs = SystemClock.elapsedRealtimeNanos()
        worker.execute {
            try {
                if (released || !enabled || sessionId != activeSessionId || sourceGeneration != activeSourceGeneration) {
                    return@execute
                }
                val seg = ensureSegmenter() ?: return@execute
                val rawMs = frameTimestampNs / 1_000_000L
                val safeMs = maxOf(rawMs, lastTimestampMs.get() + 1L)
                lastTimestampMs.set(safeMs)

                val mpImage = BitmapImageBuilder(bitmap).build()
                val inferStartMs = SystemClock.elapsedRealtime()
                val result = seg.segmentForVideo(mpImage, safeMs)
                val inferMs = SystemClock.elapsedRealtime() - inferStartMs
                if (sessionId != activeSessionId || sourceGeneration != activeSourceGeneration) {
                    return@execute
                }
                val masks = result.confidenceMasks().orElse(null)
                val personMask = masks?.firstOrNull() ?: return@execute
                val w = personMask.width
                val h = personMask.height
                val floatBuf = ByteBufferExtractor.extract(personMask).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
                val total = w * h
                val out = ByteArray(total)
                val prev = prevMask
                val hasPrev = prev != null && prev.size == total
                val emaBuf = if (hasPrev) prev else FloatArray(total).also { prevMask = it }
                var idx = 0
                var personPixels = 0
                var minP = 1f
                var maxP = 0f
                while (idx < total && floatBuf.hasRemaining()) {
                    val p = floatBuf.get().coerceIn(0f, 1f)
                    if (p < minP) minP = p
                    if (p > maxP) maxP = p
                    // Adaptive EMA: strong smoothing on steady edges (hair), fast snap on rapid motion.
                    val prevVal = emaBuf[idx]
                    val diff = kotlin.math.abs(p - prevVal)
                    val alpha = if (diff > 0.15f) 0.90f else 0.45f
                    val filtered = if (hasPrev) p * alpha + prevVal * (1f - alpha) else p
                    emaBuf[idx] = filtered
                    // Tighter threshold cuts bleed-through inside narrow arm/body gaps and halos.
                    val t = ((filtered - 0.58f) / 0.24f).coerceIn(0f, 1f)
                    val smooth = t * t * (3f - 2f * t)
                    if (smooth > 0.5f) personPixels++
                    out[idx] = (smooth * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                    idx++
                }
                val count = masksSinceLastLog.incrementAndGet()
                val sumInf = inferSumMsSinceLastLog.addAndGet(inferMs)
                val nowMs = SystemClock.elapsedRealtime()
                val prevLog = lastLogRealtimeMs.get()
                if (nowMs - prevLog >= 1_000L) {
                    lastLogRealtimeMs.set(nowMs)
                    masksSinceLastLog.set(0L)
                    inferSumMsSinceLastLog.set(0L)
                    val avgInf = sumInf / count.coerceAtLeast(1L)
                    val elapsedMs = (nowMs - prevLog).coerceAtLeast(1L)
                    val fps = if (prevLog == 0L) 0f else count * 1000f / elapsedMs
                    Log.i(
                        TAG,
                        "mask ${w}x${h} del=$activeDelegate inf=${inferMs}ms avg=${avgInf}ms fps=${"%.1f".format(fps)} minIv=${minIntervalMs}ms person=$personPixels/$total",
                    )
                }
                latestSnapshotRef.set(
                    SegmentationMaskSnapshot(
                        width = w,
                        height = h,
                        maskBytes = out,
                        sessionId = sessionId,
                        sourceGeneration = sourceGeneration,
                        submittedRealtimeNs = submittedRealtimeNs,
                    ),
                )
            } catch (t: Throwable) {
                Log.w(TAG, "Segmentation inference failed (delegate=$activeDelegate)", t)
                if (activeDelegate == "GPU") {
                    gpuFailed = true
                    val old = synchronized(this) {
                        val s = segmenter
                        segmenter = null
                        s
                    }
                    runCatching { old?.close() }
                }
            } finally {
                bitmap.recycle()
                busy.set(false)
            }
        }
    }

    private fun ensureSegmenter(): ImageSegmenter? {
        segmenter?.let { return it }
        if (useGpuDelegate && !gpuFailed) {
            try {
                val created = createSegmenter(Delegate.GPU)
                activeDelegate = "GPU"
                segmenter = created
                Log.i(TAG, "Initialized ImageSegmenter with Delegate.GPU")
                return created
            } catch (t: Throwable) {
                gpuFailed = true
                Log.w(TAG, "Delegate.GPU init failed, falling back to CPU", t)
            }
        }
        return try {
            val created = createSegmenter(Delegate.CPU)
            activeDelegate = "CPU"
            segmenter = created
            Log.i(TAG, "Initialized ImageSegmenter with Delegate.CPU")
            created
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to initialize ImageSegmenter", t)
            null
        }
    }

    private fun createSegmenter(delegate: Delegate): ImageSegmenter {
        val options = ImageSegmenter.ImageSegmenterOptions.builder()
            .setBaseOptions(
                BaseOptions.builder()
                    .setModelAssetPath(modelAssetPath)
                    .setDelegate(delegate)
                    .build(),
            )
            .setRunningMode(RunningMode.VIDEO)
            .setOutputCategoryMask(false)
            .setOutputConfidenceMasks(true)
            .build()
        return ImageSegmenter.createFromOptions(context, options)
    }

    fun release() {
        val worker: ExecutorService?
        val seg: ImageSegmenter?
        synchronized(this) {
            if (released) return
            released = true
            enabled = false
            latestSnapshotRef.set(null)
            worker = executor
            seg = segmenter
            executor = null
            segmenter = null
        }
        worker?.execute {
            runCatching { seg?.close() }
        }
        worker?.shutdown()
    }

    companion object {
        private const val TAG = "LiveLabSeg"
        const val DEFAULT_MODEL_ASSET = "selfie_segmenter.tflite"
        const val DEFAULT_MIN_INTERVAL_MS = 50L
        // Keep CPU default: tasks-vision 0.10.33 + Delegate.GPU aborts natively in
        // PacketGetter_nativeGetImageWidthFromImageList (image_frame.cc:298 Invalid format: UNKNOWN).
        const val DEFAULT_USE_GPU_DELEGATE = false
    }
}
