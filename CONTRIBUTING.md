# Hướng dẫn đóng góp cho Live Lab

Cảm ơn bạn đã quan tâm kiểm thử và cải tiến Live Lab. Dự án ưu tiên **ổn định trên thiết bị thật**, **số liệu trung thực** và **bảo vệ quyền riêng tư mặc định**.

## 1. Báo cáo kết quả kiểm thử thiết bị

Nếu bạn có điện thoại Android hoặc iPhone thật, hãy mở Issue bằng mẫu **Device Test Report**. Mỗi báo cáo cần ghi rõ:
- Dòng máy, phiên bản hệ điều hành, chip/RAM nếu biết.
- Phiên bản/commit đã build (Debug hay Release).
- Cấu hình đã thử (`VP8` / `H.264`, `Simulcast`, hiệu ứng `Đen trắng` / `AR` / `Vệt tay`, `Host` / `Viewer`).
- Kết quả quan sát được, FPS/bitrate/dropped/lost nếu có, và log lỗi (đã xóa sạch token, URL riêng hoặc thông tin cá nhân).

## 2. Quy tắc bảo mật bắt buộc

- **Không bao giờ** commit, dán vào Issue/PR, hoặc chụp ảnh để lộ:
  - LiveKit API key / API secret
  - JWT token phòng live
  - Keystore, chứng chỉ ký, `local.properties`, `.env`
- Chỉ bật **Development Token Server** khi thử kín và **tắt ngay** sau khi thử xong.
- Không bật lưu hình ảnh, âm thanh hoặc tọa độ nhận diện theo mặc định.

## 3. Thiết lập và kiểm tra trước khi mở PR

### Rust (`motion-core`)
```sh
cargo test --manifest-path rust/Cargo.toml -p motion-core
```
Nếu thay đổi C ABI hoặc mã `motion-core` dùng cho iOS, đóng gói lại XCFramework:
```sh
scripts/build_ios_motion_xcframework.sh
```

### Android
```sh
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```
Nếu sửa mã native Android, kiểm tra thêm bản release và căn chỉnh trang nhớ 16 KB.

### iOS
```sh
xcodebuild -project ios/LiveLab.xcodeproj -scheme LiveLab \
  -destination 'platform=iOS Simulator,name=iPhone 16 Pro' \
  -only-testing:LiveLabTests test

xcodebuild -project ios/LiveLab.xcodeproj -scheme LiveLab \
  -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build
```

## 4. Quy ước Pull Request

- Giữ PR gọn, mỗi PR giải quyết **một vấn đề hoặc một chặng** cụ thể.
- Ghi rõ:
  - Hành vi trước và sau thay đổi.
  - Phép thử đã chạy (unit test, simulator, hay máy thật nào).
  - Phần nào **chưa** kiểm chứng được (ví dụ: thiếu iPhone/Android thật, chưa đo 30 phút).
- Không trộn suy đoán thành số liệu thực đo. Không suy rộng kết quả Android sang iOS hoặc ngược lại.
- Tái sử dụng mã sẵn có, API nền tảng và SDK trước khi thêm thư viện mới; nếu thêm phụ thuộc hoặc model ngoài, nêu rõ giấy phép (LICENSE/NOTICE) và kích thước tăng thêm.
