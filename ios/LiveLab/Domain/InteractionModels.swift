import Foundation

enum InteractionKind: String, Codable, Sendable, Equatable {
    case chat = "CHAT"
    case heart = "HEART"
}

enum MessageDelivery: Sendable, Equatable {
    case sending
    case sent
    case failed
}

struct RoomInteraction: Identifiable, Sendable, Equatable {
    let id: String
    let kind: InteractionKind
    let sender: String
    var text: String = ""
    let timestampMs: Int64
    let sessionId: UUID
    var count: Int = 1
    var delivery: MessageDelivery = .sent
}

struct InteractionState: Sendable, Equatable {
    var heartCount = 0
    var messages: [RoomInteraction] = []
    var droppedDuplicates = 0
    var droppedInvalid = 0
    var droppedOverflow = 0
    var hasReconnectGap = false
}

/// Pure interaction rules matching Android InteractionPolicy:
/// - Deduplicates by (sessionId, sender, id) with a bounded FIFO window.
/// - Accumulates heart taps and throttles outbound flushes to a fixed 250 ms window.
/// - Rate-limits chat, tracks delivery status for retry, and caps/expires messages.
final class InteractionPolicy {
    static let defaultMaxSeenIds = 256
    static let defaultMaxMessages = 6
    static let defaultMessageTtlMs: Int64 = 30_000
    static let heartWindowMs: Int64 = 250
    static let chatCooldownMs: Int64 = 500
    static let maxHeartDelta = 50
    static let maxTextLength = 120

    private let maxSeenIds: Int
    private let maxMessages: Int
    private let messageTtlMs: Int64
    private let heartCooldownMs: Int64
    private let chatCooldownMs: Int64

    private var seenOrder: [String] = []
    private var seenSet: Set<String> = []
    private var lastHeartSentMs: Int64 = .min / 2
    private var lastChatSentMs: Int64 = .min / 2
    private var pendingHeartDelta = 0

    init(
        maxSeenIds: Int = defaultMaxSeenIds,
        maxMessages: Int = defaultMaxMessages,
        messageTtlMs: Int64 = defaultMessageTtlMs,
        heartCooldownMs: Int64 = heartWindowMs,
        chatCooldownMs: Int64 = chatCooldownMs
    ) {
        self.maxSeenIds = maxSeenIds
        self.maxMessages = maxMessages
        self.messageTtlMs = messageTtlMs
        self.heartCooldownMs = heartCooldownMs
        self.chatCooldownMs = chatCooldownMs
    }

    func reset() {
        seenOrder.removeAll()
        seenSet.removeAll()
        lastHeartSentMs = .min / 2
        lastChatSentMs = .min / 2
        pendingHeartDelta = 0
    }

    func canSend(kind: InteractionKind, nowMs: Int64) -> Bool {
        let last = (kind == .heart) ? lastHeartSentMs : lastChatSentMs
        let cooldown = (kind == .heart) ? heartCooldownMs : chatCooldownMs
        guard nowMs &- last >= cooldown else { return false }
        if kind == .heart {
            lastHeartSentMs = nowMs
        } else {
            lastChatSentMs = nowMs
        }
        return true
    }

    func recordHeartTap() -> Int {
        pendingHeartDelta += 1
        return pendingHeartDelta
    }

    func takePendingHearts(nowMs: Int64) -> Int {
        guard pendingHeartDelta > 0, nowMs &- lastHeartSentMs >= heartCooldownMs else { return 0 }
        let delta = min(pendingHeartDelta, Self.maxHeartDelta)
        pendingHeartDelta -= delta
        lastHeartSentMs = nowMs
        return delta
    }

    func nextHeartFlushDelayMs(nowMs: Int64) -> Int64? {
        guard pendingHeartDelta > 0 else { return nil }
        let elapsed = nowMs &- lastHeartSentMs
        return max(0, heartCooldownMs - elapsed)
    }

    func pruneExpired(_ current: InteractionState, nowMs: Int64) -> InteractionState {
        var next = current
        next.messages = current.messages.filter { nowMs &- $0.timestampMs < messageTtlMs }
        return next
    }

    func nextExpiryDelayMs(_ current: InteractionState, nowMs: Int64) -> Int64? {
        guard let oldest = current.messages.map(\.timestampMs).min() else { return nil }
        return max(0, messageTtlMs - (nowMs &- oldest))
    }

    func applyIncoming(
        current: InteractionState,
        event: RoomInteraction,
        nowMs: Int64,
        activeSessionId: UUID
    ) -> InteractionState {
        var next = pruneExpired(current, nowMs: nowMs)
        let trimmedId = event.id.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedSender = event.sender.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedId.isEmpty,
              !trimmedSender.isEmpty,
              event.sessionId == activeSessionId,
              event.count > 0,
              event.count <= Self.maxHeartDelta
        else {
            next.droppedInvalid += 1
            return next
        }

        let dedupKey = "\(event.sessionId.uuidString)\u{0}\(trimmedSender)\u{0}\(trimmedId)"
        if seenSet.contains(dedupKey) {
            next.droppedDuplicates += 1
            return next
        }
        if seenOrder.count >= maxSeenIds {
            let removed = seenOrder.removeFirst()
            seenSet.remove(removed)
        }
        seenOrder.append(dedupKey)
        seenSet.insert(dedupKey)

        switch event.kind {
        case .heart:
            next.heartCount += event.count
        case .chat:
            var messages = next.messages
            if let existing = messages.firstIndex(where: { $0.id == trimmedId && $0.sender == trimmedSender }) {
                messages[existing] = event
            } else {
                messages.append(event)
                if messages.count > maxMessages {
                    messages.removeFirst(messages.count - maxMessages)
                }
            }
            next.messages = messages
        }
        return next
    }
}

enum InteractionWire {
    static let topic = "livelab-interaction"
    static let version = 1

    private struct Packet: Codable {
        let v: Int
        let id: String
        let kind: InteractionKind
        let text: String?
        let count: Int
    }

    static func encode(id: String, kind: InteractionKind, text: String = "", count: Int = 1) -> Data? {
        let boundedText = String(text.prefix(InteractionPolicy.maxTextLength))
        let packet = Packet(v: version, id: id, kind: kind, text: kind == .chat ? boundedText : nil, count: count)
        return try? JSONEncoder().encode(packet)
    }

    static func decode(data: Data, sender: String, sessionId: UUID, nowMs: Int64) -> RoomInteraction? {
        guard !sender.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              let packet = try? JSONDecoder().decode(Packet.self, from: data),
              packet.v == version,
              !packet.id.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              (1...InteractionPolicy.maxHeartDelta).contains(packet.count)
        else { return nil }

        let text = String((packet.text ?? "").prefix(InteractionPolicy.maxTextLength))
        return RoomInteraction(
            id: packet.id,
            kind: packet.kind,
            sender: sender,
            text: text,
            timestampMs: nowMs,
            sessionId: sessionId,
            count: packet.count,
            delivery: .sent
        )
    }
}
