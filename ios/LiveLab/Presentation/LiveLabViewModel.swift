import Observation

@MainActor
@Observable
final class LiveLabViewModel {
    private let coordinator: LiveSessionCoordinator
    private(set) var state: LiveSessionState
    private(set) var interactionState: InteractionState
    private(set) var stats: SessionStatsSnapshot

    init(coordinator: LiveSessionCoordinator) {
        self.coordinator = coordinator
        state = coordinator.state
        interactionState = coordinator.interactionState
        stats = coordinator.stats
        coordinator.onStateChange = { [weak self] state in
            self?.state = state
        }
        coordinator.onInteractionStateChange = { [weak self] interactionState in
            self?.interactionState = interactionState
        }
        coordinator.onStatsChange = { [weak self] stats in
            self?.stats = stats
        }
    }

    func setRole(_ role: SessionRole) { coordinator.setRole(role) }
    func setPublishProfile(_ profile: PublishProfile) { coordinator.setPublishProfile(profile) }
    func startPreview() { coordinator.startPreview() }
#if targetEnvironment(simulator)
    func startTestPreview() { coordinator.startPreview(source: .simulatorTest) }
#endif
    func switchCamera() { coordinator.switchCamera() }
    func toggleAudio() { coordinator.toggleAudio() }
    func setGrayscaleIntensity(_ value: Double) { coordinator.setGrayscaleIntensity(value) }
    func setFaceOverlayMode(_ mode: FaceOverlayMode) { coordinator.setFaceOverlayMode(mode) }
    func setAudioMix(micGain: Double, musicGain: Double) { coordinator.setAudioMix(micGain: micGain, musicGain: musicGain) }
    func tapHeart() { coordinator.tapHeart() }
    func sendChat(_ text: String) { coordinator.sendChat(text) }
    func retryChat(messageId: String) { coordinator.retryChat(messageId: messageId) }
    func stop() { coordinator.stop() }
    func interrupt() { coordinator.interrupt() }
    func checkPermissions() { coordinator.checkPermissions() }

    @discardableResult
    func publish(serverURL: String, token: String) -> Bool {
        coordinator.publish(serverURL: serverURL, token: token)
    }

    @discardableResult
    func joinAsViewer(serverURL: String, token: String) -> Bool {
        coordinator.joinAsViewer(serverURL: serverURL, token: token)
    }
}
