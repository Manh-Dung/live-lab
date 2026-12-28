# Live Lab

Kho nghiên cứu và ứng dụng livestream mã nguồn mở cho **Android Native (Kotlin/Compose)** và **iOS Native (Swift/SwiftUI)**, dùng **LiveKit Cloud** (gói miễn phí), **GPU filter**, **AI nhận diện mặt/tay trên thiết bị** và lõi xử lý tọa độ **Rust (`motion-core`)**.

Mục tiêu của dự án là giữ hình và tiếng ổn định ở `720 × 1280 @ 30 FPS`, đo đạc trung thực trên thiết bị thật, bảo vệ quyền riêng tư mặc định (không lưu hình/tiếng/tọa độ nhận diện), và giúp cộng đồng dễ dàng kiểm thử chéo thiết bị.

## Trạng thái hiện tại

| Thành phần | Công nghệ chính | Trạng thái kiểm chứng thực tế |
|---|---|---|
| Android | Kotlin, Jetpack Compose, LiveKit Android `2.32.0`, OpenGL ES, MediaPipe `0.10.33`, Rust JNI | Đạt chặng 0–10G và soak 30 phút `VP8` (`720 × 1280`, `29,81 FPS` tb, `dropped=0`) trên Redmi Note 9 Pro |
| iOS | Swift 6, SwiftUI, LiveKit Swift `2.21.0`, Core Image, Apple Vision, `MotionCore.xcframework` | Đạt chặng 1, 3, 4, 5, 6, 7, 8/10D, 9/10G, 10E, 10F trên iPhone 11 (`iOS 18.5`) |
| Rust Core | `rust/motion-core` (0 dependency, Apache-2.0) | Dùng chung qua JNI (`liblivelab_motion.so`) và iOS C ABI (`MotionCore.xcframework`), `maxErr = 0,0` |

## Tính năng đã chạy

- **Phát và dừng an toàn (10A/10C)**: một bộ điều phối phiên tuần tự, kiểm tra kết quả từng track publish, dừng sạch kể cả khi đang kết nối lại, phân biệt rõ lỗi kết nối / lỗi quyền phát / thiếu track sau reconnect.
- **Filter GPU trước bộ mã hóa (Chặng 3)**: đen trắng `0–100%` (passthrough zero-copy ở `0%`), người xem thấy thay đổi ngay mà không phải phát lại track.
- **Lõi Rust chéo nền tảng (Chặng 4)**: làm mượt quỹ đạo cổ tay `WristSmoother` / `smooth_batch_slices` dùng chung giữa Android và iOS.
- **AR khuôn mặt & vệt tay (Chặng 5–6)**:
  - Android: MediaPipe Face Landmarker & Pose Landmarker (chạy luồng riêng, ảnh thu nhỏ `≤ 256 px`).
  - iOS: Apple Vision (`VNDetectFaceLandmarksRequest` & `VNDetectHumanHandPoseRequest`, `0 MB` model ngoài).
- **Trộn micro và nhạc thử (Chặng 7)**: xử lý bố cục planar sub-band ngay trong callback sau AEC/NS/AGC, không khóa/cấp phát/log/I/O.
- **Tương tác qua Data Channel (Chặng 8/10D)**: chat và thả tim (`v=1`, topic `livelab-interaction`), chống trùng FIFO `256` ID, throttle tim `250 ms`, cooldown chat `500 ms`, TTL `30 s`.
- **Giảm tải theo nhiệt & bảng thống kê (Chặng 9/10G)**: hysteresis phục hồi `10 s`, hiển thị `--` thay vì `0` khi thiếu số liệu.
- **Chế độ Viewer chỉ xem (10E)**: không xin quyền camera/micro, xác minh từ chối phát phía dịch vụ với token `canPublish=false`.
- **Tùy chọn Codec & Simulcast (10F)**: chọn `VP8` / `H.264`, bật/tắt `Simulcast`, `Dynacast`, `Adaptive Stream`.

## Số liệu thực đo nổi bật

Toàn bộ log chi tiết và giới hạn từng phép đo được ghi trong [ROADMAP.md](ROADMAP.md).

- **Android (Redmi Note 9 Pro `joyeuse`, `VP8`, `720×1280`):**
  - Soak 30 phút (`10H`): `29,81 FPS` trung bình, 5 phút đầu `29,18` -> 5 phút cuối `29,91 FPS`, `dropped=0`.
  - Độ trễ đầu cuối (`n=11`, đồng hồ Mac): trung vị **`234 ms`**, max **`267 ms`**.
  - Rust vs Kotlin (`n=64`): Rust+JNI `p50=3,23 µs` vs Kotlin `p50=38,91 µs`; (`n=1024`): `23,13 µs` vs `26,20 µs`.
