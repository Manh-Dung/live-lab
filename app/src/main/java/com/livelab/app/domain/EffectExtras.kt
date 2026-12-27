package com.livelab.app.domain

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Parsed 3D LUT (.cube) packed as RGBA tiles, one tile per blue slice.
 */
class CubeLut(
    val size: Int,
    val atlasWidth: Int,
    val atlasHeight: Int,
    val rgbaBytes: ByteArray,
) {
    val tileColumns: Int get() = minOf(size, 8)

    init {
        require(size in MIN_SIZE..MAX_SIZE) { "Invalid LUT_3D_SIZE: $size" }
        require(atlasWidth == size * tileColumns && atlasHeight == size * ((size + tileColumns - 1) / tileColumns)) { "Unexpected atlas dimensions" }
        require(rgbaBytes.size == atlasWidth * atlasHeight * 4) { "Unexpected RGBA byte size" }
    }

    companion object {
        const val MIN_SIZE = 2
        const val MAX_SIZE = 65
        private val WHITESPACE = Regex("\\s+")

        fun parseCube(text: String): CubeLut {
            var size = 0
            var columns = 0
            var width = 0
            var height = 0
            var rgba = ByteArray(0)
            var entries = 0

            for (rawLine in text.removePrefix("\uFEFF").lineSequence()) {
                val line = rawLine.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val parts = line.split(WHITESPACE, limit = 4)
                when (parts[0].uppercase()) {
                    "TITLE" -> Unit
                    "LUT_3D_SIZE" -> {
                        require(size == 0 && parts.size == 2) { "Malformed LUT_3D_SIZE" }
                        size = parts[1].toIntOrNull() ?: throw IllegalArgumentException("Invalid LUT_3D_SIZE")
                        require(size in MIN_SIZE..MAX_SIZE) { "Invalid LUT_3D_SIZE" }
                        columns = minOf(size, 8)
                        width = size * columns
                        height = size * ((size + columns - 1) / columns)
                        rgba = ByteArray(width * height * 4)
                    }
                    "DOMAIN_MIN", "DOMAIN_MAX" -> {
                        val expected = if (parts[0].equals("DOMAIN_MIN", ignoreCase = true)) 0f else 1f
                        require(parts.size == 4 && parts.drop(1).all { it.toFloatOrNull() == expected }) {
                            "Only the default LUT domain [0, 1] is supported"
                        }
                    }
                    else -> {
                        require(size > 0 && parts.size == 3 && entries < size * size * size) {
                            "Unexpected LUT entry"
                        }
                        val red = entries % size
                        val green = entries / size % size
                        val blue = entries / (size * size)
                        val x = blue % columns * size + red
                        val y = blue / columns * size + green
                        val offset = (y * width + x) * 4
                        for (channel in 0..2) {
                            val value = parts[channel].toFloatOrNull()
                            require(value != null && value.isFinite()) { "Invalid LUT value" }
                            rgba[offset + channel] = (value.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
                        }
                        rgba[offset + 3] = 255.toByte()
                        entries++
                    }
                }
            }

            require(size > 0 && entries == size * size * size) { "Incorrect number of LUT entries" }
            return CubeLut(size, width, height, rgba)
        }
    }
}

data class AudioBands(
    val bass: Float,
    val mid: Float,
    val treble: Float,
)

/**
 * Pure radix-2 Cooley-Tukey FFT for off-callback music-reactive visuals.
 * Caller owns/reuses `real` and `imag` arrays (size must be a power of 2).
 */
object AudioSpectrum {
    fun analyzeBands(
        samples: FloatArray,
        sampleRateHz: Int,
        realBuf: FloatArray,
        imagBuf: FloatArray,
    ): AudioBands {
        val n = realBuf.size
        require(n >= 16 && (n and (n - 1)) == 0) { "FFT size must be a power of 2 >= 16" }
        require(imagBuf.size == n) { "imagBuf size mismatch" }
        require(samples.size >= n) { "samples length must be >= FFT size" }
        require(sampleRateHz > 0) { "sampleRateHz must be > 0" }

        for (i in 0 until n) {
            val w = 0.5f * (1f - cos((2.0 * PI * i) / (n - 1)).toFloat())
            realBuf[i] = samples[i] * w
            imagBuf[i] = 0f
        }
        fftInPlace(realBuf, imagBuf)

        val binHz = sampleRateHz.toFloat() / n.toFloat()
        val half = n / 2
        var bassSum = 0f
        var bassN = 0
        var midSum = 0f
        var midN = 0
        var trebleSum = 0f
        var trebleN = 0
        val scale = 2f / n.toFloat()

        for (k in 1 until half) {
            val mag = sqrt(realBuf[k] * realBuf[k] + imagBuf[k] * imagBuf[k]) * scale
            val hz = k * binHz
            when {
                hz < 250f -> {
                    bassSum += mag
                    bassN++
                }
                hz < 2000f -> {
                    midSum += mag
                    midN++
                }
                else -> {
                    trebleSum += mag
                    trebleN++
                }
            }
        }
        return AudioBands(
            bass = if (bassN > 0) (bassSum / bassN).coerceIn(0f, 1f) else 0f,
            mid = if (midN > 0) (midSum / midN).coerceIn(0f, 1f) else 0f,
            treble = if (trebleN > 0) (trebleSum / trebleN).coerceIn(0f, 1f) else 0f,
        )
    }

    private fun fftInPlace(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val ang = (-2.0 * PI / len).toFloat()
            val wStepR = cos(ang)
            val wStepI = sin(ang)
            var start = 0
            while (start < n) {
                var wR = 1f
                var wI = 0f
                for (k in 0 until half) {
                    val i0 = start + k
                    val i1 = i0 + half
                    val uR = real[i0]
                    val uI = imag[i0]
                    val vR = real[i1] * wR - imag[i1] * wI
                    val vI = real[i1] * wI + imag[i1] * wR
                    real[i0] = uR + vR
                    imag[i0] = uI + vI
                    real[i1] = uR - vR
                    imag[i1] = uI - vI
                    val nextWR = wR * wStepR - wI * wStepI
                    wI = wR * wStepI + wI * wStepR
                    wR = nextWR
                }
                start += len
            }
            len = len shl 1
        }
    }
}
