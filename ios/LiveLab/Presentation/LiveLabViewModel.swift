import Observation

@MainActor
@Observable
final class LiveLabViewModel {
    private let coordinator: LiveSessionCoordinator
    private(set) var state: LiveSessionState

    init(coordinator: LiveSessionCoordinator) {
        self.coordinator = coordinator
        state = coordinator.state
        coordinator.onStateChange = { [weak self] state in
            self?.state = state
        }
    }

    func startPreview() { coordinator.startPreview() }
#if targetEnvironment(simulator)
    func startTestPreview() { coordinator.startPreview(source: .simulatorTest) }
#endif
    func switchCamera() { coordinator.switchCamera() }
    func toggleAudio() { coordinator.toggleAudio() }
    func setGrayscaleIntensity(_ value: Double) { coordinator.setGrayscaleIntensity(value) }
    func setFaceOverlayMode(_ mode: FaceOverlayMode) { coordinator.setFaceOverlayMode(mode) }
    func setAudioMix(micGain: Double, musicGain: Double) { coordinator.setAudioMix(micGain: micGain, musicGain: musicGain) }
    func stop() { coordinator.stop() }
    func interrupt() { coordinator.interrupt() }
    func checkPermissions() { coordinator.checkPermissions() }

    @discardableResult
    func publish(serverURL: String, token: String) -> Bool {
        coordinator.publish(serverURL: serverURL, token: token)
    }
}
