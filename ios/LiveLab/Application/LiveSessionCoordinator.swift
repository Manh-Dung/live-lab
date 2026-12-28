import Foundation

@MainActor
final class LiveSessionCoordinator {
    private let access: any SessionAccess
    private let session: any LiveSession
    private let interactionPolicy = InteractionPolicy()
    private var sessionID: UUID?
    private var operation: Task<Void, Never>?
    private var heartFlushTask: Task<Void, Never>?
    private var expiryTask: Task<Void, Never>?
    private var microphoneAuthorized = false

    var onStateChange: ((LiveSessionState) -> Void)?
    var onInteractionStateChange: ((InteractionState) -> Void)?
    var onStatsChange: ((SessionStatsSnapshot) -> Void)?
    private(set) var state = LiveSessionState() {
        didSet { onStateChange?(state) }
    }
    private(set) var interactionState = InteractionState() {
        didSet { onInteractionStateChange?(interactionState) }
    }
    private(set) var stats = SessionStatsSnapshot() {
        didSet { onStatsChange?(stats) }
    }

    init(access: any SessionAccess, session: any LiveSession) {
        self.access = access
        self.session = session
        session.onStatus = { [weak self] id, status in
            self?.handleTransportStatus(status, id: id)
        }
        session.onInteractionData = { [weak self] id, data, sender in
            self?.handleIncomingInteraction(id: id, data: data, sender: sender)
        }
        session.onStatsUpdate = { [weak self] id, snapshot in
            guard let self, self.sessionID == id else { return }
            self.stats = snapshot
        }
        session.onParticipantsUpdate = { [weak self] id, count, hostConnected in
            guard let self, self.sessionID == id else { return }
            self.state.participantCount = count
            self.state.hostConnected = hostConnected
        }
    }

    func setRole(_ role: SessionRole) {
        guard state.phase == .idle else { return }
        state.role = role
        state.failure = nil
    }

    func setPublishProfile(_ profile: PublishProfile) {
        guard state.phase == .idle else { return }
        state.publishProfile = profile
        session.setPublishProfile(profile)
    }

    func startPreview(source: SessionSource = .device) {
        guard state.phase == .idle, state.role == .host else { return }
        let id = UUID()
        let facing = state.facing
        sessionID = id
        state = LiveSessionState(phase: .preparing, role: .host, facing: facing, source: source, publishProfile: state.publishProfile)
        perform(id: id, fallback: .preview) {
            if source == .device {
                let granted = await self.access.request(.camera)
                try self.checkActive(id)
                guard granted else { throw SessionFailure.cameraPermission }
            }
            try await self.session.startPreview(id: id, facing: facing, source: source)
            try self.checkActive(id)
            self.state.phase = .preview
        }
    }

    @discardableResult
    func publish(serverURL: String, token: String) -> Bool {
        guard state.phase == .preview, operation == nil, let id = sessionID else { return false }
        let credentials: SessionCredentials
        do {
            credentials = try SessionCredentials(serverURL: serverURL, token: token)
        } catch {
            state.failure = (error as? SessionFailure) ?? .invalidServerURL
            return false
        }

        state.phase = .connecting
        state.failure = nil
        let source = state.source
        perform(id: id, fallback: .publish) {
            if source == .device {
                let granted = await self.access.request(.microphone)
                try self.checkActive(id)
                guard granted else { throw SessionFailure.microphonePermission }
                guard self.access.has(.camera) else { throw SessionFailure.cameraPermission }
                self.microphoneAuthorized = true
            }
            let status = try await self.session.connectAndPublish(id: id, credentials: credentials)
            try self.checkActive(id)
            self.handleTransportStatus(status, id: id)
        }
        return true
    }

    @discardableResult
    func joinAsViewer(serverURL: String, token: String) -> Bool {
        guard state.phase == .idle, state.role == .viewer, operation == nil else { return false }
        let credentials: SessionCredentials
        do {
            credentials = try SessionCredentials(serverURL: serverURL, token: token)
        } catch {
            state.failure = (error as? SessionFailure) ?? .invalidServerURL
            return false
        }

        let id = UUID()
        sessionID = id
        state = LiveSessionState(phase: .connecting, role: .viewer, facing: state.facing, source: .device, publishProfile: state.publishProfile)
        perform(id: id, fallback: .connection) {
            let status = try await self.session.connectAsViewer(id: id, credentials: credentials)
            try self.checkActive(id)
            self.handleTransportStatus(status, id: id)
        }
        return true
    }

