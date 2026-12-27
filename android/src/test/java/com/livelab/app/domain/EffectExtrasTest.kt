package com.livelab.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class EffectExtrasTest {

    @Test
    fun parseCube_identitySize2_packsExpectedAtlas() {
        val cube = """
            # Identity 2x2x2 LUT
            TITLE "Identity"
            LUT_3D_SIZE 2
            DOMAIN_MIN 0.0 0.0 0.0
            DOMAIN_MAX 1.0 1.0 1.0
            0 0 0
            1 0 0
            0 1 0
            1 1 0
            0 0 1
            1 0 1
            0 1 1
            1 1 1
        """.trimIndent()

        val lut = CubeLut.parseCube(cube)
        assertEquals(2, lut.size)
        assertEquals(4, lut.atlasWidth)
        assertEquals(2, lut.atlasHeight)
        // Entry (r=1, g=0, b=0) -> x=1, y=0 -> offset 4
        assertEquals(255, lut.rgbaBytes[4].toInt() and 0xFF)
        assertEquals(0, lut.rgbaBytes[5].toInt() and 0xFF)
        assertEquals(0, lut.rgbaBytes[6].toInt() and 0xFF)
        // Entry (r=0, g=1, b=1) -> x=2, y=1 -> (1*4 + 2)*4 = 24
        assertEquals(0, lut.rgbaBytes[24].toInt() and 0xFF)
        assertEquals(255, lut.rgbaBytes[25].toInt() and 0xFF)
        assertEquals(255, lut.rgbaBytes[26].toInt() and 0xFF)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseCube_wrongEntryCount_throws() {
        CubeLut.parseCube("LUT_3D_SIZE 2\n0 0 0\n1 1 1")
    }

    @Test
    fun parseCube_packsBlueSlicesAcrossAtlasRows() {
        val size = 9
        val lut = CubeLut.parseCube(buildString {
            appendLine("LUT_3D_SIZE $size")
            repeat(size * size * size) { index ->
                appendLine(if (index == 8 * size * size + 1) "1 0 0" else "0 0 0")
            }
        })
        assertEquals(72, lut.atlasWidth)
        assertEquals(18, lut.atlasHeight)
        assertEquals(255, lut.rgbaBytes[(lut.atlasWidth * size + 1) * 4].toInt() and 0xFF)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseCube_rejectsNonFiniteValues() {
        CubeLut.parseCube("LUT_3D_SIZE 2\n" + "NaN 0 0\n".repeat(8))
    }

    @Test
    fun analyzeBands_detectsLowAndMidFrequencies() {
        val sampleRate = 16000
        val n = 256
        val samples = FloatArray(n) { i ->
            val t = i.toDouble() / sampleRate.toDouble()
            sin(2.0 * PI * 125.0 * t).toFloat()
        }
        val bands = AudioSpectrum.analyzeBands(samples, sampleRate, FloatArray(n), FloatArray(n))
        assertTrue("expected bass > mid, got $bands", bands.bass > bands.mid)
        assertTrue("expected bass > treble, got $bands", bands.bass > bands.treble)
    }
}
