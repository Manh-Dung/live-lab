package com.livelab.app.adapter

import android.graphics.Matrix
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.livelab.app.domain.ColorPreset
import com.livelab.app.domain.CubeLut
import com.livelab.app.domain.EffectConfig
import com.livelab.app.domain.FaceOverlayMode
import livekit.org.webrtc.EglBase
import livekit.org.webrtc.GlTextureFrameBuffer
import livekit.org.webrtc.TextureBufferImpl
import livekit.org.webrtc.VideoFrame
import livekit.org.webrtc.YuvConverter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class GpuOutputTest {
    private val thread = HandlerThread("TestCamera").apply { start() }
    private val handler = Handler(thread.looper)
    private val processor = GpuGrayscaleVideoProcessor({})
    private val received = LinkedBlockingQueue<VideoFrame>()
    private val held = mutableListOf<VideoFrame>()
    private lateinit var egl: EglBase
    private lateinit var input: GlTextureFrameBuffer
    private lateinit var converter: YuvConverter

    private fun <T> camera(block: () -> T): T {
        val task = FutureTask { block() }
        check(handler.post(task))
        return task.get(5, TimeUnit.SECONDS)
    }

    private fun open() = camera {
        System.loadLibrary("lkjingle_peerconnection_so")
        egl = EglBase.create(null, EglBase.CONFIG_PIXEL_BUFFER)
        egl.createDummyPbufferSurface()
        egl.makeCurrent()
        converter = YuvConverter()
        input = GlTextureFrameBuffer(GLES20.GL_RGBA)
        processor.setSink { frame ->
            frame.retain()
            received.add(frame)
        }
        processor.onCapturerStarted(true)
    }

    private fun close() = camera {
        processor.onCapturerStopped()
        input.release()
        converter.release()
        egl.release()
    }

    private fun send(
        id: Int,
        width: Int = 64,
        red: Float = id / 10f,
        capture: (VideoFrame) -> Unit = processor::onFrameCaptured,
    ) = camera {
        val height = if (width == 960) 540 else 48
        input.setSize(width, height)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, input.frameBufferId)
        GLES20.glClearColor(red, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        GLES20.glScissor(0, height / 2, width, height / 2)
        GLES20.glClearColor(0f, 1f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        val buffer = TextureBufferImpl(
            width, height, VideoFrame.TextureBuffer.Type.RGB, input.textureId,
            Matrix(), handler, converter, null,
        )
        val frame = VideoFrame(buffer, 90, id * 33_333_333L)
        try {
            capture(frame)
        } finally {
            frame.release()
        }
    }

    private fun take(id: Int): VideoFrame {
        val frame = checkNotNull(received.poll(2, TimeUnit.SECONDS)) { "Missing frame $id" }
        held.add(frame)
        assertEquals(id * 33_333_333L, frame.timestampNs)
        assertEquals(90, frame.rotation)
        return frame
    }

    private fun giveBack(frame: VideoFrame) {
        check(held.remove(frame))
        frame.release()
    }

    private fun sample(frame: VideoFrame): List<Int> {
        val yuv = checkNotNull(frame.buffer.toI420())
        return try {
            listOf(yuv.dataY.get(4), yuv.dataY.get(yuv.strideY * 40 + 4), yuv.dataU.get(2))
                .map { it.toInt() and 255 }
        } finally {
            yuv.release()
        }
    }

    @Test
    fun retainedFramesAreStableAndPoolIsBounded() {
        open()
        try {
            processor.applyEffect(EffectConfig(1f, FaceOverlayMode.OFF))
            send(1)
            val first = take(1)
            val original = sample(first)
            send(2)
            val second = take(2)
            send(3)
            val third = take(3)
            assertEquals(original, sample(first))
            assertNotEquals(original, sample(third))
            send(4)
            assertNull(received.poll(150, TimeUnit.MILLISECONDS))
            giveBack(second)
            send(5, 96)
            val resized = take(5)
            assertEquals(96, resized.buffer.width)
            assertEquals(original, sample(first))
            giveBack(resized)
            giveBack(third)
            close()
            open()
            send(6)
            giveBack(take(6))
            assertEquals(original, sample(first))
            giveBack(first)
            assertEquals(0, processor.leases.inUse)
            assertEquals(3, processor.leases.peak)
            assertEquals(1L, processor.leases.dropped)
            assertEquals(5L, processor.leases.returned)
        } finally {
            held.forEach { it.release() }
            while (true) (received.poll() ?: break).release()
            close()
            thread.quitSafely()
        }
    }

    @Test
    fun grayscalePreservesOrientationAndTimestamp() {
        open()
        try {
            processor.applyEffect(EffectConfig(0f, FaceOverlayMode.OFF))
            send(8)
            val passthrough = take(8)
            val before = sample(passthrough)
            giveBack(passthrough)
            processor.applyEffect(EffectConfig(1f, FaceOverlayMode.OFF))
            send(8)
            val filtered = take(8)
            val after = sample(filtered)
            giveBack(filtered)
            assertEquals(1L, processor.leases.returned)
            assertTrue("before=$before after=$after", (before[0] - before[1]) * (after[0] - after[1]) > 0)
            assertTrue("before=$before after=$after", before[2] !in 126..130 && after[2] in 126..130)
        } finally {
            held.forEach { it.release() }
            close()
            thread.quitSafely()
        }
    }

    @Test
    fun cubeLutChangesOutputAndClearingRestoresIt() {
        open()
        try {
            val base = EffectConfig(faceOverlayMode = FaceOverlayMode.OFF)
            processor.applyEffect(base)
            send(8)
            val original = take(8)
            val before = sample(original)
            giveBack(original)

            val green = CubeLut.parseCube("LUT_3D_SIZE 2\n" + "0 1 0\n".repeat(8))
            processor.applyEffect(base.copy(cubeLut = green))
            send(8)
            val graded = take(8)
            val after = sample(graded)
            giveBack(graded)
            assertTrue("before=$before after=$after", before[0] - before[1] > 30)
            assertTrue("before=$before after=$after", kotlin.math.abs(after[0] - after[1]) <= 2)
            assertTrue("before=$before after=$after", after[1] > before[1] + 30)

            processor.applyEffect(base)
            send(8)
            val restored = take(8)
            assertEquals(before, sample(restored))
            giveBack(restored)
        } finally {
            held.forEach { it.release() }
            close()
            thread.quitSafely()
        }
    }

    @Test
    fun viewerDecodesGrayscaleInOrderAcrossSizeChange() {
        open()
        try {
            VideoLoopback().use { peers ->
                val samples = LinkedBlockingQueue<List<Int>>()
                peers.connect { frame -> samples.add(sample(frame) + frame.rotation) }
                val source = peers.source
                val observer = source.capturerObserver
                source.setVideoProcessor(processor)
                processor.applyEffect(EffectConfig(1f, FaceOverlayMode.OFF))
                observer.onCapturerStarted(true)
                try {
                    repeat(72) { i ->
                        val first = i < 36
                        send(i + 1, if (first) 64 else 96, if (first) 0.1f else 0.95f, observer::onFrameCaptured)
                        Thread.sleep(34)
                    }
                    val decoded = samples.toList()
                    Log.i("LiveLabBench", "decoded=${decoded.size} first=${decoded.firstOrNull()} last=${decoded.lastOrNull()}")
                    assertTrue(decoded.size >= 10)
                    assertTrue(decoded.all { it[0] > it[1] && it[2] in 122..134 && it[3] == 90 })
                    val change = decoded.indexOfFirst { it[1] > 50 }
                    assertTrue(change > 0 && decoded.drop(change).all { it[1] > 50 })
                } finally {
                    observer.onCapturerStopped()
                    source.setVideoProcessor(null)
                }
            }
        } finally {
            close()
            thread.quitSafely()
        }
    }

    @Test
    fun comparePassthroughAndShader() {
        open()
        try {
            val modes = listOf(
                "B_pass" to EffectConfig(grayscaleIntensity = 0f, faceOverlayMode = FaceOverlayMode.OFF),
                "C1_gray" to EffectConfig(grayscaleIntensity = 1f, faceOverlayMode = FaceOverlayMode.OFF),
                "C2_contrast" to EffectConfig(
                    grayscaleIntensity = 0f,
                    faceOverlayMode = FaceOverlayMode.OFF,
                    contrast = 1.35f,
                ),
                "C3_skin" to EffectConfig(
                    grayscaleIntensity = 0f,
                    faceOverlayMode = FaceOverlayMode.OFF,
                    skinSmoothing = 0.8f,
                ),
                "C4_lut_warm" to EffectConfig(
                    grayscaleIntensity = 0f,
                    faceOverlayMode = FaceOverlayMode.OFF,
                    colorPreset = ColorPreset.WARM,
                ),
                "C5_lut_cool" to EffectConfig(
                    grayscaleIntensity = 0f,
                    faceOverlayMode = FaceOverlayMode.OFF,
                    colorPreset = ColorPreset.COOL,
                ),
                "C6_lut_vintage" to EffectConfig(
                    grayscaleIntensity = 0f,
                    faceOverlayMode = FaceOverlayMode.OFF,
                    colorPreset = ColorPreset.VINTAGE,
                ),
            )
            repeat(3) { run ->
                for ((label, cfg) in modes) {
                    processor.applyEffect(cfg)
                    val times = LongArray(40)
                    repeat(48) { n ->
                        val start = System.nanoTime()
                        val id = 1 + n % 9
                        send(id, 960)
                        val frame = take(id)
                        if (n >= 8) times[n - 8] = (System.nanoTime() - start) / 1000
                        giveBack(frame)
                    }
                    times.sort()
                    Log.i("LiveLabBench", "run=$run mode=$label us p50=${times[19]} p95=${times[37]}")
                    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(100)
                    while (processor.leases.inUse > 0 && System.nanoTime() < deadline) {
                        Thread.sleep(2)
                    }
                    assertEquals(0, processor.leases.inUse)
                }
            }
        } finally {
            held.forEach { it.release() }
            close()
            thread.quitSafely()
        }
    }
}