    func switchCamera() {
        guard state.canSwitchCamera, let id = sessionID else { return }
        let facing = state.facing.opposite
        state.controlInProgress = true
        perform(id: id, fallback: .cameraSwitch) {
            try await self.session.switchCamera(id: id, facing: facing)
            try self.checkActive(id)
            self.state.facing = facing
        }
    }

    func toggleAudio() {
        guard state.canToggleAudio, let id = sessionID else { return }
        let muted = !state.audioMuted
        state.controlInProgress = true
        perform(id: id, fallback: .microphoneControl) {
            try await self.session.setAudioMuted(id: id, muted: muted)
            try self.checkActive(id)
            self.state.audioMuted = muted
        }
    }

    func setGrayscaleIntensity(_ value: Double) {
        let clamped = min(max(value, 0), 1)
        state.grayscaleIntensity = clamped
        session.setGrayscaleIntensity(clamped)
    }

    func setFaceOverlayMode(_ mode: FaceOverlayMode) {
        state.faceOverlayMode = mode
        session.setFaceOverlayMode(mode)
    }

    func setAudioMix(micGain: Double, musicGain: Double) {
        let clampedMic = min(max(micGain, 0), 1)
        let clampedMusic = min(max(musicGain, 0), 1)
        state.micGain = clampedMic
        state.musicGain = clampedMusic
        session.setAudioMix(micGain: clampedMic, musicGain: clampedMusic)
    }

    func tapHeart() {
        guard state.phase == .live, let id = sessionID else { return }
        _ = interactionPolicy.recordHeartTap()
        interactionState.heartCount += 1
        scheduleHeartFlush(id: id)
    }

