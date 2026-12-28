import Foundation

enum SessionPhase: Equatable {
    case idle
    case preparing
    case preview
    case connecting
    case live
    case reconnecting
    case stopping
}

enum CameraFacing: Equatable {
    case front
    case back

    var opposite: Self { self == .front ? .back : .front }
}

enum SessionSource: Equatable {
    case device
    case simulatorTest
}

enum SessionRole: String, CaseIterable, Equatable {
    case host
    case viewer
}

enum PublishCodec: String, CaseIterable, Equatable {
    case vp8
    case h264
}

struct PublishProfile: Equatable {
    var codec: PublishCodec = .vp8
    var simulcast = false
    var dynacast = false
    var adaptiveStream = false
}

enum FaceOverlayMode: String, CaseIterable, Equatable {
    case off
    case landmarks
    case glasses
    case wristTrail
}

enum MediaPermission {
    case camera
    case microphone
}

enum SessionFailure: Error, Equatable {
    case invalidServerURL
    case missingToken
    case cameraPermission
    case microphonePermission
    case preview
    case connection
    case publish
    case missingTracksAfterReconnect
    case connectionLost
    case cameraSwitch
    case microphoneControl
    case interrupted
}

struct SessionCredentials {
    let serverURL: URL
    let token: String

    init(serverURL: String, token: String) throws {
        let address = serverURL.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let components = URLComponents(string: address),
              components.scheme?.lowercased() == "wss",
              let host = components.host, !host.isEmpty,
              components.user == nil, components.password == nil,
              components.query == nil, components.fragment == nil,
              let url = components.url
        else {
            throw SessionFailure.invalidServerURL
        }

        let token = token.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !token.isEmpty else { throw SessionFailure.missingToken }
        self.serverURL = url
        self.token = token
    }
}

struct LiveSessionState: Equatable {
    var phase: SessionPhase = .idle
    var role: SessionRole = .host
    var facing: CameraFacing = .front
    var source: SessionSource = .device
    var audioMuted = false
    var grayscaleIntensity: Double = 0
    var faceOverlayMode: FaceOverlayMode = .off
    var micGain: Double = 1.0
    var musicGain: Double = 0.0
    var participantCount: Int = 0
    var hostConnected: Bool = false
    var publishProfile = PublishProfile()
    var controlInProgress = false
    var failure: SessionFailure?

    var canSwitchCamera: Bool {
        role == .host && source == .device && !controlInProgress && (phase == .preview || phase == .live)
    }

    var canToggleAudio: Bool {
        role == .host && !controlInProgress && phase == .live
    }

    var canAdjustEffects: Bool {
        role == .host && (phase == .preview || phase == .live)
    }
}
