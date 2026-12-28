import Foundation

enum TransportStatus: Equatable {
    case live(audioMuted: Bool)
    case reconnecting
    case disconnected
    case missingTracks
}

@MainActor
protocol SessionAccess {
    func request(_ permission: MediaPermission) async -> Bool
    func has(_ permission: MediaPermission) -> Bool
}

@MainActor
protocol LiveSession: AnyObject {
    var onStatus: ((UUID, TransportStatus) -> Void)? { get set }
    var onInteractionData: ((UUID, Data, String) -> Void)? { get set }
    var onStatsUpdate: ((UUID, SessionStatsSnapshot) -> Void)? { get set }
    var onParticipantsUpdate: ((UUID, Int, Bool) -> Void)? { get set }

    func startPreview(id: UUID, facing: CameraFacing, source: SessionSource) async throws
    func connectAndPublish(id: UUID, credentials: SessionCredentials) async throws -> TransportStatus
    func connectAsViewer(id: UUID, credentials: SessionCredentials) async throws -> TransportStatus
    func switchCamera(id: UUID, facing: CameraFacing) async throws
    func setAudioMuted(id: UUID, muted: Bool) async throws
    func setGrayscaleIntensity(_ value: Double)
    func setFaceOverlayMode(_ mode: FaceOverlayMode)
    func setAudioMix(micGain: Double, musicGain: Double)
    func setPublishProfile(_ profile: PublishProfile)
    func sendInteraction(id: UUID, data: Data, reliable: Bool) async throws
    func interrupt(id: UUID) async
    func close(id: UUID) async
}
