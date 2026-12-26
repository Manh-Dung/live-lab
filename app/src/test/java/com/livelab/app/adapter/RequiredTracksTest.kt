package com.livelab.app.adapter

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RequiredTracksTest {
    @Test
    fun rejectedVideo_abortsBeforeOpeningAudio() = runTest {
        var audioCalls = 0
        val result = runCatching {
            publishRequiredTracks(video = { false }, audio = { audioCalls++; true })
        }
        assertEquals(0, audioCalls)
        assertTrue(result.isFailure)
    }

    @Test
    fun rejectedAudio_afterVideoCannotSucceed() = runTest {
        val result = runCatching {
            publishRequiredTracks(video = { true }, audio = { false })
        }
        assertTrue(result.isFailure)
    }
}
