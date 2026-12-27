package com.livelab.app.adapter

import android.graphics.Matrix
import android.opengl.GLES11Ext
import android.opengl.GLES20
import com.livelab.app.domain.ColorPreset
import com.livelab.app.domain.CubeLut
import com.livelab.app.domain.EffectConfig
import livekit.org.webrtc.GlShader
import livekit.org.webrtc.GlUtil
import livekit.org.webrtc.RendererCommon
import livekit.org.webrtc.VideoFrame
import java.nio.ByteBuffer
import java.nio.FloatBuffer

/**
 * Owns the 1-pass OES/RGB effect shaders, segmentation mask texture (unit 1),
 * and 3D LUT atlas texture (unit 2). All calls must run on the owning GL thread.
 */
internal class FrameEffectShader(
    private val onLutRejected: (CubeLut) -> Unit = {},
) {
    private data class Program(
        val shader: GlShader,
        val texMatrixLoc: Int,
        val intensityLoc: Int,
        val contrastLoc: Int,
        val skinSmoothLoc: Int,
        val texelSizeLoc: Int,
        val colorPresetLoc: Int,
        val warpLoc: Int,
        val bgReplaceLoc: Int,
        val maskTexLoc: Int,
        val maskMatrixLoc: Int,
        val lutLayoutLoc: Int,
    )

    private var oesProgram: Program? = null
    private var rgbProgram: Program? = null

    private val maskMatrix = Matrix()
    private val identityMaskMatrix: FloatArray =
        RendererCommon.convertMatrixFromAndroidGraphicsMatrix(Matrix())
    private var maskTextureId: Int = 0
    private var maskTexWidth: Int = 0
    private var maskTexHeight: Int = 0
    private var lastUploadedMaskNs: Long = 0L

    private var lutTextureId: Int = 0
    private var attemptedLut: CubeLut? = null
    var uploadedLut: CubeLut? = null
        private set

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

    fun updateLutTexture(lut: CubeLut?) {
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

    fun draw(
        buffer: VideoFrame.TextureBuffer,
        rotation: Int,
        intensity: Float,
        contrast: Float,
        skinSmooth: Float,
        colorPreset: ColorPreset,
        warpStrength: Float,
        maskSnapshot: SegmentationMaskSnapshot?,
    ) {
        val width = buffer.width
        val height = buffer.height
        val isOes = buffer.type == VideoFrame.TextureBuffer.Type.OES
        val program = ensureProgram(isOes)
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

        program.shader.useProgram()
        GLES20.glUniformMatrix4fv(program.texMatrixLoc, 1, false, texMatrix, 0)
        GLES20.glUniformMatrix4fv(program.maskMatrixLoc, 1, false, maskMatArr, 0)
        GLES20.glUniform1f(program.intensityLoc, intensity)
        GLES20.glUniform1f(program.contrastLoc, contrast)
        GLES20.glUniform1f(program.skinSmoothLoc, skinSmooth)
        GLES20.glUniform1f(program.colorPresetLoc, colorPreset.ordinal.toFloat())
        GLES20.glUniform1f(program.warpLoc, warpStrength)
        GLES20.glUniform2f(program.texelSizeLoc, 1f / width.toFloat(), 1f / height.toFloat())

        val useBg = maskSnapshot != null
        GLES20.glUniform1f(program.bgReplaceLoc, if (useBg) 1f else 0f)
        if (useBg) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ensureMaskTexture(maskSnapshot))
            GLES20.glUniform1i(program.maskTexLoc, 1)
        }

        val lut = uploadedLut
        if (lut != null) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTextureId)
            GLES20.glUniform4f(
                program.lutLayoutLoc, lut.size.toFloat(), lut.tileColumns.toFloat(),
                1f / lut.atlasWidth, 1f / lut.atlasHeight,
            )
        } else {
            GLES20.glUniform4f(program.lutLayoutLoc, 0f, 0f, 0f, 0f)
        }

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        val target = if (isOes) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D
        GLES20.glBindTexture(target, buffer.textureId)

        program.shader.setVertexAttribArray("aPosition", 2, quadVertices)
        program.shader.setVertexAttribArray("aTexCoord", 2, quadTexCoords)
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
    }

    /**
     * Renders an unmodified camera frame into the currently bound framebuffer
     * by resetting every effect uniform so AI analyzers never see feedback artifacts.
     */
    fun drawRaw(buffer: VideoFrame.TextureBuffer, texMatrix: FloatArray) {
        val isOes = buffer.type == VideoFrame.TextureBuffer.Type.OES
        val program = ensureProgram(isOes)

        program.shader.useProgram()
        GLES20.glUniformMatrix4fv(program.texMatrixLoc, 1, false, texMatrix, 0)
        GLES20.glUniformMatrix4fv(program.maskMatrixLoc, 1, false, identityMaskMatrix, 0)
        GLES20.glUniform1f(program.intensityLoc, 0f)
        GLES20.glUniform1f(program.contrastLoc, EffectConfig.DEFAULT_CONTRAST)
        GLES20.glUniform1f(program.skinSmoothLoc, 0f)
        GLES20.glUniform1f(program.colorPresetLoc, 0f)
        GLES20.glUniform1f(program.warpLoc, 0f)
        GLES20.glUniform1f(program.bgReplaceLoc, 0f)
        GLES20.glUniform4f(program.lutLayoutLoc, 0f, 0f, 0f, 0f)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        val target = if (isOes) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D
        GLES20.glBindTexture(target, buffer.textureId)

        program.shader.setVertexAttribArray("aPosition", 2, quadVertices)
        program.shader.setVertexAttribArray("aTexCoord", 2, quadTexCoords)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glBindTexture(target, 0)
    }

    /** Detaches GL handles immediately and returns a cleanup action for the owning EGL context. */
    fun detach(): () -> Unit {
        val shaders = listOfNotNull(oesProgram?.shader, rgbProgram?.shader)
        val maskTex = maskTextureId
        val lutTex = lutTextureId
        oesProgram = null
        rgbProgram = null
        maskTextureId = 0
        maskTexWidth = 0
        maskTexHeight = 0
        lastUploadedMaskNs = 0L
        lutTextureId = 0
        attemptedLut = null
        uploadedLut = null
        return {
            shaders.forEach { it.release() }
            if (lutTex != 0) GLES20.glDeleteTextures(1, intArrayOf(lutTex), 0)
            if (maskTex != 0) GLES20.glDeleteTextures(1, intArrayOf(maskTex), 0)
        }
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

    private fun ensureProgram(isOes: Boolean): Program {
        val existing = if (isOes) oesProgram else rgbProgram
        if (existing != null) return existing
        val created = GlShader(VERTEX_SHADER, fragmentShader(isOes))
        created.useProgram()
        GLES20.glUniform1i(created.getUniformLocation("uTex"), 0)
        val maskTexLoc = created.getUniformLocation("uMaskTex")
        GLES20.glUniform1i(maskTexLoc, 1)
        GLES20.glUniform1i(created.getUniformLocation("uLut"), 2)
        val program = Program(
            shader = created,
            texMatrixLoc = created.getUniformLocation("uTexMatrix"),
            intensityLoc = created.getUniformLocation("uIntensity"),
            contrastLoc = created.getUniformLocation("uContrast"),
            skinSmoothLoc = created.getUniformLocation("uSkinSmooth"),
            texelSizeLoc = created.getUniformLocation("uTexelSize"),
            colorPresetLoc = created.getUniformLocation("uColorPreset"),
            warpLoc = created.getUniformLocation("uWarpStrength"),
            bgReplaceLoc = created.getUniformLocation("uBgReplace"),
            maskTexLoc = maskTexLoc,
            maskMatrixLoc = created.getUniformLocation("uMaskMatrix"),
            lutLayoutLoc = created.getUniformLocation("uLutLayout"),
        )
        if (isOes) oesProgram = program else rgbProgram = program
        return program
    }

    companion object {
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

        private fun fragmentShader(isOes: Boolean): String {
            val ext = if (isOes) "#extension GL_OES_EGL_image_external : require\n" else ""
            val samplerType = if (isOes) "samplerExternalOES" else "sampler2D"
            return """
                ${ext}precision mediump float;
                varying vec2 vTexCoord;
                varying vec2 vMaskCoord;
                uniform $samplerType uTex;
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
            """.trimIndent()
        }
    }
}
