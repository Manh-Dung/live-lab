import Foundation
import Testing
@testable import LiveLab

@MainActor
struct LiveSessionCoordinatorTests {
    private let access = Access()
    private let transport = Transport()
    private let coordinator: LiveSessionCoordinator

    init() {
        coordinator = LiveSessionCoordinator(access: access, session: transport)
    }

    @Test func previewUsesOnlyCameraUntilPublish() async throws {
        coordinator.startPreview()
        coordinator.startPreview()
        try await waitUntil { coordinator.state.phase == .preview }
        #expect(access.requests == [.camera])
        #expect(transport.previewIDs.count == 1)
        #expect(transport.publishIDs.isEmpty)

        #expect(!coordinator.publish(serverURL: "ws://example.test", token: "host"))
        #expect(coordinator.state.failure == .invalidServerURL)
        #expect(coordinator.publish(serverURL: "wss://example.test", token: "host"))
        try await waitUntil { coordinator.state.phase == .live }
        #expect(access.requests == [.camera, .microphone])
        #expect(transport.publishIDs == transport.previewIDs)
        #expect(coordinator.state.failure == nil)
    }

    @Test func deniedMicrophoneStopsPreviewWithoutConnecting() async throws {
        access.microphoneGranted = false
        try await startPublishing()
        try await waitUntil { coordinator.state.phase == .idle }
        #expect(coordinator.state.failure == .microphonePermission)
        #expect(transport.publishIDs.isEmpty)
        #expect(transport.interruptedIDs == transport.previewIDs)
        #expect(transport.closedIDs == transport.previewIDs)
    }

    @Test func deniedCameraDoesNotOpenPreviewAndCanRetryAfterGrant() async throws {
        access.cameraGranted = false
        coordinator.startPreview()
        try await waitUntil { coordinator.state.phase == .idle }
        #expect(coordinator.state.failure == .cameraPermission)
        #expect(transport.previewIDs.isEmpty)
        #expect(transport.publishIDs.isEmpty)

        access.cameraGranted = true
        coordinator.checkPermissions()
        #expect(coordinator.state.phase == .idle)
        coordinator.startPreview()
        try await waitUntil { coordinator.state.phase == .preview }
        #expect(transport.previewIDs.count == 1)
    }

    @Test(arguments: [MediaPermission.camera, .microphone])
    func latePermissionGrantAfterStopDoesNotStartCapture(_ permission: MediaPermission) async throws {
        access.pausedPermission = permission
        defer { access.finishRequest() }
        switch permission {
        case .camera:
            access.cameraGranted = false
            coordinator.startPreview()
        case .microphone:
            access.microphoneGranted = false
            try await startPublishing()
        }
        try await waitUntil { access.pendingRequest != nil }
        coordinator.checkPermissions()
        #expect(coordinator.state.phase == (permission == .camera ? .preparing : .connecting))
        coordinator.stop()
        try await waitUntil { transport.interruptedIDs.count == 1 }
        access.cameraGranted = true
        access.microphoneGranted = true
        access.finishRequest()

        try await waitUntil { coordinator.state.phase == .idle }
        #expect(transport.previewIDs.count == (permission == .camera ? 0 : 1))
        #expect(transport.publishIDs.isEmpty)
        #expect(transport.closedIDs == transport.interruptedIDs)
    }

    @Test(arguments: [MediaPermission.camera, .microphone])
    func permissionRevokedDuringPublishStopsTheAttempt(_ permission: MediaPermission) async throws {
        transport.suspendPublish = true
        defer { transport.finishPublish() }
        try await startPublishing()
        try await waitUntil { transport.pendingPublish != nil }
        switch permission {
        case .camera: access.cameraGranted = false
        case .microphone: access.microphoneGranted = false
        }

        coordinator.checkPermissions()
        #expect(coordinator.state.phase == .stopping)
        try await waitUntil { transport.interruptedIDs == transport.publishIDs }
        transport.finishPublish()
        try await waitUntil { coordinator.state.phase == .idle }
        #expect(coordinator.state.failure == (permission == .camera ? .cameraPermission : .microphonePermission))
        #expect(transport.closedIDs == transport.publishIDs)
    }

    @Test func publicationFailureCleansUpTheAttempt() async throws {
        transport.publishStatus = .missingTracks
        try await startPublishing()
        try await waitUntil { coordinator.state.phase == .idle }
        #expect(coordinator.state.failure == .publish)
        #expect(transport.interruptedIDs == transport.publishIDs)
        #expect(transport.closedIDs == transport.publishIDs)
    }

