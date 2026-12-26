package com.livelab.app.adapter

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.util.Log
import livekit.org.webrtc.EglBase
import livekit.org.webrtc.EglBase14
import livekit.org.webrtc.SurfaceTextureHelper
import livekit.org.webrtc.VideoFrame
import livekit.org.webrtc.VideoSink
import livekit.org.webrtc.YuvConverter

/** Camera EGL thread writes into Android BufferQueues. Each helper owns its OES reader. */
internal class TextureOutputPool(
    private val leases: TextureLeases,
    private val delivery: Any,
    private val sink: VideoSink,
    val width: Int,
    val height: Int,
) {
    private val display = EGL14.eglGetCurrentDisplay()
    private val context = EGL14.eglGetCurrentContext()
    private val shared = object : EglBase14.Context {
        override fun getRawContext(): EGLContext = context
        override fun getNativeEglContext(): Long = context.nativeHandle
    }
    private val config: EGLConfig = run {
        val id = IntArray(1)
        check(EGL14.eglQueryContext(display, context, EGL14.EGL_CONFIG_ID, id, 0))
        val configs = arrayOfNulls<EGLConfig>(1)
        val attrs = intArrayOf(EGL14.EGL_CONFIG_ID, id[0], EGL14.EGL_NONE)
        check(EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, id, 0))
        checkNotNull(configs[0])
    }
    private val slots = arrayOfNulls<Slot>(TextureLeases.CAPACITY)

    fun render(frame: VideoFrame, draw: () -> Unit) {
        val ticket = leases.acquire() ?: return
        val slot = try {
            slots[ticket.index] ?: Slot(ticket.index).also { slots[ticket.index] = it }
        } catch (error: RuntimeException) {
            leases.release(ticket)
            throw error
        }
        // Once submitted, even a failed EGL restore may leave an outstanding
        // frame. Only close() or the helper's last-reference callback can free it.
        slot.submit(ticket, frame, draw)
    }

    fun close() {
        leases.invalidate()
        slots.forEach { it?.close() }
    }

    private inner class Slot(index: Int) : SurfaceTextureHelper.FrameRefMonitor {
        @Volatile private var ticket: TextureLeases.Ticket? = null
        private var rotation = 0
        private var timestamp = 0L
        private val helper = checkNotNull(
            SurfaceTextureHelper.create("LiveLabOutput-$index", shared, false, YuvConverter(), this),
        )
        private val surface = try {
            helper.setTextureSize(width, height)
            helper.startListening { frame ->
                val current = ticket ?: return@startListening
                synchronized(delivery) {
                    if (leases.accept(current)) {
                        // The helper owns this reference until the callback returns.
                        sink.onFrame(VideoFrame(frame.buffer, rotation, timestamp))
                    }
                }
            }
            EGL14.eglCreateWindowSurface(
                display, config, helper.surfaceTexture, intArrayOf(EGL14.EGL_NONE), 0,
            ).also { check(it != EGL14.EGL_NO_SURFACE) { "EGL window: ${EGL14.eglGetError()}" } }
        } catch (error: RuntimeException) {
            helper.dispose()
            throw error
        }

        fun submit(next: TextureLeases.Ticket, frame: VideoFrame, draw: () -> Unit) {
            rotation = frame.rotation
            timestamp = frame.timestampNs
            ticket = next
            val oldDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
            val oldRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
            synchronized(EglBase.lock) {
                check(EGL14.eglMakeCurrent(display, surface, surface, context))
            }
            try {
                draw()
                synchronized(EglBase.lock) {
                    check(EGL14.eglSwapBuffers(display, surface))
                }
            } finally {
                synchronized(EglBase.lock) {
                    check(EGL14.eglMakeCurrent(display, oldDraw, oldRead, context))
                }
            }
        }

        override fun onNewBuffer(buffer: VideoFrame.TextureBuffer) = Unit
        override fun onRetainBuffer(buffer: VideoFrame.TextureBuffer) = Unit
        override fun onReleaseBuffer(buffer: VideoFrame.TextureBuffer) = Unit

        override fun onDestroyBuffer(buffer: VideoFrame.TextureBuffer) {
            // WebRTC posts returnTextureFrame before invoking this callback.
            ticket?.let(leases::release)
        }

        fun close() {
            EGL14.eglDestroySurface(display, surface)
            helper.handler.post {
                helper.stopListening()
                // A queued swap may be cancelled before the first buffer is created.
                if (!helper.isTextureInUse) ticket?.let(leases::release)
                helper.dispose()
                Log.d("LiveLabFrame", "Retired output, held=${leases.inUse}")
            }
        }
    }
}
