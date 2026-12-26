package com.livelab.app.domain

enum class InteractionKind {
    CHAT,
    HEART,
}

data class RoomInteraction(
    val id: String,
    val kind: InteractionKind,
    val sender: String,
    val text: String = "",
    val timestampMs: Long,
)

data class InteractionState(
    val heartCount: Int = 0,
    val messages: List<RoomInteraction> = emptyList(),
    val droppedDuplicates: Int = 0,
)

/**
 * Pure interaction rules:
 * - Deduplicates events by [RoomInteraction.id] using a bounded FIFO window.
 * - Rate-limits outbound chat and heart actions.
 * - Caps and expires displayed chat messages.
 */
class InteractionPolicy(
    private val maxSeenIds: Int = 256,
    private val maxMessages: Int = 6,
    private val messageTtlMs: Long = 30_000L,
    private val heartCooldownMs: Long = 250L,
    private val chatCooldownMs: Long = 500L,
) {
    private val seenOrder = ArrayDeque<String>(maxSeenIds)
    private val seenSet = HashSet<String>(maxSeenIds * 2)

    private var lastHeartSentMs = Long.MIN_VALUE / 2
    private var lastChatSentMs = Long.MIN_VALUE / 2

    fun reset() {
        seenOrder.clear()
        seenSet.clear()
        lastHeartSentMs = Long.MIN_VALUE / 2
        lastChatSentMs = Long.MIN_VALUE / 2
    }

    fun canSend(kind: InteractionKind, nowMs: Long): Boolean {
        val last = if (kind == InteractionKind.HEART) lastHeartSentMs else lastChatSentMs
        val cooldown = if (kind == InteractionKind.HEART) heartCooldownMs else chatCooldownMs
        if (nowMs - last < cooldown) {
            return false
        }
        if (kind == InteractionKind.HEART) {
            lastHeartSentMs = nowMs
        } else {
            lastChatSentMs = nowMs
        }
        return true
    }

    fun applyIncoming(
        current: InteractionState,
        event: RoomInteraction,
        nowMs: Long,
    ): InteractionState {
        if (event.id.isBlank() || seenSet.contains(event.id)) {
            return current.copy(droppedDuplicates = current.droppedDuplicates + 1)
        }

        if (seenOrder.size >= maxSeenIds) {
            val evicted = seenOrder.removeFirst()
            seenSet.remove(evicted)
        }
        seenOrder.addLast(event.id)
        seenSet.add(event.id)

        val pruned = current.messages.filter { nowMs - it.timestampMs <= messageTtlMs }
        return when (event.kind) {
            InteractionKind.HEART -> current.copy(
                heartCount = current.heartCount + 1,
                messages = pruned,
            )

            InteractionKind.CHAT -> {
                val cleanText = event.text.trim().take(MAX_CHAT_LENGTH)
                if (cleanText.isEmpty()) {
                    current.copy(messages = pruned)
                } else {
                    val updated = (pruned + event.copy(text = cleanText)).takeLast(maxMessages)
                    current.copy(messages = updated)
                }
            }
        }
    }

    companion object {
        const val MAX_CHAT_LENGTH = 120
    }
}