    @Test func stopInterruptsInFlightPublishAndIgnoresLateEvents() async throws {
        transport.suspendPublish = true
        try await startPublishing()
        try await waitUntil { transport.pendingPublish != nil }
        let oldID = try #require(transport.publishIDs.last)
        #expect(coordinator.state.phase == .connecting)

        coordinator.stop()
        coordinator.stop()
        try await waitUntil { transport.interruptedIDs == [oldID] }
        #expect(coordinator.state.phase == .stopping)
        #expect(transport.closedIDs.isEmpty)
        coordinator.startPreview()
        transport.finishPublish()

        try await waitUntil { coordinator.state.phase == .idle }
        #expect(transport.closedIDs == [oldID])
        #expect(transport.previewIDs == [oldID])
        try await startPublishing()
        try await waitUntil { coordinator.state.phase == .live }
        transport.onStatus?(oldID, .disconnected)
        #expect(coordinator.state.phase == .live)
    }

    @Test func reconnectRestoresMuteAndEndsIfRequiredTracksAreMissing() async throws {
        try await startPublishing()
        try await waitUntil { coordinator.state.phase == .live }
        let id = try #require(transport.publishIDs.last)
        coordinator.toggleAudio()
        try await waitUntil { coordinator.state.audioMuted && !coordinator.state.controlInProgress }
        #expect(transport.muteCommands == [true])

        transport.onStatus?(id, .reconnecting)
        #expect(coordinator.state.phase == .reconnecting)
        #expect(!coordinator.state.canToggleAudio)
        transport.onStatus?(id, .live(audioMuted: true))
        #expect(coordinator.state.phase == .live)
        #expect(coordinator.state.audioMuted)

        transport.onStatus?(id, .missingTracks)
        try await waitUntil { coordinator.state.phase == .idle }
        #expect(coordinator.state.failure == .missingTracksAfterReconnect)
        #expect(transport.closedIDs == [id])
    }

    @Test func stopDuringReconnectIgnoresRecoveredTracks() async throws {
        try await startPublishing()
        try await waitUntil { coordinator.state.phase == .live }
        let id = try #require(transport.publishIDs.last)
        transport.onStatus?(id, .reconnecting)
        coordinator.stop()
        transport.onStatus?(id, .live(audioMuted: false))

        try await waitUntil { coordinator.state.phase == .idle }
        #expect(transport.closedIDs == [id])
        #expect(coordinator.state.failure == nil)
    }

    @Test func switchingBeforeAndAfterPublishReusesTheSession() async throws {
        coordinator.startPreview()
        try await waitUntil { coordinator.state.phase == .preview }
        coordinator.switchCamera()
        try await waitUntil { coordinator.state.facing == .back && !coordinator.state.controlInProgress }
        try #require(coordinator.publish(serverURL: "wss://example.test", token: "host"))
        try await waitUntil { coordinator.state.phase == .live }
        coordinator.switchCamera()
        try await waitUntil { coordinator.state.facing == .front && !coordinator.state.controlInProgress }

        let id = try #require(transport.previewIDs.first)
        #expect(transport.publishIDs == [id])
        #expect(transport.cameraChanges.map(\.id) == [id, id])
        #expect(transport.cameraChanges.map(\.facing) == [.back, .front])
    }

    @Test func interruptionStopsCaptureAndRequiresExplicitRestart() async throws {
        coordinator.startPreview()
        try await waitUntil { coordinator.state.phase == .preview }
        coordinator.interrupt()
        try await waitUntil { coordinator.state.phase == .idle }
        coordinator.checkPermissions()
        #expect(coordinator.state.phase == .idle)
        #expect(coordinator.state.failure == .interrupted)
        #expect(transport.closedIDs == transport.previewIDs)
    }

    @Test func simulatorSignalUsesSameSessionWithoutMediaPermissions() async throws {
        access.cameraGranted = false
        access.microphoneGranted = false
        coordinator.startPreview(source: .simulatorTest)
        try await waitUntil { coordinator.state.phase == .preview }
        #expect(transport.previewSources == [.simulatorTest])
        #expect(!coordinator.state.canSwitchCamera)
        #expect(coordinator.publish(serverURL: "wss://example.test", token: "host"))
        try await waitUntil { coordinator.state.phase == .live }
        coordinator.checkPermissions()
        #expect(coordinator.state.phase == .live)
        #expect(access.requests.isEmpty)
        coordinator.stop()
        try await waitUntil { coordinator.state.phase == .idle }
        #expect(transport.closedIDs == transport.previewIDs)
    }

