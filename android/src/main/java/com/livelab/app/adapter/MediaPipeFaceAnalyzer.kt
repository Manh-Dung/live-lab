package com.livelab.app.adapter

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.livelab.app.domain.FaceAnalysisStats
import com.livelab.app.domain.FaceLandmarkSnapshot
import com.livelab.app.domain.NormalizedLandmarkPoint
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Asynchronous, bounded Face Landmarker branch.
 *
 * Guarantees:
 * - Never blocks or holds the camera TextureBuffer waiting for inference.
 * - Drops new samples immediately when the worker thread is busy or within [minIntervalMs].
 * - Tags each sample with sessionId + sourceGeneration and discards stale results.
 */
class MediaPipeFaceAnalyzer(
    private val context: Context,
    private val modelAssetPath: String = DEFAULT_MODEL_ASSET,
    initialMinIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val onStats: (FaceAnalysisStats) -> Unit = {},
) {
    @Volatile
    private var minIntervalMs: Long = initialMinIntervalMs

    fun setMinIntervalMs(intervalMs: Long) {
        minIntervalMs = intervalMs.coerceAtLeast(50L)
    }
    private val busy = AtomicBoolean(false)
    private val droppedFrames = AtomicLong(0L)
    private val lastSubmittedRealtimeMs = AtomicLong(0L)
    private val lastTimestampMs = AtomicLong(0L)
    private val lastLogRealtimeMs = AtomicLong(0L)

    @Volatile
    private var activeSessionId: Long = 0L

    @Volatile
    private var activeSourceGeneration: Long = 0L

    @Volatile
    private var enabled: Boolean = true

    @Volatile
    private var released: Boolean = false

    @Volatile
    private var executor: ExecutorService? = null

    @Volatile
    private var landmarker: FaceLandmarker? = null

    private val latestSnapshotRef = AtomicReference<FaceLandmarkSnapshot?>(null)
    val latestSnapshot: FaceLandmarkSnapshot?
        get() = latestSnapshotRef.get()

    fun currentSessionId(): Long = activeSessionId

    fun currentSourceGeneration(): Long = activeSourceGeneration

    fun updateSessionContext(sessionId: Long, sourceGeneration: Long) {
        activeSessionId = sessionId
        activeSourceGeneration = sourceGeneration
        latestSnapshotRef.set(null)
    }

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        if (!enabled) {
            latestSnapshotRef.set(null)
        }
    }

    /**
     * Checks whether the caller should read a downscaled bitmap for inference.
     * If this returns false, the caller MUST skip pixel readback completely.
     */
    fun tryAcquireSlot(): Boolean {
        if (!enabled || released || activeSessionId == 0L) {
            return false
        }
        val now = SystemClock.elapsedRealtime()
        val prev = lastSubmittedRealtimeMs.get()
        if (now - prev < minIntervalMs) {
            return false
        }
        if (!busy.compareAndSet(false, true)) {
            droppedFrames.incrementAndGet()
            return false
        }
        lastSubmittedRealtimeMs.set(now)
        return true
    }

    /**
     * Cancels a slot acquired by [tryAcquireSlot] if downscaled readback failed before submit.
     */
    fun releaseUnusedSlot() {
        busy.set(false)
    }

    /**
     * Submits an independent CPU [bitmap] copy (ownership transfers to this analyzer).
     * The camera frame can be released immediately after this call returns.
     */
    fun submitBitmap(
        bitmap: Bitmap,
        frameTimestampNs: Long,
        sessionId: Long = activeSessionId,
        sourceGeneration: Long = activeSourceGeneration,
    ) {
        if (released || !enabled || sessionId != activeSessionId || sourceGeneration != activeSourceGeneration) {
            bitmap.recycle()
            busy.set(false)
            return
        }

        val submittedRealtimeNs = SystemClock.elapsedRealtimeNanos()
        val worker = ensureExecutor()
        if (worker == null) {
            bitmap.recycle()
            busy.set(false)
            return
        }
        try {
            worker.execute {
                try {
                    runInference(
                        bitmap = bitmap,
                        frameTimestampNs = frameTimestampNs,
                        submittedRealtimeNs = submittedRealtimeNs,
                        sessionId = sessionId,
                        sourceGeneration = sourceGeneration,
                    )
                } finally {
                    bitmap.recycle()
                    busy.set(false)
                }
            }
        } catch (_: Throwable) {
            bitmap.recycle()
            busy.set(false)
        }
    }

    fun release() {
        val exec: ExecutorService?
        synchronized(this) {
            released = true
            enabled = false
            activeSessionId = 0L
            latestSnapshotRef.set(null)
            exec = executor
            executor = null
        }
        if (exec != null) {
            exec.execute {
                try {
                    landmarker?.close()
                } catch (_: Throwable) {
                }
                landmarker = null
            }
            exec.shutdown()
        } else {
            try {
                landmarker?.close()
            } catch (_: Throwable) {
            }
            landmarker = null
        }
    }

    private fun ensureExecutor(): ExecutorService? {
        if (released) return null
        executor?.let { return it }
        synchronized(this) {
            if (released) return null
            executor?.let { return it }
            val created = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "livelab-face-ai").apply { isDaemon = true }
            }
            executor = created
            return created
        }
    }

    private fun ensureLandmarker(): FaceLandmarker? {
        landmarker?.let { return it }
        if (released) return null
        return try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(modelAssetPath)
                .build()
            val options = FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.VIDEO)
                .setNumFaces(1)
                .setMinFaceDetectionConfidence(0.5f)
                .setMinFacePresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .setOutputFaceBlendshapes(false)
                .setOutputFacialTransformationMatrixes(false)
                .build()
            FaceLandmarker.createFromOptions(context.applicationContext, options)
                .also { landmarker = it }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize FaceLandmarker", t)
            null
        }
    }

    private fun runInference(
        bitmap: Bitmap,
        frameTimestampNs: Long,
        submittedRealtimeNs: Long,
        sessionId: Long,
        sourceGeneration: Long,
    ) {
        if (released || sessionId != activeSessionId || sourceGeneration != activeSourceGeneration) {
            return
        }
        val detector = ensureLandmarker() ?: return

        val rawTimestampMs = frameTimestampNs / 1_000_000L
        val monotonicMs = maxOf(rawTimestampMs, lastTimestampMs.get() + 1L)
        lastTimestampMs.set(monotonicMs)

        val startNs = SystemClock.elapsedRealtimeNanos()
        val result = try {
            val mpImage = BitmapImageBuilder(bitmap).build()
            detector.detectForVideo(mpImage, monotonicMs)
        } catch (t: Throwable) {
            Log.w(TAG, "FaceLandmarker detectForVideo failed", t)
            return
        }
        val inferenceMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L

        if (released || sessionId != activeSessionId || sourceGeneration != activeSourceGeneration) {
            return
        }

        val firstFace = result.faceLandmarks().firstOrNull()
        val points = if (firstFace != null) {
            firstFace.map { NormalizedLandmarkPoint(it.x(), it.y(), it.z()) }
        } else {
            emptyList()
        }

        val snapshot = FaceLandmarkSnapshot(
            sessionId = sessionId,
            sourceGeneration = sourceGeneration,
            frameTimestampNs = frameTimestampNs,
            submittedRealtimeNs = submittedRealtimeNs,
            inferenceTimeMs = inferenceMs,
            landmarks = points,
        )
        latestSnapshotRef.set(snapshot)

        val ageMs = snapshot.ageMs(SystemClock.elapsedRealtimeNanos())
        val dropped = droppedFrames.get()
        val stats = FaceAnalysisStats(
            hasFace = snapshot.hasFace,
            landmarkCount = points.size,
            inferenceMs = inferenceMs,
            ageMs = ageMs,
            droppedFrames = dropped,
            sourceGeneration = sourceGeneration,
        )
        onStats(stats)

        val now = SystemClock.elapsedRealtime()
        val prevLog = lastLogRealtimeMs.get()
        if (now - prevLog >= LOG_INTERVAL_MS) {
            lastLogRealtimeMs.set(now)
            Log.i(
                TAG,
                "face=${stats.hasFace} landmarks=${stats.landmarkCount} " +
                    "inf=${stats.inferenceMs}ms age=${stats.ageMs}ms " +
                    "dropped=${stats.droppedFrames} gen=${stats.sourceGeneration}",
            )
        }
    }

    companion object {
        private const val TAG = "LiveLabFace"
        const val DEFAULT_MODEL_ASSET = "face_landmarker.task"
        const val DEFAULT_MIN_INTERVAL_MS = 100L
        private const val LOG_INTERVAL_MS = 2000L
    }
}
