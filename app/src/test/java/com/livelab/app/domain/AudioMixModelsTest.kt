package com.livelab.app.domain

import com.livelab.app.adapter.MixerCapturePostProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioMixModelsTest {

    @Test
    fun mixInt16_micOnlyAndMusicOnly() {
        val micOnly = AudioMixMath.mixAndClampInt16(
            micSample = 10000,
            musicNormalized = 0.5f,
            micGain = 1f,
            musicGain = 0f,
        )
        assertEquals(10000.toShort(), micOnly)

        val musicOnly = AudioMixMath.mixAndClampInt16(
            micSample = 10000,
            musicNormalized = 0.5f,
            micGain = 0f,
            musicGain = 1f,
        )
        assertEquals(16383.toShort(), musicOnly)
    }

    @Test
    fun mixInt16_clampsOverflowWithoutWrapping() {
        val high = AudioMixMath.mixAndClampInt16(
            micSample = 30000,
            musicNormalized = 0.9f,
            micGain = 1f,
            musicGain = 1f,
        )
        assertEquals(32767.toShort(), high)

        val low = AudioMixMath.mixAndClampInt16(
            micSample = -30000,
            musicNormalized = -0.9f,
            micGain = 1f,
            musicGain = 1f,
        )
        assertEquals((-32768).toShort(), low)
    }

    @Test
    fun mixFloat_clampsToNormalizedRange() {
        assertEquals(1f, AudioMixMath.mixAndClampFloat(0.8f, 0.8f, 1f, 1f), 1e-5f)
        assertEquals(-1f, AudioMixMath.mixAndClampFloat(-0.8f, -0.8f, 1f, 1f), 1e-5f)
    }

    @Test
    fun buildToneLoop_isBoundedAndMatchesSampleRate() {
        val loop = AudioMixMath.buildToneLoop(48000)
        assertEquals(48000, loop.size)
        assertTrue(loop.all { it in -1f..1f })
        assertTrue(loop.any { it > 0.1f })
    }

    @Test
    fun mixerPostProcessor_injectsMusicOnlyIntoBandZeroAndScalesUpperBands() {
        val mixer = MixerCapturePostProcessor()
        mixer.updateConfig(AudioMixConfig(micGain = 0f, musicGain = 1f))
        val numBands = 3
        val numFrames = 160
        val buf = ByteBuffer.allocateDirect(numBands * numFrames * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until numBands * numFrames) {
            buf.putShort(i * 2, 1200)
        }
        buf.position(0)
        buf.limit(numBands * numFrames * 2)

        mixer.processAudio(numBands = numBands, numFrames = numFrames, buffer = buf)

        var band0NonZero = false
        for (f in 0 until numFrames) {
            if (buf.getShort(f * 2) != 0.toShort()) band0NonZero = true
        }
        assertTrue("expected music in band 0", band0NonZero)

        for (band in 1 until numBands) {
            for (f in 0 until numFrames) {
                val sample = buf.getShort((band * numFrames + f) * 2)
                assertEquals("upper band must obey micGain=0", 0.toShort(), sample)
            }
        }
    }
}