    @Test func grayscaleIntensityClampsAndForwardsToSession() {
        coordinator.setGrayscaleIntensity(-0.5)
        #expect(coordinator.state.grayscaleIntensity == 0)
        coordinator.setGrayscaleIntensity(0.6)
        #expect(coordinator.state.grayscaleIntensity == 0.6)
        coordinator.setGrayscaleIntensity(1.5)
        #expect(coordinator.state.grayscaleIntensity == 1)
        #expect(transport.grayscaleValues == [0, 0.6, 1])
    }

    @Test func faceOverlayModeUpdatesStateAndForwardsToSession() {
        coordinator.setFaceOverlayMode(.landmarks)
        #expect(coordinator.state.faceOverlayMode == .landmarks)
        coordinator.setFaceOverlayMode(.glasses)
        #expect(coordinator.state.faceOverlayMode == .glasses)
        coordinator.setFaceOverlayMode(.off)
        #expect(coordinator.state.faceOverlayMode == .off)
        #expect(transport.faceModes == [.landmarks, .glasses, .off])
    }

    @Test func audioMixClampsAndForwardsToSession() {
        coordinator.setAudioMix(micGain: -0.2, musicGain: 1.5)
        #expect(coordinator.state.micGain == 0)
        #expect(coordinator.state.musicGain == 1)
        coordinator.setAudioMix(micGain: 0.4, musicGain: 0.7)
        #expect(coordinator.state.micGain == 0.4)
        #expect(coordinator.state.musicGain == 0.7)
        #expect(transport.audioMixes.count == 2)
        #expect(transport.audioMixes[0].mic == 0 && transport.audioMixes[0].music == 1)
        #expect(transport.audioMixes[1].mic == 0.4 && transport.audioMixes[1].music == 0.7)
    }

    @Test func interactionPolicyDeduplicatesCapsAndExpiresSilently() {
        let policy = InteractionPolicy(maxSeenIds: 256, maxMessages: 6, messageTtlMs: 30_000)
        let sid = UUID()
        var state = InteractionState()

        let heart = RoomInteraction(id: "h1", kind: .heart, sender: "viewer", timestampMs: 1_000, sessionId: sid, count: 3)
        state = policy.applyIncoming(current: state, event: heart, nowMs: 1_000, activeSessionId: sid)
        state = policy.applyIncoming(current: state, event: heart, nowMs: 1_010, activeSessionId: sid)
        #expect(state.heartCount == 3)
        #expect(state.droppedDuplicates == 1)

        // Different sender with same id must count separately.
        let heart2 = RoomInteraction(id: "h1", kind: .heart, sender: "viewer2", timestampMs: 1_020, sessionId: sid, count: 2)
        state = policy.applyIncoming(current: state, event: heart2, nowMs: 1_020, activeSessionId: sid)
        #expect(state.heartCount == 5)

        // Cap at 6 visible chat messages and expire after 30 s.
        for i in 0..<8 {
            let msg = RoomInteraction(id: "m\(i)", kind: .chat, sender: "viewer", text: "msg \(i)", timestampMs: Int64(2_000 + i), sessionId: sid)
            state = policy.applyIncoming(current: state, event: msg, nowMs: Int64(2_000 + i), activeSessionId: sid)
        }
        #expect(state.messages.count == 6)
        #expect(state.messages.first?.id == "m2")
        state = policy.pruneExpired(state, nowMs: 33_000)
        #expect(state.messages.isEmpty)
    }

    @Test func interactionPolicyThrottlesTwentyHeartTapsPerSecond() {
        let policy = InteractionPolicy(heartCooldownMs: 250)
        for _ in 0..<20 {
            _ = policy.recordHeartTap()
        }
        var flushed = 0
        var total = 0
        for t in stride(from: Int64(0), to: 1_000, by: 50) {
            let delta = policy.takePendingHearts(nowMs: t)
            if delta > 0 {
                flushed += 1
                total += delta
            }
        }
        #expect(flushed <= 4)
        #expect(total == 20)
    }

    @Test func interactionWireValidatesVersionSenderAndCount() throws {
        let sid = UUID()
        let encoded = try #require(InteractionWire.encode(id: "c1", kind: .chat, text: "hello", count: 1))
        #expect(InteractionWire.decode(data: encoded, sender: "", sessionId: sid, nowMs: 10) == nil)
        let decoded = try #require(InteractionWire.decode(data: encoded, sender: "viewer-a", sessionId: sid, nowMs: 10))
        #expect(decoded.sender == "viewer-a")
        #expect(decoded.text == "hello")
        let badCount = try #require(InteractionWire.encode(id: "h1", kind: .heart, count: 999))
        #expect(InteractionWire.decode(data: badCount, sender: "viewer-a", sessionId: sid, nowMs: 10) == nil)
    }

