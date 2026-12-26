package com.livelab.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractionModelsTest {

    @Test
    fun duplicateHeartId_incrementsOnceOnly() {
        val policy = InteractionPolicy()
        val heart = RoomInteraction(
            id = "evt-1",
            kind = InteractionKind.HEART,
            sender = "mac-viewer",
            timestampMs = 1_000L,
        )
        val afterFirst = policy.applyIncoming(InteractionState(), heart, nowMs = 1_000L)
        val afterDup = policy.applyIncoming(afterFirst, heart, nowMs = 1_100L)

        assertEquals(1, afterDup.heartCount)
        assertEquals(1, afterDup.droppedDuplicates)
    }

    @Test
    fun rateLimit_rejectsBurstInsideCooldown() {
        val policy = InteractionPolicy(heartCooldownMs = 250L, chatCooldownMs = 500L)
        assertTrue(policy.canSend(InteractionKind.HEART, nowMs = 1_000L))
        assertFalse(policy.canSend(InteractionKind.HEART, nowMs = 1_100L))
        assertTrue(policy.canSend(InteractionKind.HEART, nowMs = 1_300L))

        assertTrue(policy.canSend(InteractionKind.CHAT, nowMs = 1_000L))
        assertFalse(policy.canSend(InteractionKind.CHAT, nowMs = 1_200L))
        assertTrue(policy.canSend(InteractionKind.CHAT, nowMs = 1_600L))
    }

    @Test
    fun chatMessages_expireAfterTtlAndCapSize() {
        val policy = InteractionPolicy(maxMessages = 2, messageTtlMs = 5_000L)
        var state = InteractionState()
        state = policy.applyIncoming(
            state,
            RoomInteraction("m1", InteractionKind.CHAT, "a", "one", 1_000L),
            nowMs = 1_000L,
        )
        state = policy.applyIncoming(
            state,
            RoomInteraction("m2", InteractionKind.CHAT, "a", "two", 2_000L),
            nowMs = 2_000L,
        )
        state = policy.applyIncoming(
            state,
            RoomInteraction("m3", InteractionKind.CHAT, "b", "three", 3_000L),
            nowMs = 3_000L,
        )
        assertEquals(listOf("two", "three"), state.messages.map { it.text })

        val afterExpiry = policy.applyIncoming(
            state,
            RoomInteraction("m4", InteractionKind.CHAT, "b", "fresh", 10_000L),
            nowMs = 10_000L,
        )
        assertEquals(listOf("fresh"), afterExpiry.messages.map { it.text })
    }

    @Test
    fun dedupScopesBySessionAndSender_andRejectsInvalidPackets() {
        val policy = InteractionPolicy(maxSeenIds = 256)
        val first = RoomInteraction("id-1", InteractionKind.HEART, "viewer-a", timestampMs = 1_000L, sessionId = 1L, count = 2)
        val sameIdOtherSender = first.copy(sender = "viewer-b")
        val staleSession = first.copy(sessionId = 0L)
        val missingSender = first.copy(id = "id-2", sender = "")
        val badCount = first.copy(id = "id-3", count = 0)

        var state = policy.applyIncoming(InteractionState(), first, nowMs = 1_000L, activeSessionId = 1L)
        state = policy.applyIncoming(state, first, nowMs = 1_100L, activeSessionId = 1L)
        state = policy.applyIncoming(state, sameIdOtherSender, nowMs = 1_200L, activeSessionId = 1L)
        state = policy.applyIncoming(state, staleSession, nowMs = 1_300L, activeSessionId = 1L)
        state = policy.applyIncoming(state, missingSender, nowMs = 1_400L, activeSessionId = 1L)
        state = policy.applyIncoming(state, badCount, nowMs = 1_500L, activeSessionId = 1L)

        assertEquals(4, state.heartCount)
        assertEquals(1, state.droppedDuplicates)
        assertEquals(3, state.droppedInvalid)
    }
}
