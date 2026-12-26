package com.livelab.app.adapter

import android.graphics.Matrix
import android.opengl.EGL14
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.livelab.app.application.EffectControl
import com.livelab.app.domain.EffectConfig
import com.livelab.app.domain.FrameDebugInfo
import livekit.org.webrtc.GlShader
import livekit.org.webrtc.GlTextureFrameBuffer
import livekit.org.webrtc.GlUtil
import livekit.org.webrtc.RendererCommon
import livekit.org.webrtc.TextureBufferImpl
import livekit.org.webrtc.VideoFrame
import livekit.org.webrtc.VideoProcessor
import livekit.org.webrtc.VideoSink
import livekit.org.webrtc.YuvConverter
import java.nio.FloatBuffer

class GpuGrayscaleVideoProcessor(
    private val onFrameInfo: (FrameDebugInfo) -> Unit,
) : VideoProcessor, EffectControl {

    @Volatile
    private var sink: VideoSink? = null

    @Volatile
    private var grayscaleIntensity: Float = 0f

    private var lastLogTimeMs: Long = 0L
    private var lastLoggedWidth: Int = -1
    private var lastLoggedHeight: Int = -1
    private var lastLoggedRotation: Int = -1
    private var lastLoggedType: String = ""

    private var glHandler: Handler? = null
    private var yuvConverter: YuvConverter? = null
    private var frameBuffer: GlTextureFrameBuffer? = null
    private var oesShader: GlShader? = null
    private var rgbShader: GlShader? = null
    private var oesTexMatrixLoc: Int = -1
    private var oesIntensityLoc: Int = -1
    private var rgbTexMatrixLoc: Int = -1
    private var rgbIntensityLoc: Int = -1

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
    }

    override fun setSink(sink: VideoSink?) {
        this.sink = sink
    }

    override fun onCapturerStarted(success: Boolean) {
        Log.i(TAG, "Capturer started: $success")
    }

    override fun onCapturerStopped() {
        Log.i(TAG, "Capturer stopped")
        releaseGlResources()
    }

    override fun onFrameCaptured(frame: VideoFrame) {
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

        val intensity = grayscaleIntensity
        if (intensity <= PASSTHROUGH_EPSILON || buffer !is VideoFrame.TextureBuffer) {
            targetSink.onFrame(frame)
            return
        }

        if (EGL14.eglGetCurrentContext() == EGL14.EGL_NO_CONTEXT) {
            targetSink.onFrame(frame)
            return
        }

        val processedBuffer = try {
            renderGrayscale(buffer = buffer, intensity = intensity)
        } catch (t: Throwable) {
            Log.w(TAG, "GPU shader failed, falling back to passthrough", t)
            null
        }

        if (processedBuffer == null) {
            targetSink.onFrame(frame)
            return
        }

        val outFrame = VideoFrame(processedBuffer, frame.rotation, frame.timestampNs)
        try {
            targetSink.onFrame(outFrame)
        } finally {
            outFrame.release()
        }
    }

    fun release() {
        releaseGlResources()
    }

    private fun renderGrayscale(
        buffer: VideoFrame.TextureBuffer,
        intensity: Float,
    ): VideoFrame.TextureBuffer? {
        val looper = Looper.myLooper() ?: return null
        if (glHandler == null) {
            glHandler = Handler(looper)
        }
        val handler = glHandler ?: return null

        val converter = yuvConverter ?: YuvConverter().also { yuvConverter = it }
        val fbo = frameBuffer ?: GlTextureFrameBuffer(GLES20.GL_RGBA).also { frameBuffer = it }
        val width = buffer.width
        val height = buffer.height
        fbo.setSize(width, height)

        val isOes = buffer.type == VideoFrame.TextureBuffer.Type.OES
        val shader = ensureShader(isOes)
        val texMatrixLoc = if (isOes) oesTexMatrixLoc else rgbTexMatrixLoc
        val intensityLoc = if (isOes) oesIntensityLoc else rgbIntensityLoc
        val texMatrix = RendererCommon.convertMatrixFromAndroidGraphicsMatrix(buffer.transformMatrix)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo.frameBufferId)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        shader.useProgram()
        GLES20.glUniformMatrix4fv(texMatrixLoc, 1, false, texMatrix, 0)
        GLES20.glUniform1f(intensityLoc, intensity)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        val target = if (isOes) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D
        GLES20.glBindTexture(target, buffer.textureId)

        shader.setVertexAttribArray("aPosition", 2, quadVertices)
        shader.setVertexAttribArray("aTexCoord", 2, quadTexCoords)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glBindTexture(target, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glFlush()

        return TextureBufferImpl(
            width,
            height,
            VideoFrame.TextureBuffer.Type.RGB,
            fbo.textureId,
            Matrix(),
            handler,
            converter,
            null,
        )
    }

    private fun ensureShader(isOes: Boolean): GlShader {
        if (isOes) {
            oesShader?.let { return it }
            val created = GlShader(VERTEX_SHADER, FRAGMENT_SHADER_OES)
            created.useProgram()
            GLES20.glUniform1i(created.getUniformLocation("uTex"), 0)
            oesTexMatrixLoc = created.getUniformLocation("uTexMatrix")
            oesIntensityLoc = created.getUniformLocation("uIntensity")
            oesShader = created
            return created
        }
        rgbShader?.let { return it }
        val created = GlShader(VERTEX_SHADER, FRAGMENT_SHADER_RGB)
        created.useProgram()
        GLES20.glUniform1i(created.getUniformLocation("uTex"), 0)
        rgbTexMatrixLoc = created.getUniformLocation("uTexMatrix")
        rgbIntensityLoc = created.getUniformLocation("uIntensity")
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
            "Frame ${width}x${height} rot=$rotation type=$bufferType grayscale=$grayscaleIntensity",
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

    private fun releaseGlResources() {
        val handler = glHandler
        if (handler == null) {
            releaseGlResourcesNow()
            return
        }
        if (Looper.myLooper() == handler.looper) {
            releaseGlResourcesNow()
        } else {
            handler.post { releaseGlResourcesNow() }
        }
    }

    private fun releaseGlResourcesNow() {
        try {
            oesShader?.release()
        } catch (_: Throwable) {
        }
        try {
            rgbShader?.release()
        } catch (_: Throwable) {
        }
        try {
            frameBuffer?.release()
        } catch (_: Throwable) {
        }
        try {
            yuvConverter?.release()
        } catch (_: Throwable) {
        }
        oesShader = null
        rgbShader = null
        frameBuffer = null
        yuvConverter = null
        glHandler = null
    }

    companion object {
        private const val TAG = "LiveLabFrame"
        private const val PASSTHROUGH_EPSILON = 0.001f
        private const val LOG_INTERVAL_MS = 2000L

        private const val VERTEX_SHADER = """
            varying vec2 vTexCoord;
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uTexMatrix;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        private const val FRAGMENT_SHADER_OES = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uTex;
            uniform float uIntensity;
            void main() {
                vec4 c = texture2D(uTex, vTexCoord);
                float luma = dot(c.rgb, vec3(0.299, 0.587, 0.114));
                gl_FragColor = vec4(mix(c.rgb, vec3(luma), uIntensity), c.a);
            }
        """

        private const val FRAGMENT_SHADER_RGB = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uTex;
            uniform float uIntensity;
            void main() {
                vec4 c = texture2D(uTex, vTexCoord);
                float luma = dot(c.rgb, vec3(0.299, 0.587, 0.114));
                gl_FragColor = vec4(mix(c.rgb, vec3(luma), uIntensity), c.a);
            }
        """
    }
}
