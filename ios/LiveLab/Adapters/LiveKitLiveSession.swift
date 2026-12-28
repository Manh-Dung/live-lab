import AVFoundation
import LiveKit

@MainActor
final class LiveKitLiveSession: NSObject, LiveSession, RoomDelegate {
    @MainActor
    struct RoomOperations {
        let connect: @MainActor (Room, SessionCredentials) async throws -> Void
        let publishVideo: @MainActor (Room, LocalVideoTrack, VideoPublishOptions) async throws -> Void
        let publishAudio: @MainActor (Room, LocalAudioTrack) async throws -> Void
        let disconnect: @MainActor (Room) async -> Void

        static let live = Self(
            connect: { room, credentials in
                try await room.connect(
                    url: credentials.serverURL.absoluteString,
                    token: credentials.token,
                    connectOptions: ConnectOptions(autoSubscribe: false)
                )
            },
            publishVideo: { room, track, options in
                _ = try await room.localParticipant.publish(videoTrack: track, options: options)
            },
            publishAudio: { room, track in
                _ = try await room.localParticipant.publish(audioTrack: track)
            },
            disconnect: { room in await room.disconnect() }
        )
    }

    private final class Attempt {
        let id: UUID
        var camera: LocalVideoTrack?
        var microphone: LocalAudioTrack?
        var room: Room?
        var published = false
        var interrupted = false
        var reconnecting = false
        var publicationIDs: PublicationIDs?
        var reconcileTask: Task<Void, Never>?
#if targetEnvironment(simulator)
        var testSignal: SimulatorTestSignal?
        var restoreManualAudioMode: Bool?
#endif

        init(id: UUID) {
            self.id = id
        }
    }

    private struct PublicationIDs: Equatable {
        let camera: Track.Sid
        let microphone: Track.Sid
    }

    private let roomOperations: RoomOperations
    private let videoProcessor = GrayscaleVideoProcessor()
    private let audioMixer = AudioMixerProcessor()
    private var attempt: Attempt?
    var onStatus: ((UUID, TransportStatus) -> Void)?
    var onInteractionData: ((UUID, Data, String) -> Void)?
    let preview = LiveKitPreviewSource()

    init(roomOperations: RoomOperations = .live) {
        self.roomOperations = roomOperations
        super.init()
    }

    func startPreview(id: UUID, facing: CameraFacing, source: SessionSource) async throws {
        precondition(attempt == nil)
        let attempt = Attempt(id: id)
        self.attempt = attempt
        let video: LocalVideoTrack
        switch source {
        case .device:
            let options = CameraCaptureOptions(position: facing.capturePosition, dimensions: .h720_169, fps: 30)
            video = await LocalVideoTrack.createCameraTrack(options: options)
        case .simulatorTest:
#if targetEnvironment(simulator)
            attempt.testSignal = try SimulatorTestSignal()
            video = await LocalVideoTrack.createBufferTrack(
                name: "simulator-pattern",
                source: .camera,
                options: BufferCaptureOptions(
                    dimensions: Dimensions(width: Int32(SimulatorTestSignal.width), height: Int32(SimulatorTestSignal.height)),
                    fps: SimulatorTestSignal.fps
                )
            )
#else
            throw SessionFailure.preview
#endif
        }
        try checkActive(attempt)
        video.processor = videoProcessor
        attempt.camera = video
        try await video.start()
        try checkActive(attempt)
#if targetEnvironment(simulator)
        if let signal = attempt.testSignal, let capturer = video.capturer as? BufferCapturer {
            try await signal.startVideo(capturer)
            try checkActive(attempt)
        }
#endif
        preview.track = video
    }

    func connectAndPublish(id: UUID, credentials: SessionCredentials) async throws -> TransportStatus {
        let attempt = try activeAttempt(id)
        guard let camera = attempt.camera else { throw SessionFailure.preview }
        let room = Room(delegate: self)
        attempt.room = room
        do {
            try await roomOperations.connect(room, credentials)
        } catch {
            throw SessionFailure.connection
        }
        try checkActive(attempt)

        let options = VideoPublishOptions(
            encoding: VideoEncoding(maxBitrate: 1_700_000, maxFps: 30),
            simulcast: false,
            preferredCodec: .vp8
        )
        try await roomOperations.publishVideo(room, camera, options)
        try checkActive(attempt)

        let microphone: LocalAudioTrack
#if targetEnvironment(simulator)
        if attempt.testSignal != nil {
            let audio = AudioManager.shared
            attempt.restoreManualAudioMode = audio.isManualRenderingMode
            try audio.setManualRenderingMode(true)
            microphone = await LocalAudioTrack.createTrack(
                name: "simulator-tone",
                options: AudioCaptureOptions(echoCancellation: false, autoGainControl: false, noiseSuppression: false)
            )
        } else {
            audioMixer.reset()
            AudioManager.shared.capturePostProcessingDelegate = audioMixer
            microphone = await LocalAudioTrack.createTrack()
        }
#else
        audioMixer.reset()
        AudioManager.shared.capturePostProcessingDelegate = audioMixer
        microphone = await LocalAudioTrack.createTrack()
#endif
        try checkActive(attempt)
        attempt.microphone = microphone
        try await roomOperations.publishAudio(room, microphone)
        try checkActive(attempt)

#if targetEnvironment(simulator)
        if let signal = attempt.testSignal {
            try await signal.startAudio()
            try checkActive(attempt)
        }
#endif
        attempt.published = true
        return transportStatus(room, attempt: attempt)
    }

