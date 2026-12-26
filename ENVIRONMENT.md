# Live Lab – Môi trường chặng 00

Ngày kiểm tra 26/12/2026. Tài liệu này ghi lại cấu hình máy tại thời điểm kiểm kê và đề xuất cho [chặng 1](ROADMAP.md). Xem [kiến trúc](ARCHITECTURE.md) để biết cách phân chia trách nhiệm và các lượt đo A–F.

**Kết luận.** ADB đã nhận Redmi Note 9 Pro qua Wi-Fi. Dùng điện thoại làm máy phát, Mac M4 làm máy xem. Có cơ sở để thử 720p30. Chưa có ứng dụng, bản build release hoặc số đo livestream. Bộ phiên bản dưới đây mới được đối chiếu theo tài liệu và metadata gói.

## 1. Bộ phiên bản đề xuất khi khởi tạo

Ưu tiên bản ổn định có khoảng hỗ trợ trùng nhau giữa Google và JetBrains. Chọn một bản vá hoàn chỉnh trong nhánh Gradle đáp ứng AGP. Không dùng bản preview hoặc dải phiên bản động. Các lựa chọn này chỉ áp dụng cho Live Lab.

| Thành phần | Đề xuất | Căn cứ và việc cần làm |
|---|---|---|
| Android Studio | Giữ bản hiện có, dòng 2026.2.2 | IDE hỗ trợ AGP 9.4. Giữ JBR 25 cho IDE |
| JDK chạy Gradle | OpenJDK 17.0.20 ARM64 | Đã cài. Chọn JDK 17 cho Gradle của dự án trong IDE và terminal. Đặt Java và Kotlin JVM target cùng mức 17 |
| Gradle Wrapper | 9.7.1 | Bản vá của nhánh 9.7, vượt mức tối thiểu 9.6.0 của AGP 9.4 và trong khoảng hỗ trợ của Kotlin 2.5.0. Chưa có trong cache |
| Android Gradle Plugin | 9.4.1 | Giới hạn trên được JetBrains liệt kê cho Kotlin 2.5.0. Có AGP 9.5.3 trên Google Maven nhưng nằm ngoài khoảng đó |
| Kotlin và Kotlin Gradle Plugin | 2.5.0 | Dùng Kotlin tích hợp của AGP 9. Không áp dụng thêm plugin org.jetbrains.kotlin.android |
| Compose Compiler Gradle Plugin | 2.5.0 | Khai báo org.jetbrains.kotlin.plugin.compose cùng phiên bản Kotlin. Kiểm tra KGP thực tế sau khi Gradle giải quyết phụ thuộc |
| Jetpack Compose BOM | 2026.12.00 | BOM ổn định. UI, Foundation và Runtime 1.13.1, Material 3 phiên bản 1.5.0. BOM không quản lý trình biên dịch |
| Android SDK Platform | 37.2, gói platforms;android-37.2 | Đã cài (revision 2). Đặt compileSdk ở API 37, minor 2. Bản 37.1 cũng đạt mức tối thiểu của UI và Foundation đã kiểm tra |
| SDK Build Tools | 36.0.0 mặc định của AGP 9.4 | Đã cài 36.0.0. Còn có 36.1.0 và 37.0.0 |
| Android API ứng dụng | minSdk 24, targetSdk 37 dự kiến | minSdk 24 theo các gói Compose đã xem. Xác nhận lại toàn bộ phụ thuộc và manifest hợp nhất. Máy thử API 31 cần kiểm tra hành vi thực tế |
| LiveKit Android | io.livekit:livekit-android:2.32.0 | Bản ổn định của SDK. Bắt đầu bằng SDK chính và LiveKit Cloud, chưa thêm SDK giao diện hoặc máy chủ riêng |
| WebRTC | io.github.webrtc-sdk:android-prefixed:150.7871.10 | Do LiveKit 2.32.0 kéo theo. Không khai báo thêm bản WebRTC song song. Xác minh lại cây phụ thuộc của bản release |
| NDK | 28.2.13676358 | Đã có đúng bản mặc định của AGP 9.4. Dùng từ chặng 4 khi cần Rust |

### Những điểm dễ chọn nhầm

