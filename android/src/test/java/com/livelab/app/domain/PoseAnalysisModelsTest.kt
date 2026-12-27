package com.livelab.app.domain

import com.livelab.app.adapter.KotlinMotionFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PoseAnalysisModelsTest {

    @Test
    fun trailHistory_smoothsAndDropsExpiredSamples() {
        val history = WristTrailHistory(filter = KotlinMotionFilter(), maxSamples = 16, maxTrailAgeMs = 500L)
        history.appendAndSmooth(timestampMs = 100L, x = 0.2f, y = 0.2f, confidence = 0.9f)
        history.appendAndSmooth(timestampMs = 133L, x = 0.25f, y = 0.25f, confidence = 0.9f)
        val late = history.appendAndSmooth(timestampMs = 700L, x = 0.8f, y = 0.8f, confidence = 0.9f)

        // Samples at 100ms and 133ms are older than 700-500=200ms and must be pruned.
        assertEquals(1, late.size)
        assertTrue(late.first().breakTrail)
    }

    @Test
    fun trailHistory_breaksAfterLowConfidenceGap() {
        val history = WristTrailHistory(filter = KotlinMotionFilter(), maxSamples = 16, maxTrailAgeMs = 900L)
        history.appendAndSmooth(timestampMs = 100L, x = 0.2f, y = 0.3f, confidence = 0.9f)
        history.appendAndSmooth(timestampMs = 150L, x = 0.25f, y = 0.35f, confidence = 0.1f)
        val afterDrop = history.appendAndSmooth(timestampMs = 200L, x = 0.7f, y = 0.7f, confidence = 0.9f)

        assertEquals(2, afterDrop.size)
        assertTrue(afterDrop.last().breakTrail)
    }
}
