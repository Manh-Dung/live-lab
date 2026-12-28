#if targetEnvironment(simulator)
import CoreVideo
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

    @Test func grayscaleProcessorPassthroughAndDesaturation() throws {
        var buffer: CVPixelBuffer?
        let status = CVPixelBufferCreate(
            kCFAllocatorDefault,
            16,
            16,
            kCVPixelFormatType_32BGRA,
            [kCVPixelBufferIOSurfacePropertiesKey as String: [:] as [String: Any]] as CFDictionary,
            &buffer
        )
        try #require(status == kCVReturnSuccess)
        let input = try #require(buffer)
        CVPixelBufferLockBaseAddress(input, [])
        let base = try #require(CVPixelBufferGetBaseAddress(input)).assumingMemoryBound(to: UInt8.self)
        let stride = CVPixelBufferGetBytesPerRow(input)
        for y in 0..<16 {
            for x in 0..<16 {
                let p = y * stride + x * 4
                base[p] = 20       // B
                base[p + 1] = 40   // G
                base[p + 2] = 220  // R
                base[p + 3] = 255  // A
            }
        }
        CVPixelBufferUnlockBaseAddress(input, [])

        let processor = GrayscaleVideoProcessor()
        let frame = VideoFrame(
            dimensions: Dimensions(width: 16, height: 16),
            rotation: ._0,
            timeStampNs: 123,
            rtpTimestamp: 456,
            buffer: CVPixelVideoBuffer(pixelBuffer: input)
        )

        // Passthrough at 0.0 returns exact same backing pixel buffer
        let passthrough = try #require(processor.process(frame: frame))
        #expect(passthrough.toCVPixelBuffer() === input)

        // Full grayscale at 1.0 produces equal R/G/B channels within rounding tolerance
        processor.setIntensity(1.0)
        let gray = try #require(processor.process(frame: frame))
        let output = try #require(gray.toCVPixelBuffer())
        #expect(output !== input)
        #expect(gray.timeStampNs == 123)
        #expect(gray.rtpTimestamp == 456)
        CVPixelBufferLockBaseAddress(output, .readOnly)
        defer { CVPixelBufferUnlockBaseAddress(output, .readOnly) }
        let out = try #require(CVPixelBufferGetBaseAddress(output)).assumingMemoryBound(to: UInt8.self)
        let b = Int(out[0])
        let g = Int(out[1])
        let r = Int(out[2])
        #expect(abs(r - g) <= 2 && abs(g - b) <= 2)
        processor.reset()
    }

    @Test func faceOverlayFadeHoldsThenFadesToZero() {
        let detected: UInt64 = 1_000_000_000
        #expect(FaceOverlayAnalyzer.fadeAlpha(nowNs: detected, detectedAtNs: detected) == 1)
        #expect(FaceOverlayAnalyzer.fadeAlpha(nowNs: detected + 150_000_000, detectedAtNs: detected) == 1)
        let mid = FaceOverlayAnalyzer.fadeAlpha(nowNs: detected + 325_000_000, detectedAtNs: detected)
        #expect(abs(mid - 0.5) < 0.01)
        #expect(FaceOverlayAnalyzer.fadeAlpha(nowNs: detected + 500_000_000, detectedAtNs: detected) == 0)
        #expect(FaceOverlayAnalyzer.fadeAlpha(nowNs: detected + 900_000_000, detectedAtNs: detected) == 0)
    }

    @Test func wristTrailHistoryBreaksOnGapLossAndExpiry() {
        let history = WristTrailHistory()
        let base: UInt64 = 1_000_000_000

        history.append(left: CGPoint(x: 0.2, y: 0.2), right: CGPoint(x: 0.8, y: 0.2), timestampNs: base)
        history.append(left: CGPoint(x: 0.25, y: 0.25), right: CGPoint(x: 0.75, y: 0.25), timestampNs: base + 120_000_000)
        var snap = history.snapshot(nowNs: base + 150_000_000)
        #expect(snap.left.count == 2)
        #expect(snap.right.count == 2)

        // Gap > 260 ms resets trail so far positions do not connect
        history.append(left: CGPoint(x: 0.6, y: 0.6), right: nil, timestampNs: base + 500_000_000)
        snap = history.snapshot(nowNs: base + 510_000_000)
        #expect(snap.left.count == 1)
        #expect(snap.right.isEmpty)

        // Expiry > 900 ms clears old samples
        snap = history.snapshot(nowNs: base + 1_500_000_000)
        #expect(snap.isEmpty)
    }

    @Test func wristTrailKeepsSpatialIdentityWhenChiralityFlips() {
        let history = WristTrailHistory()
        let base: UInt64 = 1_000_000_000

        history.appendDetected([
            DetectedHand(point: CGPoint(x: 0.2, y: 0.5), confidence: 0.9, isLeftHint: true),
            DetectedHand(point: CGPoint(x: 0.8, y: 0.5), confidence: 0.9, isLeftHint: false),
        ], timestampNs: base)

        // Vision flips chirality hints on the next frame; nearest-neighbor must keep trails on the same hands.
        history.appendDetected([
            DetectedHand(point: CGPoint(x: 0.22, y: 0.51), confidence: 0.9, isLeftHint: false),
            DetectedHand(point: CGPoint(x: 0.78, y: 0.49), confidence: 0.9, isLeftHint: true),
        ], timestampNs: base + 100_000_000)

        let snap = history.snapshot(nowNs: base + 120_000_000)
        #expect(snap.left.count == 2)
        #expect(snap.right.count == 2)
        #expect(snap.left.last!.x < 0.3)
        #expect(snap.right.last!.x > 0.7)
    }

    @Test func audioMixAppliesToneOnlyToBand0AndScalesMicAcrossAllBands() {
        let loop = AudioMixMath.buildToneLoop(sampleRate: 48_000, durationSeconds: 0.1)
        let peak = loop.map(abs).max() ?? 0
        #expect(peak > 0.05 && peak < 0.5)

        var buffer = Array<Float>(repeating: 1000, count: 480)
        var cursor: Double = 0
        buffer.withUnsafeMutableBufferPointer { dst in
            loop.withUnsafeBufferPointer { src in
                AudioMixMath.mixPlanarChannel(
                    dst.baseAddress!,
                    frames: 480,
                    framesPerBand: 160,
                    toneLoop: src,
                    cursor: &cursor,
                    micGain: 0,
                    musicGain: 1
                )
            }
        }
        // Band 0 contains non-zero tone samples.
        let band0Energy = buffer[0..<160].map(abs).reduce(0, +)
        #expect(band0Energy > 1000)
        // Upper sub-bands only get micGain (0 -> silence).
        #expect(buffer[160..<480].allSatisfy { $0 == 0 })
    }

    private func startPublishing(
        _ coordinator: LiveSessionCoordinator,
        session: LiveKitLiveSession
    ) async throws -> LocalVideoTrack {
        coordinator.startPreview(source: .simulatorTest)
        try await waitUntil { coordinator.state.phase == .preview }
        let track = try #require(session.preview.track as? LocalVideoTrack)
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
                connectViewer: { room, _ in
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