    @Test func thermalPolicyDowngradesImmediatelyAndHoldsBeforeRecovery() {
        let policy = ThermalPolicy(recoveryHoldMs: 10_000)

        var plan = policy.evaluate(thermalStateRawValue: 0, nowMs: 0)
        #expect(plan.level == .normal && plan.allowDecorativeAi)

        // Immediate downgrade on serious (2) -> moderate.
        plan = policy.evaluate(thermalStateRawValue: 2, nowMs: 1_000)
        #expect(plan.level == .moderate && plan.faceAiIntervalNs == 250_000_000)

        // Immediate downgrade on critical (3) -> severe (disables decorative AI).
        plan = policy.evaluate(thermalStateRawValue: 3, nowMs: 2_000)
        #expect(plan.level == .severe && !plan.allowDecorativeAi)

        // Cool down starts 10 s hold timer without jumping back early.
        plan = policy.evaluate(thermalStateRawValue: 0, nowMs: 3_000)
        #expect(plan.level == .severe)
        #expect(policy.pendingRecoveryDelayMs(nowMs: 3_000) == 10_000)
        plan = policy.evaluate(thermalStateRawValue: 0, nowMs: 12_999)
        #expect(plan.level == .severe)
        #expect(policy.pendingRecoveryDelayMs(nowMs: 12_999) == 1)

        // Re-heating cancels pending recovery.
        plan = policy.evaluate(thermalStateRawValue: 3, nowMs: 12_500)
        #expect(plan.level == .severe)
        #expect(policy.pendingRecoveryDelayMs(nowMs: 12_500) == nil)

        // Sustained cool for full 10 s recovers to normal.
        _ = policy.evaluate(thermalStateRawValue: 0, nowMs: 13_000)
        plan = policy.evaluate(thermalStateRawValue: 0, nowMs: 23_000)
        #expect(plan.level == .normal && plan.allowDecorativeAi)
        #expect(policy.pendingRecoveryDelayMs(nowMs: 23_000) == nil)
    }

    @Test func sessionStatsBitrateHandlesResetAndMissingValues() {
        let kbps = SessionStatsSnapshot.computeBitrateKbps(
            bytesSent: 250_000,
            timestampMs: 2_000,
            prevBytesSent: 50_000,
            prevTimestampMs: 1_000
        )
        #expect(kbps == 1_600.0)
        // Counter decrease or non-positive dt returns nil instead of bogus negative/zero bitrate.
        #expect(SessionStatsSnapshot.computeBitrateKbps(bytesSent: 100, timestampMs: 3_000, prevBytesSent: 500, prevTimestampMs: 2_000) == nil)
        #expect(SessionStatsSnapshot.computeBitrateKbps(bytesSent: 500, timestampMs: 2_000, prevBytesSent: 100, prevTimestampMs: 2_000) == nil)
    }

    @Test func viewerJoinsWithoutRequestingMediaPermissions() async throws {
        access.cameraGranted = false
        access.microphoneGranted = false
        coordinator.setRole(.viewer)
        #expect(coordinator.state.role == .viewer)

        #expect(coordinator.joinAsViewer(serverURL: "wss://example.test", token: "viewer-token"))
        try await waitUntil { coordinator.state.phase == .live }
        #expect(access.requests.isEmpty)
        #expect(transport.viewerJoinIDs.count == 1)
        #expect(transport.previewIDs.isEmpty)
        #expect(!coordinator.state.canSwitchCamera)
        #expect(!coordinator.state.canToggleAudio)
        #expect(!coordinator.state.canAdjustEffects)

        // Revoked permissions must not stop a viewer session.
        coordinator.checkPermissions()
        #expect(coordinator.state.phase == .live)

        // Role cannot change while active.
        coordinator.setRole(.host)
        #expect(coordinator.state.role == .viewer)

        coordinator.stop()
        try await waitUntil { coordinator.state.phase == .idle }
        #expect(coordinator.state.role == .viewer)
        #expect(transport.closedIDs == transport.viewerJoinIDs)
    }

