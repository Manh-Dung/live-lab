import SwiftUI
import UIKit

struct LiveLabScreen<Preview: View>: View {
    let model: LiveLabViewModel
    @ViewBuilder let preview: () -> Preview
    @Environment(\.openURL) private var openURL
    @State private var serverURL = ""
    @State private var token = ""
    @State private var chatDraft = ""
    @State private var showStats = false
    @FocusState private var editingCredentials: Bool

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    status
                    if model.state.source == .simulatorTest, model.state.phase != .idle {
                        Text("test.source")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    previewPanel
                    if let failure = model.state.failure {
                        Text(failure.message(for: model.state.source))
                            .font(.callout)
                            .foregroundStyle(.red)
                        if failure == .cameraPermission || failure == .microphonePermission {
                            Button("action.openSettings") {
                                if let url = URL(string: UIApplication.openSettingsURLString) {
                                    openURL(url)
                                }
                            }
                        }
                    }
                    controls
                }
                .padding()
                .frame(maxWidth: 540)
                .frame(maxWidth: .infinity)
            }
            .scrollDismissesKeyboard(.interactively)
            .navigationTitle("Live Lab")
        }
        .onChange(of: model.state.phase) { _, phase in
            if phase == .stopping {
                token = ""
                editingCredentials = false
            }
        }
    }

    private var status: some View {
        Label(
            model.state.phase.title,
            systemImage: model.state.phase == .live ? "dot.radiowaves.left.and.right" : "video"
        )
        .font(.headline)
        .foregroundStyle(model.state.phase == .live ? Color.red : Color.primary)
    }

    private var previewPanel: some View {
        Color.black
            .aspectRatio(3 / 4.0, contentMode: .fit)
            .overlay {
                preview()
                if model.state.phase == .idle || model.state.phase == .preparing {
                    Image(systemName: "video.slash")
                        .font(.system(size: 32))
                        .foregroundStyle(.white.opacity(0.75))
                }
            }
            .clipShape(.rect(cornerRadius: 16))
            .accessibilityLabel(Text(model.state.source == .simulatorTest ? "test.preview" : "camera.preview"))
    }

    @ViewBuilder
    private var controls: some View {
        switch model.state.phase {
        case .idle:
            Picker(
                "role.label",
                selection: Binding(
                    get: { model.state.role },
                    set: { model.setRole($0) }
                )
            ) {
                Text("role.host").tag(SessionRole.host)
                Text("role.viewer").tag(SessionRole.viewer)
            }
            .pickerStyle(.segmented)
            if model.state.role == .viewer {
                TextField("credentials.server", text: $serverURL)
                    .keyboardType(.URL)
                    .textContentType(.URL)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .focused($editingCredentials)
                    .textFieldStyle(.roundedBorder)
                SecureField("credentials.token", text: $token)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .focused($editingCredentials)
                    .textFieldStyle(.roundedBorder)
                primaryButton("action.joinViewer") {
                    if model.joinAsViewer(serverURL: serverURL, token: token) {
                        editingCredentials = false
                        token = ""
                    }
                }
            } else {
                publishProfileControls
#if targetEnvironment(simulator)
                primaryButton("action.testPreview", action: model.startTestPreview)
                Button("action.preview", action: model.startPreview)
#else
                primaryButton("action.preview", action: model.startPreview)
#endif
            }
        case .preparing, .connecting, .reconnecting:
            ProgressView()
                .accessibilityLabel(Text(model.state.phase.title))
            stopButton
        case .preview:
            TextField("credentials.server", text: $serverURL)
                .keyboardType(.URL)
                .textContentType(.URL)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .focused($editingCredentials)
                .textFieldStyle(.roundedBorder)
            SecureField("credentials.token", text: $token)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .focused($editingCredentials)
                .textFieldStyle(.roundedBorder)
            primaryButton("action.publish") {
                if model.publish(serverURL: serverURL, token: token) {
                    editingCredentials = false
                    token = ""
                }
            }
            .disabled(model.state.controlInProgress)
            if model.state.source == .device { switchCameraButton }
            grayscaleControl
            stopButton
        case .live:
            if model.state.role == .viewer {
                HStack {
                    Text(model.state.hostConnected ? "viewer.hostLive" : "viewer.waitingHost")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer()
                    Text("viewer.participants \(model.state.participantCount)")
                        .font(.subheadline.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            } else {
                HStack {
                    if model.state.source == .device {
                        switchCameraButton
                        Spacer()
                    }
                    Button(
                        audioAction,
                        systemImage: audioIcon,
                        action: model.toggleAudio
                    )
                    .disabled(!model.state.canToggleAudio)
                }
                grayscaleControl
            }
            interactionPanel
            statsSection
            stopButton
        case .stopping:
            ProgressView()
                .accessibilityLabel(Text("phase.stopping"))
        }
    }

    private var audioAction: LocalizedStringKey {
        if model.state.source == .simulatorTest {
            return model.state.audioMuted ? "action.unmuteTest" : "action.muteTest"
        }
        return model.state.audioMuted ? "action.unmute" : "action.mute"
    }

    private var audioIcon: String {
        if model.state.source == .simulatorTest {
            return model.state.audioMuted ? "speaker.slash" : "speaker.wave.2"
        }
        return model.state.audioMuted ? "mic.slash" : "mic"
    }

    private var grayscaleControl: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text("effect.grayscale")
                    .font(.subheadline)
                Spacer()
                Text(model.state.grayscaleIntensity, format: .percent.precision(.fractionLength(0)))
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
            Slider(
                value: Binding(
                    get: { model.state.grayscaleIntensity },
                    set: { model.setGrayscaleIntensity($0) }
                ),
                in: 0...1
            )
            .disabled(!model.state.canAdjustEffects)
            Picker(
                "effect.ar",
                selection: Binding(
                    get: { model.state.faceOverlayMode },
                    set: { model.setFaceOverlayMode($0) }
                )
            ) {
                Text("effect.ar.off").tag(FaceOverlayMode.off)
                Text("effect.ar.landmarks").tag(FaceOverlayMode.landmarks)
                Text("effect.ar.glasses").tag(FaceOverlayMode.glasses)
                Text("effect.ar.wristTrail").tag(FaceOverlayMode.wristTrail)
            }
            .pickerStyle(.segmented)
            .disabled(!model.state.canAdjustEffects)
            if model.state.source == .device && model.state.phase == .live {
                mixSlider(
                    title: "effect.micGain",
                    value: Binding(
                        get: { model.state.micGain },
                        set: { model.setAudioMix(micGain: $0, musicGain: model.state.musicGain) }
                    )
                )
                mixSlider(
                    title: "effect.musicGain",
                    value: Binding(
                        get: { model.state.musicGain },
                        set: { model.setAudioMix(micGain: model.state.micGain, musicGain: $0) }
                    )
                )
            }
        }
    }

    private func mixSlider(title: LocalizedStringKey, value: Binding<Double>) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text(title)
                    .font(.subheadline)
                Spacer()
                Text(value.wrappedValue, format: .percent.precision(.fractionLength(0)))
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
            Slider(value: value, in: 0...1)
        }
    }

    private var interactionPanel: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                TextField("interaction.placeholder", text: $chatDraft)
                    .textFieldStyle(.roundedBorder)
                Button("interaction.send") {
                    model.sendChat(chatDraft)
                    chatDraft = ""
                }
                .buttonStyle(.bordered)
                .disabled(chatDraft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                Button {
                    model.tapHeart()
                } label: {
                    Text(verbatim: "\(model.interactionState.heartCount)")
                    Image(systemName: "heart.fill")
                }
                .buttonStyle(.bordered)
                .accessibilityLabel(Text("interaction.heart"))
            }
            if !model.interactionState.messages.isEmpty {
                VStack(alignment: .leading, spacing: 4) {
                    ForEach(model.interactionState.messages) { msg in
                        HStack(spacing: 6) {
                            Text("\(msg.sender): \(msg.text)")
                                .font(.footnote)
                                .lineLimit(2)
                            Spacer()
                            if msg.delivery == .sending {
                                Text("interaction.sending")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            } else if msg.delivery == .failed {
                                Button("interaction.retry") {
                                    model.retryChat(messageId: msg.id)
                                }
                                .font(.caption2)
                            }
                        }
                    }
                }
            }
        }
    }

    private var publishProfileControls: some View {
        VStack(alignment: .leading, spacing: 6) {
            Picker(
                "profile.codec",
                selection: Binding(
                    get: { model.state.publishProfile.codec },
                    set: { codec in
                        var next = model.state.publishProfile
                        next.codec = codec
                        model.setPublishProfile(next)
                    }
                )
            ) {
                Text(verbatim: "VP8").tag(PublishCodec.vp8)
                Text(verbatim: "H.264").tag(PublishCodec.h264)
            }
            .pickerStyle(.segmented)
            HStack {
                Toggle("Simulcast", isOn: Binding(
                    get: { model.state.publishProfile.simulcast },
                    set: { on in
                        var next = model.state.publishProfile
                        next.simulcast = on
                        model.setPublishProfile(next)
                    }
                ))
                Toggle("Dynacast", isOn: Binding(
                    get: { model.state.publishProfile.dynacast },
                    set: { on in
                        var next = model.state.publishProfile
                        next.dynacast = on
                        model.setPublishProfile(next)
                    }
                ))
            }
            .font(.caption)
            Toggle("Adaptive Stream", isOn: Binding(
                get: { model.state.publishProfile.adaptiveStream },
                set: { on in
                    var next = model.state.publishProfile
                    next.adaptiveStream = on
                    model.setPublishProfile(next)
                }
            ))
            .font(.caption)
        }
    }

    private var statsSection: some View {
        VStack(alignment: .leading, spacing: 6) {
            Button(showStats ? "stats.hide" : "stats.show") {
                showStats.toggle()
            }
            .font(.subheadline)
            .buttonStyle(.bordered)
            if showStats {
                let s = model.stats
                VStack(alignment: .leading, spacing: 3) {
                    Text(verbatim: "\(s.source.rawValue) · \(s.thermalLevel.rawValue)")
                        .font(.caption.monospaced())
                        .foregroundStyle(s.thermalLevel == .normal ? Color.secondary : Color.orange)
                    statRow("stats.resolution", value: (s.width != nil && s.height != nil) ? "\(s.width!) × \(s.height!)" : "--")
                    statRow("stats.fps", value: s.fps.map { String(format: "%.1f FPS", $0) } ?? "--")
                    statRow("stats.bitrate", value: s.bitrateKbps.map { String(format: "%.0f kbps", $0) } ?? "--")
                    statRow("stats.jitter", value: s.jitterMs.map { String(format: "%.1f ms", $0) } ?? "--")
                    statRow("stats.rtt", value: s.rttMs.map { String(format: "%.1f ms", $0) } ?? "--")
                    statRow("stats.lost", value: s.packetsLost.map { "\($0)" } ?? "--")
                    statRow("stats.dropped", value: s.framesDropped.map { "\($0)" } ?? "--")
                    statRow("stats.codec", value: s.codec ?? "--")
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(.quaternary.opacity(0.5), in: .rect(cornerRadius: 10))
            }
        }
    }

    private func statRow(_ label: LocalizedStringKey, value: String) -> some View {
        HStack {
            Text(label)
                .font(.caption)
                .foregroundStyle(.secondary)
            Spacer()
            Text(verbatim: value)
                .font(.caption.monospacedDigit())
        }
    }

    private var switchCameraButton: some View {
        Button("action.switchCamera", systemImage: "arrow.triangle.2.circlepath.camera", action: model.switchCamera)
            .disabled(!model.state.canSwitchCamera)
    }

    private var stopButton: some View {
        Button("action.stop", role: .destructive) {
            token = ""
            model.stop()
        }
        .buttonStyle(.bordered)
    }

    private func primaryButton(_ title: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .frame(maxWidth: .infinity)
        }
        .buttonStyle(.borderedProminent)
        .controlSize(.large)
    }
}

