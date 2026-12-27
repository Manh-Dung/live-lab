package com.livelab.app.adapter

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.livelab.app.application.MotionFilter
import com.livelab.app.domain.PoseTrailSnapshot
import com.livelab.app.domain.WristTrailHistory
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Asynchronous, bounded Pose Landmarker branch producing smoothed left/right wrist trails.
 * Uses [RustMotionFilter] (with Kotlin fallback) to filter noise and break trails on gaps.
 */
class MediaPipePoseAnalyzer(
    private val context: Context,
    private val modelAssetPath: String = DEFAULT_MODEL_ASSET,
    initialMinIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
) {
    @Volatile
    private var minIntervalMs: Long = initialMinIntervalMs

    fun setMinIntervalMs(intervalMs: Long) {
        minIntervalMs = intervalMs.coerceAtLeast(50L)
    }
    private val motionFilter: MotionFilter = try {
        RustMotionFilter()
    } catch (t: Throwable) {
        Log.w(TAG, "RustMotionFilter unavailable, falling back to KotlinMotionFilter", t)
        KotlinMotionFilter()
    }

    private val leftHistory = WristTrailHistory(filter = motionFilter)
    private val rightHistory = WristTrailHistory(filter = motionFilter)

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
    private var enabled: Boolean = false

    @Volatile
    private var released: Boolean = false

    @Volatile
    private var executor: ExecutorService? = null

    @Volatile
    private var landmarker: PoseLandmarker? = null

    private val latestSnapshotRef = AtomicReference<PoseTrailSnapshot?>(null)
    val latestSnapshot: PoseTrailSnapshot?
        get() = latestSnapshotRef.get()

    fun currentSessionId(): Long = activeSessionId

    fun currentSourceGeneration(): Long = activeSourceGeneration

    fun updateSessionContext(sessionId: Long, sourceGeneration: Long) {
        activeSessionId = sessionId
        activeSourceGeneration = sourceGeneration
        latestSnapshotRef.set(null)
        synchronized(this) {
            leftHistory.clear()
            rightHistory.clear()
        }
    }

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        if (!enabled) {
            latestSnapshotRef.set(null)
            synchronized(this) {
                leftHistory.clear()
                rightHistory.clear()
            }
        }
    }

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

    fun releaseUnusedSlot() {
        busy.set(false)
    }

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
                Thread(runnable, "livelab-pose-ai").apply { isDaemon = true }
            }
            executor = created
            return created
        }
    }

    private fun ensureLandmarker(): PoseLandmarker? {
        landmarker?.let { return it }
        if (released) return null
        return try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(modelAssetPath)
                .build()
            val options = PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.VIDEO)
                .setNumPoses(1)
                .setMinPoseDetectionConfidence(0.5f)
                .setMinPosePresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .setOutputSegmentationMasks(false)
                .build()
            PoseLandmarker.createFromOptions(context.applicationContext, options)
                .also { landmarker = it }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize PoseLandmarker", t)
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
            Log.w(TAG, "PoseLandmarker detectForVideo failed", t)
            return
        }
        val inferenceMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L

        if (released || sessionId != activeSessionId || sourceGeneration != activeSourceGeneration) {
            return
        }

        val pose = result.landmarks().firstOrNull()
        val left = pose?.getOrNull(LEFT_WRIST_INDEX)
        val right = pose?.getOrNull(RIGHT_WRIST_INDEX)

        val leftVis = left?.visibility()?.orElse(0f) ?: 0f
        val rightVis = right?.visibility()?.orElse(0f) ?: 0f
        val leftTrail = synchronized(this) {
            leftHistory.appendAndSmooth(
                timestampMs = monotonicMs,
                x = left?.x() ?: 0f,
                y = left?.y() ?: 0f,
                confidence = leftVis,
            )
        }
        val rightTrail = synchronized(this) {
            rightHistory.appendAndSmooth(
                timestampMs = monotonicMs,
                x = right?.x() ?: 0f,
                y = right?.y() ?: 0f,
                confidence = rightVis,
            )
        }

        val snapshot = PoseTrailSnapshot(
            sessionId = sessionId,
            sourceGeneration = sourceGeneration,
            submittedRealtimeNs = submittedRealtimeNs,
            inferenceTimeMs = inferenceMs,
            leftTrail = leftTrail,
            rightTrail = rightTrail,
        )
        latestSnapshotRef.set(snapshot)

        val now = SystemClock.elapsedRealtime()
        val prevLog = lastLogRealtimeMs.get()
        if (now - prevLog >= LOG_INTERVAL_MS) {
            lastLogRealtimeMs.set(now)
            val ageMs = snapshot.ageMs(SystemClock.elapsedRealtimeNanos())
            Log.i(
                TAG,
                "pose=${pose != null} leftN=${leftTrail.size} rightN=${rightTrail.size} " +
                    "leftV=${"%.2f".format(leftVis)} rightV=${"%.2f".format(rightVis)} " +
                    "inf=${inferenceMs}ms age=${ageMs}ms dropped=${droppedFrames.get()} gen=$sourceGeneration",
            )
        }
    }

    companion object {
        private const val TAG = "LiveLabPose"
        const val DEFAULT_MODEL_ASSET = "pose_landmarker_lite.task"
        const val DEFAULT_MIN_INTERVAL_MS = 110L
        private const val LOG_INTERVAL_MS = 2000L

        private const val LEFT_WRIST_INDEX = 15
        private const val RIGHT_WRIST_INDEX = 16
    }
}