1. **AGP và Kotlin.** [Ma trận của JetBrains](https://kotlinlang.org/docs/gradle-configure-project.html) ghi KGP 2.5.0 hỗ trợ đầy đủ Gradle 8.14–9.8.1 và AGP 8.8.2–9.4.1. [AGP 9.4](https://developer.android.com/build/releases/agp-9-4-0-release-notes) yêu cầu Gradle từ 9.6.0 và JDK từ 17. [Bảng API của Android Studio](https://developer.android.com/build/releases/about-agp) yêu cầu AGP từ 9.4.0 cho API 37.2. Ba điều kiện cùng thỏa với bộ đề xuất.
2. **Kotlin tích hợp.** [POM AGP 9.4.1](https://dl.google.com/dl/android/maven2/com/android/tools/build/gradle/9.4.1/gradle-9.4.1.pom) tham chiếu KGP 2.2.10. Theo [hướng dẫn Kotlin tích hợp của Google](https://developer.android.com/build/migrate-to-built-in-kotlin), khai báo plugin Compose 2.5.0 ở cấp dự án giúp Gradle đồng bộ KGP lên cùng phiên bản. Kiểm tra kết quả sau đồng bộ, kể cả khi IDE không báo lỗi.
3. **SDK biên dịch và điện thoại.** [Danh mục SDK của Google](https://dl.google.com/android/repository/repository2-3.xml) có Platform 37.2 trên kênh ổn định. Build Tools 37.0.0 hoặc thư mục android-37.0 không đáp ứng yêu cầu Platform 37.1 của Compose UI. [Cấu hình minor API](https://developer.android.com/build) chỉ quyết định API có thể dùng lúc biên dịch. Giới hạn cài đặt do minSdk và yêu cầu thiết bị quyết định. Bảo vệ API mới khi chạy Android 12.
4. **JDK của IDE và JDK của Gradle.** Theo [bảng Gradle](https://docs.gradle.org/current/userguide/compatibility.html), Java 25 chạy được Gradle từ 9.1.0. Các Gradle 8.x đang có trên máy cần JDK phù hợp. Đã chạy được lệnh xem phiên bản Gradle 8.14.5 với JDK 17, chưa chạy Gradle 9.7.1. Giữ nguyên JAVA_HOME toàn máy.

### Phương án giữ SDK Platform 36

Nếu muốn hoãn cài SDK mới, thử compileSdk 36, targetSdk 36 và Compose BOM 2026.06.01. Giữ minSdk 24 và các thành phần còn lại ở bảng trên. Đây là phương án dự phòng cho bài thử nội bộ. Cần chạy kiểm tra metadata của toàn bộ phụ thuộc trước khi coi cấu hình này là khả dụng.

| BOM đã đối chiếu | UI và Foundation | Material 3 | compileSdk tối thiểu cao nhất trong ba gói |
|---|---|---|---|
| [2026.12.00](https://dl.google.com/dl/android/maven2/androidx/compose/compose-bom/2026.12.00/compose-bom-2026.12.00.pom) | 1.13.1 | 1.5.0 | 37.1 |
| [2026.09.00](https://dl.google.com/dl/android/maven2/androidx/compose/compose-bom/2026.09.00/compose-bom-2026.09.00.pom) | 1.12.1 | 1.4.0 | 37.0 |
| [2026.06.01](https://dl.google.com/dl/android/maven2/androidx/compose/compose-bom/2026.06.01/compose-bom-2026.06.01.pom) | 1.11.4 | 1.4.0 | 35 |

Đã đọc POM của BOM và các trường minCompileSdk, minCompileMinorSdk trong aar-metadata.properties của gói Android tương ứng trên Google Maven. Manifest LiveKit 2.32.0 khai báo minSdk 21, còn UI và Foundation 1.13.1 khai báo 24. Đây chỉ là các gói đã kiểm tra, chưa bao gồm mọi phụ thuộc bắc cầu.

Nguồn đối chiếu bổ sung gồm [Kotlin releases](https://kotlinlang.org/docs/releases.html), [Gradle releases](https://gradle.org/releases/), [Compose BOM](https://developer.android.com/develop/ui/compose/bom), [LiveKit v2.32.0](https://github.com/livekit/client-sdk-android/releases/tag/v2.32.0) và [POM LiveKit trên Maven Central](https://repo.maven.apache.org/maven2/io/livekit/livekit-android/2.32.0/livekit-android-2.32.0.pom).

## 2. Mac dùng để phát triển và xem live

| Thành phần | Kết quả kiểm kê |
|---|---|
| Máy | Apple M4, ARM64, RAM 16 GiB, còn khoảng 44 GiB trên ổ dữ liệu |
| Hệ điều hành | macOS 27.2.1, build 26B131 |
| Android Studio | Build AI-262.10968.63.2622.16840690, thư mục cấu hình AndroidStudio2026.2.2 |
| Java | JAVA_HOME trỏ tới JBR 25.0.4 của Android Studio. Homebrew OpenJDK 17.0.20 hoạt động độc lập |
| Android SDK | ~/Library/Android/sdk. Platform 30, 31, 33, 34, 35, 36, 37.2 |
| SDK Build Tools | 34.0.0, 35.0.0, 36.0.0, 36.1.0, 37.0.0 |
| Công cụ dòng lệnh | Command-line Tools 23.0, Android CLI 1.0.16625370, ADB 1.0.41 từ Platform Tools 37.0.1 |
| PATH | Có adb. Android CLI nằm trong cmdline-tools/latest/bin, gọi được bằng đường dẫn đầy đủ |
| Gradle đã lưu | 8.10.2, 8.14, 8.14.5. Chưa có Wrapper riêng của Live Lab |
| Plugin đã lưu | AGP 8.4.0 và 8.7.1, KGP 1.9.24 và 2.0.21. Đây là cache, chưa phải phiên bản dự án |
| Native | NDK 28.2.13676358, CMake 3.22.1, có trình biên dịch cho Android ARM64 |
| Rust | rustc và Cargo 1.100.1. Target hiện có gồm Apple Silicon macOS, iOS, trình giả lập iOS và `aarch64-linux-android`. Đã cài `cargo-ndk 4.1.2` |
| Trình duyệt | Brave 159.1.101.68 và Safari 27.2. Dùng Brave để đo đầu tiên, Safari để đối chiếu |

Không cần cài Gradle hoặc trình biên dịch Kotlin toàn hệ thống khi dùng Wrapper và plugin của dự án. Chưa đổi cấu hình IDE, biến môi trường hay công cụ trên máy.

## 3. Android dùng để phát

ADB nhận một thiết bị thật ở trạng thái device qua Wi-Fi trong lần kiểm tra chặng 00. Không lưu địa chỉ mạng, số sê-ri hoặc định danh cá nhân vào kho mã.

| Thành phần | Quan sát từ hệ thống | Ý nghĩa cho bài thử |
|---|---|---|
| Máy | Xiaomi Redmi Note 9 Pro, joyeuse, Android 12, API 31 | Máy phát chính. Kết quả chỉ đại diện cho máy này |
| SoC và ABI | Qualcomm SM7125, nền tảng atoll, arm64-v8a và ARM 32 bit | Thử ARM64 trước cho JNI và Rust |
| RAM và ổ dữ liệu | MemTotal 5.714.584 KiB, khoảng 5,45 GiB. Còn khoảng 72 GiB ở phân vùng dữ liệu | MemTotal là tổng RAM hệ điều hành nhận diện, không phải RAM còn trống |
| Trang nhớ | 4 KiB | Cần môi trường 16 KiB riêng để kiểm chứng thư viện native sau này |
| GPU | Adreno 618, OpenGL ES 3.2 theo SurfaceFlinger | Có thể bắt đầu thử GLES 3.x. Chưa đo tốc độ shader, hỗ trợ chia sẻ texture hay tải AI |
| Màn hình | 1080 × 2400 | Phân biệt kích thước preview với độ phân giải track phát |
| Camera | Có camera sau hướng cảm biến 90 độ và trước 270 độ. Camera trước khai báo dải mục tiêu 30–30 FPS | Thử trước và sau, kiểm tra xoay dọc, soi gương và chữ ở bên nhận |
| Hồ sơ quay | Cấu hình nhà sản xuất có H.264 1280 × 720 và 1920 × 1080 ở 30 FPS | Chưa xác minh từng tổ hợp trên từng camera khi dùng LiveKit và GPU |
| Bộ mã hóa | Cấu hình vendor liệt kê OMX Qualcomm cho AVC/H.264, VP8 và HEVC/H.265. Có encoder VP9 phần mềm trong danh sách đã xem | Đo codec thương lượng và bộ mã hóa thực tế. Chưa xác nhận tăng tốc phần cứng cho phiên WebRTC |

Nguồn tại máy gồm thuộc tính Android, thông tin camera và SurfaceFlinger qua ADB, cấu hình media_profiles và media_codecs của nhà sản xuất. Độ phân giải, FPS và bitrate của hồ sơ quay tệp không bảo đảm chất lượng tương đương khi truyền trực tiếp.

## 4. Phần còn thiếu theo thời điểm

| Thời điểm | Việc cần làm | Điều kiện xác nhận |
|---|---|---|
| Trước buổi thử kín | Đã tạo dự án LiveKit Cloud `live-lab` gói **Build** miễn phí | Project ID `p_gq7jikmws2m`, host `live-lab-qvxfqksb.livekit.cloud`, vùng `United States` (chỉ có US hoặc EU Frankfurt), `Agent observability`: Disabled. Codec bật: Opus, Audio RED, H.264, VP8, VP9, AV1. Hạn mức Build (dùng chung với dự án `Test`): 100 concurrent participants, 2 concurrent Egress, 2 total Ingresses, 1K Server API req/min, 1 deployed agent, 5 concurrent agent sessions. Bandwidth tháng 12: `0GB`, hóa đơn dự kiến: `$0.00` |
| Khi bắt đầu chặng 1 | Chọn phương án SDK, thiết lập Wrapper, JDK và các plugin trong phạm vi dự án | Đồng bộ thành công, kiểm tra metadata AAR, cây phụ thuộc, lint và build debug cùng release. Khóa phiên bản sau khi xác minh |
| Khi kết nối lần đầu | Dùng [Development Token Server](https://docs.livekit.io/frontends/build/authentication/development-token-server/) cho hai danh tính do mình kiểm soát trong cùng phòng rồi tắt sau buổi thử | Hiện đang **Off** tại `Settings -> General -> Options`. Chỉ bật khi chạy buổi thử kín rồi tắt lại. Không lưu khóa hoặc token vào Git hay APK |
| Chặng 4 | Đã có target `aarch64-linux-android` và `cargo-ndk 4.1.2` | Cần biên dịch và nạp thử thư viện ARM64 ở bản release, đo chi phí JNI khi đến chặng 4 |
| Trước khi mở rộng thiết bị | Kiểm tra ABI, căn chỉnh và khả năng chạy trên môi trường trang nhớ 16 KiB | Xác minh toàn bộ tệp .so, kể cả WebRTC và thư viện bắc cầu |

## 5. Mục tiêu benchmark

Các mốc dưới đây đều **chưa đo**. Ghi kết quả theo mẫu cuối ROADMAP.md. Mỗi lần đổi một yếu tố, giữ nguyên cảnh quay, độ sáng, mạng, trạng thái sạc, nhiệt ban đầu và trình duyệt. Chạy bản release hoặc bản có thể đo gần release.

| Bài thử | Mục tiêu và cách kiểm tra |
|---|---|
| Lượt gốc A | Một host và một viewer, video dọc 720 × 1280, 30 FPS, không hiệu ứng. Giữ cấu hình codec và điều tiết băng thông mặc định của SDK để lấy mốc |
| Chặng 1 | Xem và nghe 10 phút, vào và rời 5 lần, đổi camera không nhân đôi track, kết thúc nhả camera và micro |
| Chặng 2 | Ít nhất 3 lượt ngắn. Lấy tối thiểu 10 mẫu đồng hồ thật và ảnh nhận. Trung vị độ trễ đầu cuối dưới 1 giây trên Wi-Fi tốt |
| Codec và băng thông | Nếu hai đầu hỗ trợ, so H.264 và VP8 riêng. Thử dải 1,5–3 Mbit/s sau lượt gốc. Ghi bitrate và độ phân giải thực nhận |
| GPU và AI | So lượt giữ nguyên hình, một shader, AI rồi Rust. Thử nhận diện 10–15 lần/giây độc lập với video 30 FPS. Ghi p50, p95, tuổi landmark, số lần sao chép và khung bị bỏ |
| Phiên 30 phút | FPS nhận trung bình ít nhất 27. So 5 phút cuối với 5 phút đầu, mức giảm tối đa 10%. Không crash, tăng bộ nhớ liên tục hay trôi đồng bộ tiếng. Ghi pin, nhiệt và lần nối lại |

30 FPS tương ứng 33,3 ms giữa hai khung, không phải độ trễ đầu cuối. Với một host và một viewer trong 30 phút, dự trù 60 phút tham gia và khoảng 0,45 GB nếu viewer nhận trung bình 2 Mbit/s, chưa tính phần phụ trội. Đối chiếu bảng sử dụng sau mỗi lượt. Thiếu hạn mức thì giảm quy mô hoặc hoãn, không tự nâng gói. Chỉ thử 1080p hoặc 60 FPS sau khi có kết quả ổn định ở 720p30.
