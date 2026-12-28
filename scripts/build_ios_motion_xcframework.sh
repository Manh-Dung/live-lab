#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
RUST_MANIFEST="$ROOT_DIR/rust/Cargo.toml"
HEADERS_DIR="$ROOT_DIR/ios/Frameworks/MotionCore/include"
OUT_DIR="$ROOT_DIR/ios/Frameworks"
XCFRAMEWORK="$OUT_DIR/MotionCore.xcframework"
SIM_FAT_DIR="$ROOT_DIR/rust/target/ios-sim-universal/release"
SIM_FAT_LIB="$SIM_FAT_DIR/libmotion_core.a"

echo "[motion-core] Running unit tests..."
cargo test --manifest-path "$RUST_MANIFEST" -p motion-core

echo "[motion-core] Building iOS release staticlibs..."
cargo build --manifest-path "$RUST_MANIFEST" -p motion-core --release --target aarch64-apple-ios
cargo build --manifest-path "$RUST_MANIFEST" -p motion-core --release --target aarch64-apple-ios-sim
cargo build --manifest-path "$RUST_MANIFEST" -p motion-core --release --target x86_64-apple-ios

mkdir -p "$SIM_FAT_DIR"
lipo -create \
  "$ROOT_DIR/rust/target/aarch64-apple-ios-sim/release/libmotion_core.a" \
  "$ROOT_DIR/rust/target/x86_64-apple-ios/release/libmotion_core.a" \
  -output "$SIM_FAT_LIB"

rm -rf "$XCFRAMEWORK"
xcodebuild -create-xcframework \
  -library "$ROOT_DIR/rust/target/aarch64-apple-ios/release/libmotion_core.a" \
  -headers "$HEADERS_DIR" \
  -library "$SIM_FAT_LIB" \
  -headers "$HEADERS_DIR" \
  -output "$XCFRAMEWORK"

echo "[motion-core] Created $XCFRAMEWORK"
ls -lh "$XCFRAMEWORK"
