#if targetEnvironment(simulator)
import Foundation
import LiveKit
import Testing
@testable import LiveLab

@MainActor
@Suite(.serialized)
struct LiveKitLiveSessionTests {
    @Test(arguments: Step.allCases)
    func errorAtEachRoomStepClosesPreviewAndRoom(_ step: Step) async throws {
        let probe = RoomProbe()
        probe.failureStep = step
        let session = LiveKitLiveSession(roomOperations: probe.operations)
        let coordinator = LiveSessionCoordinator(access: NoDeviceAccess(), session: session)
        let initialAudioMode = AudioManager.shared.isManualRenderingMode
        var phases: [SessionPhase] = []
        coordinator.onStateChange = { phases.append($0.phase) }
        let track = try await startPublishing(coordinator, session: session)

        try await waitUntil { coordinator.state.phase == .idle }
        #expect(!phases.contains(.live))
        #expect(coordinator.state.failure == (step == .connect ? .connection : .publish))
        #expect(probe.steps == step.expectedPrefix)
        let room = try #require(probe.room)
        #expect(!probe.disconnected.isEmpty && probe.disconnected.allSatisfy { $0 === room })
        #expect(session.preview.track == nil)
        #expect(track.trackState == .stopped)
        #expect(AudioManager.shared.isManualRenderingMode == initialAudioMode)
    }

    @Test(arguments: Step.allCases)
    func stopAtEachRoomStepRejectsLateCompletion(_ step: Step) async throws {
        let probe = RoomProbe()
        probe.pausedStep = step
        defer { probe.resume() }
        let session = LiveKitLiveSession(roomOperations: probe.operations)
        let coordinator = LiveSessionCoordinator(access: NoDeviceAccess(), session: session)
        let track = try await startPublishing(coordinator, session: session)
        try await waitUntil { probe.pending != nil }

        coordinator.stop()
        try await waitUntil { !probe.disconnected.isEmpty }
        #expect(coordinator.state.phase == .stopping)
        #expect(session.preview.track == nil)
        #expect(track.trackState == .stopped)

        probe.resume()
        try await waitUntil { coordinator.state.phase == .idle }
        #expect(probe.steps == step.expectedPrefix)
        #expect(coordinator.state.failure == nil)
        coordinator.startPreview(source: .simulatorTest)
        try await waitUntil { coordinator.state.phase == .preview }
        #expect(session.preview.track !== track)
        coordinator.stop()
        try await waitUntil { coordinator.state.phase == .idle }
    }

    @Test func fiveOfflinePreviewsReleaseTheSDKTrack() async throws {
        let session = LiveKitLiveSession()
        let coordinator = LiveSessionCoordinator(access: NoDeviceAccess(), session: session)
        for _ in 0..<5 {
            coordinator.startPreview(source: .simulatorTest)
            try await waitUntil { coordinator.state.phase == .preview }
            let track = try #require(session.preview.track)
            #expect(track.trackState == .started)
            coordinator.interrupt()
            try await waitUntil { coordinator.state.phase == .idle }
            #expect(session.preview.track == nil)
            #expect(track.trackState == .stopped)
        }
    }

    @Test func quickReconnectCallbackIsForwardedForTheActiveRoom() async throws {
        let probe = RoomProbe()
        let session = LiveKitLiveSession(roomOperations: probe.operations)
        let id = UUID()
        try await session.startPreview(id: id, facing: .front, source: .simulatorTest)
        let credentials = try SessionCredentials(serverURL: "wss://example.test", token: "test")
        _ = try await session.connectAndPublish(id: id, credentials: credentials)
        let room = try #require(probe.room)
        var statuses: [TransportStatus] = []
        session.onStatus = { eventID, status in
            #expect(eventID == id)
            statuses.append(status)
        }

        session.room(room, didStartReconnectWithMode: .quick)
        try await waitUntil { statuses == [.reconnecting] }
        session.room(room, didCompleteReconnectWithMode: .quick)
        try await waitUntil { statuses == [.reconnecting, .disconnected] }
        await session.interrupt(id: id)
        await session.close(id: id)
    }

    private func startPublishing(
        _ coordinator: LiveSessionCoordinator,
        session: LiveKitLiveSession
    ) async throws -> LocalVideoTrack {
        coordinator.startPreview(source: .simulatorTest)
        try await waitUntil { coordinator.state.phase == .preview }
        let track = try #require(session.preview.track)
        try #require(coordinator.publish(serverURL: "wss://example.test", token: "test"))
        return track
    }

    enum Step: Int, CaseIterable {
        case connect
        case video
        case audio

        var expectedPrefix: [Self] {
            Array(Self.allCases.prefix(rawValue + 1))
        }
    }

    private struct NoDeviceAccess: SessionAccess {
        func request(_ permission: MediaPermission) async -> Bool {
            Issue.record("A simulator signal must not request device permissions")
            return false
        }

        func has(_ permission: MediaPermission) -> Bool { false }
    }

    @MainActor
    private final class RoomProbe {
        var steps: [Step] = []
        var failureStep: Step?
        var pausedStep: Step?
        var pending: CheckedContinuation<Void, Never>?
        var room: Room?
        var disconnected: [Room] = []

        var operations: LiveKitLiveSession.RoomOperations {
            .init(
                connect: { room, _ in
                    self.room = room
                    try await self.visit(.connect)
                },
                publishVideo: { _, _, _ in try await self.visit(.video) },
                publishAudio: { _, _ in try await self.visit(.audio) },
                disconnect: { self.disconnected.append($0) }
            )
        }

        func resume() {
            pending?.resume()
            pending = nil
        }

        private func visit(_ step: Step) async throws {
            steps.append(step)
            if failureStep == step { throw Failure.injected }
            if pausedStep == step { await withCheckedContinuation { pending = $0 } }
        }

        private enum Failure: Error { case injected }
    }
}
#endif
