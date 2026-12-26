package com.livelab.app.adapter

import com.livelab.app.domain.AudioMixConfig
import com.livelab.app.domain.AudioMixMath
import io.livekit.android.audio.AudioProcessorInterface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Lock-free, allocation-free, log-free capture post-processor for LiveKit Android 2.32.0.
 *
 * WebRTC APM passes 10 ms planar sub-band buffers:
 * - band 0 occupies [0, numFrames) (baseband, e.g. 0-8 kHz at 160 frames / 10 ms)
 * - band 1..numBands-1 occupy subsequent [band * numFrames, (band + 1) * numFrames) slices.
 *
 * Mic gain is applied to all bands. Test music is injected ONLY into band == 0
 * with a rate-independent fractional cursor so pitch stays exact at any sample rate.
 */
class MixerCapturePostProcessor : AudioProcessorInterface {

    @Volatile
    private var enabled: Boolean = true

    @Volatile
    private var micGain: Float = 1f

    @Volatile
    private var musicGain: Float = 0f

    // Precomputed 1-second loop normalized to LOOP_RATE Hz.
    private val toneLoop: FloatArray = AudioMixMath.buildToneLoop(LOOP_RATE)

    @Volatile
    private var floatUsesInt16Range: Boolean = false

    @Volatile
    private var formatDetected: Boolean = false

    private var cursor: Double = 0.0

    @Volatile
    var lastNumBands: Int = 0
        private set

    @Volatile
    var lastNumFrames: Int = 0
        private set

    @Volatile
    var lastBytesPerSample: Int = 0
        private set

    override fun isEnabled(): Boolean = enabled

    override fun getName(): String = NAME

    fun updateConfig(config: AudioMixConfig) {
        micGain = config.clampedMicGain
        musicGain = config.clampedMusicGain
    }

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
    }

    override fun initializeAudioProcessing(sampleRateHz: Int, numChannels: Int) {
        cursor = 0.0
    }

    override fun resetAudioProcessing(newRate: Int) {
        cursor = 0.0
    }

    /**
     * Real-time audio callback: NO locks, NO heap allocations, NO I/O, NO logging.
     */
    override fun processAudio(numBands: Int, numFrames: Int, buffer: ByteBuffer) {
        val localMicGain = micGain
        val localMusicGain = musicGain
        val loop = toneLoop
        val loopLen = loop.size
        if (numBands <= 0 || numFrames <= 0 || loopLen == 0) {
            return
        }

        val totalSamples = numBands * numFrames
        val remaining = buffer.remaining()
        val bytesPerSample = remaining / totalSamples
        if (bytesPerSample != 2 && bytesPerSample != 4) {
            return
        }

        lastNumBands = numBands
        lastNumFrames = numFrames
        lastBytesPerSample = bytesPerSample
        buffer.order(ByteOrder.LITTLE_ENDIAN)

        // WebRTC APM callbacks carry exactly 10 ms (100 callbacks/sec).
        val bandSampleRate = numFrames * 100.0
        val step = loopLen.toDouble() / bandSampleRate
        val basePos = buffer.position()

        if (bytesPerSample == 2) {
            var cur = cursor
            for (frame in 0 until numFrames) {
                val musicSample = loop[cur.toInt()]
                cur += step
                if (cur >= loopLen) cur -= loopLen

                val offset = basePos + frame * 2
                val mic = buffer.getShort(offset)
                val mixed = AudioMixMath.mixAndClampInt16(
                    micSample = mic,
                    musicNormalized = musicSample,
                    micGain = localMicGain,
                    musicGain = localMusicGain,
                )
                buffer.putShort(offset, mixed)
            }
            cursor = cur

            // Apply micGain to upper sub-bands without injecting baseband music.
            for (band in 1 until numBands) {
                var offset = basePos + band * numFrames * 2
                for (frame in 0 until numFrames) {
                    val mic = buffer.getShort(offset)
                    val scaled = (mic.toFloat() * localMicGain)
                        .coerceIn(-32768f, 32767f)
                        .toInt()
                        .toShort()
                    buffer.putShort(offset, scaled)
                    offset += 2
                }
            }
        } else {
            if (!formatDetected) {
                var peak = 0f
                var probeOffset = basePos
                val probeCount = minOf(totalSamples, 64)
                for (i in 0 until probeCount) {
                    val v = abs(buffer.getFloat(probeOffset))
                    if (v > peak) peak = v
                    probeOffset += 4
                }
                if (peak > 0.001f) {
                    floatUsesInt16Range = peak > 1.5f
                    formatDetected = true
                }
            }

            val int16Range = floatUsesInt16Range
            var cur = cursor
            for (frame in 0 until numFrames) {
                val musicSample = loop[cur.toInt()]
                cur += step
                if (cur >= loopLen) cur -= loopLen

                val offset = basePos + frame * 4
                val mic = buffer.getFloat(offset)
                val mixed = if (int16Range) {
                    AudioMixMath.mixAndClampFloatInt16Range(
                        micSample = mic,
                        musicNormalized = musicSample,
                        micGain = localMicGain,
                        musicGain = localMusicGain,
                    )
                } else {
                    AudioMixMath.mixAndClampFloat(
                        micSample = mic,
                        musicNormalized = musicSample,
                        micGain = localMicGain,
                        musicGain = localMusicGain,
                    )
                }
                buffer.putFloat(offset, mixed)
            }
            cursor = cur

            // Apply micGain to upper sub-bands without injecting baseband music.
            for (band in 1 until numBands) {
                var offset = basePos + band * numFrames * 4
                for (frame in 0 until numFrames) {
                    val mic = buffer.getFloat(offset)
                    val scaled = if (int16Range) {
                        (mic * localMicGain).coerceIn(-32768f, 32767f)
                    } else {
                        (mic * localMicGain).coerceIn(-1f, 1f)
                    }
                    buffer.putFloat(offset, scaled)
                    offset += 4
                }
            }
        }
    }

    companion object {
        const val NAME = "livelab-mixer"
        private const val LOOP_RATE = 16000
    }
}
