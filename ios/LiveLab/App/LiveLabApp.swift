import AVFoundation
import SwiftUI

@main
@MainActor
struct LiveLabApp: App {
    private let session: LiveKitLiveSession
    @State private var model: LiveLabViewModel
    @Environment(\.scenePhase) private var scenePhase

    init() {
        let session = LiveKitLiveSession()
        self.session = session
        let coordinator = LiveSessionCoordinator(access: IOSSessionAccess(), session: session)
        _model = State(initialValue: LiveLabViewModel(coordinator: coordinator))
    }

    var body: some Scene {
        WindowGroup {
            LiveLabScreen(model: model) {
                LiveKitPreview(track: session.preview.track)
            }
            .onChange(of: scenePhase) { _, phase in
                if phase == .background {
                    model.interrupt()
                } else if phase == .active {
                    model.checkPermissions()
                }
            }
            .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.interruptionNotification)) { notification in
                if notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt ==
                    AVAudioSession.InterruptionType.began.rawValue {
                    model.interrupt()
                }
            }
        }
    }
}
