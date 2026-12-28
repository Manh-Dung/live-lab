# Live Lab for iOS

SwiftUI app for iPhone targeting iOS 17+. Uses LiveKit Swift `2.21.0` via Swift Package Manager and builds with Xcode 27.1.

## Structure

- `LiveLab/Domain`: session state, roles, policies, and error types.
- `LiveLab/Application`: sequential session coordinator and external contracts (`SessionAccess`, `LiveSession`).
- `LiveLab/Adapters`: LiveKit integration, media processors (Core Image, Apple Vision, audio mixer, `RustMotionFilter`), OS permissions, and renderer.
- `LiveLab/Presentation`: SwiftUI UI and view model.
- `LiveLab/App`: composition root and app lifecycle forwarding.
- `LiveLab/Resources`: localization catalogs.
- `LiveLabTests`: unit and integration tests using fake adapters and `MotionCore.xcframework`.

## Running iPhone Host -> Mac Viewer

1. Open [LiveLab.xcodeproj](LiveLab.xcodeproj) in Xcode, pick your signing team in **Signing & Capabilities**, select a physical iPhone, and run the **LiveLab** scheme. Change the bundle identifier if `com.livelab.app` is unavailable for your team.
2. Check your LiveKit Cloud quota before testing. Use the [Development Token Server](https://docs.livekit.io/frontends/build/authentication/development-token-server/) for closed testing to mint a `wss://` URL and two short-lived tokens for the same room with distinct identities.
3. On Mac, open [LiveKit Meet](https://meet.livekit.io/), choose **Custom**, enter the URL and viewer token, and keep Mac camera/mic muted.
4. On iPhone, start camera preview, paste the URL and publisher token, tap **Start**, and verify audio/video on Mac.
5. Disable Development Token Server right after testing.

Tokens are kept only in memory for the active connection and are never written to Git, logs, or docs.

## Simulator Signal Test

1. Run the **LiveLab** scheme on iOS Simulator and tap the test signal preview button to stream a moving white square (`320x480 @ 15 FPS`) plus an `880 Hz` periodic beep.
2. Use the same LiveKit Cloud room setup above to verify transport without physical camera or microphone permissions.

## Stage 3–10F Summary on iPhone 11 (`iOS 18.5`)

| Stage | Status | Notes |
|---|---|---|
| Stage 3 (`e82232a`) | Verified | `GrayscaleVideoProcessor` (`CIContext` + `CIColorControls` + `CVPixelBufferPool`, zero-copy passthrough at `0%`). `0%` `p50=0.000 ms`, `100%` `p50=1.544 ms` / `p95=2.041 ms` (`-O`). |
| Stage 4 (`193b997`) | Integrated & benchmarked | `MotionCore.xcframework` (`ios-arm64` + `ios-arm64_x86_64-simulator`, C ABI `livelab_motion_smooth_batch`) wired into `PoseTrailAnalyzer`. On iPhone 11 (`maxErr=0.0`, `mismatchFlags=0`): Swift `-O` vs Rust `n=64` `p50 1.33 vs 1.88 us`, `n=1024` `p50 18.83 vs 21.38 us`. Kept for shared algorithm parity with Android. |
| Stage 5 (`e2fd594`) | Verified | Apple Vision `VNDetectFaceLandmarksRequest` (`0 MB` external model, `<= 256 px`), landmarks and tilted virtual glasses (`150 ms` hold / `350 ms` fade). Downscale `p50=0.521 ms`, Vision detect `p50=6.431 ms` (`-O`, empty synthetic frame). |
| Stage 6 (`bc45599`) | Verified | Apple Vision `VNDetectHumanHandPoseRequest` (`<= 384 px`, `33 ms`), fixed portrait-rotated sensor axis (`._90` / `._270`) + nearest-neighbor continuity. 60 s live waving test: `29.99 FPS` avg, `1687.4 kbps`, `dropped=0`, `lost=0`, `freezes=0`. |
| Stage 7 (`bb61be3`) | Verified | `AudioMixerProcessor` (`AudioCustomProcessingDelegate`, planar sub-band `band 0`, fractional `Double` step). Live Mac FFT: muted `rms=0.00012–0.00030`, tone `~80%` `rms=0.0487–0.0612`, `peak=0.237–0.346`. |
| Stages 8 / 10D (`2218a73`) | Verified | `InteractionPolicy` + `InteractionWire` (`v=1`, topic `livelab-interaction`, FIFO `256`, `250 ms` throttle, `500 ms` chat cooldown, `30 s` TTL). Verified two-way live over Cloud. |
| Stages 9 / 10G (`b2fc523`) | Verified | `ThermalPolicy` (`ProcessInfo.thermalStateDidChangeNotification`, `10 s` hysteresis), `StatsPanel` (`nil` -> `--`), `reportStatistics: true`. 30-min soak (`10H`) still open. |
| Stage 10E (`f3eb795`) | Verified | Viewer-only mode (`autoSubscribe: true`, zero media permission prompts); fixed 3-parameter `didSubscribeTrack` / `didUnsubscribeTrack` signatures for LiveKit Swift `2.21.0`. Verified live with Mac publisher and server-side `canPublish=false` rejection. |
| Stage 10F (`cdcf3cb`) | Verified | `PublishCodec` (`VP8`/`H.264`) + `Simulcast`/`Dynacast`/`Adaptive Stream`, locked outside `.idle` and preserved after stop. Verified live `video/H264`, `video/VP8`, and SFU layer switching `LOW 180x320` -> `MEDIUM 360x640` -> `HIGH 720x1280` (`< 2 s`, `dropped=0`, `lost=0`). |

See [ROADMAP.md](../ROADMAP.md) for earlier Stage 1 and 10C physical-device test logs.

## Xcode Checks

```sh
xcodebuild -project ios/LiveLab.xcodeproj -scheme LiveLab \
  -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build

xcodebuild -project ios/LiveLab.xcodeproj -scheme LiveLab \
  -destination 'platform=iOS Simulator,name=iPhone 16 Pro' \
  -only-testing:LiveLabTests test
```