private extension SessionPhase {
    var title: LocalizedStringKey {
        switch self {
        case .idle: "phase.idle"
        case .preparing: "phase.preparing"
        case .preview: "phase.preview"
        case .connecting: "phase.connecting"
        case .live: "phase.live"
        case .reconnecting: "phase.reconnecting"
        case .stopping: "phase.stopping"
        }
    }
}

private extension SessionFailure {
    func message(for source: SessionSource) -> LocalizedStringKey {
        switch self {
        case .invalidServerURL: "failure.invalidServerURL"
        case .missingToken: "failure.missingToken"
        case .cameraPermission: "failure.cameraPermission"
        case .microphonePermission: "failure.microphonePermission"
        case .preview: source == .simulatorTest ? "failure.testPreview" : "failure.preview"
        case .connection: "failure.connection"
        case .publish: source == .simulatorTest ? "failure.testPublish" : "failure.publish"
        case .missingTracksAfterReconnect: source == .simulatorTest ? "failure.testMissingTracksAfterReconnect" : "failure.missingTracksAfterReconnect"
        case .connectionLost: "failure.connectionLost"
        case .cameraSwitch: "failure.cameraSwitch"
        case .microphoneControl: "failure.microphoneControl"
        case .interrupted: "failure.interrupted"
        }
    }
}
