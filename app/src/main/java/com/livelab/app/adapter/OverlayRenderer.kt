package com.livelab.app.adapter

import android.graphics.Matrix
import android.opengl.GLES20
import com.livelab.app.domain.FaceLandmarkSnapshot
import com.livelab.app.domain.PoseTrailSnapshot
import com.livelab.app.domain.WristTrailSample
import livekit.org.webrtc.GlShader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.hypot

/**
 * Draws lightweight AR vector overlays (face landmarks, virtual glasses, wrist trails
 * with afterimage dots) on top of the already rendered frame. All calls run on the GL thread.
 */
internal class OverlayRenderer {
    private var pointShader: GlShader? = null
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

    fun drawLandmarks(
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

    fun drawGlasses(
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

    fun drawWristTrails(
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

    /** Detaches GL handles immediately and returns a cleanup action for the owning EGL context. */
    fun detach(): () -> Unit {
        val shader = pointShader
        pointShader = null
        return { shader?.release() }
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

    private fun ensurePointShader(): GlShader {
        pointShader?.let { return it }
        val created = GlShader(POINT_VERTEX_SHADER, POINT_FRAGMENT_SHADER)
        created.useProgram()
        pointColorLoc = created.getUniformLocation("uColor")
        pointSizeLoc = created.getUniformLocation("uPointSize")
        pointShader = created
        return created
    }

    companion object {
        private const val MAX_LANDMARK_POINTS = 478
        private const val LANDMARK_SIZE_RATIO = 0.008f

        private const val LEFT_EYE_OUTER = 33
        private const val LEFT_EYE_INNER = 133
        private const val RIGHT_EYE_INNER = 362
        private const val RIGHT_EYE_OUTER = 263

        private const val GLASSES_FILL_VERTS = 12
        private const val GLASSES_LINE_VERTS = 22
        private const val MAX_TRAIL_VERTS = 48
        private const val AFTERIMAGE_COUNT = 4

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
    }
}
