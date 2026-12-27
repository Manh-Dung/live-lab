package com.livelab.app.adapter

import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.EGL14
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.livelab.app.application.EffectControl
import com.livelab.app.domain.ColorPreset
import com.livelab.app.domain.CubeLut
import com.livelab.app.domain.EffectConfig
import com.livelab.app.domain.FaceAnalysisMath
import com.livelab.app.domain.FaceLandmarkSnapshot
import com.livelab.app.domain.FaceOverlayMode
import com.livelab.app.domain.FrameDebugInfo
import com.livelab.app.domain.PoseTrailSnapshot
import com.livelab.app.domain.ThermalDegradationPlan
import com.livelab.app.domain.WristTrailSample
import livekit.org.webrtc.GlShader
import livekit.org.webrtc.GlTextureFrameBuffer
import livekit.org.webrtc.GlUtil
import livekit.org.webrtc.RendererCommon
import livekit.org.webrtc.VideoFrame
import livekit.org.webrtc.VideoProcessor
import livekit.org.webrtc.VideoSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.hypot

class GpuGrayscaleVideoProcessor(
    private val onFrameInfo: (FrameDebugInfo) -> Unit,
    private val onLutRejected: (CubeLut) -> Unit = {},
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
    private var analysisFrameBuffer: GlTextureFrameBuffer? = null
    private var analysisReadBuffer: ByteBuffer? = null
    private var oesShader: GlShader? = null
    private var rgbShader: GlShader? = null
    private var pointShader: GlShader? = null
    private var oesTexMatrixLoc: Int = -1
    private var oesIntensityLoc: Int = -1
    private var oesContrastLoc: Int = -1
    private var oesSkinSmoothLoc: Int = -1
    private var oesTexelSizeLoc: Int = -1
    private var oesColorPresetLoc: Int = -1
    private var oesWarpLoc: Int = -1
    private var oesBgReplaceLoc: Int = -1
    private var oesMaskTexLoc: Int = -1
    private var oesMaskMatrixLoc: Int = -1
    private var rgbTexMatrixLoc: Int = -1
    private var rgbIntensityLoc: Int = -1
    private var rgbContrastLoc: Int = -1
    private var rgbSkinSmoothLoc: Int = -1
    private var rgbTexelSizeLoc: Int = -1
    private var rgbColorPresetLoc: Int = -1
    private var rgbWarpLoc: Int = -1
    private var rgbBgReplaceLoc: Int = -1
    private var rgbMaskTexLoc: Int = -1
    private var rgbMaskMatrixLoc: Int = -1
    private val maskMatrix = Matrix()
    private val identityMaskMatrix: FloatArray = RendererCommon.convertMatrixFromAndroidGraphicsMatrix(Matrix())
    private var maskTextureId: Int = 0
    private var maskTexWidth: Int = 0
    private var maskTexHeight: Int = 0
    private var lastUploadedMaskNs: Long = 0L
    private var lutTextureId = 0
    private var attemptedLut: CubeLut? = null
    private var uploadedLut: CubeLut? = null
    private var oesLutLayoutLoc = -1
    private var rgbLutLayoutLoc = -1
    private var pointColorLoc: Int = -1
    private var pointSizeLoc: Int = -1

    private val landmarkVertices: FloatBuffer = ByteBuffer
        .allocateDirect(MAX_LANDMARK_POINTS * 2 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val glassesFillVertices: FloatBuffer = ByteBuffer
        .allocateDirect(GLASSES_FILL_VERTS * 2 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val glassesLineVertices: FloatBuffer = ByteBuffer
        .allocateDirect(GLASSES_LINE_VERTS * 2 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val trailVertices: FloatBuffer = ByteBuffer
        .allocateDirect(MAX_TRAIL_VERTS * 2 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val landmarkSrcTmp = FloatArray(2)
    private val landmarkDstTmp = FloatArray(2)
    private val landmarkMatrix = Matrix()

    private val quadVertices: FloatBuffer = GlUtil.createFloatBuffer(
        floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f,
        ),
    )

    private val quadTexCoords: FloatBuffer = GlUtil.createFloatBuffer(
        floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f,
        ),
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
            updateLutTexture(requestedLut)
            maybeSampleForAnalysis(buffer = buffer, rotation = frame.rotation, timestampNs = frame.timestampNs)
        }

        val intensity = grayscaleIntensity
        val activeContrast = contrast
        val activeSmooth = skinSmoothing
        val activePreset = colorPreset
        val activeWarp = warpStrength
        val mode = if (allowDecorativeAi) faceOverlayMode else FaceOverlayMode.OFF
        val activeFace = currentOverlaySnapshot(mode)
        val (faceSnap, faceAlpha) = activeFace
        val activePose = currentPoseSnapshot(mode)
        val activeMask = currentMaskSnapshot(mode)
        val needsColorGrade = intensity > PASSTHROUGH_EPSILON ||
            kotlin.math.abs(activeContrast - EffectConfig.DEFAULT_CONTRAST) > PASSTHROUGH_EPSILON ||
            activeSmooth > PASSTHROUGH_EPSILON ||
            activePreset != ColorPreset.NONE ||
            uploadedLut != null ||
            kotlin.math.abs(activeWarp) > PASSTHROUGH_EPSILON ||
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
                renderGrayscale(
                    buffer, frame.rotation, intensity, activeContrast, activeSmooth, activePreset,
                    activeWarp, faceSnap, activePose, activeMask, mode, faceAlpha,
                )
            }
        } catch (error: RuntimeException) {
            retireOutput()
            outputFailed = true
            Log.w(TAG, "Decorative shader disabled for this capture", error)
            passthrough(targetSink, frame)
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

    private fun ensureMaskTexture(snap: SegmentationMaskSnapshot): Int {
        if (maskTextureId == 0) {
            maskTextureId = GlUtil.generateTexture(GLES20.GL_TEXTURE_2D)
            maskTexWidth = 0
            maskTexHeight = 0
            lastUploadedMaskNs = 0L
        }
        if (snap.submittedRealtimeNs != lastUploadedMaskNs) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTextureId)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            val byteBuf = ByteBuffer.wrap(snap.maskBytes)
            if (snap.width != maskTexWidth || snap.height != maskTexHeight) {
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE,
                    snap.width, snap.height, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, byteBuf,
                )
                maskTexWidth = snap.width
                maskTexHeight = snap.height
            } else {
                GLES20.glTexSubImage2D(
                    GLES20.GL_TEXTURE_2D, 0, 0, 0,
                    snap.width, snap.height, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, byteBuf,
                )
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            lastUploadedMaskNs = snap.submittedRealtimeNs
        }
        return maskTextureId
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
            val ageMs = fresh.ageMs(nowNs)
            if (ageMs <= FACE_HOLD_MS) {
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

    private fun renderGrayscale(
        buffer: VideoFrame.TextureBuffer,
        rotation: Int,
        intensity: Float,
        activeContrast: Float,
        activeSmooth: Float,
        activePreset: ColorPreset,
        activeWarp: Float,
        snapshot: FaceLandmarkSnapshot?,
        poseSnapshot: PoseTrailSnapshot?,
        maskSnapshot: SegmentationMaskSnapshot?,
        overlayMode: FaceOverlayMode,
        overlayAlpha: Float,
    ) {
        val width = buffer.width
        val height = buffer.height
        val isOes = buffer.type == VideoFrame.TextureBuffer.Type.OES
        val shader = ensureShader(isOes)
        val texMatrixLoc = if (isOes) oesTexMatrixLoc else rgbTexMatrixLoc
        val intensityLoc = if (isOes) oesIntensityLoc else rgbIntensityLoc
        val contrastLoc = if (isOes) oesContrastLoc else rgbContrastLoc
        val skinSmoothLoc = if (isOes) oesSkinSmoothLoc else rgbSkinSmoothLoc
        val texelSizeLoc = if (isOes) oesTexelSizeLoc else rgbTexelSizeLoc
        val colorPresetLoc = if (isOes) oesColorPresetLoc else rgbColorPresetLoc
        val warpLoc = if (isOes) oesWarpLoc else rgbWarpLoc
        val bgReplaceLoc = if (isOes) oesBgReplaceLoc else rgbBgReplaceLoc
        val maskTexLoc = if (isOes) oesMaskTexLoc else rgbMaskTexLoc
        val maskMatrixLoc = if (isOes) oesMaskMatrixLoc else rgbMaskMatrixLoc
        val texMatrix = RendererCommon.convertMatrixFromAndroidGraphicsMatrix(buffer.transformMatrix)

        maskMatrix.reset()
        maskMatrix.preTranslate(0.5f, 0.5f)
        maskMatrix.preScale(1f, -1f)
        maskMatrix.preRotate(-rotation.toFloat())
        maskMatrix.preTranslate(-0.5f, -0.5f)
        val maskMatArr = RendererCommon.convertMatrixFromAndroidGraphicsMatrix(maskMatrix)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        shader.useProgram()
        GLES20.glUniformMatrix4fv(texMatrixLoc, 1, false, texMatrix, 0)
        GLES20.glUniformMatrix4fv(maskMatrixLoc, 1, false, maskMatArr, 0)
        GLES20.glUniform1f(intensityLoc, intensity)
        GLES20.glUniform1f(contrastLoc, activeContrast)
        GLES20.glUniform1f(skinSmoothLoc, activeSmooth)
        GLES20.glUniform1f(colorPresetLoc, activePreset.ordinal.toFloat())
        GLES20.glUniform1f(warpLoc, activeWarp)
        GLES20.glUniform2f(texelSizeLoc, 1f / width.toFloat(), 1f / height.toFloat())
        val useBg = overlayMode == FaceOverlayMode.BACKGROUND_REPLACE && maskSnapshot != null
        GLES20.glUniform1f(bgReplaceLoc, if (useBg) 1f else 0f)
        if (useBg) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ensureMaskTexture(maskSnapshot))
            GLES20.glUniform1i(maskTexLoc, 1)
        }

        val lutLayoutLoc = if (isOes) oesLutLayoutLoc else rgbLutLayoutLoc
        val lut = uploadedLut
        if (lut != null) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTextureId)
            GLES20.glUniform4f(
                lutLayoutLoc, lut.size.toFloat(), lut.tileColumns.toFloat(),
                1f / lut.atlasWidth, 1f / lut.atlasHeight,
            )
        } else {
            GLES20.glUniform4f(lutLayoutLoc, 0f, 0f, 0f, 0f)
        }

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        val target = if (isOes) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D
        GLES20.glBindTexture(target, buffer.textureId)

        shader.setVertexAttribArray("aPosition", 2, quadVertices)
        shader.setVertexAttribArray("aTexCoord", 2, quadTexCoords)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glBindTexture(target, 0)
        if (useBg) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        }

        if (lut != null) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        }

        if (overlayMode == FaceOverlayMode.WRIST_TRAILS && poseSnapshot != null) {
            drawWristTrails(poseSnapshot, width, height, rotation)
        } else if (snapshot != null && snapshot.landmarks.isNotEmpty() && overlayAlpha > 0.01f) {
            when (overlayMode) {
                FaceOverlayMode.LANDMARKS -> drawLandmarks(snapshot, width, height, rotation, overlayAlpha)
                FaceOverlayMode.GLASSES -> drawGlasses(snapshot, width, height, rotation, overlayAlpha)
                FaceOverlayMode.OFF, FaceOverlayMode.WRIST_TRAILS, FaceOverlayMode.BACKGROUND_REPLACE -> Unit
            }
        }
    }

    private fun updateLutTexture(lut: CubeLut?) {
        if (attemptedLut === lut) return
        attemptedLut = lut
        if (lut == null) {
            if (lutTextureId != 0) GLES20.glDeleteTextures(1, intArrayOf(lutTextureId), 0)
            lutTextureId = 0
            uploadedLut = null
            return
        }

        val maxSize = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxSize, 0)
        if (maxOf(lut.atlasWidth, lut.atlasHeight) > maxSize[0]) {
            onLutRejected(lut)
            return
        }

        val pixels = ByteBuffer.allocateDirect(lut.rgbaBytes.size)
        pixels.put(lut.rgbaBytes).flip()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        val texture = IntArray(1)
        GLES20.glGenTextures(1, texture, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, lut.atlasWidth, lut.atlasHeight, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels,
        )
        val uploadError = GLES20.glGetError()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if (texture[0] == 0 || uploadError != GLES20.GL_NO_ERROR) {
            GLES20.glDeleteTextures(1, texture, 0)
            onLutRejected(lut)
            return
        }

        if (lutTextureId != 0) GLES20.glDeleteTextures(1, intArrayOf(lutTextureId), 0)
        lutTextureId = texture[0]
        uploadedLut = lut
    }

    private fun prepareLandmarkMatrix(rotation: Int) {
        landmarkMatrix.reset()
        landmarkMatrix.preTranslate(0.5f, 0.5f)
        landmarkMatrix.preRotate(rotation.toFloat())
        landmarkMatrix.preScale(1f, -1f)
        landmarkMatrix.preTranslate(-0.5f, -0.5f)
    }

    private fun putMappedVertex(buf: FloatBuffer, nx: Float, ny: Float) {
        landmarkSrcTmp[0] = nx
        landmarkSrcTmp[1] = ny
        landmarkMatrix.mapPoints(landmarkDstTmp, landmarkSrcTmp)
        buf.put(landmarkDstTmp[0] * 2f - 1f)
        buf.put(landmarkDstTmp[1] * 2f - 1f)
    }

    private fun drawLandmarks(
        snapshot: FaceLandmarkSnapshot,
        width: Int,
        height: Int,
        rotation: Int,
        alpha: Float,
    ) {
        val count = snapshot.landmarks.size.coerceAtMost(MAX_LANDMARK_POINTS)
        if (count == 0) return

        prepareLandmarkMatrix(rotation)
        landmarkVertices.clear()
        for (i in 0 until count) {
            val pt = snapshot.landmarks[i]
            putMappedVertex(landmarkVertices, pt.x, pt.y)
        }
        landmarkVertices.flip()

        val scaledPointSize = (minOf(width, height) * LANDMARK_SIZE_RATIO).coerceAtLeast(2.0f)
        val shader = ensurePointShader()
        shader.useProgram()
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glUniform4f(pointColorLoc, 0.1f, 1.0f, 0.65f, alpha)
        GLES20.glUniform1f(pointSizeLoc, scaledPointSize)
        shader.setVertexAttribArray("aPosition", 2, landmarkVertices)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, count)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawGlasses(
        snapshot: FaceLandmarkSnapshot,
        width: Int,
        height: Int,
        rotation: Int,
        alpha: Float,
    ) {
        val pts = snapshot.landmarks
        if (pts.size <= RIGHT_EYE_INNER) return

        val rotated = rotation == 90 || rotation == 270
        val srcW = (if (rotated) height else width).toFloat()
        val srcH = (if (rotated) width else height).toFloat()

        // Eye centers in aspect-corrected upright pixel space so lenses stay proportional on roll.
        val lx = (pts[LEFT_EYE_OUTER].x + pts[LEFT_EYE_INNER].x) * 0.5f * srcW
        val ly = (pts[LEFT_EYE_OUTER].y + pts[LEFT_EYE_INNER].y) * 0.5f * srcH
        val rx = (pts[RIGHT_EYE_INNER].x + pts[RIGHT_EYE_OUTER].x) * 0.5f * srcW
        val ry = (pts[RIGHT_EYE_INNER].y + pts[RIGHT_EYE_OUTER].y) * 0.5f * srcH

        val dx = rx - lx
        val dy = ry - ly
        val eyeDist = hypot(dx, dy)
        if (eyeDist < 8f) return

        val ux = dx / eyeDist
        val uy = dy / eyeDist
        val px = -uy
        val py = ux

        val lensHalfW = eyeDist * 0.36f
        val lensHalfH = eyeDist * 0.23f
        val invW = 1f / srcW
        val invH = 1f / srcH

        prepareLandmarkMatrix(rotation)
        glassesFillVertices.clear()
        glassesLineVertices.clear()

        val leftCorners = FloatArray(8)
        val rightCorners = FloatArray(8)
        fillLensCorners(leftCorners, lx, ly, ux, uy, px, py, lensHalfW, lensHalfH)
        fillLensCorners(rightCorners, rx, ry, ux, uy, px, py, lensHalfW, lensHalfH)

        appendLensQuad(leftCorners, invW, invH)
        appendLensQuad(rightCorners, invW, invH)

        // Bridge between inner top edges of the two lenses.
        val blx = lx + ux * lensHalfW - px * (lensHalfH * 0.25f)
        val bly = ly + uy * lensHalfW - py * (lensHalfH * 0.25f)
        val brx = rx - ux * lensHalfW - px * (lensHalfH * 0.25f)
        val bry = ry - uy * lensHalfW - py * (lensHalfH * 0.25f)
        putMappedVertex(glassesLineVertices, blx * invW, bly * invH)
        putMappedVertex(glassesLineVertices, brx * invW, bry * invH)

        // Short side temples pointing outward from outer edges.
        val templeLen = eyeDist * 0.22f
        val ltx = lx - ux * lensHalfW - px * (lensHalfH * 0.35f)
        val lty = ly - uy * lensHalfW - py * (lensHalfH * 0.35f)
        putMappedVertex(glassesLineVertices, ltx * invW, lty * invH)
        putMappedVertex(glassesLineVertices, (ltx - ux * templeLen) * invW, (lty - uy * templeLen) * invH)

        val rtx = rx + ux * lensHalfW - px * (lensHalfH * 0.35f)
        val rty = ry + uy * lensHalfW - py * (lensHalfH * 0.35f)
        putMappedVertex(glassesLineVertices, rtx * invW, rty * invH)
        putMappedVertex(glassesLineVertices, (rtx + ux * templeLen) * invW, (rty + uy * templeLen) * invH)

        glassesFillVertices.flip()
        glassesLineVertices.flip()

        val shader = ensurePointShader()
        shader.useProgram()
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        GLES20.glUniform1f(pointSizeLoc, 1f)
        GLES20.glUniform4f(pointColorLoc, 0.05f, 0.12f, 0.18f, 0.62f * alpha)
        shader.setVertexAttribArray("aPosition", 2, glassesFillVertices)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, GLASSES_FILL_VERTS)

        GLES20.glLineWidth((minOf(width, height) * 0.006f).coerceAtLeast(2.0f))
        GLES20.glUniform4f(pointColorLoc, 0.15f, 0.95f, 0.85f, 0.95f * alpha)
        shader.setVertexAttribArray("aPosition", 2, glassesLineVertices)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, GLASSES_LINE_VERTS)

        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun fillLensCorners(
        out: FloatArray,
        cx: Float,
        cy: Float,
        ux: Float,
        uy: Float,
        px: Float,
        py: Float,
        hw: Float,
        hh: Float,
    ) {
        out[0] = cx - ux * hw - px * hh
        out[1] = cy - uy * hw - py * hh
        out[2] = cx + ux * hw - px * hh
        out[3] = cy + uy * hw - py * hh
        out[4] = cx + ux * hw + px * hh
        out[5] = cy + uy * hw + py * hh
        out[6] = cx - ux * hw + px * hh
        out[7] = cy - uy * hw + py * hh
    }

    private fun appendLensQuad(corners: FloatArray, invW: Float, invH: Float) {
        putMappedVertex(glassesFillVertices, corners[0] * invW, corners[1] * invH)
        putMappedVertex(glassesFillVertices, corners[2] * invW, corners[3] * invH)
        putMappedVertex(glassesFillVertices, corners[4] * invW, corners[5] * invH)
        putMappedVertex(glassesFillVertices, corners[0] * invW, corners[1] * invH)
        putMappedVertex(glassesFillVertices, corners[4] * invW, corners[5] * invH)
        putMappedVertex(glassesFillVertices, corners[6] * invW, corners[7] * invH)

        putMappedVertex(glassesLineVertices, corners[0] * invW, corners[1] * invH)
        putMappedVertex(glassesLineVertices, corners[2] * invW, corners[3] * invH)
        putMappedVertex(glassesLineVertices, corners[2] * invW, corners[3] * invH)
        putMappedVertex(glassesLineVertices, corners[4] * invW, corners[5] * invH)
        putMappedVertex(glassesLineVertices, corners[4] * invW, corners[5] * invH)
        putMappedVertex(glassesLineVertices, corners[6] * invW, corners[7] * invH)
        putMappedVertex(glassesLineVertices, corners[6] * invW, corners[7] * invH)
        putMappedVertex(glassesLineVertices, corners[0] * invW, corners[1] * invH)
    }

    private fun ensurePointShader(): GlShader {
        pointShader?.let { return it }
        val created = GlShader(POINT_VERTEX_SHADER, POINT_FRAGMENT_SHADER)
        created.useProgram()
        pointColorLoc = created.getUniformLocation("uColor")
        pointSizeLoc = created.getUniformLocation("uPointSize")
        pointShader = created
        return created
    }

    private fun drawWristTrails(
        snapshot: PoseTrailSnapshot,
        width: Int,
        height: Int,
        rotation: Int,
    ) {
        prepareLandmarkMatrix(rotation)
        val lineW = (minOf(width, height) * 0.018f).coerceAtLeast(5.0f)
        val shader = ensurePointShader()
        shader.useProgram()
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        drawSingleTrail(snapshot.leftTrail, shader, 0.10f, 0.95f, 1.0f, lineW)
        drawSingleTrail(snapshot.rightTrail, shader, 1.0f, 0.30f, 0.85f, lineW)

        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawSingleTrail(
        trail: List<WristTrailSample>,
        shader: GlShader,
        r: Float,
        g: Float,
        b: Float,
        lineW: Float,
    ) {
        if (trail.isEmpty()) return
        trailVertices.clear()
        var segVerts = 0
        for (i in 1 until trail.size) {
            val prev = trail[i - 1]
            val curr = trail[i]
            if (curr.breakTrail) continue
            if (segVerts + 2 > MAX_TRAIL_VERTS) break
            putMappedVertex(trailVertices, prev.x, prev.y)
            putMappedVertex(trailVertices, curr.x, curr.y)
            segVerts += 2
        }
        trailVertices.flip()
        if (segVerts > 0) {
            // Soft outer glow pass followed by crisp bright core.
            GLES20.glLineWidth(lineW * 2.2f)
            GLES20.glUniform4f(pointColorLoc, r, g, b, 0.38f)
            shader.setVertexAttribArray("aPosition", 2, trailVertices)
            GLES20.glDrawArrays(GLES20.GL_LINES, 0, segVerts)

            GLES20.glLineWidth(lineW)
            GLES20.glUniform4f(
                pointColorLoc,
                (r + 0.35f).coerceAtMost(1f),
                (g + 0.35f).coerceAtMost(1f),
                (b + 0.35f).coerceAtMost(1f),
                1.0f,
            )
            shader.setVertexAttribArray("aPosition", 2, trailVertices)
            GLES20.glDrawArrays(GLES20.GL_LINES, 0, segVerts)
        }

        // Draw fading afterimage ghost dots along the recent wrist trajectory.
        val afterStart = (trail.size - 1 - AFTERIMAGE_COUNT).coerceAtLeast(0)
        val afterEnd = trail.size - 1
        if (afterEnd > afterStart) {
            val span = (afterEnd - afterStart).toFloat()
            for (idx in afterStart until afterEnd) {
                val sample = trail[idx]
                if (sample.breakTrail) continue
                val progress = (idx - afterStart + 1).toFloat() / span
                trailVertices.clear()
                putMappedVertex(trailVertices, sample.x, sample.y)
                trailVertices.flip()
                GLES20.glUniform1f(pointSizeLoc, lineW * (1.4f + 1.4f * progress))
                GLES20.glUniform4f(pointColorLoc, r, g, b, 0.12f + 0.30f * progress)
                shader.setVertexAttribArray("aPosition", 2, trailVertices)
                GLES20.glDrawArrays(GLES20.GL_POINTS, 0, 1)
            }
        }

        // Draw glowing dot at latest valid wrist position.
        val last = trail.last()
        trailVertices.clear()
        putMappedVertex(trailVertices, last.x, last.y)
        trailVertices.flip()
        GLES20.glUniform1f(pointSizeLoc, lineW * 3.0f)
        GLES20.glUniform4f(pointColorLoc, r, g, b, 0.55f)
        shader.setVertexAttribArray("aPosition", 2, trailVertices)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, 1)

        GLES20.glUniform1f(pointSizeLoc, lineW * 1.6f)
        GLES20.glUniform4f(pointColorLoc, 1.0f, 1.0f, 1.0f, 1.0f)
        shader.setVertexAttribArray("aPosition", 2, trailVertices)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, 1)
    }

    private fun maybeSampleForAnalysis(
        buffer: VideoFrame.TextureBuffer,
        rotation: Int,
        timestampNs: Long,
    ) {
        val wantPose = faceOverlayMode == FaceOverlayMode.WRIST_TRAILS
        val wantSeg = faceOverlayMode == FaceOverlayMode.BACKGROUND_REPLACE
        val acquiredFace = if (!wantPose && !wantSeg) faceAnalyzer?.tryAcquireSlot() == true else false
        val acquiredPose = if (wantPose) poseAnalyzer?.tryAcquireSlot() == true else false
        val acquiredSeg = if (wantSeg) segmenterAnalyzer?.tryAcquireSlot() == true else false
        if (!acquiredFace && !acquiredPose && !acquiredSeg) {
            return
        }

        var submitted = false
        try {
            val rotated = rotation == 90 || rotation == 270
            val srcW = if (rotated) buffer.height else buffer.width
            val srcH = if (rotated) buffer.width else buffer.height
            val (outW, outH) = FaceAnalysisMath.downscaledSize(
                width = srcW,
                height = srcH,
                maxEdge = ANALYSIS_MAX_EDGE,
            )

            val fbo = analysisFrameBuffer ?: GlTextureFrameBuffer(GLES20.GL_RGBA).also {
                analysisFrameBuffer = it
            }
            fbo.setSize(outW, outH)

            val isOes = buffer.type == VideoFrame.TextureBuffer.Type.OES
            val shader = ensureShader(isOes)
            val texMatrixLoc = if (isOes) oesTexMatrixLoc else rgbTexMatrixLoc
            val intensityLoc = if (isOes) oesIntensityLoc else rgbIntensityLoc
            val contrastLoc = if (isOes) oesContrastLoc else rgbContrastLoc
            val skinSmoothLoc = if (isOes) oesSkinSmoothLoc else rgbSkinSmoothLoc
            val colorPresetLoc = if (isOes) oesColorPresetLoc else rgbColorPresetLoc
            val warpLoc = if (isOes) oesWarpLoc else rgbWarpLoc
            val bgReplaceLoc = if (isOes) oesBgReplaceLoc else rgbBgReplaceLoc
            val maskMatrixLoc = if (isOes) oesMaskMatrixLoc else rgbMaskMatrixLoc

            val analysisMatrix = Matrix().apply {
                preTranslate(0.5f, 0.5f)
                preRotate(rotation.toFloat())
                // Flip Y so glReadPixels produces a top-down Bitmap without CPU flipping.
                preScale(1f, -1f)
                preTranslate(-0.5f, -0.5f)
                postConcat(buffer.transformMatrix)
            }
            val texMatrix = RendererCommon.convertMatrixFromAndroidGraphicsMatrix(analysisMatrix)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo.frameBufferId)
            GLES20.glViewport(0, 0, outW, outH)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            shader.useProgram()
            GLES20.glUniformMatrix4fv(texMatrixLoc, 1, false, texMatrix, 0)
            GLES20.glUniformMatrix4fv(maskMatrixLoc, 1, false, identityMaskMatrix, 0)
            // Always feed raw unmodified camera image into Face/Pose/Segmenter analyzers.
            GLES20.glUniform1f(intensityLoc, 0f)
            GLES20.glUniform1f(contrastLoc, EffectConfig.DEFAULT_CONTRAST)
            GLES20.glUniform1f(skinSmoothLoc, 0f)
            GLES20.glUniform1f(colorPresetLoc, 0f)
            GLES20.glUniform1f(warpLoc, 0f)
            GLES20.glUniform1f(bgReplaceLoc, 0f)
            GLES20.glUniform4f(if (isOes) oesLutLayoutLoc else rgbLutLayoutLoc, 0f, 0f, 0f, 0f)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            val target = if (isOes) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D
            GLES20.glBindTexture(target, buffer.textureId)

            shader.setVertexAttribArray("aPosition", 2, quadVertices)
            shader.setVertexAttribArray("aTexCoord", 2, quadTexCoords)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            val requiredBytes = outW * outH * 4
            val readBuf = analysisReadBuffer?.takeIf { it.capacity() >= requiredBytes }
                ?: ByteBuffer.allocateDirect(requiredBytes)
                    .order(ByteOrder.nativeOrder())
                    .also { analysisReadBuffer = it }
            readBuf.clear()
            GLES20.glReadPixels(
                0,
                0,
                outW,
                outH,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                readBuf,
            )

            GLES20.glBindTexture(target, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)

            readBuf.rewind()
            val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(readBuf)

            if (acquiredFace) {
                faceAnalyzer?.submitBitmap(bitmap = bitmap, frameTimestampNs = timestampNs)
            } else if (acquiredPose) {
                poseAnalyzer?.submitBitmap(bitmap = bitmap, frameTimestampNs = timestampNs)
            } else {
                segmenterAnalyzer?.submitBitmap(bitmap = bitmap, frameTimestampNs = timestampNs)
            }
            submitted = true
        } catch (t: Throwable) {
            Log.w(TAG, "Downscaled analysis sampling failed", t)
        } finally {
            if (!submitted) {
                if (acquiredFace) faceAnalyzer?.releaseUnusedSlot()
                if (acquiredPose) poseAnalyzer?.releaseUnusedSlot()
                if (acquiredSeg) segmenterAnalyzer?.releaseUnusedSlot()
            }
        }
    }

    private fun ensureShader(isOes: Boolean): GlShader {
        if (isOes) {
            oesShader?.let { return it }
            val created = GlShader(VERTEX_SHADER, FRAGMENT_SHADER_OES)
            created.useProgram()
            GLES20.glUniform1i(created.getUniformLocation("uTex"), 0)
            oesTexMatrixLoc = created.getUniformLocation("uTexMatrix")
            oesIntensityLoc = created.getUniformLocation("uIntensity")
            oesContrastLoc = created.getUniformLocation("uContrast")
            oesSkinSmoothLoc = created.getUniformLocation("uSkinSmooth")
            oesTexelSizeLoc = created.getUniformLocation("uTexelSize")
            oesColorPresetLoc = created.getUniformLocation("uColorPreset")
            oesWarpLoc = created.getUniformLocation("uWarpStrength")
            oesBgReplaceLoc = created.getUniformLocation("uBgReplace")
            oesMaskTexLoc = created.getUniformLocation("uMaskTex")
            oesMaskMatrixLoc = created.getUniformLocation("uMaskMatrix")
            GLES20.glUniform1i(oesMaskTexLoc, 1)
            oesLutLayoutLoc = created.getUniformLocation("uLutLayout")
            GLES20.glUniform1i(created.getUniformLocation("uLut"), 2)
            oesShader = created
            return created
        }
        rgbShader?.let { return it }
        val created = GlShader(VERTEX_SHADER, FRAGMENT_SHADER_RGB)
        created.useProgram()
        GLES20.glUniform1i(created.getUniformLocation("uTex"), 0)
        rgbTexMatrixLoc = created.getUniformLocation("uTexMatrix")
        rgbIntensityLoc = created.getUniformLocation("uIntensity")
        rgbContrastLoc = created.getUniformLocation("uContrast")
        rgbSkinSmoothLoc = created.getUniformLocation("uSkinSmooth")
        rgbTexelSizeLoc = created.getUniformLocation("uTexelSize")
        rgbColorPresetLoc = created.getUniformLocation("uColorPreset")
        rgbWarpLoc = created.getUniformLocation("uWarpStrength")
        rgbBgReplaceLoc = created.getUniformLocation("uBgReplace")
        rgbMaskTexLoc = created.getUniformLocation("uMaskTex")
        rgbMaskMatrixLoc = created.getUniformLocation("uMaskMatrix")
        GLES20.glUniform1i(rgbMaskTexLoc, 1)
        rgbLutLayoutLoc = created.getUniformLocation("uLutLayout")
        GLES20.glUniform1i(created.getUniformLocation("uLut"), 2)
        rgbShader = created
        return created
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
        val shaders = listOfNotNull(oesShader, rgbShader, pointShader)
        val analysis = analysisFrameBuffer
        val maskTex = maskTextureId
        val lutTex = lutTextureId
        lutTextureId = 0
        attemptedLut = null
        uploadedLut = null
        oesShader = null
        rgbShader = null
        pointShader = null
        analysisFrameBuffer = null
        analysisReadBuffer = null
        maskTextureId = 0
        maskTexWidth = 0
        maskTexHeight = 0
        lastUploadedMaskNs = 0L
        glHandler = null
        glContext = EGL14.EGL_NO_CONTEXT
        // Never delete objects from a newer context if the camera restarts first.
        val cleanup = Runnable {
            if (EGL14.eglGetCurrentContext() == owner) {
                shaders.forEach { it.release() }
                analysis?.release()
                if (lutTex != 0) GLES20.glDeleteTextures(1, intArrayOf(lutTex), 0)
                if (maskTex != 0) GLES20.glDeleteTextures(1, intArrayOf(maskTex), 0)
            }
        }
        if (Looper.myLooper() == handler.looper) cleanup.run() else handler.post(cleanup)
        Log.i(TAG, "Output stopped held=${leases.inUse} peak=${leases.peak} returned=${leases.returned} dropped=${leases.dropped} stale=${leases.stale}")
    }

    companion object {
        private const val TAG = "LiveLabFrame"
        private const val PASSTHROUGH_EPSILON = 0.001f
        private const val LOG_INTERVAL_MS = 2000L
        private const val ANALYSIS_MAX_EDGE = 256
        private const val MAX_LANDMARK_POINTS = 478
        private const val LANDMARK_SIZE_RATIO = 0.008f
        private const val FACE_HOLD_MS = 150L
        private const val FACE_FADE_MS = 350L

        private const val LEFT_EYE_OUTER = 33
        private const val LEFT_EYE_INNER = 133
        private const val RIGHT_EYE_INNER = 362
        private const val RIGHT_EYE_OUTER = 263

        private const val GLASSES_FILL_VERTS = 12
        private const val GLASSES_LINE_VERTS = 22
        private const val MAX_TRAIL_VERTS = 48
        private const val AFTERIMAGE_COUNT = 4
        private const val POSE_HOLD_MS = 600L

        private const val POINT_VERTEX_SHADER = """
            attribute vec4 aPosition;
            uniform float uPointSize;
            void main() {
                gl_Position = aPosition;
                gl_PointSize = uPointSize;
            }
        """

        private const val POINT_FRAGMENT_SHADER = """
            precision mediump float;
            uniform vec4 uColor;
            void main() {
                gl_FragColor = uColor;
            }
        """

        private const val VERTEX_SHADER = """
            varying vec2 vTexCoord;
            varying vec2 vMaskCoord;
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uTexMatrix;
            uniform mat4 uMaskMatrix;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
                vMaskCoord = (uMaskMatrix * aTexCoord).xy;
            }
        """

        private const val LUT_GLSL = """
            uniform sampler2D uLut;
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            #define LUT_PRECISION highp
            #else
            #define LUT_PRECISION mediump
            #endif
            uniform LUT_PRECISION vec4 uLutLayout;
            vec3 lutSlice(LUT_PRECISION vec2 rg, LUT_PRECISION float slice) {
                LUT_PRECISION float col = mod(slice, uLutLayout.y);
                LUT_PRECISION float row = floor(slice / uLutLayout.y);
                LUT_PRECISION vec2 texel = vec2(col, row) * uLutLayout.x + rg + 0.5;
                return texture2D(uLut, texel * uLutLayout.zw).rgb;
            }
            vec3 applyLut(vec3 color) {
                if (uLutLayout.x < 2.0) return color;
                LUT_PRECISION float end = uLutLayout.x - 1.0;
                LUT_PRECISION vec3 index = clamp(color, 0.0, 1.0) * end;
                LUT_PRECISION float first = floor(index.b);
                return mix(lutSlice(index.rg, first),
                           lutSlice(index.rg, min(first + 1.0, end)), fract(index.b));
            }
        """

        private const val FRAGMENT_SHADER_OES = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            varying vec2 vMaskCoord;
            uniform samplerExternalOES uTex;
            uniform float uIntensity;
            uniform float uContrast;
            uniform float uSkinSmooth;
            uniform vec2 uTexelSize;
            uniform float uColorPreset;
            uniform float uWarpStrength;
            uniform float uBgReplace;
            uniform sampler2D uMaskTex;
            $LUT_GLSL
            void main() {
                vec2 uv = vTexCoord;
                if (abs(uWarpStrength) > 0.001) {
                    vec2 p = uv - 0.5;
                    float r2 = dot(p, p);
                    uv = clamp(0.5 + p * (1.0 + uWarpStrength * r2 * 2.0), 0.0, 1.0);
                }
                vec4 c = texture2D(uTex, uv);
                vec3 base = c.rgb;
                if (uSkinSmooth > 0.001) {
                    float cb = 0.5 - 0.168736 * base.r - 0.331264 * base.g + 0.5 * base.b;
                    float cr = 0.5 + 0.5 * base.r - 0.418688 * base.g - 0.081312 * base.b;
                    float mCb = smoothstep(0.28, 0.33, cb) * (1.0 - smoothstep(0.47, 0.52, cb));
                    float mCr = smoothstep(0.50, 0.54, cr) * (1.0 - smoothstep(0.66, 0.71, cr));
                    float mask = mCb * mCr;
                    if (mask > 0.01) {
                        vec2 step2 = uTexelSize * 2.0;
                        vec3 s0 = texture2D(uTex, uv + vec2(step2.x, 0.0)).rgb;
                        vec3 s1 = texture2D(uTex, uv - vec2(step2.x, 0.0)).rgb;
                        vec3 s2 = texture2D(uTex, uv + vec2(0.0, step2.y)).rgb;
                        vec3 s3 = texture2D(uTex, uv - vec2(0.0, step2.y)).rgb;
                        vec3 d0 = s0 - base;
                        vec3 d1 = s1 - base;
                        vec3 d2 = s2 - base;
                        vec3 d3 = s3 - base;
                        float w0 = exp(-dot(d0, d0) * 18.0);
                        float w1 = exp(-dot(d1, d1) * 18.0);
                        float w2 = exp(-dot(d2, d2) * 18.0);
                        float w3 = exp(-dot(d3, d3) * 18.0);
                        vec3 blurred = (base + s0 * w0 + s1 * w1 + s2 * w2 + s3 * w3) / (1.0 + w0 + w1 + w2 + w3);
                        base = mix(base, blurred, uSkinSmooth * mask * 0.85);
                    }
                }
                float luma = dot(base, vec3(0.299, 0.587, 0.114));
                vec3 graded = mix(base, vec3(luma), uIntensity);
                graded = clamp((graded - 0.5) * uContrast + 0.5, 0.0, 1.0);
                if (uColorPreset > 0.5 && uColorPreset < 1.5) {
                    graded = clamp(graded * vec3(1.10, 1.02, 0.88), 0.0, 1.0);
                } else if (uColorPreset >= 1.5 && uColorPreset < 2.5) {
                    graded = clamp(graded * vec3(0.88, 1.00, 1.14), 0.0, 1.0);
                } else if (uColorPreset >= 2.5) {
                    vec3 sepia = vec3(
                        dot(graded, vec3(0.393, 0.769, 0.189)),
                        dot(graded, vec3(0.349, 0.686, 0.168)),
                        dot(graded, vec3(0.272, 0.534, 0.131))
                    );
                    graded = clamp(mix(graded, sepia, 0.65) + vec3(0.03, 0.02, 0.0), 0.0, 1.0);
                }
                graded = applyLut(graded);
                if (uBgReplace > 0.5) {
                    float m = smoothstep(0.25, 0.75, texture2D(uMaskTex, clamp(vMaskCoord, 0.0, 1.0)).r);
                    vec3 bg = mix(vec3(0.06, 0.11, 0.22), vec3(0.14, 0.26, 0.42), vMaskCoord.y);
                    graded = mix(bg, graded, m);
                }
                gl_FragColor = vec4(graded, c.a);
            }
        """

        private const val FRAGMENT_SHADER_RGB = """
            precision mediump float;
            varying vec2 vTexCoord;
            varying vec2 vMaskCoord;
            uniform sampler2D uTex;
            uniform float uIntensity;
            uniform float uContrast;
            uniform float uSkinSmooth;
            uniform vec2 uTexelSize;
            uniform float uColorPreset;
            uniform float uWarpStrength;
            uniform float uBgReplace;
            uniform sampler2D uMaskTex;
            $LUT_GLSL
            void main() {
                vec2 uv = vTexCoord;
                if (abs(uWarpStrength) > 0.001) {
                    vec2 p = uv - 0.5;
                    float r2 = dot(p, p);
                    uv = clamp(0.5 + p * (1.0 + uWarpStrength * r2 * 2.0), 0.0, 1.0);
                }
                vec4 c = texture2D(uTex, uv);
                vec3 base = c.rgb;
                if (uSkinSmooth > 0.001) {
                    float cb = 0.5 - 0.168736 * base.r - 0.331264 * base.g + 0.5 * base.b;
                    float cr = 0.5 + 0.5 * base.r - 0.418688 * base.g - 0.081312 * base.b;
                    float mCb = smoothstep(0.28, 0.33, cb) * (1.0 - smoothstep(0.47, 0.52, cb));
                    float mCr = smoothstep(0.50, 0.54, cr) * (1.0 - smoothstep(0.66, 0.71, cr));
                    float mask = mCb * mCr;
                    if (mask > 0.01) {
                        vec2 step2 = uTexelSize * 2.0;
                        vec3 s0 = texture2D(uTex, uv + vec2(step2.x, 0.0)).rgb;
                        vec3 s1 = texture2D(uTex, uv - vec2(step2.x, 0.0)).rgb;
                        vec3 s2 = texture2D(uTex, uv + vec2(0.0, step2.y)).rgb;
                        vec3 s3 = texture2D(uTex, uv - vec2(0.0, step2.y)).rgb;
                        vec3 d0 = s0 - base;
                        vec3 d1 = s1 - base;
                        vec3 d2 = s2 - base;
                        vec3 d3 = s3 - base;
                        float w0 = exp(-dot(d0, d0) * 18.0);
                        float w1 = exp(-dot(d1, d1) * 18.0);
                        float w2 = exp(-dot(d2, d2) * 18.0);
                        float w3 = exp(-dot(d3, d3) * 18.0);
                        vec3 blurred = (base + s0 * w0 + s1 * w1 + s2 * w2 + s3 * w3) / (1.0 + w0 + w1 + w2 + w3);
                        base = mix(base, blurred, uSkinSmooth * mask * 0.85);
                    }
                }
                float luma = dot(base, vec3(0.299, 0.587, 0.114));
                vec3 graded = mix(base, vec3(luma), uIntensity);
                graded = clamp((graded - 0.5) * uContrast + 0.5, 0.0, 1.0);
                if (uColorPreset > 0.5 && uColorPreset < 1.5) {
                    graded = clamp(graded * vec3(1.10, 1.02, 0.88), 0.0, 1.0);
                } else if (uColorPreset >= 1.5 && uColorPreset < 2.5) {
                    graded = clamp(graded * vec3(0.88, 1.00, 1.14), 0.0, 1.0);
                } else if (uColorPreset >= 2.5) {
                    vec3 sepia = vec3(
                        dot(graded, vec3(0.393, 0.769, 0.189)),
                        dot(graded, vec3(0.349, 0.686, 0.168)),
                        dot(graded, vec3(0.272, 0.534, 0.131))
                    );
                    graded = clamp(mix(graded, sepia, 0.65) + vec3(0.03, 0.02, 0.0), 0.0, 1.0);
                }
                graded = applyLut(graded);
                if (uBgReplace > 0.5) {
                    float m = smoothstep(0.25, 0.75, texture2D(uMaskTex, clamp(vMaskCoord, 0.0, 1.0)).r);
                    vec3 bg = mix(vec3(0.06, 0.11, 0.22), vec3(0.14, 0.26, 0.42), vMaskCoord.y);
                    graded = mix(bg, graded, m);
                }
                gl_FragColor = vec4(graded, c.a);
            }
        """
    }
}
