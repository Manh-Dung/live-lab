package com.livelab.app.adapter

import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.GLES20
import android.util.Log
import com.livelab.app.domain.FaceAnalysisMath
import com.livelab.app.domain.FaceOverlayMode
import livekit.org.webrtc.GlTextureFrameBuffer
import livekit.org.webrtc.RendererCommon
import livekit.org.webrtc.VideoFrame
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Downscales raw camera textures into a small RGBA buffer and dispatches snapshots
 * to the active async AI analyzer without retaining the camera TextureBuffer.
 */
internal class AnalysisFrameSampler(
    private val effectShader: FrameEffectShader,
    private val faceAnalyzer: MediaPipeFaceAnalyzer? = null,
    private val poseAnalyzer: MediaPipePoseAnalyzer? = null,
    private val segmenterAnalyzer: MediaPipeSegmenterAnalyzer? = null,
) {
    private var analysisFrameBuffer: GlTextureFrameBuffer? = null
    private var analysisReadBuffer: ByteBuffer? = null

    fun maybeSample(
        buffer: VideoFrame.TextureBuffer,
        rotation: Int,
        timestampNs: Long,
        mode: FaceOverlayMode,
    ) {
        val wantPose = mode == FaceOverlayMode.WRIST_TRAILS
        val wantSeg = mode == FaceOverlayMode.BACKGROUND_REPLACE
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

            effectShader.drawRaw(buffer, texMatrix)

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

    /** Detaches GL handles immediately and returns a cleanup action for the owning EGL context. */
    fun detach(): () -> Unit {
        val fbo = analysisFrameBuffer
        analysisFrameBuffer = null
        analysisReadBuffer = null
        return { fbo?.release() }
    }

    companion object {
        private const val TAG = "LiveLabFrame"
        private const val ANALYSIS_MAX_EDGE = 256
    }
}