    func sendChat(_ text: String) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard state.phase == .live, !trimmed.isEmpty, let id = sessionID else { return }
        let now = Self.monotonicNowMs()
        guard interactionPolicy.canSend(kind: .chat, nowMs: now) else { return }
        let messageId = UUID().uuidString
        let bounded = String(trimmed.prefix(InteractionPolicy.maxTextLength))
        let message = RoomInteraction(
            id: messageId,
            kind: .chat,
            sender: "host",
            text: bounded,
            timestampMs: now,
            sessionId: id,
            count: 1,
            delivery: .sending
        )
        interactionState = interactionPolicy.applyIncoming(
            current: interactionState,
            event: message,
            nowMs: now,
            activeSessionId: id
        )
        scheduleExpiry(id: id)
        transmitChat(id: id, message: message)
    }

    func retryChat(messageId: String) {
        guard state.phase == .live, let id = sessionID,
              let index = interactionState.messages.firstIndex(where: { $0.id == messageId && $0.delivery == .failed })
        else { return }
        var retried = interactionState.messages[index]
        retried.delivery = .sending
        interactionState.messages[index] = retried
        transmitChat(id: id, message: retried)
    }

    func stop() {
        end()
    }

    func interrupt() {
        end(failure: .interrupted)
    }

    func checkPermissions() {
        guard state.role == .host, state.source == .device else { return }
        if [.preview, .connecting, .live, .reconnecting].contains(state.phase),
           !access.has(.camera) {
            end(failure: .cameraPermission)
            return
        }
        if microphoneAuthorized, !access.has(.microphone) {
            end(failure: .microphonePermission)
        }
    }

    private func perform(
        id: UUID,
        fallback: SessionFailure,
        work: @escaping @MainActor () async throws -> Void
    ) {
        operation = Task {
            do {
                try checkActive(id)
                try await work()
            } catch {
                if sessionID == id {
                    end(failure: (error as? SessionFailure) ?? fallback)
                }
            }
            guard sessionID == id else { return }
            operation = nil
            state.controlInProgress = false
        }
    }

    private func checkActive(_ id: UUID) throws {
        try Task.checkCancellation()
        guard sessionID == id else { throw CancellationError() }
    }

    private func handleTransportStatus(_ status: TransportStatus, id: UUID) {
        guard sessionID == id,
              [.connecting, .live, .reconnecting].contains(state.phase)
        else { return }

        switch status {
        case .live(let muted):
            state.audioMuted = muted
            state.phase = .live
        case .reconnecting:
            state.phase = .reconnecting
        case .disconnected:
            end(failure: .connectionLost)
        case .missingTracks:
            end(failure: state.phase == .connecting ? .publish : .missingTracksAfterReconnect)
        }
    }

    private func handleIncomingInteraction(id: UUID, data: Data, sender: String) {
        guard sessionID == id else { return }
        let now = Self.monotonicNowMs()
        guard let event = InteractionWire.decode(data: data, sender: sender, sessionId: id, nowMs: now) else {
            interactionState.droppedInvalid += 1
            return
        }
        interactionState = interactionPolicy.applyIncoming(
            current: interactionState,
            event: event,
            nowMs: now,
            activeSessionId: id
        )
        if event.kind == .chat {
            scheduleExpiry(id: id)
        }
    }

    private func transmitChat(id: UUID, message: RoomInteraction) {
        guard let payload = InteractionWire.encode(id: message.id, kind: .chat, text: message.text, count: 1) else { return }
        Task { [weak self] in
            guard let self else { return }
            let delivery: MessageDelivery
            do {
                try await self.session.sendInteraction(id: id, data: payload, reliable: true)
                delivery = .sent
            } catch {
                delivery = .failed
            }
            guard self.sessionID == id,
                  let idx = self.interactionState.messages.firstIndex(where: { $0.id == message.id })
            else { return }
            self.interactionState.messages[idx].delivery = delivery
        }
    }

    private func scheduleHeartFlush(id: UUID) {
        guard heartFlushTask == nil else { return }
        let now = Self.monotonicNowMs()
        if let delta = Optional(interactionPolicy.takePendingHearts(nowMs: now)), delta > 0 {
            sendHeartDelta(id: id, delta: delta)
        }
        guard let delayMs = interactionPolicy.nextHeartFlushDelayMs(nowMs: now) else { return }
        heartFlushTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(max(1, delayMs)))
            guard let self, !Task.isCancelled, self.sessionID == id else {
                self?.heartFlushTask = nil
                return
            }
            self.heartFlushTask = nil
            let delta = self.interactionPolicy.takePendingHearts(nowMs: Self.monotonicNowMs())
            if delta > 0 {
                self.sendHeartDelta(id: id, delta: delta)
            }
            if self.interactionPolicy.nextHeartFlushDelayMs(nowMs: Self.monotonicNowMs()) != nil {
                self.scheduleHeartFlush(id: id)
            }
        }
    }

    private func sendHeartDelta(id: UUID, delta: Int) {
        guard let payload = InteractionWire.encode(id: UUID().uuidString, kind: .heart, count: delta) else { return }
        Task { [weak self] in
            try? await self?.session.sendInteraction(id: id, data: payload, reliable: false)
        }
    }

    private func scheduleExpiry(id: UUID) {
        expiryTask?.cancel()
        expiryTask = nil
        let now = Self.monotonicNowMs()
        guard let delayMs = interactionPolicy.nextExpiryDelayMs(interactionState, nowMs: now) else { return }
        expiryTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(max(1, delayMs)))
            guard let self, !Task.isCancelled, self.sessionID == id else { return }
            self.interactionState = self.interactionPolicy.pruneExpired(
                self.interactionState,
                nowMs: Self.monotonicNowMs()
            )
            self.scheduleExpiry(id: id)
        }
    }

    private static func monotonicNowMs() -> Int64 {
        Int64(DispatchTime.now().uptimeNanoseconds / 1_000_000)
    }

    private func end(failure: SessionFailure? = nil) {
        guard let id = sessionID else { return }
        sessionID = nil
        microphoneAuthorized = false
        heartFlushTask?.cancel()
        heartFlushTask = nil
        expiryTask?.cancel()
        expiryTask = nil
        interactionPolicy.reset()
        interactionState = InteractionState()
        stats = SessionStatsSnapshot()
        let pending = operation
        operation = nil
        pending?.cancel()
        state.phase = .stopping
        state.failure = failure
        Task {
            await session.interrupt(id: id)
            await pending?.value
            await session.close(id: id)
            state = LiveSessionState(role: state.role, facing: state.facing, source: state.source, publishProfile: state.publishProfile, failure: failure)
        }
    }
}
