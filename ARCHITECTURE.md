# Kiến trúc Live Lab

Tài liệu thiết kế đi kèm [lộ trình 12 chặng](ROADMAP.md). Phạm vi đầu tiên là một máy Android phát dọc, một trình duyệt Mac xem, có đường mở rộng sang iOS. Đây là thiết kế đề xuất trước khi viết ứng dụng. Chưa có số đo trên thiết bị thật.

## 1. Quyết định chính

**Dùng LiveKit Cloud trong hạn mức miễn phí.** SDK Android và Swift quản lý thu phát và kết nối WebRTC. LiveKit Cloud vận hành hạ tầng truyền tải. Bản thử kín dùng dịch vụ cấp token phát triển có sẵn, không cần backend riêng. Tận dụng bộ xử lý video, bộ trộn âm thanh và ứng dụng xem mẫu. Mốc kiểm chứng filter là người xem trên Mac thấy hiệu ứng thay đổi ngay trong phiên live.

**Dùng chung hành vi giữa Android và iOS.** Kotlin định nghĩa interface, Swift định nghĩa protocol có cùng ý nghĩa. Hai bên dùng chung đặc tả sự kiện, đơn vị đo, dữ liệu kiểm thử và thuật toán Rust có lợi khi dùng chung. Mã quản lý camera, texture và vòng đời thuộc từng nền tảng.

**Ưu tiên độ ổn định ở 720p30.** Khi thiếu tài nguyên, giảm việc nhận diện và vẽ hiệu ứng trước. Giữ tiếng liên tục, không phát hình chưa xử lý nếu người dùng đang dựa vào hiệu ứng để che nội dung riêng tư.

| Đọc theo công việc | Mục |
|---|---|
| Chọn thư viện, xem số sao và rủi ro sử dụng | 2 |
| Thiết kế lớp, hợp đồng và trạng thái | 3–4 |
| Camera, GPU, AI, bộ nhớ và luồng | 5–7 |
| Rust, âm thanh và kết nối mạng | 8–10 |
| Chẩn đoán, kiểm thử và thứ tự triển khai | 11–13 |

## 2. Khảo sát mã nguồn mở trước khi viết mới

