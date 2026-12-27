package com.livelab.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoHostModelsTest {

    @Test
    fun applyGift_deduplicatesBySessionSenderAndId() {
        val ledger = PkScoreLedger(maxSeenIds = 4)
        var state = PkScoreState()
        val gift = GiftEvent(id = "g1", sessionId = 10L, sender = "viewer-a", targetIdentity = "host", points = 5)

        state = ledger.applyGift(state, gift, activeSessionId = 10L)
        state = ledger.applyGift(state, gift, activeSessionId = 10L)
        // Same ID from a different sender counts independently.
        state = ledger.applyGift(state, gift.copy(sender = "viewer-b"), activeSessionId = 10L)
        // Wrong session is ignored.
        state = ledger.applyGift(state, gift.copy(id = "g2", sessionId = 9L), activeSessionId = 10L)

        assertEquals(10, state.scoresByTarget["host"])
        assertEquals(1, state.droppedDuplicates)
    }

    @Test
    fun moderation_separatesLocalBlockFromServiceMute() {
        val ledger = PkScoreLedger()
        var state = PkScoreState()

        state = ledger.applyModeration(state, "guest-1", ModerationScope.LOCAL_BLOCK, enabled = true)
        assertTrue("guest-1" in state.blockedLocalIdentities)
        assertTrue("guest-1" !in state.mutedServiceIdentities)

        // Blocked local sender cannot increase score.
        val blockedGift = GiftEvent(id = "g1", sessionId = 1L, sender = "guest-1", targetIdentity = "host", points = 10)
        state = ledger.applyGift(state, blockedGift, activeSessionId = 1L)
        assertEquals(null, state.scoresByTarget["host"])

        state = ledger.applyModeration(state, "guest-2", ModerationScope.SERVICE_MODERATE, enabled = true)
        assertTrue("guest-2" in state.mutedServiceIdentities)
        assertTrue("guest-2" !in state.blockedLocalIdentities)
    }
}
