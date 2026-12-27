package com.livelab.app.adapter

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MixerCapturePostProcessorTest {
    @Test
    fun spectrumRequiresACompleteWindowOfFreshSamples() {
        val mixer = MixerCapturePostProcessor()
        val dst = FloatArray(MixerCapturePostProcessor.FFT_SIZE)

        fun writeBlock(first: Int) {
            val buffer = ByteBuffer.allocate(320).order(ByteOrder.LITTLE_ENDIAN)
            repeat(160) { buffer.putShort((first + it).toShort()) }
            buffer.flip()
            mixer.processAudio(1, 160, buffer)
        }

        writeBlock(0)
        val start = mixer.fftSamplePosition
        writeBlock(160)
        assertNull(mixer.copyRecentSamples(dst, start))
        writeBlock(320)

        val window = checkNotNull(mixer.copyRecentSamples(dst, start))
        assertEquals(480L, window.position)
        assertEquals(16_000, window.sampleRateHz)
        assertEquals(224f / 32768f, dst.first(), 0f)
        assertEquals(479f / 32768f, dst.last(), 0f)
    }
}
