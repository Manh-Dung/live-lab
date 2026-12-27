package com.livelab.app.domain

import kotlin.math.PI
import kotlin.math.sin

data class AudioMixConfig(
    val micGain: Float = 1f,
    val musicGain: Float = 0f,
) {
    val clampedMicGain: Float
        get() = micGain.coerceIn(0f, 1f)

    val clampedMusicGain: Float
        get() = musicGain.coerceIn(0f, 1f)
}

object AudioMixMath {
    private const val INT16_SCALE = 32767f
    private const val INT16_MIN = -32768f
    private const val INT16_MAX = 32767f

    fun mixAndClampInt16(
        micSample: Short,
        musicNormalized: Float,
        micGain: Float,
        musicGain: Float,
    ): Short {
        val mixed = micSample.toFloat() * micGain + musicNormalized * INT16_SCALE * musicGain
        return mixed.coerceIn(INT16_MIN, INT16_MAX).toInt().toShort()
    }

    fun mixAndClampFloat(
        micSample: Float,
        musicNormalized: Float,
        micGain: Float,
        musicGain: Float,
    ): Float {
        // WebRTC APM float buffers can be either [-1, 1] or [-32768, 32767] depending on stage.
        val scaledMusic = musicNormalized * musicGain
        return (micSample * micGain + scaledMusic).coerceIn(-1f, 1f)
    }

    fun mixAndClampFloatInt16Range(
        micSample: Float,
        musicNormalized: Float,
        micGain: Float,
        musicGain: Float,
    ): Float {
        val mixed = micSample * micGain + musicNormalized * INT16_SCALE * musicGain
        return mixed.coerceIn(INT16_MIN, INT16_MAX)
    }

    /**
     * Generates a seamless 1-second gentle A-major triad test loop in [-1, 1].
     * Zero external files, zero copyright risk.
     */
    fun buildToneLoop(sampleRateHz: Int): FloatArray {
        val rate = sampleRateHz.coerceAtLeast(8000)
        val loop = FloatArray(rate)
        val twoPi = 2.0 * PI
        for (i in 0 until rate) {
            val t = i.toDouble() / rate.toDouble()
            // 220 Hz (A3) + 277 Hz (C#4) + 330 Hz (E4) scaled to avoid clipping.
            val sample = (
                0.45 * sin(twoPi * 220.0 * t) +
                    0.30 * sin(twoPi * 277.0 * t) +
                    0.25 * sin(twoPi * 330.0 * t)
                ).toFloat()
            loop[i] = (sample * 0.5f).coerceIn(-1f, 1f)
        }
        return loop
    }
}
