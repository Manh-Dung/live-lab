package com.livelab.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceAnalysisModelsTest {

    @Test
    fun downscaledSize_preservesAspectAndClampsLongestEdge() {
        val (w, h) = FaceAnalysisMath.downscaledSize(1280, 720, maxEdge = 256)
        assertEquals(256, w)
        assertEquals(144, h)
    }

    @Test
    fun downscaledSize_portraitClampsHeight() {
        val (w, h) = FaceAnalysisMath.downscaledSize(720, 1280, maxEdge = 256)
        assertEquals(144, w)
        assertEquals(256, h)
    }

    @Test
    fun downscaledSize_smallInputUnchanged() {
        assertEquals(160 to 120, FaceAnalysisMath.downscaledSize(160, 120, maxEdge = 256))
    }

    @Test
    fun snapshot_rejectsStaleSessionOrGeneration() {
        val snap = FaceLandmarkSnapshot(
            sessionId = 2L,
            sourceGeneration = 3L,
            frameTimestampNs = 1_000_000_000L,
            submittedRealtimeNs = 5_000_000_000L,
            inferenceTimeMs = 18L,
            landmarks = listOf(NormalizedLandmarkPoint(0.5f, 0.5f)),
        )
        assertTrue(snap.isCurrentFor(activeSessionId = 2L, activeGeneration = 3L))
        assertFalse(snap.isCurrentFor(activeSessionId = 1L, activeGeneration = 3L))
        assertFalse(snap.isCurrentFor(activeSessionId = 2L, activeGeneration = 4L))
        assertEquals(42L, snap.ageMs(5_042_000_000L))
        assertEquals(0L, snap.ageMs(4_900_000_000L))
    }
}
