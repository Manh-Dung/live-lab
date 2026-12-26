package com.livelab.app.adapter

import com.livelab.app.domain.WristBatchInput
import com.livelab.app.domain.WristBatchOutput
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KotlinMotionFilterTest {
    private val filter = KotlinMotionFilter()

    @Test
    fun stationaryPoint_staysSteadyAndBreaksOnlyFirst() {
        val input = WristBatchInput(
            timestampsMs = longArrayOf(0, 33, 66, 99),
            xs = floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f),
            ys = floatArrayOf(0.4f, 0.4f, 0.4f, 0.4f),
            confidences = floatArrayOf(0.9f, 0.9f, 0.9f, 0.9f),
        )
        val out = alloc(4)
        assertEquals(4, filter.smoothBatch(input, out))
        assertArrayEquals(booleanArrayOf(true, true, true, true), out.valid)
        assertArrayEquals(booleanArrayOf(true, false, false, false), out.breakTrail)
        for (i in 0 until 4) {
            assertEquals(0.5f, out.xs[i], 1e-5f)
            assertEquals(0.4f, out.ys[i], 1e-5f)
        }
    }

    @Test
    fun rapidDirectionChange_respondsFasterThanBaseAlpha() {
        val input = WristBatchInput(
            timestampsMs = longArrayOf(0, 33),
            xs = floatArrayOf(0.2f, 0.8f),
            ys = floatArrayOf(0.2f, 0.2f),
            confidences = floatArrayOf(0.95f, 0.95f),
        )
        val out = alloc(2)
        assertEquals(2, filter.smoothBatch(input, out))
        assertTrue(out.valid[1])
        assertFalse(out.breakTrail[1])
        assertTrue("expected responsive step, got ${out.xs[1]}", out.xs[1] > 0.7f)
    }

    @Test
    fun lowConfidenceAndInvalidValues_resetAndBreakTrail() {
        val input = WristBatchInput(
            timestampsMs = longArrayOf(0, 33, 66, 99),
            xs = floatArrayOf(0.3f, 0.4f, 0.7f, Float.NaN),
            ys = floatArrayOf(0.3f, 0.4f, 0.7f, 0.7f),
            confidences = floatArrayOf(0.9f, 0.2f, 0.9f, 0.9f),
        )
        val out = alloc(4)
        assertEquals(4, filter.smoothBatch(input, out))
        assertArrayEquals(booleanArrayOf(true, false, true, false), out.valid)
        assertArrayEquals(booleanArrayOf(true, true, true, true), out.breakTrail)
        assertEquals(0.7f, out.xs[2], 1e-5f)
    }

    @Test
    fun duplicateTimestamp_keepsPreviousFilteredValue() {
        val input = WristBatchInput(
            timestampsMs = longArrayOf(100, 100),
            xs = floatArrayOf(0.2f, 0.9f),
            ys = floatArrayOf(0.2f, 0.9f),
            confidences = floatArrayOf(0.9f, 0.9f),
        )
        val out = alloc(2)
        assertEquals(2, filter.smoothBatch(input, out))
        assertTrue(out.valid[1])
        assertFalse(out.breakTrail[1])
        assertEquals(0.2f, out.xs[1], 1e-5f)
        assertEquals(0.2f, out.ys[1], 1e-5f)
    }

    @Test
    fun largeTimestampGap_breaksTrail() {
        val input = WristBatchInput(
            timestampsMs = longArrayOf(0, 500),
            xs = floatArrayOf(0.1f, 0.9f),
            ys = floatArrayOf(0.1f, 0.8f),
            confidences = floatArrayOf(0.9f, 0.9f),
        )
        val out = alloc(2)
        assertEquals(2, filter.smoothBatch(input, out))
        assertTrue(out.valid[1] && out.breakTrail[1])
        assertEquals(0.9f, out.xs[1], 1e-5f)
        assertEquals(0.8f, out.ys[1], 1e-5f)
    }

    @Test
    fun mismatchedLengths_returnError() {
        val input = WristBatchInput(
            timestampsMs = longArrayOf(0, 33),
            xs = floatArrayOf(0.1f),
            ys = floatArrayOf(0.1f, 0.2f),
            confidences = floatArrayOf(0.9f, 0.9f),
        )
        val out = alloc(2)
        assertEquals(KotlinMotionFilter.ERR_LENGTH_MISMATCH, filter.smoothBatch(input, out))
    }

    private fun alloc(n: Int) = WristBatchOutput(
        xs = FloatArray(n),
        ys = FloatArray(n),
        valid = BooleanArray(n),
        breakTrail = BooleanArray(n),
    )
}