Số sao và ngày đẩy mã lấy từ trường stargazers_count và pushed_at của [GitHub REST API](https://docs.github.com/en/rest/repos/repos#get-a-repository) ngày 26/12/2026. Bảng ghi tháng đẩy mã gần nhất tại thời điểm khảo sát. Đây là tín hiệu về cộng đồng, không đo số ứng dụng triển khai thành công, độ an toàn hoặc tốc độ. Số sao của server và SDK được tính riêng. Cột giấy phép ghi nhận ở cấp repo, cần kiểm tra lại theo bản phát hành, mô hình, tài nguyên và tệp nhị phân thực sự đóng gói.

### 2.1. Nền tảng và mẫu nên thử trước

| Dự án | Sao | Đẩy mã | Giấy phép | Quyết định |
|---|---:|---|---|---|
| [MediaPipe](https://github.com/google-ai-edge/mediapipe) | 38.335 | 12/2026 | Apache-2.0 | Dùng Tasks cho mặt và cơ thể. Chọn từng mô hình theo tính năng |
| [LiveKit Server](https://github.com/livekit/livekit) | 22.877 | 12/2026 | Apache-2.0 | Tham khảo mã SFU. Chỉ tự chạy nếu chọn nghiên cứu self-host ở chặng 11 |
| [Android NDK Samples](https://github.com/android/ndk-samples) | 10.543 | 09/2026 | Apache-2.0 | Tham khảo đóng gói ABI, JNI và đồ họa. Không nhập cả bộ mẫu |
| [MediaPipe Samples](https://github.com/google-ai-edge/mediapipe-samples) | 2.934 | 12/2026 | Apache-2.0 | Đối chiếu kết quả mẫu trước khi nối vào camera LiveKit |
| [jni-rs](https://github.com/jni-rs/jni-rs) | 1.616 | 12/2026 | Apache-2.0 | Giao tiếp Kotlin với phép thử Rust nhỏ ở chặng 4 |
| [LiveKit Meet](https://github.com/livekit/meet) | 1.015 | 12/2026 | Apache-2.0 | Tham khảo giao diện xem trên Mac. Ưu tiên trình xem có sẵn hỗ trợ kết nối phòng Cloud của dự án |
| [LiveKit Swift](https://github.com/livekit/client-sdk-swift) | 465 | 12/2026 | Apache-2.0 | Dùng khi mở rộng iOS. Đối chiếu API video và âm thanh ngay khi thiết kế |
| [LiveKit Android](https://github.com/livekit/client-sdk-android) | 374 | 12/2026 | Apache-2.0 | Chọn vì tương thích trực tiếp với server, có xử lý trước khi phát và mẫu thử |

**Ba chỗ tiết kiệm công nhất**

1. Dùng [mẫu virtual-background](https://github.com/livekit/client-sdk-android/tree/main/examples/virtual-background) để học cách gắn bộ xử lý vào track. [Mã xử lý nền](https://github.com/livekit/client-sdk-android/blob/main/livekit-android-track-processors/src/main/java/io/livekit/android/track/processing/video/VirtualBackgroundVideoProcessor.kt) dùng ML Kit, Bitmap và SurfaceTextureHelper. Đây là mẫu đối chiếu chức năng. Đo chi phí chuyển định dạng và kiểm tra điều khoản ML Kit trước khi chọn cho bản phát hành. Ưu tiên một đường MediaPipe nếu đã cần mặt và dáng người.
2. Android đã có [MixerAudioBufferCallback](https://docs.livekit.io/reference/client-sdk-android/livekit-android-sdk/io.livekit.android.audio/-mixer-audio-buffer-callback/index.html). Swift có [bộ trộn âm thanh của LiveKit](https://github.com/livekit/client-sdk-swift/blob/main/Docs/audio.md). Thử phát nhạc và giọng nói bằng API sẵn có trước khi tự viết DSP.
3. Dùng mẫu Face Landmarker và Pose Landmarker độc lập làm chuẩn cho tọa độ. Thay nguồn ảnh của mẫu bằng nhánh phân tích từ track đang phát. Không mở camera thứ hai chỉ để chạy AI.

### 2.2. Các lựa chọn thay thế và điều kiện sử dụng

| Dự án | Sao | Đẩy mã | Giấy phép repo | Khi nào đáng dùng |
|---|---:|---|---|---|
| [Filament](https://github.com/google/filament) | 20.953 | 12/2026 | Apache-2.0 | Vật thể 3D có vật liệu và ánh sáng phức tạp. Sticker phẳng chưa cần engine 3D |
| [wgpu](https://github.com/gfx-rs/wgpu) | 18.931 | 12/2026 | Apache-2.0 theo API | Thử WGSL dùng chung khi có iOS và đã chứng minh được chi phí nhập, xuất texture với WebRTC |
| [Android GPUImage](https://github.com/cats-oss/android-gpuimage) | 9.143 | 08/2022 | API không xác định | Tham khảo danh mục filter. Chưa chọn vì cần kiểm tra giấy phép, bảo trì và tích hợp EGL |
| [Grafika](https://github.com/google/grafika) | 6.136 | 02/2024 | Apache-2.0 | Đọc để học Surface và EGL. Repo đã lưu trữ |
| [UniFFI](https://github.com/mozilla/uniffi-rs) | 5.267 | 12/2026 | MPL-2.0 | Sinh binding Kotlin và Swift khi API Rust tăng. Đo chi phí chuyển dữ liệu trước khi dùng cho luồng nóng |
| [Oboe](https://github.com/google/oboe) | 4.153 | 12/2026 | Apache-2.0 | Thử khi cần kiểm soát I/O âm thanh thấp hơn API LiveKit. Cần kế hoạch thay chủ sở hữu micro |
| [LiteRT](https://github.com/google-ai-edge/LiteRT) | 3.785 | 12/2026 | Apache-2.0 | Chỉ thêm trực tiếp khi cần mô hình riêng hoặc delegate mà MediaPipe Tasks chưa đáp ứng |
| [HaishinKit.swift](https://github.com/HaishinKit/HaishinKit.swift) | 3.094 | 12/2026 | BSD-3-Clause | Nhánh thử phát RTMP trên iOS |
| [RootEncoder](https://github.com/pedroSG94/RootEncoder) | 3.080 | 11/2026 | Apache-2.0 | Nhánh thử RTMP hoặc SRT trên Android. Tách phiên thử khỏi LiveKit để tránh tranh camera và encoder |
| [GPUPixel](https://github.com/pixpark/gpupixel) | 2.558 | 09/2026 | Apache-2.0 | Ứng viên đầu tiên cho làm đẹp. Thử trước khi tự viết thuật toán làm mịn và biến dạng mặt |
| [MetalPetal](https://github.com/MetalPetal/MetalPetal) | 2.207 | 04/2024 | MIT | Thử chuỗi filter Metal nếu API hệ thống chưa đủ. Kiểm tra tương thích Xcode và chi phí chuyển buffer |
| [LiveKit Rust SDK](https://github.com/livekit/rust-sdks) | 528 | 12/2026 | Apache-2.0 | Hữu ích cho công cụ hoặc máy khách Rust riêng. Tránh thêm một kết nối RTC thứ hai trên điện thoại |
| [Rubato](https://github.com/HEnquist/rubato) | 387 | 12/2026 | Kiểm tra LICENSE.txt của bản chọn | Chỉ dùng khi cần đổi sample rate hoặc bù lệch đồng hồ vượt khả năng SDK |

**Phép thử quyết định cho GPUPixel.** So sánh cùng cảnh, cùng độ phân giải giữa shader tối giản và GPUPixel với một filter tương đương. Kiểm tra thư viện nhận texture chia sẻ hay đòi byte RGBA, bên nào tạo EGL context, số lần đọc ngược về CPU và cách trả texture về WebRTC. Sau đó thử beauty đủ 30 phút và so với bản tắt beauty. [Tài liệu GPUPixel](https://gpupixel.pixpark.net/guide/intro) ghi nhận thay đổi bộ nhận diện từ VNN sang Mars-Face. Kiểm tra quyền phân phối riêng của model, thư viện kèm theo và thứ tự điểm mặt theo phiên bản. Không truyền thẳng chỉ số landmark MediaPipe vào lưới khác. Nếu không khớp, dùng phần lọc màu độc lập và tự ánh xạ những điểm cần thiết.

**Đánh giá hiện trạng 10I (27/12/2026):** chưa tích hợp GPUPixel vì pipeline 1-pass `GlShader` hiện tại đã xử lý `grayscale`, `contrast`, `skinSmoothing` (bilateral 4-tap YCbCr), `colorPreset`, `uWarpStrength` và `uBgReplace`/`uMaskTex` ngay trên texture `OES`/`RGB` (`0` lần đọc ngược CPU, `0` dependency C++ thêm, p50 `2,5–6,7 ms` trên Adreno 618, đã qua 30 phút `10H` với `VP8 720p30`). Phân vùng người/thay nền đã nối trực tiếp bằng `ImageSegmenter` sẵn có trong `com.google.mediapipe:tasks-vision:0.10.33` + `selfie_segmenter.tflite` (`244 KB`, Apache-2.0, SHA-256 `191ac9529ae506ee0beefa6b2c945a172dab9d07d1e802a290a4e4038226658b`).

**Quy tắc nhận dependency.** Chọn bản ổn định có ví dụ chạy được, kiểm tra LICENSE và NOTICE tại tag, phụ thuộc bắc cầu, ABI, kích thước tải, khả năng chạy ngoại tuyến và lối gỡ bỏ. Ghi tag hoặc SHA, checksum mô hình và kết quả thử trong quyết định nhận thư viện. Không suy ra một dịch vụ Cloud, mẫu AI hoặc tài sản đi kèm được dùng miễn phí vô hạn từ giấy phép mã nguồn. Chưa thấy một dự án trong danh sách đáp ứng trọn bộ LiveKit, beauty, nhảy, trộn nhạc và an toàn khi ra nền trên cả hai hệ điều hành.

## 3. Clean Architecture cho ứng dụng native

Quy tắc phụ thuộc là lớp bên ngoài biết hợp đồng bên trong. Lớp điều phối không biết Room, EGL, JNI, Android Context hoặc AVAudioSession. Dữ liệu video chạy thẳng giữa adapter media và SDK. Quy tắc này giữ cho nghiệp vụ kiểm thử được mà không biến mỗi khung hình thành một đối tượng UI.

| Lớp | Trách nhiệm | Phụ thuộc cho phép |
|---|---|---|
| Miền nghiệp vụ | Vai trò, quyền, cấu hình hiệu ứng, mức chất lượng, trạng thái phiên, quy tắc giảm tải | Kiểu dữ liệu chuẩn, toán học thuần |
| Ứng dụng | Bắt đầu, dừng, xử lý gián đoạn, áp dụng cấu hình, phối hợp phục hồi. Sở hữu các hợp đồng cần gọi ra ngoài | Miền nghiệp vụ |
| Trình bày | Android dùng Compose, ViewModel, StateFlow. iOS dùng SwiftUI và mô hình trạng thái trên MainActor | Lệnh và trạng thái công khai của lớp ứng dụng |
| Adapter | Chuyển sự kiện LiveKit, quyền hệ điều hành, kết quả AI và số liệu thiết bị sang nghĩa của ứng dụng | Hợp đồng bên trong và SDK cụ thể |
| Điểm khởi tạo | Ghép các triển khai, cấp phạm vi sống theo ứng dụng hoặc phiên, hủy tài nguyên | Các lớp cần khởi tạo |

Ứng dụng Android nằm trong `android/` và dùng module Gradle `:app`. Mã Android chia package theo tính năng và tách phần xử lý media. Chỉ tạo module Gradle mới khi cần khóa hướng phụ thuộc, biên dịch độc lập hoặc tái sử dụng. Rust là một thư viện riêng từ chặng 4. Chưa cần framework DI, lớp cơ sở chung, repository cho từng SDK hoặc một use case cho mỗi thanh trượt. [Hướng dẫn lớp miền của Android](https://developer.android.com/topic/architecture/domain-layer) giúp nhận diện logic đáng tách.

### Hợp đồng đa nền tảng

Mỗi hàng là cùng một trách nhiệm, chỉ tạo khi tính năng xuất hiện. Tên lớp dưới đây là đề xuất. Android và iOS không kế thừa một lớp cha xuyên ngôn ngữ. Dùng interface hoặc protocol cho hành vi thay thế được. Dùng cấu thành để ghép dịch vụ. Chỉ dùng lớp trừu tượng khi nhiều triển khai trong cùng hệ ngôn ngữ thực sự chia sẻ thuật toán và quy tắc vòng đời.

| Hợp đồng và phạm vi | Android | iOS | Điều bắt buộc giống nhau |
|---|---|---|---|
| SessionAccess, lớp ứng dụng | Trình xin quyền Android và dịch vụ lấy token | Quyền AVFoundation và dịch vụ lấy token | Báo riêng từ chối quyền, hết hạn và cấm phát. Không lộ secret |
| LiveSession, lớp ứng dụng | Adapter LiveKit Android | Adapter LiveKit Swift | Vào phòng, phát, đổi camera, dừng, rời. Mỗi nguồn tối đa một track chủ động trong phiên đầu |
| EffectControl, lớp ứng dụng | Chuyển cấu hình sang bộ xử lý GLES | Chuyển cấu hình sang bộ xử lý Metal | Cùng mã hiệu ứng, cường độ chuẩn hóa, phiên bản và phản hồi khi không hỗ trợ |
| FrameProcessor, nội bộ media | VideoProcessor và texture WebRTC | VideoProcessor và pixel buffer phù hợp | Giữ dấu thời gian gốc và quy ước hướng ảnh. Kiểu buffer riêng từng hệ |
| LandmarkSource, nội bộ media | MediaPipe Tasks Android | MediaPipe Tasks iOS | Đầu ra cùng tọa độ quy chuẩn, nhãn, độ tin cậy và mã thế hệ camera |
| MotionFilter, nội bộ media | Kotlin đối chiếu hoặc Rust qua JNI | Swift đối chiếu hoặc cùng lõi Rust qua FFI | Cùng dữ liệu vào cho kết quả trong dung sai định trước |
| AudioMixControl, lớp ứng dụng | LocalAudioTrack và bộ trộn SDK | AudioManager và bộ trộn SDK | Chỉnh riêng micro, nhạc, đầu ra kiểm âm và trạng thái tắt tiếng |
| DevicePressure, lớp ứng dụng | Trạng thái nhiệt Android và thống kê WebRTC | Trạng thái nhiệt ProcessInfo và thống kê WebRTC | Trả mức tải đã chuẩn hóa, phân biệt thiếu số liệu với máy đang mát |

**Ví dụ khi người dùng bật vệt sáng.** UI gửi ý định chọn hiệu ứng. Lớp ứng dụng kiểm tra quyền, khả năng theo dõi dáng và mức tải. Adapter áp dụng phiên bản cấu hình mới ở biên khung hình. GPU vẽ vệt sáng, SDK phát track đang có. UI chỉ báo đã bật khi adapter xác nhận đúng phiên bản. Nếu thiếu model thì hiển thị lý do và giữ cấu hình gần nhất đang hoạt động. Cả hai nền tảng phải vượt cùng kịch bản dù dùng mã khác nhau.

**Thứ dùng chung thật sự** gồm bộ dữ liệu tọa độ theo thời gian, kết quả mong đợi, quy ước màu và hướng, lược đồ sự kiện tương tác và thuật toán Rust đã được kiểm chứng. Dữ liệu thử dùng mẫu tổng hợp hoặc được phép sử dụng. Chưa thêm Kotlin Multiplatform chỉ để chia sẻ khai báo kiểu. Đánh giá lại khi logic điều phối trên hai nền tảng bắt đầu lệch nhau.

## 4. Vòng đời phiên và xử lý lỗi

Một bộ điều phối duy nhất xử lý tuần tự các lệnh và sự kiện của một phiên. UI quan sát trạng thái. Render lại UI hoặc xoay màn hình không được tự tạo phòng mới.

| Trạng thái | Điều kiện chuyển | Hành động và cách hoàn tác |
|---|---|---|
| Nghỉ | Người dùng chọn bắt đầu | Tạo mã phiên mới, kiểm tra quyền và khả năng thiết bị |
| Chuẩn bị | Có quyền | Mở xem trước có chỉ báo, xác nhận nguồn thu. Chưa gửi lên mạng khi chỉ xem trước |
| Kết nối | Người dùng xác nhận phát | Lấy token đúng phòng, kết nối và phát từng track. Nếu phát một phần rồi lỗi, thu hồi track đã phát và thông báo |
| Đang phát | SDK xác nhận các track theo cấu hình | Bật điều khiển, ghi số liệu. Máy xem xác nhận chất lượng riêng |
| Đang nối lại | Đường truyền gián đoạn | Để SDK phục hồi trước, đối chiếu track thực tế. Hủy phục hồi nếu người dùng đã dừng |
| Đang dừng | Rời phòng, thu hồi quyền, ra nền ở bản đầu hoặc lỗi nghiêm trọng | Ngăn nhận đầu vào mới, dừng thu và phát, giải phóng tài nguyên. Gọi dừng lần nữa vẫn an toàn |
| Đã dừng hoặc lỗi | Tài nguyên đã trả | Ghi lý do, chỉ khởi động lại khi có yêu cầu mới |

Mỗi callback mang mã phiên. Khi đổi camera hoặc tái tạo EGL, tăng mã thế hệ nguồn và loại kết quả cũ. Bỏ kết quả trễ vẫn phải trả buffer. Khi hủy lúc đang xin token, bỏ phản hồi đến muộn và không tự mở camera. Phân biệt lỗi có thể thử lại, lỗi cần hành động người dùng và lỗi chỉ ảnh hưởng một hiệu ứng.

Chỉ một bên mở camera và micro. Với Android, tạo track tùy chỉnh bằng [createVideoTrack](https://docs.livekit.io/reference/client-sdk-android/livekit-android-sdk/io.livekit.android.room.participant/-local-participant/create-video-track.html) và phát track đó trước khi dùng thao tác bật camera tiện ích có thể tạo track mặc định. Trên iOS, kiểm chứng [VideoProcessor](https://docs.livekit.io/reference/client-sdk-swift/documentation/livekit/videoprocessor/) với định dạng thực tế của bản SDK đã chọn.

## 5. Đường đi của video và AI

    Điện thoại phát
        Camera do SDK quản lý
            Bộ xử lý video
                Nhánh phân tích độc lập, nhận ảnh nhỏ khi rảnh
                    MediaPipe, lọc tọa độ bằng Rust, công bố kết quả có thời điểm
                Nhánh dựng hình, dùng kết quả hợp lệ mới nhất
                    Chỉnh màu, làm đẹp, ghép AR trên GPU
                        Track đã xử lý
                            Xem trước trên máy phát
                            Encoder WebRTC của SDK, mạng, SFU của LiveKit Cloud, trình duyệt Mac

Đây là đường dữ liệu mong muốn. Xác minh preview và encoder thực sự nhận khung đã xử lý trong từng SDK. Tách lớp nút bấm, chat và tim bay khỏi phần ảnh được gửi. Hiệu ứng trên cổ tay phải nằm trong hình trước khi mã hóa. Nếu SDK không chuyển preview qua cùng điểm xử lý, nối trình hiển thị vào đầu ra đã xử lý, tránh chạy shader hai lần.

### 5.1. Android trước, iOS sau

- **Android.** Đọc loại buffer, ma trận chuyển đổi, rotation và kích thước thực. Khi có texture ngoài OES, lấy mẫu bằng shader tương ứng trên EGL context tương thích. Vẽ vào texture 2D gắn framebuffer rồi trao buffer đúng loại cho WebRTC. Không ép mọi đầu vào thành OES. Nếu nhận I420, tôn trọng stride từng mặt phẳng và chọn đường chuyển màu có đo đạc.
- **iOS.** Thử [CVMetalTextureCache](https://developer.apple.com/documentation/CoreVideo/cvmetaltexturecache-q3j) với CVPixelBuffer tương thích Metal. Ánh xạ từng mặt phẳng nếu là NV12. Dùng pool pixel buffer thích hợp cho đầu ra. Giữ các đối tượng bao texture đến khi GPU hoàn thành và bên tiêu thụ đã trả. Nếu SDK đưa buffer khác, ghi nhận chi phí chuyển đổi.
- **Cả hai.** Bắt đầu với SDR. Ghi rõ khoảng màu đầy đủ hay giới hạn, ma trận chuyển YUV, không gian màu và quy ước alpha. Dùng bảng màu, chữ, lưới và bốn góc đánh số để phát hiện đỏ xanh đảo, mất chi tiết đen, sai crop và lật hai lần. Tắt HDR ở bản đầu nếu chưa kiểm thử toàn tuyến.

### 5.2. Tọa độ, thời gian và thứ tự hiệu ứng

Quy ước đầu vào chung là ảnh dựng thẳng, chưa soi gương, gốc trên trái, x tăng sang phải, y tăng xuống dưới, chuẩn hóa trong khoảng 0–1. Tách tọa độ ngoài vùng thấy được và trạng thái mất dấu. Lưu phép đổi từ ảnh gốc sang ảnh nhỏ, bao gồm crop và phần đệm. Dùng phép nghịch đảo khi đặt landmark lên ảnh phát. Chỉ soi gương bản xem trước nếu cần. Không đổi nhãn tay trái, phải theo cảm giác người xem.

Giữ timestamp gốc của frame qua renderer. Chuẩn hóa thời gian nội bộ theo đồng hồ đơn điệu, ghi rõ đơn vị ở biên mỗi SDK. Chuyển sang mili giây tăng dần cho nhận diện khi API yêu cầu. Khi hai mẫu trùng thời điểm sau quy đổi, bỏ mẫu thừa ở nhánh AI. Không sửa thời điểm phát để chữa lỗi nhận diện.

1. Trích ảnh AI từ hình gốc trước làm đẹp. Chỉ chạy [Face Landmarker](https://developers.google.com/edge/mediapipe/solutions/vision/face_landmarker) hoặc [Pose Landmarker](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker) khi có hiệu ứng cần nó.
2. Thử AI ở 10–15 lần mỗi giây với video 30 FPS. Chỉ một tác vụ đang xử lý cho mỗi bộ nhận diện. Nếu bận, bỏ mẫu mới trước khi chuyển định dạng tốn kém. Kiểm tra cách SDK báo hoàn tất hoặc bỏ mẫu.
3. Bỏ kết quả sai thế hệ, cũ hơn kết quả đã nhận hoặc quá hạn. Đo tuổi kết quả lúc vẽ. Thử mốc 100 ms cho vệt tay, điều chỉnh theo độ lệch quan sát được. Khi mất dấu, ngắt quỹ đạo thay vì nối qua đoạn mất.
4. Làm mịn và biến dạng vùng mặt trước khi gắn kính. Cập nhật điểm neo theo cùng phép biến dạng. Đặt LUT trước hoặc sau sticker theo quy ước sticker có chịu chỉnh màu hay không. Gộp các phép màu độc lập vào một lượt shader nếu kết quả giữ nguyên.
5. Tách nền cần mặt nạ đồng bộ với hình. Thử ổn định mặt nạ theo thời gian và kiểm tra viền tóc khi nhảy. Nếu hiệu ứng dùng để che nền riêng tư và mất mặt nạ, gửi khung che an toàn hoặc tạm ngưng video.

## 6. Bộ nhớ và giới hạn của zero-copy

Zero-copy chỉ được khẳng định tại một ranh giới đã kiểm tra. Chia sẻ texture có thể tránh sao chép qua CPU nhưng một lượt shader vẫn đọc và ghi bộ nhớ GPU. Encoder phần mềm hoặc yêu cầu định dạng khác có thể làm phát sinh lần chuyển đổi ngoài ứng dụng.

| Ranh giới | Quyền sở hữu và thời điểm trả | Khi không dùng chung được |
|---|---|---|
| SDK camera vào bộ xử lý | Xem frame callback là dữ liệu mượn. Nếu giữ ngoài callback phải dùng cơ chế retain và release đúng hợp đồng của SDK | Tạo bản thu nhỏ riêng cho AI, trả frame nguồn sớm |
| Camera sang AI | Bộ phân tích sở hữu ảnh nhỏ đến khi API cho phép trả. Không giữ camera để chờ model | Dùng pool cố định, bỏ mẫu khi hết chỗ |
| GPU sang preview và encoder | Mỗi đầu ra còn tham chiếu đều giữ buffer sống. Chỉ tái dùng sau khi GPU ghi xong và mọi bên đã trả | Thử pool 3 đầu ra. Nếu cạn thì bỏ frame, ghi bộ đếm và tìm bên giữ lâu |
| JVM sang Rust | Dữ liệu mượn chỉ hợp lệ trong thời hạn đã cam kết. Phần tử nhỏ theo lô có thể sao chép chủ động | Không giữ con trỏ tới mảng tạm. Nếu chạy nền, chuyển sang vùng thuộc Rust có giới hạn |
| Mixer sang DSP | Dùng buffer theo số mẫu thực, trả trước hạn callback | Thiếu nhạc thì điền im lặng cho nhánh nhạc, giữ micro nếu được phép |

**Nguy cơ đứng camera.** [SurfaceTextureHelper của WebRTC](https://webrtc.googlesource.com/src/+/refs/heads/main/sdk/android/api/org/webrtc/SurfaceTextureHelper.java) mô tả chỉ một texture nguồn có thể đang được giữ tại một thời điểm. Bất đồng bộ hóa AI bằng cách giữ chính texture đó nhiều khung liên tiếp có thể chặn nguồn. Kiểm tra lại mã WebRTC đóng gói trong SDK. Pool đầu ra riêng không gỡ được việc quên trả đầu vào.

**Ước lượng tại 720 × 1280.** RGBA8 chiếm 3,52 MiB mỗi ảnh, ba ảnh khoảng 10,55 MiB. YUV 4:2:0 8 bit liên tục khoảng 1,32 MiB mỗi ảnh trước padding. Một lượt đọc và ghi toàn ảnh RGBA ở 30 FPS tương ứng khoảng 211 MiB/s dữ liệu logic. Đây chưa tính camera, model, encoder, driver, cache hoặc nén trên chip. Đếm số lượt render, kích thước trung gian và lần chuyển I420 hoặc Bitmap trước khi chọn thuật toán mới.

**Đồng bộ GPU.** Chỉ chia sẻ texture giữa các context tương thích. Tôn trọng fence hoặc cơ chế đồng bộ của SDK, phân biệt lệnh đã gửi với GPU đã xong. Tránh glFinish, glReadPixels toàn khung và cấp phát framebuffer theo từng frame. Khi đổi kích thước, ngừng cấp từ pool cũ, chờ trả rồi hủy đúng context. Khi mất context, tạo lại shader, texture và bộ đệm, không dùng lại ID cũ.

## 7. Luồng, hàng đợi và dọn dẹp

| Nơi chạy | Công việc | Quy tắc khi quá tải |
|---|---|---|
| UI chính | Quyền, thao tác, trạng thái phiên, thống kê đã gộp | Gộp giá trị slider mới nhất, cập nhật số liệu khoảng mỗi giây, không truyền frame qua UI |
| Điều phối phiên tuần tự | Phân xử bắt đầu, dừng, đổi camera, nối lại | Hủy thao tác cũ theo mã phiên. Lệnh dừng luôn được tiếp nhận |
| Callback camera | Kiểm tra đầu vào, thông báo có khung | Không chờ AI, mạng hay ghi tệp |
| Luồng sở hữu GL hoặc hàng lệnh Metal | Dựng hình, tái dùng tài nguyên, gửi đầu ra | Không xếp hàng vô hạn. Ưu tiên khung tươi, đếm khung bỏ theo nguyên nhân |
| Worker AI | Thu nhỏ, suy luận, lọc tọa độ | Bỏ mẫu khi bận. Công bố ảnh chụp trạng thái bất biến. Đo tranh chấp GPU khi dùng delegate |
| Callback âm thanh | Trộn PCM đã chuẩn bị | Không chờ khóa, cấp phát, ghi log, gọi mạng hoặc chạy FFT |
| Worker âm thanh | Giải mã, đổi sample rate, FFT, chuẩn bị dữ liệu | Ring buffer có giới hạn. Bỏ công việc hiển thị cũ trước khi ảnh hưởng âm thanh |
| Luồng nội bộ WebRTC | Mã hóa, điều tiết mạng và gửi | Không chiếm luồng để chạy nghiệp vụ. Quan sát qua thống kê SDK |

Coroutine quản lý thời hạn công việc. Luồng có EGL context hoặc JNI gắn với thread vẫn cần đúng thread thực. Không dùng một nhóm luồng tùy ý chỉ vì mỗi lần chạy một coroutine. Tôn trọng quyền sở hữu thread của SDK khi tạo, sử dụng và đóng đối tượng.

**Thứ tự dừng.** Đánh dấu phiên đã đóng và chặn đầu vào mới. Tháo callback ở nơi SDK yêu cầu, dừng thu và hủy phát. Hủy công việc nền, trả frame đang giữ và chờ GPU hoàn tất trước khi giải phóng tài nguyên phụ thuộc. Đóng detector và lõi Rust sau lần gọi cuối, giải phóng tài nguyên GL trước context sở hữu nó. Rời phòng và trả audio focus. Nếu SDK tự hủy context khi rời phòng, hoàn tất phần phụ thuộc trước đó. Không chờ đồng bộ trên chính thread cần chạy callback trả tài nguyên.

## 8. Ranh giới Rust

- **Công cụ.** Dùng Rust stable, Cargo, [Android NDK được Rust hỗ trợ](https://doc.rust-lang.org/rustc/platform-support/android.html), [cargo-ndk](https://github.com/bbqsrc/cargo-ndk) nếu cần đóng gói và jni-rs. Bắt đầu với ABI của máy thử, kiểm tra arm64 trước. Android dùng thư viện động, iOS có thể đóng gói thư viện tĩnh qua XCFramework khi đến chặng đó.
- **Bài thử đầu.** Kotlin và Rust nhận cùng dãy gồm thời điểm, vị trí và độ tin cậy của hai cổ tay. Trả điểm đã lọc và cờ ngắt vệt. So sánh rung khi đứng yên, độ trễ lúc đổi hướng và thời gian cả lượt gọi. Mục tiêu là kiểm chứng giao tiếp và khả năng tái sử dụng. Một bộ lọc nhỏ có thể nhanh hơn nếu giữ trong Kotlin.
- **Giao diện.** Mỗi phiên sở hữu trạng thái bộ lọc. Gọi theo lô mỗi kết quả nhận diện, không gọi riêng từng tọa độ. Quy định đơn vị, kiểu số, thứ tự điểm, độ dài, phiên bản và bên giải phóng. Phân biệt dữ liệu rỗng với dữ liệu lỗi. Khi đóng, từ chối lệnh mới và đợi lệnh hợp lệ hoàn tất.
- **An toàn.** Kiểm tra kích thước, tràn số, NaN và mã phiên trước vùng unsafe. Không để panic vượt FFI, tránh thao tác có thể panic, quy định lỗi trả về. Không chuyển JNIEnv hoặc local reference qua thread. Hạn chế global reference và giải phóng đúng lúc. Xem [JNI Tips](https://developer.android.com/ndk/guides/jni-tips).
- **Chia sẻ iOS.** Cùng một lõi Rust thuần, tách keo JNI và Swift. Chọn C ABI nhỏ nếu chỉ vài hàm. Thử UniFFI nếu chi phí bảo trì hai bộ binding lớn. Không dùng đồng thời hai cơ chế cho cùng một hợp đồng khi chưa có lý do.
- **Điều kiện mở rộng.** [RustFFT](https://docs.rs/rustfft/latest/rustfft/) phục vụ phổ tần khi chặng 7 cần. Tạo kế hoạch FFT và vùng làm việc trước. Dùng SIMD hoặc NEON thủ công sau khi có profile và phép đối chiếu với bản thông thường.

Khi khởi tạo, khóa Gradle Wrapper, JDK, AGP, Kotlin, Compose BOM, LiveKit, MediaPipe, NDK, Rust toolchain và Cargo.lock theo một bộ đã build qua bản release. Kiểm tra trùng WebRTC, xung đột thư viện C++ dùng chung và [trang nhớ 16 KB](https://developer.android.com/guide/practices/page-sizes) cho mọi tệp .so, kể cả thư viện bắc cầu. Không giải quyết xung đột bằng cách tùy tiện giữ một tệp trùng tên.

## 9. Âm thanh và đồng bộ hình tiếng

Bản đầu dùng micro do SDK mở. Nhánh nhạc lấy từ tệp được phép sử dụng, giải mã ở worker, đổi về đúng sample rate, số kênh và định dạng callback rồi đưa vào bộ đệm vòng. Android thử [setAudioBufferCallback](https://docs.livekit.io/reference/client-sdk-android/livekit-android-sdk/io.livekit.android.room.track/-local-audio-track/set-audio-buffer-callback.html). iOS thử bộ trộn appAudio của LiveKit. Kiểm chứng thứ tự với khử vọng, lọc ồn và tự chỉnh âm lượng bằng bản thu phía người xem.

Phân biệt bốn hành động. Giảm riêng giọng nói, giảm riêng nhạc, tắt phần nghe tại máy phát và dừng toàn bộ track là bốn trạng thái khác nhau. Không coi đặt gain bằng 0 là đã nhả micro. Nếu SDK dừng callback khi mute track, không hứa nhạc vẫn phát. Thử trên từng nền tảng và ẩn chế độ chưa hỗ trợ.

Đếm thiếu mẫu, tràn buffer và clipping. Khi đổi tai nghe Bluetooth, kiểm tra lại định dạng và tạo lại phần phụ thuộc nếu cần. Tránh phát nhạc vào loa rồi thu lại bằng micro. Đo độ lệch bằng tiếng click và chớp sáng ở phút 0 và 15. Nếu lệch tăng dần, kiểm tra số mẫu, đồng hồ và resampling. Nếu lệch cố định, kiểm tra hàng đợi giải mã và render.

Với hiệu ứng theo nhạc, dùng vị trí mẫu nhạc thực sự được trộn làm mốc. FFT cho phổ năng lượng, cần thêm phát hiện thay đổi năng lượng và khoảng cách tối thiểu giữa các lần kích hoạt. Bỏ kết quả cũ khi video chậm. Không trì hoãn đường âm thanh để đợi shader.

## 10. LiveKit, mạng và chi phí

**Đường truyền mặc định.** Điện thoại và trình duyệt Mac kết nối cùng phòng trên LiveKit Cloud. SDK đảm nhiệm báo hiệu và kết nối WebRTC. SFU của LiveKit Cloud chuyển tiếp media cho từng người nhận. Khi có nhiều khách, mỗi người gửi track riêng và ứng dụng ghép bố cục. Dịch vụ cấp token không nhận hay chuyển tiếp video.

### Khi nào cần thêm dịch vụ backend

| Nhu cầu | Phương án ưu tiên | Khi nào cần bổ sung |
|---|---|---|
| Thử kín trên thiết bị do mình kiểm soát | LiveKit Cloud, SDK và Development Token Server | Không cần viết backend, triển khai WebRTC riêng hay vận hành máy chủ |
| Chat tạm thời, tim và quà mô phỏng | Truyền sự kiện qua LiveKit, giữ trạng thái trong phiên | Chỉ thêm cơ sở dữ liệu được quản lý khi cần lịch sử hoặc đồng bộ lâu dài |
| Mời người ngoài hoặc kiểm thử phân quyền thật | Dùng dịch vụ xác thực được quản lý và cơ chế cấp token đáng tin cậy | Nếu chưa có dịch vụ đáp ứng, dùng hàm serverless tối thiểu kiểm tra danh tính, quyền và ký token |
| Ghi hình, chuyển mã hoặc phát lại | Đánh giá dịch vụ có sẵn và hạn mức riêng | Chỉ bật khi có bài thử cụ thể và xác nhận không phát sinh phí |

Ưu tiên dịch vụ do nhà cung cấp vận hành có gói miễn phí đáp ứng nhu cầu. Giữ cách lấy token sau hợp đồng SessionAccess để đổi từ thử kín sang xác thực thật mà không đổi đường truyền media. Khi cần tự viết logic phía máy chủ, giới hạn ở phần còn thiếu và giữ khóa ký phía máy chủ.

### Phòng thử nghiệm và phòng có người ngoài

- Dùng [development token server](https://docs.livekit.io/frontends/build/authentication/development-token-server/) trong dự án riêng khi thử kín rồi tắt. Bất kỳ máy khách nào truy cập được cơ chế này đều có thể yêu cầu quyền rộng. Không dùng để chứng minh phân quyền.
- Trước khi mời người ngoài, chuyển sang [endpoint cấp token](https://docs.livekit.io/frontends/build/authentication/endpoint/) có xác thực. Server xác định danh tính, phòng, thời hạn và quyền phát theo nguồn. Người xem chỉ nhận media, cấp quyền dữ liệu riêng khi có chat. Việc mời lên phát cần cập nhật quyền từ server. Kiểm tra bằng máy khách yêu cầu vượt quyền.
- Tránh log token, bí mật, nội dung hình tiếng và landmark. Mặc định không lưu media. Chỉ đo bằng người tham gia đã đồng ý. Xóa bản thử theo kế hoạch phiên. Trước khi mở công khai phải có báo cáo, chặn, kiểm duyệt, giới hạn tần suất và ngân sách.
- Dùng sự kiện có thời hạn cho tim, tọa độ hoặc hiệu ứng ngắn. Chat cần lịch sử phải có nơi lưu và đồng bộ khi vào muộn. Quà thật và điểm có giá trị cần máy chủ xác nhận, mã giao dịch duy nhất và xử lý lặp an toàn. Giữ bản đầu ở quà mô phỏng.

### Codec và chất lượng

1. Bắt đầu bằng cấu hình SDK mặc định. Ghi codec đã thương lượng, encoder thực nếu quan sát được, lớp đang gửi, số frame mã hóa, mất gói và jitter. Đừng suy ra tăng tốc phần cứng chỉ từ tên H.264.
2. Thử VP8 và H.264 trong cùng điều kiện nếu cả hai đầu hỗ trợ. So sánh pin, thời gian mã hóa, độ nét khi nhảy và khả năng giải mã trên Mac. Để WebRTC điều khiển MediaCodec khi khả dụng. Không mở thêm encoder ngoài cho cùng một track.
3. Với một người xem, đo một lớp làm chuẩn nếu cấu hình cho phép. Khi có thiết bị yếu hoặc cửa sổ nhỏ, so sánh simulcast và [dynacast](https://docs.livekit.io/reference/client-sdk-android/livekit-android-sdk/io.livekit.android.room/-room/dynacast.html). Nhiều lớp có thể tăng chi phí phát. Kiểm tra thực tế lớp nào còn mã hóa khi không ai xem.
4. Tách lỗi mạng khỏi lỗi máy. Nếu capture ổn mà mất gói và thời gian chờ tăng, ưu tiên cơ chế thích ứng WebRTC. Nếu thời gian GPU tăng ngay cả khi mạng tốt, giảm hiệu ứng. Không chạy hai bộ điều khiển bitrate độc lập.
5. Khi vào phòng Cloud được nhưng chưa có hình, kiểm tra trạng thái phát và nhận track, đường ICE được chọn và lưu lượng thực nhận. Ghi lại trường hợp UDP bị chặn hoặc phải dùng TURN trước khi thay đổi cấu hình.

**Quyết định mặc định hiện hành (sau 10F v2, 27/12/2026):** tạm **giữ `VP8` làm mặc định** và giữ `H.264` làm tùy chọn bật tay (cả hai đều truyền tường minh `VideoEncoding(maxBitrate = 1_700_000, maxFps = 30)`). Trên Redmi Note 9 Pro (`OMX.qcom.video.encoder.vp8` / `OMX.qcom.video.encoder.avc`), sau khi bỏ `videoEncoding = null`, cả hai đều đạt `720 × 1280 @ 30 FPS`, `0` mất gói, `0` bỏ khung khi vung tay (`H.264` còn có `freezes = 0` và giải mã phần cứng `VideoToolboxVideoDecoder` trên Mac, `VP8` cần ramp ban đầu với `freezes = 4` và giải mã `libvpx`). Chưa đổi mặc định sang `H.264` vì chưa có số liệu bài bền 30 phút (pin/nhiệt tại **10H**), mới đo một phiên ngắn trên một máy Android và viewer Python (`livekit` 1.4.0) thiếu FFmpeg H.264 decoder. Xem lại quyết định sau khi hoàn tất 10H cho cả hai codec và thử trên iOS/máy thứ hai.

### Dự toán trước buổi dài

Theo dõi riêng phút tham gia và GB gửi ra theo [hạn mức LiveKit Cloud](https://docs.livekit.io/deploy/admin/quotas-and-limits/). Một host và một viewer cùng ở trong phòng 30 phút dùng khoảng 60 phút tham gia. Với một viewer nhận tổng cộng 2 Mbit/s liên tục trong 1.800 giây, tải media danh nghĩa khoảng 0,45 GB theo hệ thập phân. Thực tế còn phụ thuộc lớp chất lượng, overhead và truyền lại. Kiểm tra bảng sử dụng sau buổi đầu. Ghi hình, egress và chuyển mã có hạn mức riêng. Chưa bật mặc định.

Ngân sách nghiên cứu là 0 đồng. Đối chiếu dự toán với hạn mức còn lại của từng dịch vụ trước khi thử. Nếu không đủ, giảm số người xem, rút ngắn phiên hoặc đợi hạn mức mới. Không tự nâng gói hoặc tự chuyển sang vận hành máy chủ.

### Nghiên cứu hạ tầng tùy chọn ở chặng 11

- Chỉ khi chọn bài self-host mới thử [chạy LiveKit Server trên Mac](https://docs.livekit.io/transport/self-hosting/local/) trong mạng riêng. Không mở dịch vụ phát triển ra Internet. So sánh với Cloud trên cùng thiết bị và cấu hình. Có thể bỏ qua hoàn toàn bài này.
- Nếu phần lớn khán giả chỉ xem, đánh giá dịch vụ phát HLS có sẵn theo độ trễ, chi phí chuyển mã và băng thông. Giữ RTC cho khách cần đối thoại trực tiếp.

## 11. Đo hiệu năng và xử lý khi quá tải

### Bài đo có thể lặp lại

Mỗi lần chạy dùng cùng thiết bị, camera, ánh sáng, vị trí, độ sáng màn hình, trạng thái sạc, ứng dụng xem và mạng. Dùng bản release hoặc bản có thể profile gần release. Ghi nhiệt ban đầu và để máy nguội giữa các lượt. Làm nóng trước phép đo ngắn, chạy ít nhất ba lượt và giữ cả kết quả xấu.

| Lượt | Bật thêm | Câu hỏi |
|---|---|---|
| A | Track mặc định | Thiết bị và mạng có đạt mục tiêu gốc không? |
| B | Bộ xử lý trả nguyên hình | Chi phí gắn vào SDK là bao nhiêu? |
| C | Một shader màu | Có đọc ngược GPU, chuyển YUV hay tăng hàng chờ không? |
| D | AI riêng, sau đó thêm Rust | Chờ suy luận hay sao chép qua JNI gây trễ? |
| E | Beauty, AR và âm thanh lần lượt | Hiệu ứng nào gây tụt FPS hoặc tiếng bị ngắt? |
| F | Toàn bộ phiên live trong 30 phút | Có giảm xung, trôi tiếng hay tài nguyên không được trả không? |

**Chỉ số.** Tách FPS thu, xử lý, mã hóa, nhận và hiển thị. Ghi p50, p95 thời gian từng bước, số frame bị bỏ và lý do, tuổi landmark, độ sâu hàng đợi, số buffer đang mượn, bộ nhớ JVM, native và GPU nếu đo được. [System tracing và Perfetto](https://developer.android.com/topic/performance/tracing) cho biết thread nào chờ. Thời gian CPU gửi lệnh GL không đo được thời gian hoàn tất GPU. Dùng truy vấn thời gian GPU nếu thiết bị hỗ trợ hoặc ghi rõ thiếu dữ liệu.

**Ngưỡng đề xuất theo roadmap.** 30 FPS có khoảng cách khung 33,3 ms. Nhiều công đoạn có thể chồng lấp. Mốc này không phải độ trễ đầu cuối. Khi Wi-Fi tốt, nhắm FPS nhận trung bình ít nhất 27, trung vị trễ dưới một giây qua ít nhất 10 lần đo đồng hồ thật và ảnh nhận, FPS năm phút cuối giảm không quá 10% so với năm phút đầu. Không crash, rò tài nguyên tăng liên tục hoặc mất đồng bộ tiếng tăng theo thời gian. Nếu A chưa đạt, xử lý nguyên nhân nền trước khi kết luận filter chậm.

**Chính sách nhiệt.** Quan sát [Thermal API](https://developer.android.com/games/optimize/adpf/thermal) khi máy hỗ trợ. Thiếu số liệu thì dựa thêm vào thời gian render và khung bị bỏ. Bắt đầu ở mức đầy đủ. Khi quá tải kéo dài, lần lượt giảm tần suất và kích thước AI, giảm hạt và số lượt shader, tắt tính năng trang trí, cuối cùng giảm kích thước hoặc FPS capture. Thử chờ 30 giây ổn định trước khi nâng lại một mức để tránh dao động. Cảnh báo nhiệt nghiêm trọng được xử lý ngay, có thể dừng video hoặc phiên. Không bỏ lớp che riêng tư để lấy FPS.

## 12. Các lỗi cần chủ động tái hiện

Những hàng dưới đây là giả thuyết kiểm thử. Ví dụ [báo cáo lỗi render trên một số máy Android](https://github.com/livekit/client-sdk-android/issues/835) cho thấy cần kiểm tra theo thiết bị, chưa đủ để kết luận SDK đang chọn mắc cùng lỗi.

| Triệu chứng hoặc tình huống | Phép thử và dấu hiệu phân biệt | Hành động an toàn |
|---|---|---|
| Host thấy filter, Mac thấy ảnh thô | Bật đen trắng và kiểm tra ID track đang phát | Ghép trước encoder, bỏ đường track trùng |
| Camera đứng sau vài frame | Cố tình làm AI chậm. Theo dõi số texture chưa trả và thời gian giữ | Tách ảnh nhỏ, trả nguồn sớm, tắt nhánh AI lỗi |
| Màu sai, sọc hoặc crash trên máy khác | Thử camera trước và sau, nhiều kích thước, kiểm tra stride, rotation, sức chứa và định dạng | Chọn đường chuyển đổi đã kiểm thử hoặc từ chối cấu hình |
| Màn hình đen sau đổi camera | Đổi 10 lần xen kẽ ra nền, kiểm tra context và thế hệ nguồn | Hủy pool cũ, dựng lại tài nguyên đúng thread |
| Vệt tay xuyên màn hình | Bắt chéo tay, ra khỏi hình, quay lại với timestamp cách xa | Xóa lịch sử cũ và khởi tạo lại theo độ tin cậy |
| Mất nền che riêng tư | Ngắt model hoặc giả lập trả mask quá hạn | Che toàn khung hoặc dừng video, thông báo host |
| Nhạc ngắt khi tắt mic | So sánh giảm gain, mute track, tháo tai nghe và thay audio route | Dùng đúng điều khiển, báo giới hạn của chế độ |
| Đổi Wi-Fi sang mạng di động khi đang phát | Đếm phòng, track và callback sau reconnect, thử dừng giữa chừng | Chặn phản hồi phiên cũ, tránh phát hai lần |
| Máy nóng sau 20 phút | So nhiệt, GPU, chu kỳ AI và mất gói với lượt A | Hạ từng mức, giữ âm thanh và theo dõi hồi phục |
| Crash Rust khi rời phòng | Đóng trong lúc worker đang chạy, chạy lại phiên mới, thử dữ liệu sai | Chặn gọi mới, đợi tác vụ cuối cùng trả handle và kiểm tra FFI |
| Rời phòng nhưng máy còn dùng mic | Kiểm tra chỉ báo hệ điều hành sau dừng, lỗi kết nối và từ chối quyền | Dọn mọi nguồn thu kể cả trường hợp mới tạo một phần |
| Bản debug chạy, release lỗi native | Cài APK release trên máy và môi trường 16 KB, kiểm tra ABI, ký hiệu JNI, quy tắc rút gọn mã | Khóa bản tương thích và gỡ dependency gây xung đột |

### Kiểm thử xuyên nền tảng

- **Miền nghiệp vụ.** Giả lập quyền bị từ chối, lệnh dừng lặp, token về trễ, mất mạng rồi dừng, thiếu model và khôi phục nhiệt. Không cần mở camera.
- **Hợp đồng.** Mỗi adapter chạy cùng danh sách sự kiện đầu vào và trạng thái mong đợi. Ví dụ bắt đầu, đổi camera, nhận điểm cũ, dừng hai lần phải kết thúc ở trạng thái đã dừng, không hiện vệt cũ và không còn nguồn thu.
- **Thuật toán.** Dùng cùng chuỗi tọa độ và PCM chuẩn cho Kotlin, Rust và Swift. Chốt dung sai trước phép thử. Kiểm tra tín hiệu rỗng, nhiễu, cực trị và dữ liệu đến sai thứ tự.
- **Hình ảnh.** So sánh ảnh mẫu ở đầu ra shader trước nén, dùng dung sai theo màu và vị trí. Sau WebRTC kiểm tra lại bằng mắt và chỉ số tổng hợp vì codec có thể làm lệch pixel.
- **Thiết bị thật.** Ghi máy, ABI, hệ điều hành, camera, GPU và codec thực. Nếu chỉ có một điện thoại, công bố kết quả cho đúng máy đó. Chưa suy rộng ra toàn Android hoặc iOS.

## 13. Trình tự chốt quyết định

| Chặng trong roadmap | Việc thực hiện sớm nhất | Điều kiện đi tiếp |
|---|---|---|
| 0–2 | Khóa môi trường, dùng mẫu LiveKit, kiểm chứng máy xem và số đo A | Máy xem nhận đúng hình, tiếng và có số liệu gốc |
| 3 | Đo B và C với một track. Xác định đường texture và chủ sở hữu | Chứng minh filter lên được máy xem và không giữ frame nguồn |
| 4 | Lọc cổ tay bằng Kotlin và Rust, tính cả JNI | Có kết quả đối chiếu trước khi chuyển thêm thuật toán |
| 5–6 | Chạy mẫu MediaPipe. Thử GPUPixel và một shader riêng trên cùng dữ liệu | Giấy phép, nhiệt, độ trễ và quyền sở hữu buffer đều đạt |
| 7–8 | Dùng mixer sẵn có, mô phỏng quà trong phòng kín | Kiểm tra hình, tiếng và tương tác. Kiểm chứng phân quyền thật trước khi mời người ngoài |
| 9 | Đo 30 phút rồi nâng thời lượng có kiểm soát | Qua bài thử nhiệt, vòng đời và mạng mới thử 1080p hoặc 60 FPS |
| 10 | Đối chiếu thống kê WebRTC với mức sử dụng LiveKit Cloud | Dự toán được buổi thử tiếp theo trong hạn mức miễn phí |
| 10A–10C (P0) | Kiểm soát phát, dừng, texture và nối lại | Qua các bài thử lỗi ở mục 14 trước khi chạy phiên dài |
| 10D–10H (P1) | Kiểm chứng tương tác, viewer, mạng và nhiệt | Đủ số liệu hai đầu cho lượt F |
| 10I–10J (P2) | Mở rộng hiệu ứng, khách mời và PK | Thử từng tính năng, xác minh quyền và đo lại chi phí |
| 11 (tùy chọn) | Xem xét Swift, Metal, wgpu, HLS hoặc self-host | Chỉ thực hiện nhánh có mục tiêu nghiên cứu cụ thể |

Mỗi quyết định thay thư viện cần ghi vấn đề đã đo, phiên bản đã thử, số liệu trước và sau, lý do chọn, tác động giấy phép và cách quay lại cấu hình đã ổn định. Mốc đầu tiên chỉ cần SDK Android, một màn hình Compose, phòng thử và máy xem. Rust, AI và shader được đưa vào đúng lượt để phân biệt chi phí của từng phần.

## 14. Thiết kế sau review cho chặng 10A đến 10J

Các mục dưới đây bổ sung cho mục 3–12. Cột quan sát phản ánh mã tại `2fc387c`. Tác động khi chạy cần tái hiện bằng phép thử trong [ROADMAP.md](ROADMAP.md). Mức ưu tiên áp dụng cho công việc, không đồng nghĩa mọi rủi ro đã xảy ra trên thiết bị.

| Mức | Quan sát trong mã | Rủi ro và nơi xử lý |
|---|---|---|
| P0, 10A | `LiveKitLiveSession.connectAndPublish` bỏ qua hai kết quả Boolean của SDK 2.32.0 | Báo LIVE dù thiếu track. Adapter kiểm tra từng kết quả và hoàn tác |
| P0, 10A/C | `LiveSessionCoordinator.joinRoom` giữ mutex qua kết nối và phát | Lệnh dừng chờ mạng. Bộ điều phối sở hữu tác vụ có thể hủy |
| P0, 10B | `GpuGrayscaleVideoProcessor.renderGrayscale` dùng chung một FBO đầu ra, callback trả texture để trống | Có thể ghi đè frame còn được giữ. Adapter GPU quản lý từng lượt mượn |
| P0, 10C | `LiveLabViewModel.onCleared` khởi chạy dọn dẹp trong scope đang bị hủy | Có thể bỏ qua dừng thu. Chủ sở hữu phiên phải có đường đóng độc lập |
| P1, 10C | Hai analyzer có `release()` nhưng đường dừng chỉ đặt lại ngữ cảnh | Giữ model và executor sau khi hủy chủ sở hữu |
| P1, 10D | `sendChat` thêm tin trước khi gửi, bỏ qua kết quả. UI xóa bản nháp ngay | Mất nội dung hoặc báo thành công sai |
| P1, 10D | `parseInteraction` lấy tên và thời gian từ JSON. Luồng nhận thiếu mã phiên, chỉ lọc tin cũ khi có gói mới | Giả tên, lẫn phòng hoặc tin tồn tại quá hạn |
| P1, 10G | `AndroidThermalMonitor` đánh giá khi có callback nhưng `ThermalPolicy` cần lần đọc tiếp theo | Có thể không phục hồi sau khi nhiệt ổn định |
| P2, 10I/J | Beauty nâng cao, nhiều người phát và PK là đề xuất | Chỉ chọn sau khi có số liệu 10H và thử quyền cần thiết |

### 14.1. Điều phối phiên và vòng đời (10A, 10C)

Miền nghiệp vụ giữ luật chuyển trạng thái, nguồn bắt buộc theo vai trò và kết quả lỗi. Lớp ứng dụng tuần tự hóa các quyết định ngắn. Adapter sở hữu phòng, track và tài nguyên native của từng phiên. Thực hiện tác vụ dài bên ngoài khóa. Dùng cùng quy tắc cho coroutine Kotlin và tác vụ Swift.

1. Khi nhận lệnh bắt đầu, ghi mã phiên, cấu hình và tác vụ trong một lần cập nhật. Bỏ lần bấm lặp khi đang chuẩn bị hoặc đã phát (droppable). Không dùng debounce để bảo vệ vòng đời.
2. Xin quyền theo nguồn cần thu, lấy thông tin vào phòng và kết nối. Sau mỗi điểm chờ, kiểm tra phiên còn hiệu lực trước khi mở nguồn hoặc phát tiếp. Kết quả false và ngoại lệ đều phải đi qua nhánh dọn dẹp. Phân biệt hủy chủ động với lỗi kết nối.
3. Chỉ xác nhận LIVE sau khi mọi nguồn bắt buộc đã phát thành công. Nếu audio lỗi sau video, thu hồi video, dừng nguồn và đóng phòng thuộc lần thử đó. Viewer chỉ cần kết nối và đăng ký nhận. Trạng thái chưa có hình phải hiển thị riêng.
4. Khi dừng, vô hiệu hóa mã phiên trước, hủy tác vụ, ngắt thu cục bộ và tháo listener. Chờ trả tài nguyên ngoài khóa. Kết quả cũ chỉ được dọn tài nguyên của chính nó. Không cho hai phiên mở cùng nguồn. Không để phản hồi thống kê hoặc AI ghi đè trạng thái mới.
5. Tách dừng một buổi khỏi hủy chủ sở hữu cuối cùng. Khi còn tái sử dụng analyzer, ngừng nhận mẫu và bỏ kết quả cũ. Khi đóng hẳn, trả model trên worker sở hữu rồi đóng executor. Không khởi chạy công việc bắt buộc trong scope đã bị hủy.

**Quyền và gián đoạn.** Ghi nhận đã từng xin quyền để phân biệt lần đầu với trường hợp cần vào Cài đặt. Kiểm tra lại khi trở về. Khi mất quyền hoặc ra nền, ngừng thu và chờ người dùng chủ động phát lại. Với cuộc gọi hoặc đổi đường âm thanh, phản ánh tình trạng nguồn thực tế, giữ lựa chọn tắt tiếng và không tự mở lại nguồn đã dừng.

**Reconnect.** Để SDK nối lại trong cùng phiên, không tạo phòng thứ hai. Khi phục hồi, đối chiếu danh sách publication, nguồn, trạng thái mute và subscription với cấu hình hiện hành. Chỉ bổ sung nguồn thiếu khi được phép. Nếu bị từ chối quyền hoặc token hết hạn và không thể phục hồi, kết thúc có lý do, yêu cầu thông tin hợp lệ mới. Không lặp vô hạn hoặc tái sử dụng token của phòng khác.

Trên iOS với LiveKit Swift 2.21.0, callback theo chế độ reconnect báo cả nối nhanh khi `Room.connectionState` vẫn là `connected`. Sau nối lại toàn bộ, adapter chờ tối đa 2 giây để xác nhận đúng một publication mới cho camera và micro. SDK phát lại bất đồng bộ và có thể bỏ track đang mute. Nếu thiếu track sau thời hạn, đóng phiên và chờ người dùng chủ động phát lại. Đã xác nhận các nhánh này với nguồn tổng hợp trên simulator qua Cloud.

**Kiểm thử.** Adapter giả tạm dừng ở từng bước lấy token, connect, publish video và publish audio. Chèn dừng, thu hồi quyền hoặc mở phiên kế tiếp rồi trả kết quả trễ. Đếm số lần mở, thu hồi và giải phóng. Trên máy thật xác nhận camera, micro và track từ máy xem. Tách lỗi khi đang kết nối khỏi lỗi khi đang nối lại.

### 14.2. Pool đầu ra và đồng bộ GPU (10B)

- Phân biệt texture nguồn mượn từ camera, texture đầu ra và ảnh nhỏ cho AI. Thử pool cố định 2–3 đầu ra theo kích thước, định dạng và thế hệ context. Một texture RGBA8 1280 × 720 cần khoảng 3,52 MiB chưa tính phần đệm. Đo đỉnh bộ nhớ cả khi xoay hoặc thay pool.
- Mỗi phần tử đi qua các trạng thái rảnh, đang ghi, đang được đọc và chờ hoàn tất. Chỉ xuất sau khi xác lập thứ tự ghi và đọc giữa các context. Gắn callback trả tham chiếu cuối của buffer, chuyển việc thu hồi về luồng sở hữu. Chỉ cho mượn lại sau khi mọi bên trả và GPU hoàn tất. `glFlush` đơn lẻ chưa chứng minh điều này.
- Xác minh đường đồng bộ mà SDK hỗ trợ trước khi chọn fence. Khi hết chỗ, bỏ frame mới và tăng bộ đếm. Không chờ encoder trên luồng camera, không cấp thêm vô hạn, không tự xuất hình gốc khi cần che riêng tư.
- Khi đổi nguồn, ngừng cấp từ thế hệ cũ. Thu hồi đúng thế hệ, không xóa ID cũ trong context mới. Nếu chưa chứng minh được an toàn, vô hiệu hóa hiệu ứng trang trí hoặc dừng video cần che. Trên iOS kiểm tra riêng vòng đời CVPixelBuffer và hoàn tất lệnh Metal.
- Bài thử giữ một đầu ra qua nhiều frame kế tiếp, trả sai thứ tự và dừng khi còn bên mượn. Theo dõi số đang mượn, đỉnh sử dụng, thời gian chờ, số bỏ và số trả muộn. Đối chiếu mẫu hình đánh số ở viewer trước khi kết luận zero-copy tại từng ranh giới.

#### Quyết định 10B trên Android ngày 26/12/2026

Đã đối chiếu AAR của LiveKit Android 2.32.0 và `io.github.webrtc-sdk:android-prefixed:150.7871.10` với [SurfaceTextureHelper](https://webrtc.googlesource.com/src/+/refs/heads/main/sdk/android/api/org/webrtc/SurfaceTextureHelper.java), [TextureBufferImpl](https://webrtc.googlesource.com/src/+/refs/heads/main/sdk/android/src/java/org/webrtc/TextureBufferImpl.java), [BufferQueue](https://source.android.com/docs/core/graphics/arch-bq-gralloc) và [đồng bộ Android](https://source.android.com/docs/core/graphics/sync). Khi nâng SDK, kiểm tra lại thứ tự callback ở bản đóng gói.

1. Một callback trả tham chiếu cho FBO dùng chung không xác nhận GPU ở context khác đã đọc xong. API TextureBuffer của bản này không trao đổi fence đầu ra với mọi consumer. Chọn đường SurfaceTexture của SDK, không chèn glFinish mỗi frame. WebRTC và Android thực hiện phần đồng bộ hàng đợi đồ họa.
2. `TextureLeases` giới hạn ba lượt đang xử lý hoặc đang được giữ, kể cả khi thay pool. Mỗi lượt có số thứ tự và quyền trả đúng ô. Đã hết chỗ thì bỏ frame mới, không gửi xen frame gốc. `TextureOutputPool` tạo từng ô khi cần. Mỗi ô có một EGL window surface và một SurfaceTextureHelper với context chia sẻ riêng. Ba ô không giới hạn tổng buffer nội bộ mà driver và BufferQueue cấp phát.
3. Luồng camera vẽ shader trực tiếp lên surface của ô, swap rồi khôi phục draw/read surface cũ. Giữ FBO thu nhỏ riêng cho AI. Luồng helper gọi updateTexImage, cung cấp texture OES với transform của hệ thống. Chuyển tiếp đúng rotation và timestamp nguồn. Tuần tự hóa việc giao cho sink và bỏ kết quả về trễ sau frame mới, passthrough, đổi nguồn hoặc dừng.
4. Khi tham chiếu cuối được trả, bản SDK này đưa returnTextureFrame vào hàng đợi của helper trước khi gọi `FrameRefMonitor.onDestroyBuffer`. Callback trả lượt mượn logic. Lần cập nhật texture tiếp theo vẫn do helper điều phối. Khi đóng, dừng listener trên luồng helper, trả cả lượt chưa nhận callback và để helper hoãn hủy nếu còn bên đọc. Tách shader cũ trước khi gửi công việc giải phóng về context sở hữu.
5. Nếu EGL không hỗ trợ surface hoặc shader lỗi, tắt hiệu ứng trang trí cho lần thu đó. Để quay về đường gốc, chọn Tắt AR và cường độ 0%. Không dùng fallback này cho lớp che riêng tư. Chi phí tăng gồm luồng helper, chuyển surface và buffer đồ họa. Chưa xác nhận zero-copy toàn đường, thời gian GPU riêng hoặc đỉnh VRAM. Không suy rộng sang Metal.

Bộ thử dùng [AndroidX Test Runner 1.7.0](https://developer.android.com/jetpack/androidx/releases/test) và JUnit chỉ trong androidTest. Hai PeerConnection dùng WebRTC sẵn có, video tổng hợp và codec phần mềm trên cùng thiết bị. Không có máy chủ riêng, không cần token và không lưu ảnh. Phép đọc I420 trong bộ thử phục vụ đối chiếu mẫu. Xem số đo và giới hạn tại chặng 10B của [ROADMAP.md](ROADMAP.md).

### 14.3. Điều phối tương tác và cập nhật UI (10D)

| Nhu cầu | Cơ chế | Khi quá tải hoặc hủy |
|---|---|---|
| Bắt đầu, dừng, thay đổi quyền | Tuần tự hóa thay đổi trạng thái, bỏ lệnh bắt đầu trùng | Lệnh dừng không xếp sau hàng chờ chat |
| Thay cấu hình hiệu ứng | Giữ cấu hình mới nhất, hủy tác vụ chuẩn bị đã lỗi thời khi an toàn | Trả tài nguyên cũ, giữ hiệu ứng hợp lệ đến khi thay thành công |
| Tìm kiếm người tham gia nếu có | Debounce sau khi ngừng gõ, hủy tìm kiếm cũ | Bỏ kết quả trễ. Không áp dụng cho thao tác gửi |
| Thả tim | Cộng dồn từng lần chạm, throttle nhịp gửi theo cửa sổ 250 ms | Gửi một tổng gia tăng mỗi cửa sổ có dữ liệu, xóa phần chờ khi rời phiên |
| Chat | Giới hạn gửi có phản hồi, gom cập nhật UI theo lô thử nghiệm 100 ms | Hàng đợi hữu hạn, báo quá tải và đếm phần bỏ. Không xóa nháp nếu bị giới hạn |

**Hợp đồng gói.** Thống nhất phiên bản, loại, ID và nội dung hoặc số tim tăng thêm. Kiểm tra kích thước, độ dài tối đa 120 ký tự và biên số đếm trước khi cộng. Lấy danh tính từ participant của SDK, gắn mã phiên cục bộ tại listener. Bỏ gói không xác định được nguồn. Chống trùng theo phiên, người gửi và ID trong cửa sổ hữu hạn, ban đầu 256 ID. Không lấy quyền hoặc danh tính từ trường tự khai.

**Giao nhận.** Chat dùng kênh reliable với trạng thái đang gửi, đã gửi vào SDK hoặc lỗi. Khi thử lại dùng cùng ID. Thành công cục bộ chưa xác nhận người xem đã nhận. Tim dùng lossy, chấp nhận chênh lệch giữa máy. Nếu cần điểm PK chính xác, cần nguồn điểm có thẩm quyền. Trong thử kín, đánh dấu khoảng trống sau reconnect thay vì giả định kênh có lịch sử. Chỉ thêm dịch vụ lưu và lấy bù khi có yêu cầu.

**Hiển thị.** Dùng đồng hồ đơn điệu cục bộ cho thời gian chờ và tuổi tin. Lập lịch theo tin sắp hết hạn, hủy lịch khi dừng. Tách phần quan sát chat, tim, video và thống kê trong Compose hoặc SwiftUI. Giới hạn animation đồng thời, không tạo renderer mới khi cập nhật bộ đếm. Dùng đồng hồ giả kiểm tra sát biên cửa sổ, hết hạn trong phòng yên lặng và nhận gói cũ sau đổi phiên.

### 14.4. Máy xem, mạng và thống kê (10E–10H)

- **Vai trò.** Viewer chỉ đăng ký nhận và có thể gửi dữ liệu nếu được cấp quyền. Host và khách chỉ phát nguồn được phép. Điều hành là quyền riêng. UI phản ánh quyền thực tế, adapter ánh xạ lỗi dịch vụ về miền nghiệp vụ. Giữ Development Token Server cho thử kín theo mục 10. Khi cần quyền khác nhau mà công cụ thử không cấp được, ghi nhận giới hạn và dùng kiểm thử giả cho luật cục bộ.
- **Phân lớp.** Simulcast cung cấp nhiều lớp từ máy phát. Thử Dynacast để giảm công mã hóa lớp không có nhu cầu. Thử Adaptive Stream phía nhận theo kích thước và độ hiển thị renderer. Kiểm tra hỗ trợ từng SDK, codec và lớp thực tế. Thay một biến mỗi lượt, quay về một lớp khi chi phí nhiệt vượt lợi ích.
- **Thống kê.** Lấy mẫu thử mỗi giây ngoài callback media. Tính bitrate bằng chênh lệch byte nhân 8 chia thời gian thực giữa hai mẫu. Đặt lại đường cơ sở khi đổi track, SSRC hoặc bộ đếm giảm. Phân biệt FPS thu, gửi, giải mã và hiển thị. Ghi RTT, jitter theo ms, tỷ lệ mất gói theo khoảng, thời gian đứng hình và thời gian từ mất mạng đến frame nhận lại. Không dùng RTT thay độ trễ đầu cuối.
- **Nhiệt.** Giảm tải ngay khi nóng lên. Khi có tín hiệu nguội, lên lịch đọc lại sau 10 giây bằng đồng hồ đơn điệu. Hủy hoặc thay lịch khi mức nhiệt đổi, phiên dừng hoặc thế hệ thay đổi. Nếu không đọc được, ghi thiếu dữ liệu. Kiểm thử bằng thời gian ảo và đối chiếu thiết bị thật.
- **Nghiệm thu.** Đối chiếu cửa sổ đo hai đầu. Tính FPS trung bình bằng tổng frame hiển thị chia thời lượng, kể cả thời gian đứng hình. So sánh năm phút cuối với năm phút đầu theo cùng cách. Nếu thiếu mẫu hoặc FPS đầu bằng 0, ghi không đủ căn cứ. Báo riêng phiên ổn định và bài gây lỗi có chủ đích.

### 14.5. Hiệu ứng và nhiều người phát (10I–10J)

Dùng hợp đồng ở mục 3 cho lựa chọn hiệu ứng, trạng thái vai trò và lỗi. Kotlin interface và Swift protocol có cùng hành vi quan sát được. Adapter giữ kiểu texture, renderer, âm thanh và đối tượng SDK của từng nền tảng. Dùng chung mẫu kiểm thử xoay, đối xứng, mất nhận diện và mất track. Chỉ chia sẻ thuật toán thuần qua Rust khi có số đo hoặc lợi ích tái sử dụng rõ ràng.

Ưu tiên mẫu LiveKit, MediaPipe và các dự án ở mục 2. Đo từng bước LUT, lưới mặt, mask phân vùng và ghép nền trước khi kết hợp. Lấy đặc trưng nhịp từ dữ liệu âm thanh được phép sử dụng trên worker riêng. Không chờ AI hoặc FFT trong callback. Khi quá tải, bỏ trang trí trước, giữ âm thanh và lớp che riêng tư.

Android dùng trình chọn tệp của hệ thống và đọc LUT một lần qua URI. `CubeLut` đóng gói từng lát màu xanh dương thành ô RGBA. Luồng EGL tải atlas khi chọn LUT hoặc khi tạo lại context. Shader OES/RGB nội suy từ hai lát liền kề trong cùng lượt dựng khung hình trước mã hóa. Khi tải texture thất bại trong cùng context, renderer giữ texture trước đó và UI báo lỗi. Có thể dùng nút Gỡ LUT để quay về các chỉnh màu sẵn có.

Phổ âm thanh dùng cửa sổ 256 mẫu baseband sau mixer. Worker bỏ cửa sổ nếu callback đang ghi, chỉ phân tích mẫu mới của phiên đang hiển thị và tái sử dụng các buffer FFT. UI chỉ nhận ba mức phổ để hiển thị cục bộ. Mẫu âm thanh ở trong RAM.

Với đồng phát, thử ghép track tại từng client trước. Ánh xạ ô hiển thị theo người tham gia và nguồn, thay subscription khi track được tạo lại. Khách rời thì tháo renderer của khách, giữ nguyên nguồn host. Bố cục cục bộ không tạo video tổng hợp chung. Chỉ nghiên cứu trộn trên dịch vụ khi có yêu cầu đầu ra chung và đã đánh giá chi phí. Quà mô phỏng không có giá trị tiền tệ. Quyền chặn trên dịch vụ và điểm PK chính thức cần kiểm chứng riêng trước khi mời người ngoài.
