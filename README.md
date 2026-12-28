# Live Lab

An open-source livestreaming research lab and reference app for **Android Native (Kotlin/Compose)** and **iOS Native (Swift/SwiftUI)**, built with **LiveKit Cloud** (free tier), **GPU filters**, **on-device Face/Hand AR**, and a shared **Rust (`motion-core`)** smoothing core.

The project focuses on stable `720 x 1280 @ 30 FPS` video/audio on real devices, honest measurements, privacy-by-default (no video, audio, or landmark coordinates saved by default), and community-driven cross-device testing.

## Current Status

| Component | Stack | Verified On Real Devices |
|---|---|---|
| Android | Kotlin, Jetpack Compose, LiveKit Android `2.32.0`, OpenGL ES, MediaPipe `0.10.33`, Rust JNI | Stages 0–10G and 30-minute `VP8` soak (`720 x 1280`, `29.81 FPS` avg, `dropped=0`) on Redmi Note 9 Pro |
| iOS | Swift 6, SwiftUI, LiveKit Swift `2.21.0`, Core Image, Apple Vision, `MotionCore.xcframework` | Stages 1, 3, 4, 5, 6, 7, 8/10D, 9/10G, 10E, 10F on iPhone 11 (`iOS 18.5`) |
| Rust Core | `rust/motion-core` (0 dependencies, Apache-2.0) | Shared via Android JNI (`liblivelab_motion.so`) and iOS C ABI (`MotionCore.xcframework`), `maxErr = 0.0` |

## Implemented Features

- **Safe publish and stop lifecycle (10A/10C)**: single sequential session coordinator, per-track publish verification, safe stop during reconnect, distinct failure states for connection errors, publish permission errors, and missing tracks after reconnect.
- **Pre-encoder GPU filter (Stage 3)**: adjustable `0–100%` grayscale filter (zero-copy passthrough at `0%`) visible to remote viewers immediately without republishing.
- **Cross-platform Rust core (Stage 4)**: `WristSmoother` / `smooth_batch_slices` shared between Android and iOS.
- **On-device Face AR and wrist trails (Stages 5–6)**:
  - Android: MediaPipe Face Landmarker & Pose Landmarker (async worker, downscaled `<= 256 px`).
  - iOS: Apple Vision (`VNDetectFaceLandmarksRequest` & `VNDetectHumanHandPoseRequest`, `0 MB` external model bundle).
- **Audio mixing (Stage 7)**: planar sub-band mixing in the capture post-processing callback after AEC/NS/AGC, with no locks, allocations, logging, or I/O in the callback.
- **Data channel interactions (Stages 8/10D)**: chat and hearts (`v=1`, topic `livelab-interaction`), FIFO `256`-ID deduplication, `250 ms` heart throttle, `500 ms` chat cooldown, `30 s` TTL.
- **Thermal degradation and stats panel (Stages 9/10G)**: `10 s` recovery hysteresis, missing metrics displayed as `--` instead of `0`.
- **Viewer-only mode (10E)**: subscribes without requesting camera or microphone permissions; verified server-side publish rejection with `canPublish=false` tokens.
- **Codec and Simulcast controls (10F)**: switchable `VP8` / `H.264`, `Simulcast`, `Dynacast`, and `Adaptive Stream`.

## Highlighted Benchmarks

Full measurement logs and limitations are documented in [ROADMAP.md](ROADMAP.md).

- **Android (Redmi Note 9 Pro `joyeuse`, `VP8`, `720x1280`):**
  - 30-min soak (`10H`): `29.81 FPS` avg, first 5 min `29.18` -> last 5 min `29.91 FPS`, `dropped=0`.
  - End-to-end latency (`n=11`, optical clock): median **`234 ms`**, max **`267 ms`**.
  - Rust vs Kotlin (`n=64`): Rust+JNI `p50=3.23 us` vs Kotlin `p50=38.91 us`; (`n=1024`): `23.13 us` vs `26.20 us`.
