# Contributing to Live Lab

Thank you for helping test and improve Live Lab. This project prioritizes **real-device stability**, **honest measurements**, and **privacy by default**.

## 1. Submitting Device Test Reports

If you have an Android phone or iPhone, open an issue using the **Device Test Report** template. Include:
- Device model, OS version, and SoC/RAM if known.
- Commit hash and build type (Debug or Release).
- Configuration tested (`VP8` / `H.264`, `Simulcast`, `Grayscale` / `AR` / `Wrist trail`, `Host` / `Viewer`).
- Observed behavior, FPS/bitrate/dropped/lost metrics if available, and sanitized logs (no tokens, private URLs, or personal data).

## 2. Security Rules

- **Never** commit, paste into issues/PRs, or expose in screenshots:
  - LiveKit API keys or API secrets
  - Room JWT tokens
  - Keystores, signing certificates, `local.properties`, or `.env` files
- Only enable **Development Token Server** during closed tests and **turn it off immediately** afterward.
- Do not enable saving video, audio, or landmark coordinates by default.

## 3. Verification Before Opening a PR

### Rust (`motion-core`)
```sh
cargo test --manifest-path rust/Cargo.toml -p motion-core
```
If you change the C ABI or `motion-core` code used by iOS, rebuild the XCFramework:
```sh
scripts/build_ios_motion_xcframework.sh
```

### Android
```sh
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```
For Android native changes, also verify the release build and 16 KB ELF page alignment.

### iOS
```sh
xcodebuild -project ios/LiveLab.xcodeproj -scheme LiveLab \
  -destination 'platform=iOS Simulator,name=iPhone 16 Pro' \
  -only-testing:LiveLabTests test

xcodebuild -project ios/LiveLab.xcodeproj -scheme LiveLab \
  -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build
```

## 4. Pull Request Guidelines

- Keep pull requests focused: one fix, experiment, or milestone per PR.
- Clearly state:
  - Behavior before and after the change.
  - Tests executed (unit tests, simulator, or exact physical device).
  - What remains **unverified** (e.g., missing physical device or no 30-minute soak yet).
- Do not mix estimates or targets with measured results. Do not extrapolate Android results to iOS or vice versa.
- Reuse existing code, platform APIs, and SDKs before adding dependencies. If adding a dependency or model bundle, state its license (`LICENSE`/`NOTICE`) and bundle size impact.
