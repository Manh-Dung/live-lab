import Foundation

@MainActor
final class LiveSessionCoordinator {
    private let access: any SessionAccess
    private let session: any LiveSession
    private var sessionID: UUID?
    private var operation: Task<Void, Never>?
    private var microphoneAuthorized = false

    var onStateChange: ((LiveSessionState) -> Void)?
    private(set) var state = LiveSessionState() {
        didSet { onStateChange?(state) }
    }

    init(access: any SessionAccess, session: any LiveSession) {
        self.access = access
        self.session = session
        session.onStatus = { [weak self] id, status in
            self?.handleTransportStatus(status, id: id)
        }
    }

    func startPreview(source: SessionSource = .device) {
        guard state.phase == .idle else { return }
        let id = UUID()
        let facing = state.facing
        sessionID = id
        state = LiveSessionState(phase: .preparing, facing: facing, source: source)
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

    func stop() {
        end()
    }

    func interrupt() {
        end(failure: .interrupted)
    }

    func checkPermissions() {
        guard state.source == .device else { return }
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

    private func end(failure: SessionFailure? = nil) {
        guard let id = sessionID else { return }
        sessionID = nil
        microphoneAuthorized = false
        let pending = operation
        operation = nil
        pending?.cancel()
        state.phase = .stopping
        state.failure = failure
        Task {
            await session.interrupt(id: id)
            await pending?.value
            await session.close(id: id)
            state = LiveSessionState(facing: state.facing, source: state.source, failure: failure)
        }
    }
}