    func switchCamera(id: UUID, facing: CameraFacing) async throws {
        let attempt = try activeAttempt(id)
        guard let capturer = attempt.camera?.capturer as? CameraCapturer,
              try await capturer.set(cameraPosition: facing.capturePosition),
              capturer.position == facing.capturePosition
        else { throw SessionFailure.cameraSwitch }
        try checkActive(attempt)
    }

    func setAudioMuted(id: UUID, muted: Bool) async throws {
        let attempt = try activeAttempt(id)
        guard let microphone = attempt.microphone else { throw SessionFailure.microphoneControl }
        if muted {
            try await microphone.mute()
        } else {
            try await microphone.unmute()
        }
        try checkActive(attempt)
        guard microphone.isMuted == muted else { throw SessionFailure.microphoneControl }
    }

    func setGrayscaleIntensity(_ value: Double) {
        videoProcessor.setIntensity(value)
    }

    func setFaceOverlayMode(_ mode: FaceOverlayMode) {
        videoProcessor.setFaceOverlayMode(mode)
    }

    func setAudioMix(micGain: Double, musicGain: Double) {
        audioMixer.setMix(micGain: micGain, musicGain: musicGain)
    }

    func sendInteraction(id: UUID, data: Data, reliable: Bool) async throws {
        let attempt = try activeAttempt(id)
        guard let room = attempt.room else { throw SessionFailure.connectionLost }
        try await room.localParticipant.publish(
            data: data,
            options: DataPublishOptions(topic: InteractionWire.topic, reliable: reliable)
        )
    }

    func interrupt(id: UUID) async {
        guard let attempt, attempt.id == id else { return }
        attempt.interrupted = true
        attempt.reconcileTask?.cancel()
        preview.track = nil
        attempt.room?.remove(delegate: self)
        await stopMedia(attempt)
    }

    func close(id: UUID) async {
        guard let attempt, attempt.id == id else { return }
        // A cancelled SDK call can finish after the first stop. Drain it before releasing this attempt.
        await stopMedia(attempt)
        // Capture can have started even if the SDK never marked the track as started.
        if let capturer = attempt.camera?.capturer, capturer.captureState == .started {
            _ = try? await capturer.stopCapture()
        }
#if targetEnvironment(simulator)
        if let previousMode = attempt.restoreManualAudioMode {
            try? AudioManager.shared.setManualRenderingMode(previousMode)
        }
#endif
        if AudioManager.shared.capturePostProcessingDelegate === audioMixer {
            AudioManager.shared.capturePostProcessingDelegate = nil
        }
        audioMixer.reset()
        videoProcessor.reset()
        self.attempt = nil
    }

    nonisolated func room(
        _ room: Room,
        didUpdateConnectionState _: ConnectionState,
        from _: ConnectionState
    ) {
        Task { @MainActor [weak self] in
            self?.reportStatus(for: room)
        }
    }

    nonisolated func room(_ room: Room, didStartReconnectWithMode _: ReconnectMode) {
        DispatchQueue.main.async { [weak self] in
            guard let self, let attempt = self.publishedAttempt(in: room) else { return }
            attempt.reconcileTask?.cancel()
            attempt.reconnecting = true
            self.onStatus?(attempt.id, .reconnecting)
        }
    }

    nonisolated func room(
        _ room: Room,
        participant: RemoteParticipant?,
        didReceiveData data: Data,
        forTopic topic: String,
        encryptionType _: EncryptionType
    ) {
        guard topic == InteractionWire.topic,
              let sender = participant?.identity?.stringValue,
              !sender.isEmpty
        else { return }
        DispatchQueue.main.async { [weak self] in
            guard let self, let attempt = self.publishedAttempt(in: room) else { return }
            self.onInteractionData?(attempt.id, data, sender)
        }
    }

