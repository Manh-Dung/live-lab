package com.livelab.app.domain

enum class InteractionKind {
    CHAT,
    HEART,
}

enum class MessageDelivery {
    SENDING,
    SENT,
    FAILED,
}

data class RoomInteraction(
    val id: String,
    val kind: InteractionKind,
    val sender: String,
    val text: String = "",
    val timestampMs: Long,
    val sessionId: Long = 0L,
    val count: Int = 1,
    val delivery: MessageDelivery = MessageDelivery.SENT,
)

data class InteractionState(
    val heartCount: Int = 0,
    val messages: List<RoomInteraction> = emptyList(),
    val droppedDuplicates: Int = 0,
    val droppedInvalid: Int = 0,
    val droppedOverflow: Int = 0,
    val hasReconnectGap: Boolean = false,
)

/**
 * Pure interaction rules:
 * - Deduplicates events by (sessionId, sender, id) using a bounded FIFO window.
 * - Accumulates heart taps and throttles outbound flushes to a fixed 250 ms window.
 * - Rate-limits outbound chat, tracks delivery status for retry, and caps/expires messages.
 */
class InteractionPolicy(
    private val maxSeenIds: Int = 256,
    private val maxMessages: Int = 6,
    private val messageTtlMs: Long = 30_000L,
    private val heartCooldownMs: Long = HEART_WINDOW_MS,
    private val chatCooldownMs: Long = 500L,
) {
    private val seenOrder = ArrayDeque<String>(maxSeenIds)
    private val seenSet = HashSet<String>(maxSeenIds * 2)

    private var lastHeartSentMs = Long.MIN_VALUE / 2
    private var lastChatSentMs = Long.MIN_VALUE / 2
    private var pendingHeartDelta = 0

    fun reset() {
        seenOrder.clear()
        seenSet.clear()
        lastHeartSentMs = Long.MIN_VALUE / 2
        lastChatSentMs = Long.MIN_VALUE / 2
        pendingHeartDelta = 0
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

    fun recordHeartTap(): Int {
        pendingHeartDelta += 1
        return pendingHeartDelta
    }

    fun takePendingHearts(nowMs: Long): Int {
        if (pendingHeartDelta <= 0 || nowMs - lastHeartSentMs < heartCooldownMs) {
            return 0
        }
        val delta = pendingHeartDelta.coerceAtMost(MAX_HEART_DELTA)
        pendingHeartDelta -= delta
        lastHeartSentMs = nowMs
        return delta
    }

    fun pendingHeartCount(): Int = pendingHeartDelta

    fun applyIncoming(
        current: InteractionState,
        event: RoomInteraction,
        nowMs: Long,
        activeSessionId: Long = event.sessionId,
    ): InteractionState {
        val pruned = current.messages.filter { nowMs - it.timestampMs < messageTtlMs }
        if (
            event.id.isBlank() ||
            event.sender.isBlank() ||
            event.sessionId != activeSessionId ||
            event.count <= 0
        ) {
            return current.copy(
                messages = pruned,
                droppedInvalid = current.droppedInvalid + 1,
            )
        }

        val dedupKey = "${event.sessionId}\u0000${event.sender}\u0000${event.id}"
        if (seenSet.contains(dedupKey)) {
            return current.copy(
                messages = pruned,
                droppedDuplicates = current.droppedDuplicates + 1,
            )
        }

        if (seenOrder.size >= maxSeenIds) {
            val evicted = seenOrder.removeFirst()
            seenSet.remove(evicted)
        }
        seenOrder.addLast(dedupKey)
        seenSet.add(dedupKey)

        return when (event.kind) {
            InteractionKind.HEART -> current.copy(
                heartCount = current.heartCount + event.count.coerceIn(1, MAX_HEART_DELTA),
                messages = pruned,
            )

            InteractionKind.CHAT -> {
                val cleanText = event.text.trim().take(MAX_CHAT_LENGTH)
                if (cleanText.isEmpty()) {
                    current.copy(
                        messages = pruned,
                        droppedInvalid = current.droppedInvalid + 1,
                    )
                } else {
                    val updated = (pruned + event.copy(text = cleanText)).takeLast(maxMessages)
                    current.copy(messages = updated)
                }
            }
        }
    }

    fun pruneExpired(current: InteractionState, nowMs: Long): InteractionState {
        val pruned = current.messages.filter { nowMs - it.timestampMs < messageTtlMs }
        return if (pruned.size == current.messages.size) {
            current
        } else {
            current.copy(messages = pruned)
        }
    }

    fun nextExpiryDelayMs(current: InteractionState, nowMs: Long): Long? {
        val oldestTs = current.messages.minOfOrNull { it.timestampMs } ?: return null
        return (oldestTs + messageTtlMs - nowMs).coerceAtLeast(0L)
    }

    fun markDelivery(
        current: InteractionState,
        id: String,
        delivery: MessageDelivery,
    ): InteractionState {
        val updated = current.messages.map { msg ->
            if (msg.id == id) msg.copy(delivery = delivery) else msg
        }
        return current.copy(messages = updated)
    }

    companion object {
        const val PACKET_VERSION = 1
        const val MAX_CHAT_LENGTH = 120
        const val MAX_HEART_DELTA = 50
        const val HEART_WINDOW_MS = 250L
        const val CHAT_BATCH_MS = 100L
        const val MAX_CHAT_BATCH = 64
    }
}