    @Test func publishProfileUpdatesInIdleAndLocksWhileActive() async throws {
        var custom = PublishProfile(codec: .h264, simulcast: true, dynacast: true, adaptiveStream: true)
        coordinator.setPublishProfile(custom)
        #expect(coordinator.state.publishProfile == custom)
        #expect(transport.publishProfiles == [custom])

        coordinator.startPreview()
        try await waitUntil { coordinator.state.phase == .preview }
        #expect(coordinator.state.publishProfile == custom)

        // Cannot change profile mid-session.
        custom.codec = .vp8
        coordinator.setPublishProfile(custom)
        #expect(coordinator.state.publishProfile.codec == .h264)
        #expect(transport.publishProfiles.count == 1)

        coordinator.stop()
        try await waitUntil { coordinator.state.phase == .idle }
        #expect(coordinator.state.publishProfile.codec == .h264)
    }

    private func startPublishing() async throws {
        coordinator.startPreview()
        try await waitUntil { coordinator.state.phase == .preview }
        #expect(coordinator.publish(serverURL: "wss://example.test", token: "host"))
    }

    private final class Access: SessionAccess {
        var requests: [MediaPermission] = []
        var cameraGranted = true
        var microphoneGranted = true
        var pausedPermission: MediaPermission?
        var pendingRequest: CheckedContinuation<Void, Never>?

        func request(_ permission: MediaPermission) async -> Bool {
            requests.append(permission)
            if pausedPermission == permission {
                await withCheckedContinuation { pendingRequest = $0 }
            }
            return has(permission)
        }

        func finishRequest() {
            pendingRequest?.resume()
            pendingRequest = nil
        }

        func has(_ permission: MediaPermission) -> Bool {
            permission == .camera ? cameraGranted : microphoneGranted
        }
    }

    private final class Transport: LiveSession {
        var onStatus: ((UUID, TransportStatus) -> Void)?
        var onInteractionData: ((UUID, Data, String) -> Void)?
        var onStatsUpdate: ((UUID, SessionStatsSnapshot) -> Void)?
        var onParticipantsUpdate: ((UUID, Int, Bool) -> Void)?
        var previewIDs: [UUID] = []
        var previewSources: [SessionSource] = []
        var publishIDs: [UUID] = []
        var viewerJoinIDs: [UUID] = []
        var interruptedIDs: [UUID] = []
        var closedIDs: [UUID] = []
        var muteCommands: [Bool] = []
        var grayscaleValues: [Double] = []
        var faceModes: [FaceOverlayMode] = []
        var audioMixes: [(mic: Double, music: Double)] = []
        var publishProfiles: [PublishProfile] = []
        var sentInteractions: [(data: Data, reliable: Bool)] = []
        var cameraChanges: [(id: UUID, facing: CameraFacing)] = []
        var publishStatus: TransportStatus = .live(audioMuted: false)
        var suspendPublish = false
        var pendingPublish: CheckedContinuation<Void, Never>?

        func startPreview(id: UUID, facing: CameraFacing, source: SessionSource) async throws {
            previewIDs.append(id)
            previewSources.append(source)
        }

        func connectAndPublish(id: UUID, credentials: SessionCredentials) async throws -> TransportStatus {
            publishIDs.append(id)
            if suspendPublish {
                await withCheckedContinuation { pendingPublish = $0 }
            }
            return publishStatus
        }

        func finishPublish() {
            suspendPublish = false
            pendingPublish?.resume()
            pendingPublish = nil
        }

        func connectAsViewer(id: UUID, credentials: SessionCredentials) async throws -> TransportStatus {
            viewerJoinIDs.append(id)
            return .live(audioMuted: false)
        }

        func switchCamera(id: UUID, facing: CameraFacing) async throws { cameraChanges.append((id, facing)) }
        func setAudioMuted(id: UUID, muted: Bool) async throws { muteCommands.append(muted) }
        func setGrayscaleIntensity(_ value: Double) { grayscaleValues.append(value) }
        func setFaceOverlayMode(_ mode: FaceOverlayMode) { faceModes.append(mode) }
        func setAudioMix(micGain: Double, musicGain: Double) { audioMixes.append((micGain, musicGain)) }
        func setPublishProfile(_ profile: PublishProfile) { publishProfiles.append(profile) }
        func sendInteraction(id: UUID, data: Data, reliable: Bool) async throws { sentInteractions.append((data, reliable)) }
        func interrupt(id: UUID) async { interruptedIDs.append(id) }
        func close(id: UUID) async { closedIDs.append(id) }
    }
}

@MainActor
func waitUntil(_ condition: () -> Bool, sourceLocation: SourceLocation = #_sourceLocation) async throws {
    let clock = ContinuousClock()
    let deadline = clock.now.advanced(by: .seconds(2))
    while !condition(), clock.now < deadline {
        try await clock.sleep(for: .milliseconds(5))
    }
    try #require(condition(), "Timed out waiting for the session", sourceLocation: sourceLocation)
}