- **iOS (iPhone 11 `iOS 18.5`):**
  - Chặng 3 (`720×1280`, `-O`): passthrough `0%` `p50=0,000 ms`, grayscale `100%` `p50=1,544 ms` / `p95=2,041 ms`.
  - Chặng 4 (`-O`, `maxErr=0,0`, `mismatchFlags=0`): `n=64` Swift `p50=1,33 µs` vs Rust `p50=1,88 µs`; `n=1024` Swift `p50=18,83 µs` vs Rust `p50=21,38 µs`.
  - Chặng 6 (vung tay 60 s có `Vệt tay` + `RustMotionFilter`): `29,99 FPS` tb, `1687,4 kbps`, `dropped=0`, `lost=0`, `freezes=0`.
  - Chặng 10F (`VP8 + Simulcast`, SFU ép đổi lớp `< 2 s`, `dropped=0`, `lost=0`):
    - `LOW`: `180×320` @ `15 FPS`, `103–169 kbps`
    - `MEDIUM`: `360×640` @ `20 FPS`, `412–481 kbps`
    - `HIGH`: `720×1280` @ `30 FPS`, `1683–1783 kbps`

## Cấu trúc kho mã

```text
live-lab/
├── android/                 # Ứng dụng Android (Kotlin, Jetpack Compose, OpenGL ES, MediaPipe)
├── ios/                     # Ứng dụng iOS (SwiftUI, Core Image, Apple Vision, MotionCore.xcframework)
├── rust/
│   ├── motion-core/         # Lõi Rust thuần (0 dependency, Apache-2.0)
│   └── motion-jni/          # Cầu nối JNI cho Android
├── scripts/                 # Công cụ build XCFramework, thu thập số liệu soak, đo A/V sync
├── ARCHITECTURE.md          # Quyết định kiến trúc và hợp đồng Android/iOS
├── ENVIRONMENT.md           # Phiên bản công cụ đã kiểm chứng
└── ROADMAP.md               # Lộ trình và nhật ký số liệu thực đo
```

## Chạy nhanh

### Yêu cầu hạ tầng (0 đồng)
- Tạo dự án miễn phí trên [LiveKit Cloud](https://cloud.livekit.io/).
- Trong lúc thử kín, bật tạm **Development Token Server** để lấy URL `wss://` và token ngắn hạn cho 2 danh tính riêng (máy phát và máy xem). **Tắt lại ngay sau buổi thử.**
- Không đưa API secret hay token vào Git, APK/IPA hoặc log.

### Android
```sh
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```

### iOS
1. Mở `ios/LiveLab.xcodeproj` bằng Xcode, chọn nhóm ký (Team) của bạn.
2. Chạy kiểm thử và build:
```sh
xcodebuild -project ios/LiveLab.xcodeproj -scheme LiveLab \
  -destination 'platform=iOS Simulator,name=iPhone 16 Pro' \
  -only-testing:LiveLabTests test

xcodebuild -project ios/LiveLab.xcodeproj -scheme LiveLab \
  -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build
```
Xem thêm hướng dẫn chi tiết tại [ios/README.md](ios/README.md).

### Rust
```sh
cargo test --manifest-path rust/Cargo.toml -p motion-core
# Đóng gói lại XCFramework cho iOS (cần các target apple-ios):
scripts/build_ios_motion_xcframework.sh
```

## Đang cần cộng đồng giúp kiểm thử

- Báo cáo hiệu năng và lỗi trên nhiều dòng máy Android/iOS khác nhau bằng mẫu **Device Test Report** trong mục Issues.
- Kiểm thử đổi đường âm thanh qua tai nghe có dây/Bluetooth trên iOS (`10C`).
- Chạy bài bền 30 phút `720p30` trên iOS (`10H`) và `H.264` 30 phút trên Android.
- Đo trôi hình-tiếng 15 phút (`Chặng 7`) bằng xung âm + chớp sáng.
- Đề xuất hàm cấp token phía máy chủ (thay cho Development Token Server) trước khi mở phòng cho người ngoài.

Đọc [CONTRIBUTING.md](CONTRIBUTING.md) trước khi gửi PR hoặc báo cáo kiểm thử.

## Tài liệu

- [ROADMAP.md](ROADMAP.md) — Lộ trình từng chặng và số liệu đo thực tế
- [ARCHITECTURE.md](ARCHITECTURE.md) — Kiến trúc, vòng đời, quy ước bộ nhớ GPU và hợp đồng chéo nền tảng
- [ENVIRONMENT.md](ENVIRONMENT.md) — Phiên bản công cụ và SDK đã khóa
- [ios/README.md](ios/README.md) — Hướng dẫn chạy và nghiệm thu iOS
- [CONTRIBUTING.md](CONTRIBUTING.md) — Quy ước đóng góp và kiểm thử

## Giấy phép

Crate `rust/motion-core` sử dụng giấy phép **Apache-2.0**. Tệp `LICENSE` cấp gốc cho toàn bộ kho mã đang chờ tác giả bổ sung.
