package com.livelab.app.domain

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Parsed 3D LUT (.cube) packed as a 2D RGBA atlas (width = size * size, height = size)
 * so OpenGL ES 2.0 devices can sample it with GL_TEXTURE_2D without sampler3D.
 */
class CubeLut(
    val size: Int,
    val atlasWidth: Int,
    val atlasHeight: Int,
    val rgbaBytes: ByteArray,
) {
    init {
        require(size in MIN_SIZE..MAX_SIZE) { "Invalid LUT_3D_SIZE: $size" }
        require(atlasWidth == size * size && atlasHeight == size) { "Unexpected atlas dimensions" }
        require(rgbaBytes.size == atlasWidth * atlasHeight * 4) { "Unexpected RGBA byte size" }
    }

    companion object {
        const val MIN_SIZE = 2
        const val MAX_SIZE = 65

        fun parseCube(text: String): CubeLut {
            var lutSize = -1
            val expectedMin = 0
            val rgb = ArrayList<Float>()

            for (rawLine in text.lineSequence()) {
                val line = rawLine.substringBefore('#').trim()
                if (line.isEmpty()) continue
                if (line.startsWith("LUT_3D_SIZE", ignoreCase = true)) {
                    val parts = line.split(Regex("\\s+"))
                    require(parts.size == 2) { "Malformed LUT_3D_SIZE line" }
                    lutSize = parts[1].toIntOrNull()
                        ?: throw IllegalArgumentException("Non-integer LUT_3D_SIZE")
                    require(lutSize in MIN_SIZE..MAX_SIZE) { "LUT_3D_SIZE out of range: $lutSize" }
                    continue
                }
                if (line.startsWith("TITLE", ignoreCase = true) ||
                    line.startsWith("DOMAIN_MIN", ignoreCase = true) ||
                    line.startsWith("DOMAIN_MAX", ignoreCase = true) ||
                    line.startsWith("LUT_1D_SIZE", ignoreCase = true)
                ) {
                    continue
                }
                val parts = line.split(Regex("\\s+"))
                require(parts.size == 3) { "Expected 3 float values per LUT entry" }
                val r = parts[0].toFloatOrNull() ?: throw IllegalArgumentException("Invalid R value")
                val g = parts[1].toFloatOrNull() ?: throw IllegalArgumentException("Invalid G value")
                val b = parts[2].toFloatOrNull() ?: throw IllegalArgumentException("Invalid B value")
                rgb.add(r.coerceIn(0f, 1f))
                rgb.add(g.coerceIn(0f, 1f))
                rgb.add(b.coerceIn(0f, 1f))
            }

            require(lutSize in MIN_SIZE..MAX_SIZE) { "Missing LUT_3D_SIZE" }
            val count = lutSize * lutSize * lutSize
            require(rgb.size == count * 3 && count > expectedMin) {
                "Expected $count entries (${count * 3} floats), got ${rgb.size}"
            }

            val atlasWidth = lutSize * lutSize
            val atlasHeight = lutSize
            val rgba = ByteArray(atlasWidth * atlasHeight * 4)
            // .cube order: R fastest, then G, then B -> pack tile (B, G) with X = B * size + R, Y = G.
            var src = 0
            for (b in 0 until lutSize) {
                for (g in 0 until lutSize) {
                    for (r in 0 until lutSize) {
                        val x = b * lutSize + r
                        val dst = (g * atlasWidth + x) * 4
                        rgba[dst] = (rgb[src] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                        rgba[dst + 1] = (rgb[src + 1] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                        rgba[dst + 2] = (rgb[src + 2] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                        rgba[dst + 3] = 255.toByte()
                        src += 3
                    }
                }
            }
            return CubeLut(lutSize, atlasWidth, atlasHeight, rgba)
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
