package com.livelab.app.domain

/**
 * Pure domain models for 10J closed-room co-host, simulated PK gifts, and moderation.
 * Local client blocks are intentionally distinct from service-enforced moderation.
 */
enum class ModerationScope {
    LOCAL_BLOCK,
    SERVICE_MODERATE,
}

data class GiftEvent(
    val id: String,
    val sessionId: Long,
    val sender: String,
    val targetIdentity: String,
    val points: Int,
)

data class PkScoreState(
    val scoresByTarget: Map<String, Int> = emptyMap(),
    val droppedDuplicates: Int = 0,
    val blockedLocalIdentities: Set<String> = emptySet(),
    val mutedServiceIdentities: Set<String> = emptySet(),
)

class PkScoreLedger(
    private val maxSeenIds: Int = 256,
) {
    private val seenKeys = ArrayDeque<String>(maxSeenIds)
    private val seenSet = HashSet<String>(maxSeenIds)

    fun applyGift(
        current: PkScoreState,
        event: GiftEvent,
        activeSessionId: Long,
    ): PkScoreState {
        if (event.sessionId != activeSessionId || event.id.isBlank() ||
            event.sender.isBlank() || event.targetIdentity.isBlank() || event.points !in 1..MAX_GIFT_POINTS
        ) {
            return current
        }
        if (event.sender in current.blockedLocalIdentities) {
            return current
        }
        val dedupeKey = "${event.sessionId}|${event.sender}|${event.id}"
        if (dedupeKey in seenSet) {
            return current.copy(droppedDuplicates = current.droppedDuplicates + 1)
        }
        if (seenKeys.size >= maxSeenIds) {
            seenSet.remove(seenKeys.removeFirst())
        }
        seenKeys.addLast(dedupeKey)
        seenSet.add(dedupeKey)

        val updated = current.scoresByTarget.toMutableMap()
        updated[event.targetIdentity] = (updated[event.targetIdentity] ?: 0) + event.points
        return current.copy(scoresByTarget = updated)
    }

    fun applyModeration(
        current: PkScoreState,
        identity: String,
        scope: ModerationScope,
        enabled: Boolean,
    ): PkScoreState {
        if (identity.isBlank()) return current
        return when (scope) {
            ModerationScope.LOCAL_BLOCK -> current.copy(
                blockedLocalIdentities = if (enabled) {
                    current.blockedLocalIdentities + identity
                } else {
                    current.blockedLocalIdentities - identity
                },
            )
            ModerationScope.SERVICE_MODERATE -> current.copy(
                mutedServiceIdentities = if (enabled) {
                    current.mutedServiceIdentities + identity
                } else {
                    current.mutedServiceIdentities - identity
                },
            )
        }
    }

    fun reset() {
        seenKeys.clear()
        seenSet.clear()
    }

    companion object {
        const val MAX_GIFT_POINTS = 100
    }
}