    nonisolated func room(_ room: Room, didCompleteReconnectWithMode mode: ReconnectMode) {
        DispatchQueue.main.async { [weak self] in
            guard let self, let attempt = self.publishedAttempt(in: room) else { return }
            if mode == .full, room.connectionState == .connected {
                attempt.reconcileTask = Task { [weak self] in
                    await self?.reconcileFullReconnect(room, attempt: attempt)
                }
                return
            }
            attempt.reconnecting = false
            self.reportStatus(for: room)
        }
    }

    nonisolated func room(
        _ room: Room,
        participant _: LocalParticipant,
        didUnpublishTrack _: LocalTrackPublication
    ) {
        Task { @MainActor [weak self] in
            self?.reportStatus(for: room)
        }
    }

    private func activeAttempt(_ id: UUID) throws -> Attempt {
        guard let attempt, attempt.id == id else { throw CancellationError() }
        try checkActive(attempt)
        return attempt
    }

    private func checkActive(_ attempt: Attempt) throws {
        try Task.checkCancellation()
        guard self.attempt === attempt, !attempt.interrupted else { throw CancellationError() }
    }

    private func stopMedia(_ attempt: Attempt) async {
#if targetEnvironment(simulator)
        await attempt.testSignal?.stop()
#endif
        let camera = attempt.camera
        let microphone = attempt.microphone
        let room = attempt.room
        async let stopCamera: Void? = try? camera?.stop()
        async let stopMicrophone: Void = Self.stopMicrophone(microphone)
        _ = await (stopCamera, stopMicrophone)
        if let room {
            await roomOperations.disconnect(room)
        }
    }

    @concurrent
    private nonisolated static func stopMicrophone(_ microphone: LocalAudioTrack?) async {
        guard let microphone else { return }
        try? await microphone.mute()
        try? await microphone.stop()
        // In this SDK, stopping a LocalAudioTrack only tears down its frame watcher.
        try? AudioManager.shared.stopLocalRecording()
    }

    private func reportStatus(for room: Room) {
        guard let attempt = publishedAttempt(in: room) else { return }
        // Quick reconnect keeps Room.connectionState connected until recovery finishes.
        guard !attempt.reconnecting || room.connectionState != .connected else { return }
        onStatus?(attempt.id, transportStatus(room, attempt: attempt))
    }

    private func publishedAttempt(in room: Room) -> Attempt? {
        guard let attempt, attempt.room === room, attempt.published, !attempt.interrupted else { return nil }
        return attempt
    }

    private func reconcileFullReconnect(_ room: Room, attempt: Attempt) async {
        // LiveKit republishes in a detached task after the room is connected.
        // Publications left over from the old connection cannot confirm recovery.
        let previous = attempt.publicationIDs
        let clock = ContinuousClock()
        let deadline = clock.now.advanced(by: .seconds(2))
        repeat {
            guard !Task.isCancelled, publishedAttempt(in: room) === attempt else { return }
            guard room.connectionState == .connected else {
                reportStatus(for: room)
                return
            }
            if let ids = activePublications(in: room, attempt: attempt),
               ids.camera != previous?.camera, ids.microphone != previous?.microphone {
                attempt.reconcileTask = nil
                attempt.reconnecting = false
                reportStatus(for: room)
                return
            }
            do { try await clock.sleep(for: .milliseconds(100)) } catch { return }
        } while clock.now < deadline

        guard !Task.isCancelled, publishedAttempt(in: room) === attempt else { return }
        attempt.reconcileTask = nil
        attempt.reconnecting = false
        onStatus?(attempt.id, .missingTracks)
    }

    private func transportStatus(_ room: Room, attempt: Attempt) -> TransportStatus {
        switch room.connectionState {
        case .reconnecting:
            return .reconnecting
        case .connected:
            guard let microphone = attempt.microphone,
                  let ids = activePublications(in: room, attempt: attempt)
            else { return .missingTracks }
            attempt.publicationIDs = ids
            return .live(audioMuted: microphone.isMuted)
        default:
            return .disconnected
        }
    }

    private func activePublications(in room: Room, attempt: Attempt) -> PublicationIDs? {
        let publications = room.localParticipant.trackPublications.values
        let cameras = publications.filter { $0.source == .camera }
        let microphones = publications.filter { $0.source == .microphone }
        guard cameras.count == 1, microphones.count == 1,
              let camera = attempt.camera, let microphone = attempt.microphone,
              let cameraPublication = cameras.first, cameraPublication.track === camera,
              let microphonePublication = microphones.first, microphonePublication.track === microphone,
              camera.trackState == .started, !camera.isMuted,
              microphone.isMuted || microphone.trackState == .started
        else { return nil }
        return PublicationIDs(camera: cameraPublication.sid, microphone: microphonePublication.sid)
    }
}

private extension CameraFacing {
    var capturePosition: AVCaptureDevice.Position {
        self == .front ? .front : .back
    }
}