- **iOS (iPhone 11 `iOS 18.5`):**
  - Stage 3 (`720x1280`, `-O`): `0%` passthrough `p50=0.000 ms`, `100%` grayscale `p50=1.544 ms` / `p95=2.041 ms`.
  - Stage 4 (`-O`, `maxErr=0.0`, `mismatchFlags=0`): `n=64` Swift `p50=1.33 us` vs Rust `p50=1.88 us`; `n=1024` Swift `p50=18.83 us` vs Rust `p50=21.38 us`.
  - Stage 6 (60 s waving with wrist trail + `RustMotionFilter`): `29.99 FPS` avg, `1687.4 kbps`, `dropped=0`, `lost=0`, `freezes=0`.
  - Stage 10F (`VP8 + Simulcast`, SFU layer switch `< 2 s`, `dropped=0`, `lost=0`):
    - `LOW`: `180x320` @ `15 FPS`, `103–169 kbps`
    - `MEDIUM`: `360x640` @ `20 FPS`, `412–481 kbps`
    - `HIGH`: `720x1280` @ `30 FPS`, `1683–1783 kbps`

## Repository Layout

```text
live-lab/
├── android/                 # Android app (Kotlin, Jetpack Compose, OpenGL ES, MediaPipe)
├── ios/                     # iOS app (SwiftUI, Core Image, Apple Vision, MotionCore.xcframework)
├── rust/
│   ├── motion-core/         # Pure Rust core (0 dependencies, Apache-2.0)
│   └── motion-jni/          # Android JNI bridge
├── scripts/                 # XCFramework builder, soak collector, A/V sync measurement
├── ARCHITECTURE.md          # Architecture decisions and Android/iOS contracts
├── ENVIRONMENT.md           # Verified toolchain and SDK versions
└── ROADMAP.md               # Milestones and real-device measurement logs
```

## Quick Start

### Infrastructure (Free Tier)
- Create a free project on [LiveKit Cloud](https://cloud.livekit.io/).
- For closed testing, temporarily enable **Development Token Server** to mint short-lived tokens for two distinct identities (publisher and viewer). **Disable it right after testing.**
- Never commit API secrets or tokens to Git, app binaries, or logs.

### Android
```sh
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```

### iOS
1. Open `ios/LiveLab.xcodeproj` in Xcode and select your signing team.
2. Run tests and build:
```sh
xcodebuild -project ios/LiveLab.xcodeproj -scheme LiveLab \
  -destination 'platform=iOS Simulator,name=iPhone 16 Pro' \
  -only-testing:LiveLabTests test

xcodebuild -project ios/LiveLab.xcodeproj -scheme LiveLab \
  -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build
```
See [ios/README.md](ios/README.md) for detailed iOS instructions.

### Rust
```sh
cargo test --manifest-path rust/Cargo.toml -p motion-core
# Rebuild the iOS XCFramework (requires apple-ios rustup targets):
scripts/build_ios_motion_xcframework.sh
```

## Looking For Community Help

- Test on additional Android/iOS devices and submit a **Device Test Report** issue.
- Verify wired/Bluetooth audio route switching on iOS (`10C`).
- Run a 30-minute `720p30` soak on iOS (`10H`) and a 30-minute `H.264` soak on Android.
- Measure 15-minute A/V sync drift (`Stage 7`) using audio beeps and visual flashes.
- Propose a minimal server-side token issuer (replacing Development Token Server) before inviting external users.

Read [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request or test report.

## Documentation

- [ROADMAP.md](ROADMAP.md) — Milestones and real-device logs *(currently in Vietnamese)*
- [ARCHITECTURE.md](ARCHITECTURE.md) — Architecture, lifecycle, GPU buffer ownership, and cross-platform contracts *(currently in Vietnamese)*
- [ENVIRONMENT.md](ENVIRONMENT.md) — Locked toolchain and SDK versions *(currently in Vietnamese)*
- [ios/README.md](ios/README.md) — iOS setup and test summary
- [CONTRIBUTING.md](CONTRIBUTING.md) — Contribution guidelines

## License

`rust/motion-core` is licensed under **Apache-2.0**. A root-level `LICENSE` file for the entire repository has not been added yet.
