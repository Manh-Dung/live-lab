import AVFoundation

@MainActor
struct IOSSessionAccess: SessionAccess {
    func request(_ permission: MediaPermission) async -> Bool {
        switch permission {
        case .camera:
            switch AVCaptureDevice.authorizationStatus(for: .video) {
            case .authorized: return true
            case .notDetermined: return await AVCaptureDevice.requestAccess(for: .video)
            default: return false
            }
        case .microphone:
            switch AVAudioApplication.shared.recordPermission {
            case .granted: return true
            case .undetermined: return await AVAudioApplication.requestRecordPermission()
            default: return false
            }
        }
    }

    func has(_ permission: MediaPermission) -> Bool {
        switch permission {
        case .camera: AVCaptureDevice.authorizationStatus(for: .video) == .authorized
        case .microphone: AVAudioApplication.shared.recordPermission == .granted
        }
    }
}
