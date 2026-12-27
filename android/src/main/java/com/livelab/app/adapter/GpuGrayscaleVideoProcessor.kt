package com.livelab.app.adapter

import android.opengl.EGL14
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.livelab.app.application.EffectControl
import com.livelab.app.domain.ColorPreset
import com.livelab.app.domain.CubeLut
import com.livelab.app.domain.EffectConfig
import com.livelab.app.domain.FaceLandmarkSnapshot
import com.livelab.app.domain.FaceOverlayMode
import com.livelab.app.domain.FrameDebugInfo
import com.livelab.app.domain.PoseTrailSnapshot
import com.livelab.app.domain.ThermalDegradationPlan
import livekit.org.webrtc.VideoFrame
import livekit.org.webrtc.VideoProcessor
import livekit.org.webrtc.VideoSink
import kotlin.math.abs

class GpuGrayscaleVideoProcessor(
    private val onFrameInfo: (FrameDebugInfo) -> Unit,
    onLutRejected: (CubeLut) -> Unit = {},
    private val faceAnalyzer: MediaPipeFaceAnalyzer? = null,
    private val poseAnalyzer: MediaPipePoseAnalyzer? = null,
    private val segmenterAnalyzer: MediaPipeSegmenterAnalyzer? = null,
) : VideoProcessor, EffectControl {

    @Volatile
    private var sink: VideoSink? = null

    @Volatile
    private var grayscaleIntensity: Float = 0f

    @Volatile
    private var contrast: Float = EffectConfig.DEFAULT_CONTRAST

    @Volatile
    private var skinSmoothing: Float = 0f

    @Volatile
    private var colorPreset: ColorPreset = ColorPreset.NONE

    @Volatile
    private var requestedLut: CubeLut? = null

    @Volatile
    private var warpStrength: Float = 0f

    @Volatile
    private var faceOverlayMode: FaceOverlayMode = FaceOverlayMode.GLASSES

    @Volatile
    private var allowDecorativeAi: Boolean = true

    private var lastRenderSessionId: Long = 0L
    private var lastRenderGeneration: Long = 0L
    private var lastValidSnapshot: FaceLandmarkSnapshot? = null
    private var lastFaceSeenRealtimeNs: Long = 0L

    private var lastLogTimeMs: Long = 0L
    private var lastLoggedWidth: Int = -1
    private var lastLoggedHeight: Int = -1
    private var lastLoggedRotation: Int = -1
    private var lastLoggedType: String = ""

    private var glHandler: Handler? = null
    private var glContext = EGL14.EGL_NO_CONTEXT
    private val delivery = Any()
    internal val leases = TextureLeases()
    private var output: TextureOutputPool? = null
    private var outputFailed = false
    private var capturing = false

    private val effectShader = FrameEffectShader(onLutRejected = onLutRejected)
    private val overlayRenderer = OverlayRenderer()
    private val analysisSampler = AnalysisFrameSampler(
        effectShader = effectShader,
        faceAnalyzer = faceAnalyzer,
        poseAnalyzer = poseAnalyzer,
        segmenterAnalyzer = segmenterAnalyzer,
    )

    override fun applyEffect(config: EffectConfig) {
        grayscaleIntensity = config.clampedIntensity
        contrast = config.clampedContrast
        skinSmoothing = config.clampedSkinSmoothing
        colorPreset = config.colorPreset
        requestedLut = config.cubeLut
        warpStrength = config.clampedWarpStrength
        faceOverlayMode = config.faceOverlayMode
        syncAnalyzerStates()
    }

    fun applyThermalPlan(plan: ThermalDegradationPlan) {
        allowDecorativeAi = plan.allowDecorativeAi
        faceAnalyzer?.setMinIntervalMs(plan.faceAiIntervalMs)
        poseAnalyzer?.setMinIntervalMs(plan.poseAiIntervalMs)
        segmenterAnalyzer?.setMinIntervalMs(plan.segmenterAiIntervalMs)
        syncAnalyzerStates()
    }

    private fun syncAnalyzerStates() {
        val allow = allowDecorativeAi
        val useFace = allow && (
            faceOverlayMode == FaceOverlayMode.LANDMARKS ||
                faceOverlayMode == FaceOverlayMode.GLASSES
            )
        val usePose = allow && faceOverlayMode == FaceOverlayMode.WRIST_TRAILS
        val useSeg = allow && faceOverlayMode == FaceOverlayMode.BACKGROUND_REPLACE
        faceAnalyzer?.setEnabled(useFace)
        poseAnalyzer?.setEnabled(usePose)
        segmenterAnalyzer?.setEnabled(useSeg)
    }

    @Synchronized
    override fun setSink(sink: VideoSink?) {
        if (sink !== this.sink) retireOutput()
        this.sink = sink
    }

    @Synchronized
    override fun onCapturerStarted(success: Boolean) {
        retireOutput()
        capturing = success
        Log.i(TAG, "Capturer started: $success")
    }

    @Synchronized
    override fun onCapturerStopped() {
        capturing = false
        Log.i(TAG, "Capturer stopped")
        releaseGlResources()
    }

    @Synchronized
    override fun onFrameCaptured(frame: VideoFrame) {
        if (!capturing) return
        val targetSink = sink ?: return
        val buffer = frame.buffer
        val bufferType = when (buffer) {
            is VideoFrame.TextureBuffer -> buffer.type.name
            is VideoFrame.I420Buffer -> "I420"
            else -> buffer.javaClass.simpleName
        }

        maybeReportFrameInfo(
            width = buffer.width,
            height = buffer.height,
            rotation = frame.rotation,
            bufferType = bufferType,
        )

        val context = EGL14.eglGetCurrentContext()
        val looper = Looper.myLooper()
        if (buffer is VideoFrame.TextureBuffer && context != EGL14.EGL_NO_CONTEXT && looper != null) {
            if (context != glContext || looper != glHandler?.looper) {
                releaseGlResources()
                glContext = context
                glHandler = Handler(looper)
            }
            effectShader.updateLutTexture(requestedLut)
            analysisSampler.maybeSample(
                buffer = buffer,
                rotation = frame.rotation,
                timestampNs = frame.timestampNs,
                mode = faceOverlayMode,
            )
        }

        val intensity = grayscaleIntensity
        val activeContrast = contrast
        val activeSmooth = skinSmoothing
        val activePreset = colorPreset
        val activeWarp = warpStrength
        val mode = if (allowDecorativeAi) faceOverlayMode else FaceOverlayMode.OFF
        val (faceSnap, faceAlpha) = currentOverlaySnapshot(mode)
        val activePose = currentPoseSnapshot(mode)
        val activeMask = currentMaskSnapshot(mode)
        val needsColorGrade = intensity > PASSTHROUGH_EPSILON ||
            abs(activeContrast - EffectConfig.DEFAULT_CONTRAST) > PASSTHROUGH_EPSILON ||
            activeSmooth > PASSTHROUGH_EPSILON ||
            activePreset != ColorPreset.NONE ||
            effectShader.uploadedLut != null ||
            abs(activeWarp) > PASSTHROUGH_EPSILON ||
            activeMask != null
        val needsRender = needsColorGrade || faceSnap != null || activePose != null
        if (!needsRender || buffer !is VideoFrame.TextureBuffer ||
            context == EGL14.EGL_NO_CONTEXT || looper == null || outputFailed
        ) {
            passthrough(targetSink, frame)
            return
        }

        try {
            val current = output
            if (current != null && (current.width != buffer.width || current.height != buffer.height)) {
                retireOutput()
            }
            val pool = output ?: TextureOutputPool(
                leases, delivery, targetSink, buffer.width, buffer.height,
            ).also { output = it }
            pool.render(frame) {
                effectShader.draw(
                    buffer = buffer,
                    rotation = frame.rotation,
                    intensity = intensity,
                    contrast = activeContrast,
                    skinSmooth = activeSmooth,
                    colorPreset = activePreset,
                    warpStrength = activeWarp,
                    maskSnapshot = activeMask,
                )
                drawActiveOverlay(
                    width = buffer.width,
                    height = buffer.height,
                    rotation = frame.rotation,
                    mode = mode,
                    faceSnapshot = faceSnap,
                    faceAlpha = faceAlpha,
                    poseSnapshot = activePose,
                )
            }
        } catch (error: RuntimeException) {
            retireOutput()
            outputFailed = true
            Log.w(TAG, "Decorative shader disabled for this capture", error)
            passthrough(targetSink, frame)
        }
    }

    private fun drawActiveOverlay(
        width: Int,
        height: Int,
        rotation: Int,
        mode: FaceOverlayMode,
        faceSnapshot: FaceLandmarkSnapshot?,
        faceAlpha: Float,
        poseSnapshot: PoseTrailSnapshot?,
    ) {
        if (mode == FaceOverlayMode.WRIST_TRAILS && poseSnapshot != null) {
            overlayRenderer.drawWristTrails(poseSnapshot, width, height, rotation)
        } else if (faceSnapshot != null && faceSnapshot.landmarks.isNotEmpty() && faceAlpha > 0.01f) {
            when (mode) {
                FaceOverlayMode.LANDMARKS ->
                    overlayRenderer.drawLandmarks(faceSnapshot, width, height, rotation, faceAlpha)
                FaceOverlayMode.GLASSES ->
                    overlayRenderer.drawGlasses(faceSnapshot, width, height, rotation, faceAlpha)
                FaceOverlayMode.OFF, FaceOverlayMode.WRIST_TRAILS, FaceOverlayMode.BACKGROUND_REPLACE -> Unit
            }
        }
    }

    private fun passthrough(targetSink: VideoSink, frame: VideoFrame) {
        synchronized(delivery) {
            leases.invalidate()
            targetSink.onFrame(frame)
        }
    }

    @Synchronized
    internal fun retireOutput() {
        synchronized(delivery) { leases.invalidate() }
        output?.close()
        output = null
    }

    @Synchronized
    fun release() {
        capturing = false
        releaseGlResources()
    }

    private fun currentMaskSnapshot(mode: FaceOverlayMode): SegmentationMaskSnapshot? {
        if (mode != FaceOverlayMode.BACKGROUND_REPLACE) return null
        val analyzer = segmenterAnalyzer ?: return null
        val snap = analyzer.latestSnapshot ?: return null
        if (!snap.isCurrentFor(analyzer.currentSessionId(), analyzer.currentSourceGeneration())) {
            return null
        }
        return snap
    }

    private fun currentPoseSnapshot(mode: FaceOverlayMode): PoseTrailSnapshot? {
        if (mode != FaceOverlayMode.WRIST_TRAILS) return null
        val analyzer = poseAnalyzer ?: return null
        val snap = analyzer.latestSnapshot ?: return null
        if (!snap.hasTrail) return null
        if (!snap.isCurrentFor(analyzer.currentSessionId(), analyzer.currentSourceGeneration())) {
            return null
        }
        if (snap.ageMs(SystemClock.elapsedRealtimeNanos()) > POSE_HOLD_MS) {
            return null
        }
        return snap
    }

    private fun currentOverlaySnapshot(mode: FaceOverlayMode): Pair<FaceLandmarkSnapshot?, Float> {
        val analyzer = faceAnalyzer ?: return null to 0f
        if (mode != FaceOverlayMode.LANDMARKS && mode != FaceOverlayMode.GLASSES) {
            return null to 0f
        }
        val activeSession = analyzer.currentSessionId()
        val activeGen = analyzer.currentSourceGeneration()
        if (activeSession != lastRenderSessionId || activeGen != lastRenderGeneration) {
            lastRenderSessionId = activeSession
            lastRenderGeneration = activeGen
            lastValidSnapshot = null
            lastFaceSeenRealtimeNs = 0L
        }

        val nowNs = SystemClock.elapsedRealtimeNanos()
        val fresh = analyzer.latestSnapshot
        if (fresh != null && fresh.hasFace && fresh.isCurrentFor(activeSession, activeGen)) {
            if (fresh.ageMs(nowNs) <= FACE_HOLD_MS) {
                lastValidSnapshot = fresh
                lastFaceSeenRealtimeNs = nowNs
                return fresh to 1f
            }
        }

        val fallback = lastValidSnapshot ?: return null to 0f
        val elapsedSinceFaceMs = (nowNs - lastFaceSeenRealtimeNs) / 1_000_000L
        if (elapsedSinceFaceMs >= FACE_FADE_MS) {
            lastValidSnapshot = null
            return null to 0f
        }
        val alpha = (1f - elapsedSinceFaceMs.toFloat() / FACE_FADE_MS.toFloat()).coerceIn(0f, 1f)
        return fallback to alpha
    }

    private fun maybeReportFrameInfo(
        width: Int,
        height: Int,
        rotation: Int,
        bufferType: String,
    ) {
        val now = SystemClock.elapsedRealtime()
        val changed = width != lastLoggedWidth ||
            height != lastLoggedHeight ||
            rotation != lastLoggedRotation ||
            bufferType != lastLoggedType
        if (!changed && now - lastLogTimeMs < LOG_INTERVAL_MS) {
            return
        }

        lastLogTimeMs = now
        lastLoggedWidth = width
        lastLoggedHeight = height
        lastLoggedRotation = rotation
        lastLoggedType = bufferType

        Log.i(
            TAG,
            "Frame ${width}x${height} rot=$rotation type=$bufferType " +
                "grayscale=$grayscaleIntensity contrast=$contrast smooth=$skinSmoothing preset=$colorPreset",
        )
        onFrameInfo(
            FrameDebugInfo(
                width = width,
                height = height,
                rotation = rotation,
                bufferType = bufferType,
            ),
        )
    }

    @Synchronized
    private fun releaseGlResources() {
        retireOutput()
        outputFailed = false
        val handler = glHandler ?: return
        val owner = glContext
        val releaseEffect = effectShader.detach()
        val releaseOverlay = overlayRenderer.detach()
        val releaseSampler = analysisSampler.detach()
        glHandler = null
        glContext = EGL14.EGL_NO_CONTEXT
        // Never delete objects from a newer context if the camera restarts first.
        val cleanup = Runnable {
            if (EGL14.eglGetCurrentContext() == owner) {
                releaseEffect()
                releaseOverlay()
                releaseSampler()
            }
        }
        if (Looper.myLooper() == handler.looper) cleanup.run() else handler.post(cleanup)
        Log.i(TAG, "Output stopped held=${leases.inUse} peak=${leases.peak} returned=${leases.returned} dropped=${leases.dropped} stale=${leases.stale}")
    }

    companion object {
        private const val TAG = "LiveLabFrame"
        private const val PASSTHROUGH_EPSILON = 0.001f
        private const val LOG_INTERVAL_MS = 2000L
        private const val FACE_HOLD_MS = 150L
        private const val FACE_FADE_MS = 350L
        private const val POSE_HOLD_MS = 600L
    }
}
