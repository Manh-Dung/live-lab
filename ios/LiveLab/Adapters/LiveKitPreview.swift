import LiveKit
import SwiftUI

@MainActor
@Observable
final class LiveKitPreviewSource {
    var track: (any VideoTrack)?
}

/// The renderer stays at the SDK boundary and exposes only a SwiftUI view to the screen.
struct LiveKitPreview: UIViewRepresentable {
    let track: (any VideoTrack)?

    func makeUIView(context: Context) -> VideoView {
        let view = VideoView()
        view.layoutMode = .fit
        view.mirrorMode = .auto
        return view
    }

    func updateUIView(_ view: VideoView, context: Context) {
        if view.track !== track {
            view.track = track
        }
    }

    static func dismantleUIView(_ view: VideoView, coordinator: ()) {
        view.track = nil
    }
}
