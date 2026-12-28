# Live Lab

Lộ trình thực hành livestream Android với Kotlin, Rust, GPU shader và LiveKit Cloud.

## Đích đến

Dùng điện thoại Android phát video dọc khi người dẫn nhảy, có nhạc nền, filter làm đẹp và vệt sáng bám theo cổ tay. Người xem trên trình duyệt Mac nhìn thấy hiệu ứng, nghe được nhạc lẫn giọng nói và có thể tương tác. Khi máy nóng hoặc mạng yếu, ứng dụng tự giảm tải và vẫn giữ cuộc live.

Ưu tiên đầu tiên là giữ hình và tiếng ổn định suốt buổi. Bắt đầu với mục tiêu 720 × 1280 ở 30 FPS. Chỉ thử 1080p hoặc 60 FPS sau khi đo trên máy thật. Các con số dưới đây là mục tiêu thí nghiệm, chưa phải kết quả đo.

**Ngân sách nghiên cứu là 0 đồng.** Dùng LiveKit Cloud trong hạn mức miễn phí và WebRTC tích hợp trong SDK. Bản thử kín giữa điện thoại và Mac không cần tự viết backend, triển khai máy chủ hay tự cài đặt giao thức WebRTC. Khi cần thêm chức năng, ưu tiên dịch vụ do nhà cung cấp vận hành có gói miễn phí phù hợp.

## Cách học

Đi theo thứ tự dưới đây. Mỗi chặng kết thúc bằng một bản chạy được, một phép thử và một ghi chú về điều đã học. Có thể tách phần âm thanh ra học ngay sau chặng 4. Mỗi lần chỉ thay đổi một yếu tố để biết điều gì làm kết quả tốt hơn.

| Chặng | Kết quả cần nhìn thấy |
|---|---|
| 0–2 | Mac xem và nghe được buổi live từ Android, có số liệu ban đầu |
| 3–4 | Người xem thấy filter GPU và ứng dụng gọi được Rust qua JNI |
| 5–7 | Sticker bám mặt, vệt sáng theo tay, hiệu ứng khớp nhạc |
| 8–9 | Có tương tác trong phòng, tự giảm tải và phục hồi sau gián đoạn |
| 10 | Giải thích đường truyền và dự toán mức sử dụng LiveKit Cloud |
| 11 (tùy chọn) | Chọn bài nghiên cứu nâng cao theo nhu cầu, kể cả self-host |

## Kiến trúc và trách nhiệm

| Thành phần | Trách nhiệm ban đầu |
|---|---|
| Kotlin và Jetpack Compose | Quyền truy cập, vòng đời, giao diện, điều khiển phòng và hiệu ứng |
| LiveKit Android và WebRTC | Thu camera, micro, quản lý track, thương lượng codec, mã hóa và truyền dữ liệu |
| OpenGL ES và GLSL | Xử lý màu, làm đẹp và ghép hiệu ứng lên khung hình trước khi phát |
| MediaPipe | Trả về tọa độ khuôn mặt, cơ thể và mặt nạ phân vùng khi cần |
| Rust qua JNI | Xử lý tọa độ theo thời gian, nhận diện động tác và xử lý tín hiệu âm thanh khi có lợi |
| LiveKit Cloud | Chuyển tiếp media và dữ liệu giữa các thành viên trong phòng thử nghiệm |

Đường đi của hình ảnh dự kiến

    Camera do LiveKit mở
        Khung hình kèm thời điểm và hướng xoay
            Nhánh phân tích giảm độ phân giải, chạy bất đồng bộ
                MediaPipe và Rust trả về tọa độ kèm thời điểm
            Nhánh dựng hình dùng kết quả hợp lệ gần nhất
                Shader xử lý màu và ghép hiệu ứng
                    Track đã xử lý
                        Màn hình xem trước
                        WebRTC mã hóa và gửi đến người xem

Kotlin gửi tham số điều khiển. Tránh chuyển ảnh thô qua JNI mỗi khung hình. Chỉ chuyển tọa độ, tham số hoặc khối mẫu âm thanh khi cần. Kiểm chứng từng lần sao chép bằng đo đạc. Chưa giả định toàn tuyến giữ được dữ liệu trên GPU.

Ở bản đầu, mỗi thiết bị chỉ có một thành phần sở hữu camera. Nếu học CameraX riêng, đóng phiên đó trước khi LiveKit mở camera. Chỉ thay bộ thu hình mặc định khi có yêu cầu cụ thể như điều khiển phơi sáng mà SDK chưa đáp ứng.

## Chặng 0. Chuẩn bị phòng thử nghiệm

- Kiểm kê điện thoại thật, phiên bản Android, chip, RAM, camera, GPU, mức OpenGL ES và khả năng mã hóa phần cứng. Ghi rõ thông số nào mới là khả năng công bố, thông số nào đã đo.
- Kiểm tra Android Studio, JDK, Android SDK, ADB và khả năng chạy bản release để đo. Chọn phiên bản tương thích rồi khóa phiên bản khi khởi tạo ứng dụng. NDK và Rust để chặng 4.
- Dùng Mac làm máy xem. Tạo dự án LiveKit Cloud riêng trên gói miễn phí. Trước mỗi buổi, so sánh số phút tham gia và dung lượng dự kiến với hạn mức còn lại. Nếu thiếu, rút ngắn hoặc hoãn buổi thử. Dùng tai nghe để tránh hú.
- Dùng hai danh tính riêng trong cùng phòng. Bật Development Token Server có sẵn trên LiveKit Cloud cho buổi thử kín rồi tắt. Không đưa API secret, token hay khóa ký vào Git hoặc APK.

**Đạt khi** ADB nhận máy, biết cách xem hạn mức và đã xác định được thiết bị phát, thiết bị xem. Chưa cần thuê VPS.

## Chặng 1. Phát được buổi live đầu tiên

**Học** Kotlin cơ bản, coroutine, trạng thái Compose, quyền Android, vòng đời, phòng, người tham gia, track và thao tác phát hoặc nhận track.

- Dựng một màn hình dọc có xem trước, vào phòng, rời phòng, đổi camera, tắt micro và trạng thái kết nối.
- Dùng LiveKit Android tạo track camera và micro. Trình duyệt Mac vào cùng phòng bằng ứng dụng mẫu LiveKit có hỗ trợ nhận video. Tắt camera và micro phía Mac.
- Thử từ chối quyền, thu hồi quyền, khóa màn hình, ra nền và quay lại. Bản đầu dừng thu khi ra nền và yêu cầu người dùng chủ động phát lại.
- Kiểm tra camera trước với một tờ giấy có chữ. Có thể soi gương ở bản xem trước, chữ bên người xem phải đọc được.

**Đạt khi** xem và nghe liên tục 10 phút, vào và rời phòng 5 lần, đổi camera không tạo track trùng, sau khi kết thúc camera và micro được giải phóng.

**Kết quả ghi nhận 26/12/2026 (bản `38bedc4`, Redmi Note 9 Pro `joyeuse` + LiveKit Meet trên Mac)**
- Đã kiểm tra: cold start, từ chối và thu hồi quyền `CAMERA`, mở xem trước (`Camera ID: 1`), đổi camera trước/sau khi xem trước và khi đang phát (xác nhận qua ảnh chụp thật; không tạo track trùng), tắt/bật micro (người dùng xác nhận tiếng ổn), ra nền (`HOME`) nhả camera và không tự phát lại, xem trước soi gương còn phía Mac không bị lật.
- Vòng lặp vào/rời phòng: đạt 5/5 lượt (`remoteTiles: 1` khi vào, `remoteTiles: 0` và `Active Camera Clients: []` sau mỗi lần rời).
- Development Token Server: đã tắt lại sau mỗi buổi thử (`Token server disabled`). Không lưu secret hay token vào Git/APK.
- Chưa chạy: phiên giữ live liên tục 10 phút.

**Nhánh iOS của chặng 1.** Đã chạy 5 vòng trên iPhone 16 Pro Simulator iOS 27.0 với tín hiệu thử, kiểm tra Home khi xem trước và các nhánh nối lại bằng API debug của LiveKit. Ngày 28/12/2026, iPhone 11 chạy iOS 18.5 đạt 5/5 vòng LiveKit Cloud với camera và micro thật. Mac nhận đúng một track mỗi loại khi phát và còn 0 track khi dừng hoặc chuyển sang Cài đặt. Nút **Mở Cài đặt** mở đúng trang quyền Live Lab. Sau khi ngắt cả Wi-Fi và dữ liệu di động bằng Chế độ máy bay, app nối lại và Mac nhận lại hai track. Xem [kết quả trên iPhone 11](ios/README.md#kết-quả-trên-iphone-11).

| Ca bổ sung trên iPhone 11 | Kết quả |
|---|---|
| Chiều chữ ở camera trước | Đạt. Người dùng đưa tờ `LIVE LAB 123` trước camera. Mac nhận dạng đúng chuỗi từ khung video giải mã mà không lật ảnh hoặc lưu khung hình. |
| Home trong lúc phát | Đạt. Người dùng vuốt về màn hình chính, Mac gỡ cả hai track và còn 0 track. Khi mở lại, Live Lab ở **Sẵn sàng**, có thông báo dừng do ra nền, và chỉ phát sau thao tác mới. |
| Khóa màn hình trong lúc phát | Đạt. Người dùng khóa bằng nút sườn rồi mở khóa. Mac gỡ cả hai track và còn 0 track. Live Lab trở về **Sẵn sàng** và không tự phát lại. |
| Phát liên tục 10 phút (bản Release kiểm đo, `video/VP8`, Wi-Fi) | Đạt thời lượng ở lượt 2 (`628,0 s` tổng, `624,8 s` đo, dừng sạch về **Sẵn sàng**, Mac về `0` track). Lượt 1 dừng an toàn ở `374,2 s` (`23,05 FPS`, `803,6 kbps`, `jitter tb 67,39 ms`, `lost=310`, `freezes=92`) do mất gói nặng rồi reconnect chỉ công bố lại audio. Lượt 2: `17.315` khung hình, **`27,66 FPS`**, **`1.078,6 kbps`**, `jitter tb 18,08 ms`, `lost=162`, `dropped=174`, `freezes=175`, `max_video_gap_ms=4.526,9 ms`; kích thước `540×960` (`210` mẫu), `180×320` (`84`), `360×640` (`7`), `270×480` (`6`), `720×1280` (`6` mẫu cuối ở `30 FPS`, `jitter 5 ms`). Audio `314/314` cửa sổ có tín hiệu (`62.739` khung, `max_audio_gap_ms=59,0 ms`). Đã tách lỗi `missingTracksAfterReconnect` khỏi lỗi quyền token trên iOS (`19/19` unit test đạt). |

## Chặng 2. Đo đường truyền khi chưa có hiệu ứng

**Học** FPS, thời gian khung hình, bitrate, codec, độ trễ, mất gói, jitter và sự khác nhau giữa FPS giao diện với FPS video.

- Chạy cùng một bài thử gồm đứng yên, xoay đầu, vung tay nhanh và nhảy toàn thân. Giữ cố định vị trí, ánh sáng, độ sáng màn hình và mạng.
- Ghi số khung hình thu, mã hóa, gửi, giải mã và hiển thị khi công cụ cung cấp. Ghi riêng độ phân giải yêu cầu và thực nhận.
- Mở đồng hồ tính mili giây trên Mac cạnh cửa sổ xem live. Hướng camera vào đồng hồ, chụp cùng lúc đồng hồ thật và hình đồng hồ nhận về. Lấy hiệu hai số ở ít nhất 10 lần. Đây là phép đo gần đúng có tính cả độ trễ màn hình.
- Thu thống kê WebRTC phía trình duyệt, dùng Perfetto để tìm luồng bị chặn. Không dùng thời gian khứ hồi mạng thay cho độ trễ hình ảnh đầu cuối.

**Đạt khi** có bảng số liệu gốc cho ít nhất 3 lượt cùng điều kiện. Mục tiêu đầu tiên là trung vị độ trễ dưới 1 giây trên Wi-Fi tốt. Nếu vượt, xác định thời gian mất ở khâu thu, xử lý, truyền hay hiển thị trước khi tăng chất lượng.

**Kế hoạch đo gốc lượt A (dự kiến)**
- Điều kiện cố định: Redmi Note 9 Pro (`joyeuse`, Android 12 API 31) bản `release`, không sạc pin (hoặc ghi rõ nếu có sạc), độ sáng màn hình cố định, cùng vị trí đặt máy và ánh sáng, cùng Wi-Fi, 1 host dọc 720 × 1280 @ 30 FPS + 1 viewer (`meet.livekit.io` trên Brave Mac, tắt camera/micro phía Mac). Để máy nguội về trạng thái nhiệt tương đương giữa 3 lượt.
- Kịch bản mỗi lượt (5 phút): đứng yên (60 s) -> xoay đầu (60 s) -> vung tay nhanh (60 s) -> nhảy toàn thân (60 s) -> nghỉ đối chiếu đồng hồ (60 s).
- Nguồn số liệu:
  - Phía Mac (Brave): `chrome://webrtc-internals` (FPS nhận/giải mã, độ phân giải thực nhận, bitrate, codec thương lượng, jitter, packet loss, RTT, đường ICE).
  - Độ trễ đầu cuối gần đúng: mở đồng hồ mili giây trên Mac cạnh cửa sổ xem live, chụp tối thiểu 10 mẫu đồng hồ thật và hình đồng hồ nhận về để lấy trung vị và max (ms).
  - Phía Android: `dumpsys thermalservice`, `dumpsys meminfo com.livelab.app`, `dumpsys battery` và Perfetto trace ngắn để tìm luồng bị chặn.
- Mẫu ghi 3 lượt gốc A (chưa đo):

| Lượt A | Độ phân giải / FPS nhận | Codec thực dùng | Bitrate / jitter / mất gói | Độ trễ trung vị / max (ms) | Nhiệt / RAM / ghi chú |
|---|---|---|---|---|---|
| A1 (26/12/2026, debug `38bedc4`, mute mic 2 đầu) | `588 × 331` (yêu cầu `720 × 1280`) / `29.76 FPS` (tb 5 s, `0` dropped) | `video/VP8` (`libvpx` decoder) | `1,301.7 kbps` / `jitter 5 ms` / `0` mất gói (`2,052` gói), RTT `63–65 ms` (`srflx` UDP) | Chưa đo đồng hồ (cần ≥ 10 mẫu thủ công) | Pin `82%` (không sạc), `28.4 °C`, `Thermal Status: 0`, PSS `~212 MiB` |
| A2 (26/12/2026, debug + `FLAG_KEEP_SCREEN_ON`, `1920 × 1080`, 30 s, mute mic 2 đầu) | `588 × 331` (không tăng sau 30 s) / `29.87–29.99 FPS` (`0` dropped) | `video/VP8` | `1,297.2–1,297.3 kbps` / `jitter 7–8 ms` / `0` mất gói, RTT `53–55 ms`, avail `~2.05 Mbit/s` | Chưa đo đồng hồ | Pin `81%` (không sạc), `28.0 °C`, `Thermal Status: 0`, giữ màn hình sáng ổn định đủ 30 s |
| A3 (26/12/2026, `simulcast = false`, `adaptOutputToDimensions = true`, `1920 × 1080`, mute mic 2 đầu) | `600 × 338` / `30.08 FPS` (`0` dropped) | `video/VP8` | `1,685.3 kbps` (+30%) / `jitter 6 ms` / `0` mất gói, RTT `66–67 ms`, avail `~2.66 Mbit/s` | Chưa đo đồng hồ | Xác định cần log `buffer.width × height` / `rotation` trong `VideoProcessor` ở chặng 3 |
- **Đo độ trễ đầu cuối Chặng 2 ngày 27/12/2026 (`live-lab-latency-s2`, APK `PUBLISH_MAX_BITRATE_BPS = 1_700_000`, `VP8`, Redmi Note 9 Pro camera sau hướng vào `MAC CLOCK (ms)` -> Mac Chromium `meet.livekit.io`, tắt mic 2 đầu, đã tắt lại Development Token Server):**
  - `LiveLabStats` phía host: `540 × 960` / `30–31 FPS` / `1669,4–1737,0 kbps`, `jitter 6,1–8,6 ms`, `RTT 63,0–68,8 ms`, `lost = 0`, `thermal = NORMAL`, `ql = bandwidth`, `tKbps = 1700`, `enc = OMX.qcom.video.encoder.vp8`.
  - `11` mẫu ảnh chụp (chênh `giờ Mac gốc − giờ trong khung video`): `249, 250, 267, 234, 233, 233, 251, 250, 233*, 233*, 206* ms` (`*` có chồng bóng chữ nhẹ ~`10 ms` do phơi sáng camera).
  - **Tổng hợp (`n = 11`):** nhỏ nhất **`206 ms`**, **trung vị `234 ms`**, trung bình **`239,9 ms`**, **max `267 ms`** — đạt xa mục tiêu `< 1000 ms`. (Vẫn còn cần đo trôi hình–tiếng 15 phút ở Chặng 7.)

**Nhánh iOS Chặng 2 (iPhone 11, iOS 18.5, bản Release kiểm đo, camera sau, `video/VP8`, Wi-Fi, ngày 28/12/2026):**

| Lượt iOS | Độ phân giải / FPS nhận | Codec thực dùng | Bitrate / jitter / mất / bỏ / freeze | Độ trễ đồng hồ (ms) | Ghi chú |
|---|---|---|---|---|---|
| iOS-A1 (`TR_VCwDDVtZrTofqd`, `336,4 s`, chưa kèm 5 pha chuyển động) | `720×1280` (`121` mẫu), `360×640` (`45`), `540×960` (`3`) / **`29,80 FPS`** (`min 18,98`) | `video/VP8` | `1.590,1 kbps` / `jitter tb 7,27 ms` / `lost 2` / **`dropped 0`** / `freezes 14` | Chưa giải mã được (`0` mẫu `clock`) | Audio `169/169` cửa sổ (`max_gap 86,9 ms`), dừng sạch về `0` track |
| iOS-front (`TR_VCQwWFrD5Hdxck`, `234,3 s`, camera trước) | **`720×1280` (`118/118` mẫu)** / **`29,93 FPS`** (`min 26,49`) | `video/VP8` | `1.666,3 kbps` / `jitter tb 6,62 ms` / **`lost 0`** / **`dropped 0`** / `freezes 13` | Chưa đo | Dừng sớm theo yêu cầu; audio `118/118` cửa sổ (`max_gap 106,3 ms`), dừng sạch về `0` track |

## Chặng 3. Filter GPU đầu tiên mà người xem nhìn thấy

**Học** YUV và RGB, texture, EGL context, vertex shader, fragment shader, framebuffer, hướng xoay và vòng đời bộ đệm.

- Tạo track có VideoProcessor ngay từ đầu. Thử chuyển nguyên khung hình qua bộ xử lý trước khi thêm shader. Kiểm tra loại bộ đệm thực tế trên máy.
- Viết filter đen trắng có thanh chỉnh cường độ, sau đó thêm tương phản và LUT màu. Ưu tiên dùng lại texture và framebuffer. Theo dõi số lần đọc dữ liệu từ GPU về CPU.
- So sánh ba lượt gồm không gắn bộ xử lý, gắn bộ xử lý giữ nguyên hình và bật shader. Tách chi phí tích hợp khỏi chi phí hiệu ứng.
- Thử bật tắt liên tục, đổi camera, xoay máy, phục hồi sau khi ứng dụng ra nền. Kiểm tra khung hình đen, sai màu, ảnh bị lật và tài nguyên GPU không được giải phóng.

**Đạt khi** Mac thấy thay đổi màu cùng lúc với thao tác của host sau độ trễ truyền, không phải phát lại track mỗi lần chỉnh. Nếu chỉ bản xem trước đổi màu, quay lại kiểm tra điểm ghép hiệu ứng trước bộ mã hóa.

**Kết quả ghi nhận 26/12/2026 (Redmi Note 9 Pro `joyeuse` + LiveKit Meet trên Mac)**
- Đã gắn `GpuGrayscaleVideoProcessor` (tái dùng `GlShader`, `GlTextureFrameBuffer`, `TextureBufferImpl`, `YuvConverter` của WebRTC, không đọc ngược CPU). Khi `0%` chuyển nguyên khung hình (passthrough); khi `> 0%` chạy shader luminance cho cả `OES` và `RGB`.
- Nguyên nhân gốc độ phân giải trước đó bị thấp: khi truyền dọc `720 × 1280` kèm `adaptOutputToDimensions = true`, frame thực đến `VideoProcessor` chỉ là `338 × 600` (`rot = 270°`, `OES`). Đổi sang `1280 × 720` ngang với `adaptOutputToDimensions = false` (và `simulcast = false`):
  - Log `LiveLabFrame`: `Frame 1280x720 rot=270 type=OES grayscale=0.9485219` (đầu phiên `640x360` rồi tự lên `1280x720`).
  - WebRTC `inbound-rtp` phía Mac (`1920 × 1080`, tắt mic 2 đầu): **`720 × 1280` dọc @ `30 FPS`**, `video/VP8`, `rtt 64 ms`, `jitter 6 ms`, `0` mất gói, `2` dropped / `1,340` frames, `avail ~4.03 Mbit/s`.
- Xác nhận hình ảnh trên Mac: `0%` đủ màu, ~`94%` đen trắng rõ nét ngay trong phiên mà không cần phát lại track.
- Chưa chạy: so sánh định lượng 3 lượt (không processor / passthrough / bật shader) với tương phản & LUT màu, và bài thử đổi camera liên tục trong lúc bật shader.

**Nhánh iOS Chặng 3 (`e82232a`, iPhone 11, iOS 18.5, ngày 28/12/2026).**
- Thêm `GrayscaleVideoProcessor` (`CIContext` + `CIColorControls` + `CVPixelBufferPool` tương thích IOSurface/Metal; `0%` passthrough không sao chép). Gắn trước bộ mã hóa qua `LiveKitLiveSession`.
- Đạt `21/21` kiểm thử `LiveLabTests` trên simulator và đã cài bản Release chạy trên iPhone 11.
- **Đo tách chi phí trên iPhone 11 thật (`MediaCostBenchmarkTests`, `-O`, `720×1280` `32BGRA`, `10` warmup + `60` mẫu, ngày 29/12/2026):** `0%` passthrough **`p50 = 0,000 ms` / `p95 = 0,000 ms`** (zero-copy); `100%` grayscale Core Image **`p50 = 1,544 ms` / `p95 = 2,041 ms` / `avg = 1,707 ms`**.

## Chặng 4. Rust thực hiện một tác vụ có thể đo

**Học** ownership, borrowing, slice, cấp phát, luồng, ABI, JNI và cách phân định quyền sở hữu dữ liệu giữa Kotlin và Rust.

- Cài NDK, Rust target phù hợp ABI máy thật và công cụ build cần thiết. Bắt đầu với một thư viện dùng chung nhỏ để Kotlin gọi qua JNI.
- Dùng chuỗi tọa độ cổ tay giả lập có nhiễu và dấu thời gian. Viết thuật toán làm mượt đơn giản trên Kotlin để đối chiếu, sau đó triển khai tương đương bằng Rust.
- Viết kiểm thử cho điểm đứng yên, đổi hướng nhanh, mất dấu, thời điểm trùng và dữ liệu sai. Xác định hành vi khi giải phóng phiên đang xử lý.
- Đo bản release với cùng đầu vào, gồm cả chi phí gọi JNI và sao chép. So sánh sai số, độ trễ khi đổi hướng, thời gian xử lý và số lần cấp phát.

**Đạt khi** kết quả hai bên khớp trong sai số đã định, gọi theo lô và không giữ tham chiếu đã hết hạn. Nếu Rust không cải thiện hiệu năng, ghi kết quả và chỉ giữ ở nơi có lợi về an toàn, dùng chung hoặc tốc độ.

**Kết quả ghi nhận 26/12/2026 (Redmi Note 9 Pro `joyeuse`, Android 12 API 31, bản `release` arm64-v8a)**
- Kiến trúc Rust tách 2 crate trong `rust/`:
  - `rust/motion-core` (`rlib` + `staticlib`, 0 dependency, dùng lại được cho iOS sau này): `WristFilterConfig`, `FilteredPoint`, `WristSmoother`, `smooth_batch_slices`.
  - `rust/motion-jni` (`cdylib`, `jni 0.21`): cầu nối JNI gọi theo lô với sao chép vùng mảng và `catch_unwind` không để panic vượt biên FFI.
- Thư viện native: `android/src/main/jniLibs/arm64-v8a/liblivelab_motion.so` (`398 KB`), cả 4 `LOAD` segment căn chỉnh `0x4000` (16 KB) xác nhận bằng `llvm-readelf -l`.
- Kiểm thử: `cargo test -p motion-core` đạt `6/6` (`0.00s`); `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease --no-daemon` đạt (`0` cảnh báo/lỗi).
- Đo `MotionBenchmark` trên thiết bị thật (`50` lượt warmup + `500` lượt đo, ký debug keystore để chạy local):
  - `n=64`: `maxErr=0.0`, `mismatchFlags=0`, Kotlin `p50=38.91 µs` / `p95=55.47 µs`, Rust+JNI `p50=3.23 µs` / `p95=8.02 µs`.
  - `n=1024`: `maxErr=0.0`, `mismatchFlags=0`, Kotlin `p50=26.20 µs` / `p95=58.33 µs`, Rust+JNI `p50=23.13 µs` / `p95=26.88 µs`.
- Chưa kiểm chứng: chạy toàn bộ `.so` bắc cầu (WebRTC/JNA) trên kernel 16 KB thật.

**Nhánh iOS Chặng 4 (chưa commit, ngày 29/12/2026).**
- Thêm C ABI `livelab_motion_smooth_batch` trong `rust/motion-core/src/lib.rs` (0 dependency, `catch_unwind`, kiểm tra `null`/`len`), header + `module.modulemap` tại `ios/Frameworks/MotionCore/include/` và script tái tạo `scripts/build_ios_motion_xcframework.sh`.
- Đóng gói `ios/Frameworks/MotionCore.xcframework` gồm `ios-arm64` và `ios-arm64_x86_64-simulator`; liên kết vào `ios/LiveLab.xcodeproj` qua adapter `ios/LiveLab/Adapters/Media/RustMotionFilter.swift`.
- Kiểm thử: `cargo test -p motion-core` đạt `7/7`, bản Release `generic/platform=iOS` biên dịch/liên kết sạch, `LiveLabTests` (gồm 3 bài `RustMotionFilterTests`) đạt **`37/37` trên 4 suite** (`iPhone 16 Pro` simulator).
- **Tích hợp & benchmark trên iPhone 11 thật (iOS 18.5, `50` warmup + `500` lượt đo, ngày 29/12/2026):** đã nối `RustMotionFilter.smoothBatch` vào `WristTrailHistory.snapshot(nowNs:)` trong `PoseTrailAnalyzer.swift` (fallback về điểm gốc nếu lỗi FFI).
  - `Debug Swift (-Onone)` vs `Release Rust`: `n=64` (`maxErr=0,0`, `mismatchFlags=0`) Swift `p50=20,83 / p95=43,71 µs` vs Rust `p50=19,17 / p95=40,04 µs`; `n=1024` Swift `p50=316,46 / p95=342,50 µs` vs Rust `p50=267,75 / p95=292,79 µs`.
  - **`Release Swift (-O)` vs `Release Rust`**: `n=64` (`maxErr=0,0`, `mismatchFlags=0`) Swift **`p50=1,33 / p95=1,46 µs`** vs Rust **`p50=1,88 / p95=2,46 µs`**; `n=1024` Swift **`p50=18,83 / p95=19,08 µs`** vs Rust **`p50=21,38 / p95=21,71 µs`**.
  - Kết luận: giữ `RustMotionFilter` vì **khớp tuyệt đối và dùng chung lõi `rust/motion-core` với Android**; không có lợi thế tốc độ so với Swift `-O` do chi phí cấp phát mảng đầu ra và biên C ABI.

## Chặng 5. Beauty và AR khuôn mặt

**Học** điểm mốc khuôn mặt, hệ tọa độ camera và màn hình, phép biến đổi, mặt nạ và xử lý bất đồng bộ.

- Chạy Face Landmarker cho một người. Bắt đầu ở tần suất thấp hơn video, bỏ qua khung cũ khi AI đang bận. Đo tuổi của kết quả tại lúc vẽ.
- Vẽ điểm mốc để kiểm tra xoay, crop và lật. Gắn kính ảo theo mắt, thử nghiêng đầu và quay ngang.
- Làm mịn có giới hạn vùng da, giữ chi tiết mắt và môi. Sau đó thử biến dạng lưới nhẹ để chỉnh khuôn mặt. Có nút trả về ảnh gốc.
- Khi mất mặt, giảm dần rồi tắt hiệu ứng. Không để sticker đứng yên giữa màn hình.

**Đạt khi** người xem thấy kính bám đúng mặt, không lật sai phía, hiệu ứng biến mất khi người dùng ra khỏi khung. Ghi chi phí riêng của AI và shader.

**Kết quả ghi nhận 26/12/2026 (Redmi Note 9 Pro `joyeuse` + LiveKit Meet trên Mac)**
- Thư viện & model: khóa `com.google.mediapipe:tasks-vision:0.10.33` (`libmediapipe_tasks_jni.so` `10 MB` `arm64-v8a`, 3/3 `LOAD` segment căn chỉnh `0x4000` = 16 KB) và `android/src/main/assets/face_landmarker.task` (`3,758,596` bytes, giấy phép **Apache License 2.0**, không dùng nhận diện danh tính).
- Kiến trúc nhánh AI bất đồng bộ: `MediaPipeFaceAnalyzer` chạy trên luồng riêng `livelab-face-ai`, chỉ đọc ảnh màu gốc thu nhỏ tối đa `256 px` từ FBO phụ khi worker rảnh (`minIntervalMs = 100 ms`), không giữ `TextureBuffer` camera, bỏ kết quả lệch `sessionId`/`sourceGeneration`. Đã sửa lỗi lệch gốc đồng hồ ở `ageMs` bằng `submittedRealtimeNs = SystemClock.elapsedRealtimeNanos()`.
- Số liệu thực đo trên Redmi Note 9 Pro (`1280 × 720 rot=270 type=OES`):
  - Xem trước cục bộ: `face=true`, `478` điểm mốc, `inf=59 ms`, `age=60 ms`, `dropped=5` (không crash); `face=false` trả về `0` điểm.
  - Thử kín lên LiveKit Meet trên Mac (tắt mic/camera 2 đầu): 478 điểm mốc hiển thị đúng mặt và không bị lật ngược phía người xem; `inf=54–71 ms`, `age=55–75 ms`, `dropped=9`. Trong giai đoạn WebRTC tăng dần `180×320 -> 270×480` (`video.getVideoPlaybackQuality()`): trung bình `~22.2 FPS` (`420` khung / `18.9 s`), `dropped=4/420` (`~0.95%`), `corrupted=0`.
- Trực quan GPU: đã scale `gl_PointSize` theo độ phân giải (`min(w, h) * 0.008`, tối thiểu `2.0 px`), thêm kính ảo AR bám tâm mắt trái (`33`, `133`) và mắt phải (`362`, `263`) có góc nghiêng, tròng tối mờ + gọng xanh ngọc, tự giữ `150 ms` rồi mờ dần tắt trong `350 ms` khi mất mặt; 3 chip `Tắt AR` / `Điểm mốc` / `Kính ảo` xác nhận qua ảnh chụp thật trên Redmi Note 9 Pro.
- Chưa chạy: làm mịn vùng da/biến dạng lưới và đo tách riêng chi phí GPU shader so với AI ở lượt dài 720p30.

**Nhánh iOS Chặng 5 (`e2fd594`, iPhone 11, iOS 18.5, ngày 28/12/2026).**
- Dùng Apple Vision có sẵn (`VNDetectFaceLandmarksRequest`, `0 MB` model ngoài, không rủi ro giấy phép). `FaceOverlayAnalyzer` chạy hàng đợi riêng `com.livelab.face-ai`, thu nhỏ ảnh `≤ 256 px` sang `CGImage` độc lập, hủy theo `generation`, giữ `150 ms` và mờ dần `350 ms` khi mất mặt.
- Vẽ điểm mốc và kính ảo nghiêng trong `GrayscaleVideoProcessor` trước encoder với picker `Tắt AR` / `Điểm mốc` / `Kính ảo`.
- Đạt `23/23` kiểm thử `LiveLabTests` và người dùng đã xác nhận trực quan trên iPhone 11.
- **Đo tách chi phí trên iPhone 11 thật (`MediaCostBenchmarkTests`, `-O`, `720×1280 -> 144×256`, `5` warmup + `30` mẫu, ngày 29/12/2026):**
  - Core Image downscale + `createCGImage`: **`p50 = 0,521 ms` / `p95 = 0,838 ms`**.
  - Vision `VNDetectFaceLandmarksRequest`: **`p50 = 6,431 ms` / `p95 = 8,142 ms`** *(ảnh tổng hợp không có mặt nên chỉ đo bước dò mặt `VNFaceDetectorRevision2`, chưa cộng thêm bước khớp điểm mốc khi có mặt thật)*.

## Chặng 6. Hiệu ứng nhảy toàn thân

**Học** Pose Landmarker, vận tốc theo thời gian, độ tin cậy, làm mượt quỹ đạo và ghép nhiều lớp hình.

- Dùng tọa độ hai cổ tay để tạo vệt sáng có độ dài theo thời gian. Dùng Rust để thử lọc nhiễu và phát hiện động tác giơ tay.
- Thử bắt chéo tay, xoay người, nhảy nhanh và đi ra khỏi khung. Ngắt vệt khi mất dấu để tránh nối hai vị trí xa nhau.
- Thêm từng hiệu ứng độc lập gồm bóng chuyển động, viền sáng theo mặt nạ cơ thể và thay nền. Chỉ bật đồng thời sau khi đo chi phí từng loại.

**Đạt khi** quay được bài thử 60 giây có chuyển động nhanh, xem lại từ phía Mac và xác định được ngưỡng giảm tần suất nhận diện trước khi video bị giật.

**Kết quả ghi nhận 26/12/2026 (Redmi Note 9 Pro `joyeuse`, Android 12 API 31)**
- Model & giấy phép: giữ nguyên `com.google.mediapipe:tasks-vision:0.10.33`, tải `android/src/main/assets/pose_landmarker_lite.task` (`5.5M`, SHA-256 `59929e1d1ee95287735ddd833b19cf4ac46d29bc7afddbbf6753c459690d574a`, giấy phép **Apache License 2.0**).
- Kiến trúc: `MediaPipePoseAnalyzer` (worker `livelab-pose-ai`, chỉ bật khi chọn chip `Vệt tay`, tắt `faceAnalyzer`) trích cổ tay trái (`15`) và phải (`16`), nối qua `WristTrailHistory` (`24` mẫu / `900 ms`) -> **`RustMotionFilter`** (`liblivelab_motion.so`, 4/4 `LOAD` segment căn chỉnh `0x4000`, `cargo test` `6/6`).
- Tinh chỉnh từ số liệu thật:
  - Nâng `DEFAULT_MIN_INTERVAL_MS` từ `80 ms` lên `110 ms`: `dropped` giảm từ `+11/4s` (`42 -> 49 -> 53`) xuống `+0/6s` (đứng yên `11` và `15`).
  - Nâng `maxGapMs` mặc định lên `260 ms` đồng bộ cả `rust/motion-core` lẫn Kotlin để không ngắt nhầm giữa các mẫu Pose cách nhau `110–150 ms` nhưng vẫn ngắt sạch khi mất tay thật (`leftV=0.42 < 0.5 -> leftN=0`).
  - UI 4 chip (`Tắt AR`, `Điểm mốc`, `Kính ảo`, `Vệt tay`) xếp gọn 1 hàng có `horizontalScroll`; vệt sáng GPU vẽ 2 lớp (glow ngoài + lõi sáng).
- Số liệu thực đo (`1280 × 720 rot=270 type=OES`): `pose=true`, `leftN=8`, `rightN=8`, `leftV=0.72–0.99`, `rightV=0.76–0.99`, `inf=69–74 ms`, `age=71–74 ms`, `dropped=15` (không tăng), không crash. Xác nhận vệt sáng hồng magenta nối liền mạch dọc cổ tay phải qua ảnh chụp thật.
- Chưa chạy: bài thử nhảy 60 giây phát lên Mac viewer, bóng chuyển động, viền sáng phân vùng và thay nền.

**Nhánh iOS Chặng 6 (`bc45599`, iPhone 11, iOS 18.5, ngày 28/12/2026).**
- Dùng `VNDetectHumanHandPoseRequest` (`maximumHandCount = 2`, `minConfidence = 0.2`, ảnh `≤ 384 px`, nhịp `33 ms` / ~30 Hz) thay cho `VNDetectHumanBodyPoseRequest` (trả `poses=0` khi chụp cận cảnh).
- `WristTrailHistory` giữ `24` mẫu / `900 ms`, `maxGap = 260 ms`, `maxJumpDistance = 0.25`. Sửa lỗi đảo màu 2 vệt tay trên cảm biến ngang xoay dọc (`1280×720`, `._90` / `._270`) bằng trục `y` khi khởi tạo mới kết hợp ghép láng giềng gần nhất khi cả 2 vệt đang hoạt động. Vẽ dải Bézier bậc hai 2 lớp (cyan trái, magenta phải) trong `GrayscaleVideoProcessor`.
- Đạt `25/25` kiểm thử `LiveLabTests` và người dùng đã xác nhận trực quan trên iPhone 11.
- **Bài vung tay 60 giây phát lên Mac (`live-lab-ios-s6-60s`, `Vệt tay` đã nối `RustMotionFilter`, `video/VP8`, ngày 29/12/2026):** `70,1 s` (`36` mẫu), **`720×1280`** (`28` mẫu) / `540×960` (`8` mẫu lúc vung tay nhanh), **`29,99 FPS`** trung bình (`min 29,47`, `max 30,47`), bitrate **`1687,4 kbps`** (`1410,0–1807,4`), jitter **`2,28 ms`** (`max 5,0 ms`), `2127` frames, **`dropped=0`**, **`lost=0`**, **`freezes=0`**. Đã tắt `Development token server` sau buổi thử.

## Chặng 7. Nhạc nền, micro và đồng bộ

**Học** PCM, sample rate, kênh âm thanh, bộ đệm, gain, clipping, độ trôi đồng hồ và xử lý tiếng vọng.

- Dùng tín hiệu thử tự tạo hoặc nhạc có quyền sử dụng. Kiểm tra SDK đang dùng cho phép trộn hoặc đưa âm thanh đã xử lý vào track ở đâu trước khi viết bộ trộn.
- Phát riêng micro, riêng nhạc rồi trộn hai nguồn. Cho phép chỉnh âm lượng độc lập. Thử tai nghe, loa ngoài và thay đổi thiết bị âm thanh.
- Dùng Rust thử xử lý từng khối PCM. Tránh cấp phát và chờ khóa trên luồng âm thanh. Đo số lần thiếu mẫu.
- Dùng xung âm kèm chớp sáng để so độ lệch hình và tiếng ở đầu và cuối phiên. Sau đó thử FFT để điều khiển hiệu ứng theo nhạc.

**Đạt khi** máy xem nghe được cả hai nguồn, tắt từng nguồn độc lập, không bị vỡ tiếng ở mức thử và không có độ trôi tăng rõ sau 15 phút.

**Kết quả ghi nhận 26/12/2026 (Redmi Note 9 Pro `joyeuse` + LiveKit Meet trên Mac)**
- API sử dụng: `room.audioProcessingController.capturePostProcessor` (`AudioProcessorInterface`, `bypassCapturePostProcessing = false`) chạy **sau** WebRTC AEC/NS/AGC; phát audio với `AudioTrackPublishOptions(dtx = false, red = true)`.
- Kiến trúc `MixerCapturePostProcessor`: **không lock, không cấp phát, không I/O, không log** trong `processAudio`; `ByteOrder.LITTLE_ENDIAN`; xử lý bố cục **planar sub-band** (chỉ trộn hợp âm La trưởng `220/277/330 Hz` tự sinh vào `band == 0` với bước đọc phân số theo `numFrames * 100.0`, áp `micGain` cho mọi band trên).
- Số liệu đo `AnalyserNode` (48 kHz, `fftSize = 8192`) phía Mac viewer:
  - Chỉ micro (`Micro: 100%`, `Nhạc thử: 0%`): `rms = 0.00005`, `peak = 0.00021`, `peakDb = -119.9 dB`.
  - Interleaved (bản đầu, `Nhạc thử: 76%`): `rms = 0.00389`, `peak = 0.01965`, `peakDb = -85.1 dB`, `peakHz = 2085.9 Hz`.
  - **Planar `band == 0` (sau khi sửa)**: **`rms = 0.11522`** (~`30×`), **`peak = 0.31478`** (không vỡ tiếng/clipping), đỉnh **`-35.6 dB`** (**`+49.5 dB`** so với bản interleaved).
- Đã kiểm thử `AudioMixModelsTest` (bao gồm `band == 0` planar + `micGain = 0` trên band trên), `lintDebug` và `assembleDebug` đạt; đã tắt Development token server sau buổi thử.
- Chưa chạy: đo độ trôi đồng hồ hình-tiếng sau 15 phút bằng xung âm + chớp sáng, đo phổ thuần khi `Micro: 0%` và FFT điều khiển hiệu ứng theo nhạc.

**Nhánh iOS Chặng 7 (`bb61be3`, iPhone 11, iOS 18.5, ngày 28/12/2026).**
- Thêm `AudioMixerProcessor` (`AudioCustomProcessingDelegate`, không khóa/cấp phát/log/I/O trong callback), trộn hợp âm La trưởng `220 / 277,18 / 329,63 Hz` vào `band 0` của bộ đệm planar sub-band với bước đọc phân số `Double` (`step = defaultSampleRate / (band0End * 100.0)`), áp `micGain` lên mọi band.
- Kiểm chứng live qua LiveKit Cloud (`live-lab-ios-s7-0bb88e`) bằng Mac FFT probe: `Micro 100% / Music 0%` (`rms = 0,00078–0,00597`), `Micro 0% / Music 0%` (`rms = 0,00012–0,00030`, im lặng), `Micro 0% / Music ~80%` (**`rms = 0,0487–0,0612`** ~`200×`, **`peak = 0,237–0,346`**, không vỡ tiếng).
- Đạt `27/27` kiểm thử `LiveLabTests`. Chưa đo trôi hình-tiếng 15 phút và chưa chạy FFT điều khiển hiệu ứng trên iOS.
- **Ghi chú gộp phiên 30 phút ngày 27/12/2026 (`live-lab-10h-s7`):** đã chạy xuyên suốt 30,5 phút (`88.222.560` mẫu audio nhận, `concealed = 20.532` ≈ `0,023%`, `lost = 21`, `jitter = 2 ms`) và phát đủ 3 xung chớp sáng + bíp `1 kHz` tại `t = 0 / 15 / 30 phút`. Do không ghi file media để giữ quyền riêng tư mặc định, **chưa đo số ms lệch giữa xung âm và chớp sáng** ở đầu/cuối phiên. Đã bổ sung script đo ngoại tuyến `scripts/av_sync_measure.py` (dùng `ffmpeg signalstats` + `silencedetect`, không bật lưu mặc định) và kiểm chứng trên clip giả lập lệch `+67,0 ms` (đo ra đúng `delta_ms: 0.04 -> 67.04`, `drift_ms: 67.0`).

## Chặng 8. Tương tác và phân quyền

- Dùng dữ liệu LiveKit cho chat thử nghiệm, thả tim và quà mô phỏng. Giới hạn tần suất, gom sự kiện và đặt thời gian hết hạn cho hiệu ứng.
- Phân biệt hiệu ứng giao diện như tim bay với hiệu ứng cần ghép vào video như vương miện bám đầu. Kiểm tra khi người xem vào muộn.
- Dùng thiết bị hoặc tab thứ hai do mình kiểm soát để mô phỏng khách mời, chia đôi màn hình và PK. Đếm điểm bằng dữ liệu thử.

**Đạt khi thử kín** nếu khách vào hoặc rời không làm host mất track và sự kiện đến trùng không tăng điểm hai lần.

**Trước khi mời người ngoài**, tắt cơ chế cấp token phát triển. Ưu tiên dịch vụ xác thực có sẵn và chỉ bổ sung hàm cấp token phía máy chủ khi cần. Kiểm tra người xem không thể tự cấp quyền phát dù sửa ứng dụng. Đây là điều kiện mở phòng cho người ngoài, không chặn việc đo hiệu năng nội bộ ở chặng 9.

**Kết quả ghi nhận 26/12/2026 (Redmi Note 9 Pro `joyeuse` + LiveKit Meet trên Mac)**
- API data channel LiveKit `2.32.0`: `localParticipant.publishData(data, reliability, topic = "livelab-interaction")` (`RELIABLE` cho chat, `LOSSY` cho tim) và `RoomEvent.DataReceived`.
- Kiến trúc: `InteractionPolicy` thuần trong `domain/InteractionModels.kt` (chống trùng FIFO `256` ID, rate limit tim `250 ms` / chat `500 ms`, tối đa `6` tin / TTL `30 s`). Giao diện `Tin nhắn thử` / `Gửi` / `Tim (n)` nằm ở lớp UI thuần, không ghép vào video phát đi.
- Kiểm thử: `InteractionModelsTest` đạt (chống đếm đôi ID trùng, rate limit, TTL/giới hạn số tin); `lintDebug` và `assembleDebug` đạt.
- Thực đo trên Redmi Note 9 Pro (đang phát, tắt mic 2 đầu): bấm `Tim` 3 lần (2 lần sát nhau `< 250 ms` + 1 lần sau `400 ms`) -> hiển thị đúng `Tim (2)`; gửi `"hello stage8"` -> hiện `host: hello stage8` và xóa ô nhập sạch; đã tắt Development token server sau buổi thử.
- Giới hạn: `meet.livekit.io` không có UI hiển thị custom topic `"livelab-interaction"` nên chưa xác nhận gói nhận trực tiếp phía trình duyệt Mac; chưa kiểm tra khách mời/PK chia đôi màn hình và chưa dựng endpoint cấp token phía máy chủ (bắt buộc trước khi mời người ngoài).

**Nhánh iOS Chặng 8 (`2218a73`, iPhone 11, iOS 18.5, ngày 28/12/2026).**
- Thêm `InteractionModels.swift` (`InteractionPolicy` + `InteractionWire`, tương thích `v=1`, `topic="livelab-interaction"`, chống trùng FIFO `256` theo `(sessionId, sender, id)`, throttle tim `250 ms` tối đa 4 lần gửi/giây, cooldown chat `500 ms`, tối đa `6` tin, TTL `30 s`, giữ nguyên `id` khi thử lại).
- Kiểm chứng live 2 chiều qua LiveKit Cloud (`live-lab-ios-s8-cfc756`): Mac -> iPhone (`mac-probe: mac-probe-ios-s8`, tim `3`), iPhone -> Mac (`2× HEART count=1`, `CHAT "hello-ios-s8"`). Đạt `30/30` kiểm thử `LiveLabTests`. Chưa có backend cấp token phía máy chủ.

## Chặng 9. Duy trì hiệu năng khi máy nóng và mạng yếu

- Chạy liên tục 30 phút, sau đó 60 và 120 phút nếu máy ổn định và còn hạn mức. So sánh 5 phút đầu với 5 phút cuối. Đo trạng thái nhiệt, pin, bộ nhớ, FPS và độ trễ.
- Khi máy nóng, thử giảm tần suất AI, kích thước ảnh phân tích, số hạt và số lượt shader trước khi hạ FPS hoặc độ phân giải. Tôn trọng cảnh báo nhiệt của hệ điều hành.
- Khi mất gói hoặc băng thông giảm, quan sát cơ chế thích ứng của WebRTC trước khi can thiệp. Thử Wi-Fi sang mạng di động, mất mạng ngắn và kết nối lại.
- Đặt khoảng chờ trước khi tăng chất lượng trở lại để tránh thay đổi liên tục. Thử mất camera, cuộc gọi đến và rời phòng trong lúc đang kết nối lại.

**Đạt khi** bản 720p30 qua bài thử 30 phút không crash, không tăng bộ nhớ liên tục, không nhân đôi track sau kết nối lại. Mục tiêu ban đầu trên mạng tốt là FPS nhận trung bình ít nhất 27 và không giảm quá 10% ở cuối phiên so với đầu phiên. Điều chỉnh theo máy dựa trên số liệu.

**Kế hoạch & công cụ đo chặng 9 (đã chuẩn bị 26/12/2026)**
- Chính sách giảm tải: `ThermalPolicy` (`domain/ThermalPolicy.kt`) có hysteresis cooldown `10 s` (giảm tải ngay khi nóng, chờ ổn định đủ `10 s` mới nâng lại; không bao giờ giảm chất lượng tiếng hay lớp bảo vệ riêng tư):
  - `NORMAL` (`status 0–1`): Face `100 ms`, Pose `110 ms`, bật AI trang trí.
  - `MODERATE` (`status 2`): Face/Pose hạ về `250 ms`.
  - `SEVERE` (`status >= 3`): tắt AI trang trí (`allowDecorativeAi = false`), giữ video/audio cốt lõi.
- Bộ lắng nghe Android Thermal API (`API 29+`): `AndroidThermalMonitor` (`adapter/AndroidThermalMonitor.kt`), log `LiveLabThermal`.
- Script thu số liệu tự động: `scripts/soak_collect.sh [interval_sec] [samples] [output.csv]` (dùng `box-adb`, xuất CSV `timestamp,thermal_status,battery_pct,temp_c,pss_kb`, không ghi serial/IP/token).
- Kịch bản chuẩn 30 phút (60 mẫu × `30 s`): 5 phút đầu (`0–5m`) so với 5 phút cuối (`25–30m`), đối chiếu thêm `FPS` / `dropped` phía Mac (`getVideoPlaybackQuality()` / `chrome://webrtc-internals`).
- Kết quả smoke test `scripts/soak_collect.sh 5 3` (26/12/2026, Redmi Note 9 Pro `joyeuse`, trạng thái nghỉ): thu đủ 5 cột CSV (`thermal_status = 0`, pin `71% -> 70%`, nhiệt `21.3 °C -> 21.2 °C`, RAM PSS `120,887 -> 136,252 -> 136,014 KB`); đã gắn `AndroidThermalMonitor` vào `LiveKitLiveSession`, `ThermalPolicyTest` / `lintDebug` / `assembleDebug` đạt. Chưa chạy lượt bền 30 phút phát live `720p30`.

**Nhánh iOS Chặng 9 (`b2fc523`, iPhone 11, iOS 18.5, ngày 28/12/2026).**
- Thêm `ThermalPolicy.swift` (`hysteresis` phục hồi `10 s` kèm `pendingRecoveryDelayMs`, `MetricSource`, `SessionStatsSnapshot` giữ `nil` hiển thị `--` thay vì `0`, `computeBitrateKbps` xử lý reset counter/`dt <= 0`).
- Nối `ProcessInfo.thermalStateDidChangeNotification`, `LocalVideoTrack(..., reportStatistics: true)`, `TrackDelegate.didUpdateStatistics`, nhịp AI động trên `FaceOverlayAnalyzer` / `PoseTrailAnalyzer` / `GrayscaleVideoProcessor` và bảng `StatsPanel` (`Thống kê` / `Ẩn thống kê`).
- Đạt `32/32` kiểm thử `LiveLabTests` và đã cài bản Release qua Wi-Fi lên iPhone 11. Chưa chạy bài bền 30 phút 720p30 (`10H`) trên iPhone.

## Chặng 10. Hiểu đường truyền và hạn mức LiveKit Cloud

- Vẽ lại hành trình từ token, báo hiệu, ICE, STUN, TURN đến SFU. Giải thích vì sao có thể vào phòng nhưng chưa chắc đã nhận được video.
- Dùng thống kê WebRTC trên Mac để xác định đường kết nối và lớp video thực nhận. Nếu còn hạn mức, thêm một người xem để so sánh lưu lượng.
- Ước tính số phút tham gia và dữ liệu gửi ra theo số người xem, thời lượng và bitrate. Đối chiếu với bảng sử dụng trên Cloud sau buổi thử.

**Đạt khi** giải thích được vai trò của SDK, dịch vụ cấp token và SFU, đồng thời ước tính được thời lượng thử tiếp theo trong hạn mức miễn phí.

**Tài liệu hoàn thành 26/12/2026 (gói LiveKit Cloud `Build` miễn phí, hard cap `$0.00`)**

1. Sơ đồ đường truyền đầu cuối

```text
[1. Token]        Thiết bị phát/xem -> Dịch vụ cấp token (dev token server khi thử kín;
                  backend xác thực khi mời người ngoài) -> JWT chứa room, identity, grants.
                         |
[2. Signaling]    LiveKit SDK mở WebSocket (WSS) tới LiveKit Cloud kèm JWT.
                  Trao đổi SDP offer/answer, track publication và danh sách ICE candidates.
                         |
[3. ICE/STUN]     WebRTC thử ghép đường UDP trực tiếp qua STUN (srflx) để đi qua NAT.
   / TURN         Nếu tường lửa/NAT đối xứng chặn UDP trực tiếp, fallback qua TURN relay.
                         |
[4. SFU]          Media (Opus/VP8/H.264) và Data Channel (topic livelab-interaction)
                  gửi từ host lên SFU LiveKit Cloud. SFU chuyển tiếp chọn lọc (không
                  giải mã/mã hóa lại toàn luồng) tới từng viewer theo băng thông mạng nhận.
```

2. Vì sao đã vào phòng (`Signaling` thành công) nhưng vẫn có thể không thấy video?
   - **Tắc ở ICE/STUN/TURN**: WSS TCP cổng `443` thông nhưng UDP media bị mạng nội bộ/tường lửa chặn và chưa fallback được TURN.
   - **Quyền hoặc trạng thái publish**: JWT thiếu quyền `canPublish` / `canSubscribe`, hoặc host chưa bật/publish track video.
   - **Bất tương thích codec / giảm tải**: phía nhận không giải mã được codec thương lượng, hoặc băng thông tụt sâu khiến SFU tạm dừng video để giữ tiếng.

3. Công thức và bảng dự toán hạn mức `LiveKit Cloud Build` miễn phí
   - Hạn mức tham chiếu gói `Build` (hard cap — hết hạn mức sẽ từ chối kết nối mới, **không tự tính phí**; dùng chung giữa các project trong cùng tài khoản như `live-lab` và `Test`): `100` người đồng thời, `~5,000` participant-minutes/tháng, `~50 GB` băng thông truyền ra/tháng *(cần đối chiếu lại bảng Billing/Usage của tài khoản trước mỗi buổi dài)*.
   - Công thức ước tính:
     - `participant_minutes = (1 host + N viewers) × số_phút`
     - `downstream_GB ≈ bitrate_Mbps × N_viewers × số_phút × 0.0075` *(vì `1 Mbps × 60 s / 8 / 1000 = 0.0075 GB`)*
   - A1–A3 ghi nhận VP8 khoảng 1,3–1,7 Mbps ở phía nhận với kích thước 588 × 331 hoặc 600 × 338. Các lượt khác cấu hình và chưa chứng minh chất lượng 720p30. Bảng dưới dùng hai giả định để lập ngân sách.

| Kịch bản thử | Bitrate giả định | Participant-minutes | Dữ liệu truyền ra (GB) | % quota (`5,000` phút / `50 GB`) |
|---|---|---:|---:|---|
| 1 host + 1 viewer, 30 phút | `1.5 Mbps` (ước tính) | `60` | `0.34 GB` | `1.2%` / `0.7%` |
| 1 host + 1 viewer, 30 phút | `2.5 Mbps` (dự phòng) | `60` | `0.56 GB` | `1.2%` / `1.1%` |
| 1 host + 5 viewers, 30 phút | `2.5 Mbps` (dự phòng) | `180` | `2.81 GB` | `3.6%` / `5.6%` |
| 1 host + 10 viewers, 60 phút | `2.5 Mbps` (dự phòng) | `660` | `11.25 GB` | `13.2%` / `22.5%` |

Trước mỗi buổi, kiểm tra Usage và Billing trên LiveKit Cloud. Tính cả lượt thử lại, âm thanh và các track khách mời. Với nhiều người phát, cộng bitrate của từng track mà từng người nhận đăng ký. Giảm quy mô hoặc hoãn nếu không đủ hạn mức miễn phí.

## Kế hoạch sau review từ 10A đến 10J

Các chặng dưới đây đang đề xuất tại mốc `2fc387c`. Chặng 10 hoàn thành phần tài liệu mạng. Các bài đo còn thiếu ở chặng 1–9 vẫn cần nghiệm thu. Xem mục 14 của [ARCHITECTURE.md](ARCHITECTURE.md) để tra nguyên nhân, hợp đồng và cách thử lỗi.

- P0 xử lý sai trạng thái phát, mất kiểm soát nguồn thu và lỗi vòng đời texture. Hoàn tất trước khi thử phiên dài.
- P1 củng cố độ tin cậy, đo hiệu năng và kiểm chứng trải nghiệm hai đầu. Sửa lỗi còn tồn tại trước khi kết luận đạt 10H.
- P2 mở rộng sản phẩm sau khi có số liệu gốc ổn định. Mỗi hiệu ứng hoặc chế độ mới phải có cách tắt riêng.

### Chặng 10A. Phát và dừng an toàn (P0)

- Kiểm tra kết quả phát từng track bắt buộc. Hủy tác vụ kết nối khi dừng. Thu hồi cả track đã phát một phần và nguồn đang xem trước.
- **Đạt khi** thử video thất bại, audio thất bại sau video, lỗi ngoại lệ và kết nối bị treo. Không trường hợp lỗi nào báo LIVE. Bấm bắt đầu liên tục chỉ tạo một phiên. Dừng hai lần an toàn và phản hồi muộn không thể đóng phiên mới.
- Lặp năm lần mở, đổi camera và rời phòng. Xác nhận chỉ báo camera, micro tắt và máy xem không còn nhận track sau khi dừng.

**Kết quả 26/12/2026. Đạt 10A trong phạm vi thử kín.**

- LiveKit Android 2.32.0 trả Boolean cho từng lần phát. Đã kiểm tra cả hai kết quả, đưa kết nối ra ngoài khóa và gắn tác vụ khởi động với phiên. Kiểm thử giả bao gồm dừng khi lấy token, kết nối, phát video hoặc audio, lỗi một phần, bấm trùng và phản hồi cũ sau khi mở phiên mới.
- Redmi Note 9 Pro gặp `NotImplementedError` từ `LocalVideoTrack.createCameraTrack` khi SDK không tạo được bộ thu. Đã tái hiện đường lỗi bằng test và chuyển sang báo lỗi, dọn phiên, cho phép thử lại. Chưa xác định vì sao thiết bị không cấp được camera ở lần đầu.
- Sau sửa, 40/40 unit test đạt. Build debug và release đạt, lint debug có 0 lỗi và 10 cảnh báo. APK release qua kiểm tra căn chỉnh ZIP 16 KB và sáu thư viện ARM64 có căn chỉnh ELF 16 KB. Chưa thử trên kernel 16 KB.
- Bản debug trên Redmi qua 5/5 vòng xem trước, đổi giữa camera 1 và 0 rồi dừng trong cùng tiến trình. Kiểm tra bằng box-adb cho thấy dịch vụ camera không còn client Live Lab sau mỗi vòng. Không bật micro hoặc phát lên Cloud trong bài này.

**Thử LiveKit Cloud ngày 26/12/2026, bản debug sau a874f47 có thay đổi 10A chưa commit.** Redmi Note 9 Pro phát, Mac dùng LiveKit Python 1.4.0 chỉ nhận và đếm frame, không lưu nội dung. Gói Build hiển thị 1 GB trên 50 GB và 0 USD trước khi thử. Đã tắt Development Token Server ngay sau khi cấp token. Viewer giữ nguyên phòng trong khi host rời và vào lại bằng cùng danh tính.

| Vòng | Camera trước và sau đổi (ID) | Frame video nhận | Frame audio nhận | PSS sau dừng (KiB) | Luồng sau dừng |
|---|---|---:|---:|---:|---:|
| 1 | 0 sang 1 | 569 | 2167 | 220485 | 78 |
| 2 | 1 sang 0 | 364 | 1670 | 232946 | 78 |
| 3 | 0 sang 1 | 335 | 1557 | 234717 | 77 |
| 4 | 1 sang 0 | 357 | 1585 | 227925 | 78 |
| 5 | 0 sang 1 | 405 | 1884 | 235432 | 79 |

- Cả năm vòng trong cùng tiến trình. Viewer nhận một track mỗi loại, không phát sinh track trùng khi đổi camera và còn 0 track sau mỗi lần host rời. Android xác nhận micro hoạt động khi phát, hết ghi âm và không còn camera của ứng dụng sau dừng. Vòng 1 đối chiếu đổi camera qua lịch sử dịch vụ Android vì lần lấy mẫu sau đổi về muộn.
- PSS trước vòng đầu là 202113 KiB. Các mẫu ngắn sau dừng dao động, chưa đủ kết luận về rò rỉ bộ nhớ. Thời lượng từng vòng khác nhau. Đây là phép thử chủ động rời và kết nối lại, chưa thử mất mạng tự phục hồi hoặc đánh giá chất lượng âm thanh.

### Chặng 10B. Quyền sở hữu texture GPU (P0)

- So sánh lượt B và C với cùng đầu vào. Làm chậm bên nhận texture trong bộ thử, đổi camera và kích thước, tạo lại EGL khi còn frame đang mượn.
- **Đạt khi** không ghi đè texture đang dùng, không cấp phát vượt giới hạn pool, có số đếm frame bỏ khi hết chỗ. Sau dừng, số lượt mượn chưa trả về 0. Viewer thấy filter đúng chiều và không xuất hiện frame thuộc nguồn cũ.

**Kết quả 26/12/2026 trên Redmi Note 9 Pro, Adreno 618, bản debug, box-adb.** Chi tiết cơ chế ở mục 14.2 của [ARCHITECTURE.md](ARCHITECTURE.md).

- Trước sửa, giữ frame 1 và gửi frame 2, 3 làm mẫu Y của frame 1 đổi từ 23 thành 36. Sau sửa, giữ nguyên mẫu qua các lần gửi, trả ô giữa trước, đổi rộng 64 sang 96 và tạo lại EGL trong khi vẫn giữ frame 1. Khi đủ ba lượt mượn, frame 4 bị bỏ đúng một lần. Sau trả hết còn 0 lượt mượn.
- Viewer WebRTC cục bộ giải mã 67/72 frame tổng hợp ở lượt cuối. Mẫu trên/dưới lần lượt là 145/23 rồi 145/78, U bằng 128, xoay 90 độ. Không thấy mẫu cũ quay lại sau chuyển mức trong các frame nhận được. Chưa quy nguyên nhân năm frame thiếu cho pool. Đây là thử hai peer cùng máy, chưa xác minh đường qua SFU hoặc encoder phần cứng.
- Xem trước camera thật khi bật shader, chuyển camera 1 sang 0 rồi về 1. Đỉnh 3 ô, trả 269 lượt, 0 lần hết chỗ, 0 callback bị loại vì cũ. Sau dừng còn 0 lượt mượn và 0 luồng LiveLabOutput.
- 43 unit test và 4 bài thử thiết bị đạt. Để lặp lại, build assembleDebug và assembleDebugAndroidTest, cài hai APK bằng box-adb rồi chạy `am instrument -w -e class com.livelab.app.adapter.GpuOutputTest com.livelab.app.test/androidx.test.runner.AndroidJUnitRunner`. Đọc log LiveLabBench và LiveLabFrame.

| Lượt | B chuyển nguyên p50 / p95 (ms) | C shader xám p50 / p95 (ms) |
|---|---:|---:|
| 1 | 0,280 / 0,381 | 5,379 / 6,632 |
| 2 | 0,480 / 0,830 | 4,733 / 6,864 |
| 3 | 0,451 / 1,758 | 5,138 / 6,717 |

Mỗi lượt cùng mẫu RGB 960 × 540, tắt AI, làm nóng 8 frame rồi lấy 40 mẫu mỗi chế độ. Đo từ lúc gửi tác vụ đến khi lấy frame tại sink cục bộ, gồm tạo mẫu và chuyển luồng. Lượt B không đợi GPU hoàn tất. Không dùng chênh lệch làm thời gian shader thuần, FPS phát hoặc độ trễ mạng. Chưa đo riêng lượng bộ nhớ đồ họa của driver.

**Kiểm chứng qua LiveKit Cloud ngày 26/12/2026 (Redmi Note 9 Pro `joyeuse` debug + Mac viewer `livekit` Python, phòng `live-lab-10b`, gói Build `1 GB / 50 GB`, `$0.00`, tắt Development Token Server ngay sau thử).** Tắt AR, tắt micro trên host, để máy tự giữ `1280 × 720 rot=270 OES`. Mỗi lượt làm nóng 4 s rồi đo 12 s phía Mac. Do `input swipe` không chạm sát biên `0%`, ba lượt B thực tế chạy shader mức thấp (`6–16%`) và ba lượt C chạy mức cao (`82–90%`); chưa có lượt `0.0` tuyệt đối trong cùng lô này.

| Lượt | `grayscale` thực | Độ phân giải / FPS nhận | `dt` p50 / p95 (ms) | `chroma_mean` (`|U-128|+|V-128|`) | Bitrate (kbps) / jitter / mất gói | `PSS` (KiB) / nhiệt |
|---|---:|---|---:|---:|---|---|
| B1 | `0,127` | `720 × 1280` / `9,92` | `101,26 / 104,57` | `4,47` | `2398,1` / `23 ms` / `0` | `275466` / `26,3 °C` (`thermal=0`) |
| C1 | `0,824` | `720 × 1280` / `9,94` | `100,94 / 104,22` | `0,65` | `2475,2` / `21 ms` / `18` | `278872` / `26,3 °C` (`thermal=0`) |
| B2 | `0,162` | `720 × 1280` / `9,91` | `101,15 / 104,09` | `4,09` | `2450,6` / `19 ms` / `0` | `283872` / `26,3 °C` (`thermal=0`) |
| C2 | `0,848` | `720 × 1280` / `10,00` | `100,22 / 103,98` | `1,50` | `2476,7` / `20 ms` / `24` | `281335` / `26,3 °C` (`thermal=0`) |
| B3 | `0,056` | `720 × 1280` / `9,95` | `100,65 / 104,40` | `6,12` | `2460,4` / `19 ms` / `3` | `276373` / `26,3 °C` (`thermal=0`) |
| C3 | `0,901` | `720 × 1280` / `9,94` | `100,74 / 104,17` | `0,30` | `2461,4` / `21 ms` / `0` | `280374` / `26,3 °C` (`thermal=0`) |

- Cả sáu lượt đều có `max_video_tracks=1`, `rot=0`, `frames_dropped=0`, `freeze_count=0`, decoder `libvpx`. Độ bão hòa màu (`chroma_mean`) giảm rõ từ `4,09–6,12` xuống `0,30–1,50`, xác nhận GPU shader đi qua SFU LiveKit Cloud sang Mac.
- Cả B và C đều ở mức `~10 FPS` (`dt p50 ~100–101 ms`) trong điều kiện thử ban đêm (~`23:56`), chưa đạt `30 FPS` của phiên đủ sáng; chưa kết luận được chênh lệch FPS do shader.
- Bài thử đổi camera 4 lần xen kẽ kéo filter liên tục và rời phòng: không crash (`PID 4554` giữ nguyên), `Output stopped held=0 peak=2 returned=1921 dropped=0 stale=0`, `LiveLabOutput_threads=0`, `Active Camera Clients: []`, `PSS` sau dừng giảm về `193693 KiB` (`90%`, `27,5 °C`, `thermal=0`). Lưu ý: stdout viewer trong bước stress bị rỗng nên chưa có số frame phía nhận riêng cho bước đổi camera.
- Chưa đo trong lượt này: độ trễ đầu cuối bằng đồng hồ chung, `rtt_ms` (`sub_stats` trả rỗng từ Python SDK), lượt `0%` passthrough tuyệt đối cùng lô, và lượng VRAM riêng của driver. Chưa bắt đầu 10C.

**Phép đo bổ sung 10B ngày 27/12/2026 (`0%` passthrough tuyệt đối vs `~96–100%` grayscale, đối chiếu camera trước và camera sau).** Đã bật tạm rồi tắt lại Development Token Server (`Token server disabled`).

- Camera trước (3 cặp `B1–B3` so với `C1–C3`, `1280 × 720 rot=270 OES`, warmup 3 s, đo 10 s mỗi lượt, `max_video_tracks=1`, `frames_dropped=0`, `freeze_count=0`, `thermal=0`, `27,5 °C`, pin `90% -> 89%`):

| Lượt | `grayscale` thực | FPS nhận | `dt` p50 / p95 (ms) | `chroma_mean` | Bitrate (kbps) / jitter / mất gói | `PSS` (KiB) |
|---|---:|---:|---:|---:|---|---:|
| B1 | `0,0` | `9,95` | `100,54 / 103,42` | `11,59` | `2466,9` / `46 ms` / `0` | `227472` |
| C1 | `0,956` | `9,95` | `100,66 / 103,66` | `0,32` | `2457,4` / `42 ms` / `0` | `263996` |
| B2 | `0,004` | `9,94` | `100,61 / 103,26` | `11,64` | `2467,5` / `47 ms` / `11` | `265012` |
| C2 | `0,998` | `10,01` | `100,09 / 102,34` | `0,00` | `2491,8` / `45 ms` / `0` | `260309` |
| B3 | `0,0` | `9,98` | `99,96 / 103,00` | `7,92` | `2489,6` / `43 ms` / `0` | `262705` |
| C3 | `1,0` | `9,95` | `100,31 / 102,85` | `0,00` | `2379,5` / `40 ms` / `0` | `266822` |

- Camera sau xác nhận đạt **30 FPS** ở cả `0%` passthrough lẫn `~96%` grayscale (`libvpx`, `rot=0`, `frames_dropped=0`, `packets_lost=0`):
  - `0%` (`720 × 1280` ổn định, 8 s): `241` frame, **`30,01 FPS`**, `dt p50/p95 = 33,36 / 35,65 ms`, `stalls_100ms=0`, `bitrate 2410,0 kbps`, `jitter 5 ms`. (Một lượt mới khởi động tăng `270×480 -> 540×960` đạt `27,55 FPS`, `dt p50 = 33,33 ms`.)
  - `0,956` grayscale (`720 × 1280` ổn định, 8 s): `241` frame, **`30,02 FPS`**, `dt p50/p95 = 33,32 / 36,28 ms`, `stalls_100ms=1` (`max 100,92 ms`), `bitrate 2461,8 kbps`, `jitter 10 ms`.
  - Xác nhận nguyên nhân camera trước tụt `~10 FPS` đến từ nguồn thu/phơi sáng thiếu sáng, không phải GPU shader hay `TextureOutputPool`.
- Stress đổi camera trên viewer Mac (`20,0 s`, 2 lần đổi camera sau -> trước -> sau xen kẽ kéo filter `0%` / `~100%`): `472` frame, `timed_out=false`, `dt p50/p95/max = 33,27 / 76,40 / 1023,73 ms`, `stalls_250ms=2` (khớp 2 lần đổi camera), `sizes=["720x1280"]`, `rotations=[0]`, `chroma_min=0,0`, `chroma_max=12,35`, `max_video_tracks=1`, `final_active_tracks=1`.
- Dọn dẹp sau rời phòng: lượt 4 lần đổi camera ghi nhận `Output stopped held=0 peak=2 returned=1654 dropped=0 stale=1` (`LiveLabOutput_threads=0`, `Active Camera Clients: []`, `PSS 167600 KiB`); lượt 2 lần đổi camera ghi nhận `Output stopped held=0 peak=2 returned=1019 dropped=0 stale=0` (`LiveLabOutput_threads=0`, `Active Camera Clients: []`, `PSS 158186 KiB`). Chưa bắt đầu 10C.

### Chặng 10C. Quyền, vòng đời và nối lại (P0)

- Thử từ chối quyền lần đầu, từ chối vĩnh viễn, mở Cài đặt, thu hồi khi đang thu, khóa màn hình, cuộc gọi và đổi tai nghe. Thử mất mạng ngắn, mất hẳn, đổi Wi-Fi sang 4G và dừng giữa lúc nối lại.
- **Đạt khi** UI phân biệt đang kết nối, nối lại, đã dừng và lỗi. Sau phục hồi, đúng một track mỗi nguồn đã chọn, giữ trạng thái tắt micro. Sau ra nền hoặc mất quyền phải có thao tác mới để phát. Hủy màn hình cuối cùng phải giải phóng cả hai bộ phân tích AI.

**Tiến độ mã nguồn 27/12/2026 (chưa commit, chưa thử hết trên máy thật):**
- `LiveLabViewModel.onCleared()` đã gọi trực tiếp `liveSession.close()` (không chạy qua `viewModelScope` đã hủy), kéo theo `releaseSession()`, `faceAnalyzer.release()` và `poseAnalyzer.release()`.
- Đã khóa đồng bộ `release()` và chặn `ensureExecutor()` sau khi `released = true` trong cả `MediaPipeFaceAnalyzer` lẫn `MediaPipePoseAnalyzer` để tránh luồng AI mồ côi khi đóng màn hình cuối cùng.
- Quyền: bổ sung `permissionsPermanentlyDenied` vào `SessionState`, `MainActivity` phân biệt từ chối vĩnh viễn bằng `shouldShowRequestPermissionRationale`, `LiveLabScreen` đổi nút sang `Mở Cài đặt` (`ACTION_APPLICATION_DETAILS_SETTINGS`), và `ON_RESUME` tự gọi `refreshPermissions()` để xóa cờ khi quyền đã cấp lại.
- Reconnect: bổ sung `reconcileAfterReconnect(sessionId, micMuted)` trên `LiveSession` / `LiveKitLiveSession` để đối chiếu `videoTrackPublications` / `audioTrackPublications` và áp lại `localAudio.enabled = !micMuted` trước khi chuyển `RECONNECTING -> LIVE`. Nếu thiếu hoặc lệch track thì chuyển `ERROR` (`PUBLISH_FAILED`) và dừng phiên thay vì báo `LIVE` sai.
- Kiểm tra: `46/46` unit test đạt (gồm 3 bài mới cho từ chối vĩnh viễn, đối chiếu sau reconnect và dừng giữa lúc reconnect), `lintDebug` `0` lỗi / `8` cảnh báo, `assembleDebug` và `assembleRelease` đạt.

**Kiểm thử thiết bị thật ngày 27/12/2026 (Redmi Note 9 Pro `joyeuse`, Android 12 API 31, bản debug cài bằng `box-adb`):**
- Ra nền (`HOME`) khi đang xem trước: `Active Camera Clients` từ có client về `[]`, quay lại hiển thị `Đã dừng | Mở xem trước`, không tự phát lại.
- Khóa màn hình (`KEYCODE_SLEEP`) khi đang xem trước: `Active Camera Clients` về `[]`, mở khóa quay lại hiển thị `Đã dừng | Mở xem trước`, không tự phát lại.
- Thu hồi quyền `CAMERA` khi đang xem trước (`pm revoke`): Android dừng tiến trình, mở lại về `Nghỉ | Cấp quyền`, `Active Camera Clients: []`.
- Từ chối quyền lần đầu -> nút giữ nguyên `Cấp quyền`. Từ chối lần 2 (vĩnh viễn trên Android 12) -> nút tự đổi sang `Mở Cài đặt`. Bấm `Mở Cài đặt` mở đúng `com.miui.securitycenter/com.miui.appmanager.ApplicationsDetailsActivity`. Cấp lại quyền rồi `ON_RESUME` -> tự xóa cờ và hiển thị lại `Mở xem trước | Vào phòng`.
- Lưu ý về đóng Activity bằng `KEYCODE_BACK`: khi bật cả `Kính ảo` và `Vệt tay`, `ps -T` thấy `[livelab-face-ai, livelab-pose-ai, LiveLabOutput-0/1/2]`. Sau `KEYCODE_BACK`, camera về `[]` và 3 luồng `LiveLabOutput` đã tắt hết, nhưng Android 12 chỉ đưa root launcher Activity sang `paused` (`visible=false`) thay vì gọi `finish()`/`onCleared()`, nên hai luồng AI vẫn chờ theo vòng đời Activity cho tới khi bị hủy hẳn.
- **Bug crash thực tế phát hiện & đã sửa ngày 27/12/2026 (`live-lab-10c`, Redmi Note 9 Pro `joyeuse`):**
  - **Tái hiện lần đầu (`21:11:16.645 -> .674`):** thêm logger bền `files/session_events.log` + tag `LiveLab10C` (`LiveSessionCoordinator.kt`, `LiveLabViewModel.kt`, không ghi token/secret). Khi tắt/bật Wi-Fi ngắn, `RECONNECTED_START` -> `2 ms` sau `reconcileAfterReconnect` báo `RECONNECTED_FAIL` (`PUBLISH_FAILED`) -> `stop()` gọi `localVideo?.dispose()` / `localAudio?.dispose()` **trước** `currentRoom?.disconnect()` -> **`IllegalStateException: MediaStreamTrack has been disposed`** trong `RTCEngine.createSenderTransceiver`.
  - **Sửa trong `LiveKitLiveSession.kt`:** (1) `reconcileAfterReconnect` chờ tối đa `10 × 200 ms = 2 s` để SDK republish xong track sau full reconnect; (2) `stop()` gọi `currentRoom?.disconnect()` và `currentRoom?.release()` **trước** khi dispose `localVideo`/`localAudio`. Đã pass `testDebugUnitTest`, `lintDebug`, `assembleDebug`.
- **Kết quả kiểm thử lại từ `files/session_events.log` (`27/12/2026`, `Development token server` đã tắt lại `OFF`, `CRASH BUFFER` trống, `Active Camera Clients:` trống):**
  - **Bước 1 (rớt Wi-Fi ngắn, giữ `Tắt micro`):** `21:15:32.033 mic_muted=true` -> `21:15:48.025 RECONNECTING mic_muted=true` -> `21:15:48.716 RECONNECTED_START` -> `21:15:48.921 RECONNECTED_LIVE mic_muted=true` (`205 ms` reconcile, trước đó ở `sid=1` unmuted là `260 ms`) — **Đạt**.
  - **Bước 2 (dừng giữa lúc đang nối lại):** `21:16:17.213 RECONNECTING` -> `21:16:24.475 STOPPING` -> `21:16:24.681 STOPPED detail=none err=none` (`206 ms`, không crash, không tự phát lại) — **Đạt**.
  - **Bước 3 (mất mạng ~28,8 s):** `21:17:06.777 sid=2 RECONNECTING mic_muted=true` -> `21:17:35.589 RECONNECTED_START` -> `21:17:36.001 RECONNECTED_LIVE mic_muted=true` (`412 ms` reconcile, tự phục hồi sạch) — **Đạt**.
  - **Bước 6 (tai nghe/BT) & ra nền:** người dùng xác nhận đạt, không crash; `21:19:58.327 STOPPING detail=backgrounded` -> `21:19:59.123 STOPPED detail=backgrounded err=none`. `exit-info` không có crash mới sau bản sửa (chỉ còn crash cũ lúc `21:11:16.692`).
  - **Bước 4 (Wi-Fi sang 4G trên Xiaomi 13T `2306EPN60G` / `aristotle`, `27/12/2026`, `Development token server` đã tắt `OFF`):** `23:27:57.951 sid=1 RECONNECTING mic_muted=false` -> `23:28:02.838 RECONNECTED_START mic_muted=false` -> `23:28:03.447 RECONNECTED_LIVE mic_muted=false` (`4,89 s` reconnect + `0,61 s` reconcile = **`5,5 s`** tự phục hồi sạch, giữ nguyên `mic_muted=false`) — **Đạt**.
  - **Bước 5 (cuộc gọi đến / ra nền trên Xiaomi 13T `2306EPN60G`):** `sid=1, 2, 3` đều dừng sạch `STOPPING -> STOPPED detail=backgrounded err=none` trong `0,51–0,79 s` (`23:31:48.938->.723`, `23:32:32.424->.186`, `23:33:52.320->.830`), không tự phát lại. `CRASH BUFFER` không có crash `com.livelab.app`, `exit-info` chỉ có `FORCE STOP` thủ công lúc `23:25:45`, `Active Camera Clients: []` (`DISCONNECT device 1` lúc `23:33:52`) — **Đạt**.
- **Trạng thái 10C:** hoàn tất cả 6/6 bước thực tế trên thiết bị thật (bước 1, 2, 3, 6 trên Redmi Note 9 Pro `joyeuse`; bước 4, 5 trên Xiaomi 13T `aristotle`).

**Kết quả bổ sung iOS ngày 28/12/2026 (iPhone 11, iOS 18.5, Live Lab 0.1.0):**

| Ca | Kết quả trên iPhone |
|---|---|
| Cuộc gọi đến đang phát | Đạt. Người dùng nghe cuộc gọi rồi quay lại Live Lab. Mac nhận sự kiện rời phòng và còn 0 track. App ở **Sẵn sàng**, báo dừng do ra nền hoặc gián đoạn âm thanh và chờ thao tác phát mới. |
| Đổi đường âm thanh qua tai nghe | Chưa chạy vì không có tai nghe để đổi đường âm thanh trên iPhone. |
| Mất mạng ngắn khi micro đang tắt | Ngắt Wi-Fi và dữ liệu di động bằng Chế độ máy bay khoảng 8 giây. Mac thấy micro đã tắt trước lúc mất mạng. Khi mạng trở lại, SDK nối lại toàn bộ và chỉ phát lại video. Live Lab dừng phiên vì thiếu publication micro, Mac còn 0 track và không có tín hiệu mic phát lại. Đạt yêu cầu dừng an toàn. Ca tiếp tục phát qua gián đoạn ngắn trong khi giữ mute chưa đạt ở lượt này. |
| Dừng khi đang nối lại | Đạt. Trong lúc iPhone không có mạng, app báo **Đang nối lại với phòng** và nhận thao tác **Dừng**. Sau khi mạng trở lại, app vẫn **Sẵn sàng** và không tự công bố lại track. Mac còn 0 track khi dịch vụ phát hiện host đã rời. |
| Wi-Fi sang 4G/LTE | Đạt về phục hồi phiên. Người dùng tắt riêng Wi-Fi và xác nhận biểu tượng 4G/LTE. Live Lab trở lại **Đang phát trực tiếp**. Mac nhận một track tiếng và một track hình mới, lần lượt sau khoảng 2,65 giây và 4,32 giây kể từ khi gỡ track cũ. Hình lúc đầu giảm từ 720 × 1280 xuống 180 × 320. |

### Chặng 10D. Chat, tim và điều phối sự kiện (P1)

- Dùng đồng hồ giả để thử throttle, debounce và gom lô. Mô phỏng 20 lần chạm trong một giây, 100 tin mỗi giây trong 10 giây, gói trùng, sai người gửi, gửi lỗi và gói đến sau khi đổi phòng.
- **Đạt khi** đếm đủ 20 lần chạm cục bộ, tối đa bốn đợt gửi trong một giây với cửa sổ 250 ms cố định. Gói trùng không tăng điểm trong cửa sổ chống trùng. Danh sách tối đa sáu tin, tự hết hạn sau 30 giây ngay cả khi phòng im lặng. Tin lỗi có thể thử lại. Ghi số gói bỏ và chi phí cập nhật UI.
- Xác minh nhận topic tùy chỉnh bằng hai client tương thích ở 10E. Chỉ kiểm thử luật cục bộ chưa đủ nghiệm thu truyền tin.

**Tiến độ mã nguồn 27/12/2026 (chưa commit):**
- Hợp đồng gói `v=1` (`InteractionModels.kt`, `LiveKitLiveSession.kt`): `sender` lấy từ `event.participant?.identity?.value` (bỏ gói nếu thiếu, không tin trường tự khai), gắn `sessionId` cục bộ và `SystemClock.elapsedRealtime()` tại listener, kiểm tra biên `count` (`1..50`) và `text` (`<= 120`).
- Chống trùng theo bộ `(sessionId, sender, id)` với cửa sổ FIFO `256` ID; theo dõi riêng `droppedDuplicates`, `droppedInvalid`, `droppedOverflow` và cờ `hasReconnectGap` sau khi nối lại.
- Điều phối (`LiveSessionCoordinator.kt`): tiêm đồng hồ đơn điệu (`clockMs`); cộng dồn thả tim cục bộ và gom gửi tối đa 4 đợt/giây theo cửa sổ cố định `250 ms`; gom cập nhật chat đến theo lô `100 ms` với hàng đợi hữu hạn `64` tin; lập lịch tự hết hạn `30 s` ngay cả khi phòng im lặng; hủy toàn bộ job chờ khi rời phòng.
- Giao nhận chat (`LiveLabScreen.kt`, `strings.xml`): hiển thị `Đang gửi` và nút `Thử lại` khi gửi lỗi, dùng lại cùng `id`.
- Kiểm thử bằng đồng hồ giả (`InteractionModelsTest`, `LiveSessionCoordinatorTest`): đạt **`50/50`** unit test (4 test mới cho 20 lần thả tim/giây, bão 100 tin chat + hết hạn im lặng + gói phiên cũ, lỗi gửi chat + thử lại cùng ID, và chống trùng theo `(sessionId, sender, id)` + bỏ gói sai). `lintDebug` `0` lỗi / `8` cảnh báo, `assembleDebug` đạt.
- **Cập nhật 27/12/2026:** đã tách `ChatMessageList` (dùng `key(msg.id)`) và `HeartButton` thành composable riêng trong `LiveLabScreen.kt` để cô lập cập nhật danh sách chat/đếm tim khỏi `VideoPreview`; `testDebugUnitTest`, `lintDebug`, `assembleDebug` đạt. Đã bổ sung chế độ `--storm-rate 100 --storm-sec 10` vào `scripts/interaction_probe.py`.
- **Kết quả đo bão chat live ngày 27/12/2026 (`live-lab-10d`, bản `debug`, Redmi Note 9 Pro `joyeuse` `Host (Phát)` `VP8`, `scripts/interaction_probe.py livelab-1e9sx3 live-lab-10d 2 --storm-rate 100 --storm-sec 10` gửi đủ `1.000` tin ở tốc độ thực `100,0 tin/s` trong `10,0 s`, đã `force-stop` app giải phóng camera và tắt lại Development Token Server):**

| Chỉ số (`dumpsys gfxinfo com.livelab.app`) | Nền 10 s | Bão chat `100,0 tin/s × 10 s` | Chênh |
|---|---:|---:|---:|
| Tổng khung UI render | `273` | `299` | `+26` |
| **Janky frames** | **`41 (15,02%)`** | **`138 (46,15%)`** | **`+31,13 đpt`** |
| Janky frames (legacy) | `17 (6,23%)` | `128 (42,81%)` | `+36,58 đpt` |
| UI frame time p50 | `14 ms` | `15 ms` | `+1 ms` |
| **UI frame time p90 / p95 / p99** | `16 / 21 / 113 ms` | **`101 / 109 / 121 ms`** | **`+85 / +88 / +8 ms`** |
| **Slow UI thread** | **`30`** | **`121`** | **`+91`** |
| Missed Vsync | `0` | `42` | `+42` |
| GPU frame time p50 / p95 / p99 | `6 / 7 / 8 ms` | `6 / 8 / 9 ms` | `+0..1 ms` |
| Video `LiveLabStats` (`HOST_LOCAL`) | `540×960`, `30 FPS` | **`540×960`, `29–30 FPS`, `1644,6–1792,4 kbps`, `lost=0`, `thermal=NORMAL`** | không ảnh hưởng |

  - **Nhận xét:** đường video và GPU gần như không bị ảnh hưởng (`29–30 FPS`, `lost=0`, GPU `6/8/9 ms`). Tuy nhiên, trên bản `debug`, **UI thread bị nghẽn rõ rệt** (`Slow UI thread: 30 -> 121`, `Janky frames: 15,02% -> 46,15%`, **`p90 = 101 ms`** trùng sát chu kỳ gom lô `CHAT_BATCH_MS = 100 ms`).
  - **Tối ưu cô lập state & đối chiếu bản `release` ngày 27/12/2026 (`LiveLabViewModel.kt`, `MainActivity.kt`, `LiveLabScreen.kt`):** tách `uiState` (loại `interactionState`, `distinctUntilChanged`) và `interactionState` thành hai `StateFlow` riêng, đưa `collectAsStateWithLifecycle()` vào `ChatMessageListContainer` / `HeartButtonContainer` để `LiveLabScreen` gốc không recompose khi bão chat. Đã đạt `testDebugUnitTest`, `lintDebug`, `assembleDebug`, `assembleRelease`. Kết quả `1.000` tin ở `100,0 tin/s × 10,0 s` trên cùng máy Redmi Note 9 Pro (đã `force-stop` giải phóng camera và tắt lại Development Token Server):

| Chỉ số (`dumpsys gfxinfo com.livelab.app`) | `debug` gốc (nền / bão) | `debug` sau tách state (bão) | **`release` sau tách state (nền / bão)** |
|---|---:|---:|---:|
| Tổng khung UI render | `273` / `299` | `361` | **`302` / `426`** |
| **Janky frames** | `41 (15,02%)` / `138 (46,15%)` | `136 (37,67%)` | **`12 (3,97%)` / `92 (21,60%)`** |
| UI frame time p50 | `14` / `15 ms` | `14 ms` | **`11` / `11 ms`** |
| **UI frame time p90 / p95 / p99** | `16/21/113` / **`101/109/121 ms`** | **`57/73/113 ms`** | **`13/15/38` / `28/31/42 ms`** |
| **Missed Vsync** | `0` / `42` | `29` | **`0` / `0`** |
| Slow UI thread | `30` / `121` | `126` | **`10` / `90`** |
| GPU frame time p50 / p95 / p99 | `6/7/8` / `6/8/9 ms` | `6/8/13 ms` | **`6/7/8` / `6/8/11 ms`** |
| Video `LiveLabStats` (`HOST_LOCAL`) | `540×960`, `29–30 FPS` | `720×1280`, `30–31 FPS` | **`720×1280`, `29–31 FPS`, `lost=0`, `thermal=NORMAL`** |

  - **Kết luận 10D:** tách `uiState`/`interactionState` giảm `p90` `-43,6%` (`101 -> 57 ms`) và `p95` `-33,0%` (`109 -> 73 ms`) ngay trên `debug`; kết hợp bản `release` đưa **`p90` xuống `28 ms` (`-72,3%`)**, **`p95` xuống `31 ms` (`-71,6%`)**, **`p99` xuống `42 ms` (`-65,3%`)**, **`Missed Vsync = 0`** ngay giữa bão chat `100 tin/s`. Video `720×1280` ổn định `29–31 FPS`, `lost=0`. Ghi chú phụ: đã thêm 1 dòng log ngoại lệ an toàn `connectAndPublish failed` trong `LiveKitLiveSession.kt` (không ghi token/secret).

### Chặng 10E. Viewer native và vai trò (P1)

- Thêm màn hình xem chỉ nhận, hiển thị trạng thái host và danh sách người tham gia. Phân biệt quyền xem, gửi dữ liệu, phát và điều hành.
- **Đạt khi** viewer xem và nghe liên tục 10 phút, không xin quyền camera hay micro, nhận chat và tim từ host. Thử rời rồi vào lại năm lần, không nhân đôi listener hoặc track. Kiểm tra token chỉ xem bị từ chối phát ở phía dịch vụ. Nếu chưa có token phù hợp, ghi rõ phần phân quyền chưa đạt.

**Tiến độ mã nguồn 27/12/2026 (chưa commit):**
- Miền nghiệp vụ (`LiveSessionModels.kt`): bổ sung `SessionRole` (`HOST`, `VIEWER`), `RoleCapabilities` (`canSubscribe`, `canPublish`, `canPublishData`, `canModerate`), `ParticipantSummary`, cùng `participants` và `hostConnected` trên `SessionState`.
- Điều phối và adapter (`SessionContracts.kt`, `LiveSessionCoordinator.kt`, `LiveKitLiveSession.kt`): thêm `setRole`, `connectAsViewer` không xin quyền camera/micro, không tạo track phát, không bật `thermalMonitor`; tái sử dụng `VideoPreview` với kiểu chung `VideoTrack?` để phát `RemoteVideoTrack`; cập nhật danh sách người tham gia theo sự kiện `RoomEvent`.
- UI (`LiveLabScreen.kt`, `LiveLabViewModel.kt`, `MainActivity.kt`, `strings.xml`): thêm chip chọn `Host (Phát)` / `Viewer (Xem)` khi nghỉ/dừng; ở chế độ `VIEWER` ẩn toàn bộ nút xin quyền, xem trước, đổi camera, micro, GPU và mixer; chỉ hiển thị video nhận, trạng thái host, số người tham gia và chat/tim.
- Công cụ thử kín hai client: thêm `scripts/interaction_probe.py` để gửi/nhận gói `v=1` qua topic `livelab-interaction` khi bật tạm Development Token Server.

**Kiểm chứng thiết bị thật ngày 27/12/2026 (Redmi Note 9 Pro `joyeuse` debug + Mac `scripts/interaction_probe.py`, phòng `live-lab-10e`, đã tắt lại Development Token Server):**
- Chế độ `Viewer (Xem)` khi đã thu hồi cả `CAMERA` và `RECORD_AUDIO` (`pm revoke`): không hiển thị `Cấp quyền`, không xin quyền, ẩn toàn bộ nút camera/micro/GPU/mixer, vào phòng trực tiếp (`Active Camera Clients: []`).
- Hai chiều topic `livelab-interaction` (`v=1`):
  - **Mac -> Redmi:** `Người tham gia: 1`, hiển thị đúng `mac-interaction-probe: probe-chat-10e` (danh tính lấy từ SDK participant), nhận gói tim `count=3` cộng dồn với 2 lần chạm cục bộ thành `Tim (5)`.
  - **Redmi -> Mac:** Mac nhận đủ 2 gói từ `redmi-viewer-10e`: `CHAT` (`"redmi-reply-10e"`, `count=1`) và `HEART` (2 lần chạm sát nhau được gom thành 1 gói `count=2`).
- Đã cấp lại quyền `CAMERA`/`RECORD_AUDIO` trên Redmi và tắt lại Development Token Server (`Token server disabled`).
**Phiên viewer xem/nghe liên tục 10 phút ngày 27/12/2026 (Redmi Note 9 Pro `joyeuse` `Viewer (Xem)` + Mac `livekit` Python host phát `720 × 1280 @ 30 FPS` + âm thanh `200 Hz / 48 kHz`, phòng `live-lab-10e-soak`, đã tắt lại Development Token Server):**
- Host gửi đủ `18,600` khung hình video, `62,000` khối audio (`10 ms`), `3` chat và `6` tim (`start-10e` ở `5 s` trước khi viewer vào xong; viewer nhận đủ `4` tim của `mid-5m-10e` và `end-10m-10e`).
- Không mở camera (`Active Camera Clients: []`), không xin quyền camera/micro. Khi host rời phòng, `StatsPanel` tự đưa toàn bộ chỉ số về `--`, hiển thị `Đang chờ host phát video`, `Người tham gia: 0`.
- Bảng mẫu `VIEWER_WEBRTC` định kỳ (`t=0` đến `t=540 s`, `codec=video/VP8`, `720×1280`, `thermal_status=0`, `framesDropped=0`):

| `elapsed_s` | FPS | Bitrate (kbps) | Jitter / RTT (ms) | `packetsLost` (cộng dồn) | Pin / Nhiệt (°C) | PSS (KB) |
|---:|---:|---:|---|---:|---|---:|
| `0` | `30` | `412,3` | `3,0 / 61,0` | `0` | `75% / 27,5` | `199,939` |
| `60` | `30` | `418,3` | `2,0 / 60,0` | `2` | `75% / 27,5` | `208,823` |
| `120` | `30` | `415,6` | `1,0 / 60,0` | `2` | `74% / 27,5` | `206,470` |
| `180` | `30` | `420,4` | `3,0 / 61,0` | `2` | `74% / 27,5` | `208,587` |
| `240` | `29` | `433,9` | `1,0 / 58,0` | `2` | `74% / 27,5` | `208,895` |
| `300` | `29` | `441,0` | `1,0 / 59,0` | `2` | `74% / 27,5` | `206,329` |
| `360` | `29` | `444,8` | `1,0 / 60,0` | `2` | `74% / 28,3` | `207,338` |
| `420` | `30` | `413,6` | `1,0 / 60,0` | `2` | `73% / 28,5` | `206,793` |
| `480` | `30` | `422,0` | `3,0 / 62,0` | `2` | `73% / 28,5` | `204,651` |
| `540` | `30` | `429,6` | `1,0 / 58,0` | `2` | `73% / 28,5` | `205,164` |

- Kết luận 10E: ổn định suốt 10 phút (`29–30 FPS`, `0` frame dropped, mất gói đứng yên ở `2`, nhiệt tăng `+1,0 °C`, pin `-2%`, PSS không rò rỉ), đã xác minh từ chối publish với `canPublish=false`.
- **Xác minh tín hiệu `Nhạc thử` ngày 27/12/2026 (`live-lab-10e-audio`, Redmi `Micro: 0%`, `Nhạc thử: 47%`, Mac Chromium `meet.livekit.io`, đã tắt lại Development Token Server):**
  - Đo Web Audio API trực tiếp trên `<audio>` phía Mac: **`rms = 0,15322`**, **`peak = 0,44766`**, `sampleRate = 48000`, đỉnh tần số **`220 / 277 / 330 Hz` = `-58,3 / -43,9 / -53,8 dB`** (đúng hợp âm A-major của `AudioMixMath.buildToneLoop`), `audioMuted = false`, `audioPaused = false`, `audioVolume = 1`.
  - **Lưu ý môi trường:** không nghe thấy trên loa/tai nghe Mac do Playwright Chromium mặc định chạy tự động (tắt xuất âm thanh thật). Nghe chủ quan bằng tai thật cần mở `meet.livekit.io` bằng trình duyệt thường.
  - **Lưu ý UX phát hiện thực tế:** nút **`Tắt micro`** đặt `audioTrack.enabled = false`, sẽ tắt luôn cả **`Nhạc thử`** vì `MixerCapturePostProcessor` chạy trong `capturePostProcessor` của track micro. Muốn chỉ phát `Nhạc thử` (tắt mic), cần giữ nút micro ở trạng thái bật và kéo thanh **`Micro: 0%`**.

**Kiểm chứng từ chối phát ở phía dịch vụ ngày 27/12/2026 (Redmi Note 9 Pro `joyeuse` debug + LiveKit Cloud `live-lab`, phòng `live-lab-10e`):**
- Tạo API key tạm trong `Settings -> API Keys` bằng Playwright, ký JWT `HS256` trong bộ nhớ trình duyệt (`crypto.subtle`) với quyền tách biệt `roomJoin=true, canPublish=false, canSubscribe=true, canPublishData=true` (`identity=redmi-viewer-only-10e`, TTL `15m`). Không lưu API key/secret/token vào Git hay APK.
- Trên Redmi, chọn chế độ **`Host (Phát)`**, nạp token chỉ xem (`canPublish=false`) và bấm **`Vào phòng`**:
  - LiveKit Cloud từ chối publish track -> app **không** báo `Đang phát`, chuyển thẳng sang **`Lỗi`** (`PUBLISH_FAILED`: *"Không phát được track camera hoặc micro."*).
  - Xác nhận giải phóng phần cứng sau lỗi: `Active Camera Clients: []`.
- Dọn dẹp sau thử: `force-stop` app để xóa token trong RAM, xóa tệp token tải về tạm thời và **xóa/thu hồi** cả hai API key tạm (`temp-10e-test`, `temp-10e-test2`) trên LiveKit Cloud.
- Phát hiện phụ (an toàn UI): `OutlinedSecureTextField` vẫn để lộ nội dung JWT trong cây accessibility (`uiautomator dump-ui`). Cần lưu ý tránh dump UI khi ô token đang có dữ liệu thật.

**Nhánh iOS Chặng 10E (`f3eb795`, iPhone 11, iOS 18.5, ngày 29/12/2026).**
- Thêm `SessionRole` (`host` / `viewer`), `participantCount`, `hostConnected`; mở rộng `LiveKitPreview` nhận `track: (any VideoTrack)?`; triển khai `connectAsViewer` (`autoSubscribe: true`, không xin quyền camera/micro).
- Sửa lỗi chữ ký delegate của LiveKit Swift `2.21.0`: `room(_:participant:didSubscribeTrack publication:)` / `didUnsubscribeTrack publication:` dùng 3 tham số thay vì 4 tham số, đồng thời đồng bộ `subscribedVideo` trong `emitParticipants`.
- Kiểm chứng live trên iPhone 11 (`live-lab-ios-10e2-086988`) với Mac publisher: hiển thị đúng **`Host đang phát`**, **`Người tham gia: 1`**, **`mac-host: mac-host-live-10e`**, tim **`4`**, không hiện hộp thoại xin quyền. Đạt `33/33` kiểm thử `LiveLabTests`.
- **Kiểm chứng từ chối `canPublish=false` phía dịch vụ trên iPhone 11 (ngày 29/12/2026, `live-lab-ios-10e-deny`):** tạo API key tạm trên LiveKit Cloud, ký JWT `HS256` (`canPublish=false, canSubscribe=true, canPublishData=true`) trong bộ nhớ trình duyệt, nạp vào chế độ `Host (Phát)`. LiveKit Cloud từ chối publish; app **không** báo `Đang phát trực tiếp`, dừng camera và quay về `Sẵn sàng` với lỗi đúng phân loại: **`"Không phát được đủ camera và micro. Kiểm tra quyền phát của token."`** (`SessionFailure.publish`). Đã xóa token tạm, xóa clipboard và thu hồi API key tạm sau khi thử.
- Chưa chạy bài xem liên tục 10 phút chế độ Viewer trên iOS.

### Chặng 10F. Mạng và codec (P1)

- Dùng một lớp video làm mốc. Thử lần lượt simulcast, Dynacast và Adaptive Stream khi SDK hỗ trợ. So sánh VP8 và H.264 trong cùng điều kiện. Thử cửa sổ xem lớn, nhỏ, ẩn và mạng hạn chế.
- **Đạt khi** có ít nhất ba lượt ngắn mỗi cấu hình, ghi codec thực, lớp gửi và nhận, băng thông, nhiệt, FPS, thời gian hồi phục và chất lượng tiếng. Chọn cấu hình theo số đo. Giữ cấu hình cũ nếu chưa chứng minh lợi ích.

**Chuẩn bị mã nguồn 27/12/2026 (chưa commit):**
- Miền nghiệp vụ (`LiveSessionModels.kt`): thêm `PublishCodec` (`VP8`, `H264`) và `PublishProfile` (mặc định giữ mốc một lớp VP8: `simulcast=false`, `dynacast=false`, `adaptiveStream=false`).
- Điều phối và adapter (`SessionContracts.kt`, `LiveSessionCoordinator.kt`, `LiveKitLiveSession.kt`): thêm `setPublishProfile` (khóa khi đang phát/xem trước), truyền `RoomOptions(adaptiveStream, dynacast)` vào `LiveKit.create` và `VideoTrackPublishOptions(simulcast, videoCodec)` khi publish.
- Ghi nhận kỹ thuật quan trọng trước khi đo H.264: viewer Python (`livekit` 1.4.0) trên Mac báo `FFmpeg H.264 decoder not found`, nên **không** giải mã được H.264. Khi đối chiếu VP8 và H.264 phải dùng trình duyệt Mac (`meet.livekit.io` trên Brave/Safari kèm `chrome://webrtc-internals`) để bảo đảm cùng viewer.
- Mốc một lớp VP8 đã có số liệu camera sau từ 10B (`720 × 1280`, `30,01–30,02 FPS`, `~2,41–2,46 Mbps`, `jitter 5–10 ms`, `packets_lost=0`, `frames_dropped=0`, `libvpx`). Chưa chạy đủ 3 lượt H.264, simulcast, Dynacast và Adaptive Stream.

**Kết quả đo trên trình duyệt Mac (Playwright Chromium `meet.livekit.io` + Redmi Note 9 Pro `joyeuse`, camera sau `1280 × 720`, `Tắt AR`, `grayscale=0%`, tắt mic 2 đầu, phòng `live-lab-10fg`, đã tắt lại Development Token Server ngay sau thử):**

| Lượt / Cấu hình | Codec / Decoder (Mac) | Độ phân giải / FPS nhận | Bitrate (kbps) | Jitter / RTT (ms) | Mất / bỏ / đứng hình (delta) |
|---|---|---|---:|---|---|
| `VP8-1` (1 lớp) | `video/VP8` (`libvpx`) | `720 × 1280` / `29,96` | `2315,5` | `5 / 55` | `0 / 0 / 0` |
| `VP8-2` (1 lớp) | `video/VP8` (`libvpx`) | `720 × 1280` / `29,99` | `1133,1` | `3 / 56` | `0 / 0 / 0` |
| `VP8-3` (1 lớp) | `video/VP8` (`libvpx`) | `720 × 1280` / `30,19` | `965,0` | `4 / 54` | `0 / 0 / 0` |
| `H264-1` (1 lớp, ramp) | `video/H264` (`VideoToolboxVideoDecoder`) | `540 × 960` / `25,79` | `157,5` | `3 / 54` | `0 / 0 / 1` |
| `H264-2` (1 lớp) | `video/H264` (`VideoToolboxVideoDecoder`) | `720 × 1280` / `29,78` | `305,4` | `4 / 55` | `0 / 0 / 1` |
| `H264-3` (1 lớp) | `video/H264` (`VideoToolboxVideoDecoder`) | `720 × 1280` / `29,98` | `301,7` | `4 / 54` | `0 / 0 / 0` |
| `VP8 + Simulcast` | `video/VP8` (`libvpx`, `layers=1`) | `720 × 1280` / `29,82` | `1178,5` | `7 / 53` | `0 / 0 / 0` |
| `VP8 + Simulcast + Dynacast` | `video/VP8` (`libvpx`, `layers=1`) | `720 × 1280` / `29,99` | `1560,8` | `6 / 55` | `0 / 0 / 0` |

- Ghi nhận quan trọng:
  - Mac Chromium giải mã H.264 bằng phần cứng (`ExternalDecoder (VideoToolboxVideoDecoder)`), còn VP8 dùng `libvpx`. Trên cảnh tĩnh, H.264 chỉ dùng `~302–305 kbps` so với `~965–2316 kbps` của VP8 (cần đo thêm khi chuyển động mạnh trước khi chốt đổi mặc định).
  - Khi bật `Simulcast`, `parseRtcStatsSample` trên host lấy mục `outbound-rtp` đầu tiên (lớp thấp `180 × 320 @ 13–16 FPS`), cần ưu tiên lớp cao nhất hoặc hiển thị nhiều lớp khi muốn đối chiếu `outbound-rtp` của simulcast trên UI.
  - Đã sửa `parseRtcStatsSample` (commit `57e704e`) và xác minh live ngày 27/12/2026 trên `live-lab-10f-adapt` (`VP8 + Simulcast`): Redmi `LiveLabStats` báo đúng lớp cao nhất **`720×1280 @ 30,00 FPS` (`1693,4–1804,9 kbps`, `lost=0`, `thermal=NORMAL`)**.
  - **Adaptive Stream (phía Mac Chromium `meet.livekit.io`, cùng phiên `VP8 + Simulcast`):**
    - Viewport `1280 × 800`: **`720 × 1280` @ `29,72 FPS`**, **`1692,6 kbps`**.
    - Thu nhỏ viewport `320 × 240`: tự hạ xuống **`180 × 320` @ `14,99 FPS`**, **`124,6 kbps`** (giảm ~`13,6×` băng thông).
    - Phục hồi viewport `1280 × 800`: tự tăng lại **`720 × 1280` @ `29,73 FPS`**, **`1636,3 kbps`**.
  - **So sánh chuyển động nhanh ngày 27/12/2026 (`live-lab-10f-motion`, camera trước đủ sáng, vung tay liên tục, `Tắt AR`, tắt mic 2 đầu, Mac Chromium `meet.livekit.io`, đã tắt lại Development Token Server):**

| Lượt / Cấu hình (chuyển động) | Codec | Độ phân giải / FPS nhận | Bitrate (kbps) | Jitter / RTT (ms) | Mất / bỏ / đứng |
|---|---|---|---:|---|---|
| `VP8-motion-1` | `video/VP8` | `540 × 960` / `29,98` | `1963,4` | `6 / 59` | `0 / 0 / 0` |
| `VP8-motion-2` | `video/VP8` | `540 × 960` / `29,98` | `2017,0` | `6 / 61` | `0 / 0 / 0` |
| `VP8-motion-3` | `video/VP8` | `540 × 960` / `29,98` | `1958,2` | `6 / 59` | `0 / 0 / 0` |
| `H264-motion-1` | `video/H264` | `180 × 320` / `29,98` | `600,4` | `4 / 63` | `0 / 0 / 0` |
| `H264-motion-2` | `video/H264` | `180 × 320` / `29,99` | `598,5` | `6 / 58` | `0 / 0 / 0` |
| `H264-motion-3` | `video/H264` | `180 × 320` / `30,18` | `598,5` | `7 / 60` | `0 / 0 / 0` |

  - **Kết luận chọn codec 10F:** trên Redmi Note 9 Pro, dù H.264 tiết kiệm băng thông hơn ở cảnh tĩnh, khi chuyển động nhanh `H.264` bị kẹt ở `180 × 320` / `~600 kbps` trong khi `VP8` lên được `540 × 960` / `~1,96–2,02 Mbps` ở cùng `~30 FPS`, `0` mất gói, `0` bỏ khung. **Giữ `VP8` làm mặc định.**
  - **Chẩn đoán nguyên nhân kẹt `180 × 320 / 600 kbps` ngày 27/12/2026 (`LiveLabStats` thêm `ql`, `tKbps`, `scale`, `enc`; phòng trống, camera trước, đã tắt lại Development Token Server):**

| Lượt | Codec | `videoEncoding` | `Frame` đầu vào | `res` gửi | FPS | Bitrate (kbps) | `tKbps` | `ql` | `enc` | `lost` |
|---|---|---|---|---|---:|---:|---:|---|---|---:|
| `live-lab-h264-diag` | `video/H264` | `null` (mặc định SDK) | `320 × 180` | `180 × 320` | `29–31` | `586,7–615,1` | `600` | `bandwidth` | `OMX.qcom.video.encoder.avc` | `0` |
| `live-lab-vp8-diag` | `video/VP8` | `null` (mặc định SDK) | `320 × 180` | `180 × 320` | `30–31` | `565,9–617,1` | `599–600` | `bandwidth` | `OMX.qcom.video.encoder.vp8` | `0` |
| `live-lab-h264-enc` | `video/H264` | `1_700_000 bps / 30 FPS` | `1280 × 720` | `720 × 1280` | `29–31` | `1654,7–1751,8` | `1700` | `none` | `OMX.qcom.video.encoder.avc` | `0` |

  - **Khắc phục đã áp dụng:** `LiveKitLiveSession.kt` truyền tường minh `VideoEncoding(maxBitrate = PUBLISH_MAX_BITRATE_BPS, maxFps = CAPTURE_FPS)` (`1_700_000 bps`, `30 FPS`) cho cả `VP8` và `H.264`. Nguyên nhân gốc không phải lỗi encoder H.264 mà do không truyền `videoEncoding` khiến WebRTC ghim `tKbps = 600` (`ql = bandwidth`) và hạ khung nguồn xuống `320 × 180` trên cả hai codec phần cứng Qualcomm.
  - **Đo lại end-to-end chuyển động nhanh ngày 27/12/2026 (`live-lab-10f-motion-v2`, APK có `PUBLISH_MAX_BITRATE_BPS = 1_700_000`, Redmi Note 9 Pro -> Mac Chromium `meet.livekit.io`, camera trước, có vung tay liên tục, đã tắt lại Development Token Server):**

| Lượt (Mac Chromium viewer) | Codec | Độ phân giải / FPS nhận | Bitrate (kbps) | Jitter (ms) | Mất / bỏ / đứng | Host `LiveLabStats` (`res` / `ql` / `tKbps` / `enc`) |
|---|---|---|---:|---:|---|---|
| `VP8-v2-1` (ổn định) | `video/VP8` | `720 × 1280` / `30` | `1644,5` | `6` | `0 / 0 / 4` (đứng lúc ramp) | `720 × 1280` / `none` / `1700` / `OMX.qcom.video.encoder.vp8` |
| `VP8-v2-2` (ổn định) | `video/VP8` | `720 × 1280` / `30` | `1681,1` | `8` | `0 / 0 / 4` (đứng lúc ramp) | `720 × 1280` / `none` / `1638–1700` / `OMX.qcom.video.encoder.vp8` |
| `H264-v2-1` | `video/H264` | `720 × 1280` / `30` | `1695,6` | `6` | `0 / 0 / 0` | `720 × 1280` / `none` / `1700` / `OMX.qcom.video.encoder.avc` |
| `H264-v2-2` | `video/H264` | `720 × 1280` / `30` | `1713,1` | `8` | `0 / 0 / 0` | `720 × 1280` / `none` / `1700` / `OMX.qcom.video.encoder.avc` |
| `H264-v2-3` | `video/H264` | `720 × 1280` / `30` | `1672,6` | `6` | `0 / 0 / 0` | `720 × 1280` / `none` / `1697` / `OMX.qcom.video.encoder.avc` |

  - **Nhận xét:** sau khi đặt `PUBLISH_MAX_BITRATE_BPS = 1_700_000`, **cả VP8 và H.264 đều đạt `720 × 1280 @ 30 FPS`** phía người xem Mac Chromium ngay cả khi vung tay (`~1,64–1,71 Mbps`, `0` mất gói, `0` bỏ khung). Riêng **H.264** ổn định nhanh và không có `freeze` trong lúc đo (`freezes = 0`), còn **VP8** cần ramp qua `270×480 -> 360×640 -> 540×960 -> 720×1280` (`freezes = 4` tích lũy lúc ramp).
  - **Quyết định chọn codec sau 10F v2 (27/12/2026):** **tạm giữ `VP8` làm mặc định**, giữ **`H.264` làm tùy chọn ưu tiên** để so sánh dài hạn tại **10H**. Lý do chưa đổi ngay sang `H.264`: chưa có số đo pin/nhiệt/độ ổn định 30 phút (**10H**), mới đo một phiên ngắn trên một máy Android (Redmi Note 9 Pro), và viewer Python (`livekit` 1.4.0) trên Mac thiếu FFmpeg H.264 decoder. Lý do giữ `H.264` làm ứng viên chính cho mặc định sau này: cảnh tĩnh tiết kiệm băng thông mạnh (`~302 kbps`), khi vung tay vẫn giữ `720 × 1280 @ 30 FPS` với `freezes = 0`, và giải mã phần cứng trên Mac (`VideoToolboxVideoDecoder`).

**Nhánh iOS Chặng 10F (chưa commit, iPhone 11, iOS 18.5, bản Release qua Wi-Fi, ngày 29/12/2026).**
- Thêm `PublishCodec` (`VP8` / `H.264`) và `PublishProfile` (mặc định một lớp `VP8`: `simulcast = false`, `dynacast = false`, `adaptiveStream = false`). Khóa chỉnh sửa ngoài `.idle` và giữ cấu hình sau khi dừng. Truyền `RoomOptions(adaptiveStream:dynacast:)` và `VideoPublishOptions(simulcast:preferredCodec:)`.
- Kiểm thử `LiveLabTests` trên simulator đạt `34/34`.
- Kiểm thử trực tiếp trên iPhone 11 (`live-lab-ios-10f-test`, đã tắt `Development token server` ngay sau khi thử):
  - UI ở trạng thái `Sẵn sàng` (`Host (Phát)`): chọn `H.264`, bật cả 3 toggle `Simulcast`, `Dynacast`, `Adaptive Stream` -> ẩn khi chuyển `Viewer (Xem)` hoặc khi `Đang xem trước` / `Đang phát trực tiếp`, giữ nguyên sau khi quay lại `Host (Phát)` hoặc bấm `Dừng`.
  - Mac observer nhận track `TR_VCG6ZdACh25p9g`: **`simulcasted: true`**, codec thực nhận **`video/H264`**, tăng từ `180×320` lên **`720×1280`**, `frames: 12 -> 68 -> 129 -> 189` (~`30 FPS`), `dropped=0`, `lost=0`, `freezes=0`.
  - **Đối chiếu lượt `VP8` riêng (1 lớp, `live-lab-ios-10f-vp8`, track `TR_VCvZREQDNA2psM`, ngày 29/12/2026):** **`simulcasted: false`**, codec thực nhận **`video/VP8`**, giữ thẳng **`720×1280`** ngay từ khung đầu, **`29,95–29,97 FPS`**, bitrate **`1632,6–1721,4 kbps`**, jitter **`1,0–4,0 ms`**, `dropped=0`, `lost=0`, `freezes=0`.
  - **Kiểm chứng đổi lớp Simulcast từ SFU (`live-lab-ios-10f-sim`, `VP8 + Simulcast + Dynacast + Adaptive Stream`, `TR_VCNDDhdZuXtjFq`, `simulcasted: true`, ngày 29/12/2026):** dùng `pub.set_video_quality(...)` phía Mac observer:
    - `VIDEO_QUALITY_LOW`: **`180×320`**, **`14,98–15,48 FPS`**, **`103,4–168,9 kbps`**, jitter `1,0–11,0 ms`, `dropped=0`, `lost=0`.
    - `VIDEO_QUALITY_MEDIUM`: chuyển trong `< 2 s` lên **`360×640`**, **`19,97–19,98 FPS`**, **`412,2–480,8 kbps`**, jitter `3,0–8,0 ms`, `dropped=0`, `lost=0`.
    - `VIDEO_QUALITY_HIGH`: chuyển trong `< 2 s` lên **`720×1280`**, **`29,96–30,47 FPS`**, **`1682,6–1783,0 kbps`**, jitter `3,0–4,0 ms`, `dropped=0`, `lost=0`.
    - Tổng thể `freezes` giữ nguyên `1` (lúc khởi tạo, **không tăng** khi chuyển lớp). *(Ghi chú: ở cửa sổ `HIGH_1` đầu phiên, luồng vẫn đang ở lớp ramp `180×320 @ ~15 FPS / 56–77 kbps` trước khi lên `HIGH_2`.)*

### Chặng 10G. Bảng thống kê và giảm tải (P1)

- Tách số liệu host và viewer. Đối chiếu một khoảng đo với thống kê WebRTC trên Mac. Mô phỏng nóng lên, nguội ổn định và nóng lại trước mốc phục hồi.
- **Đạt khi** thông số có đơn vị, thời điểm và nguồn. Không hiển thị dữ liệu thiếu thành 0. Máy nguội đủ 10 giây được đánh giá lại dù không có callback mới. Dừng phiên hủy mọi lịch lấy mẫu và phục hồi.

**Tiến độ mã nguồn 27/12/2026 (chưa commit):**
- Phục hồi nhiệt không phụ thuộc callback mới: bổ sung `ThermalPolicy.pendingRecoveryDelayMs(nowMs)` và lịch `handler.postDelayed(recoveryRunnable, delayMs)` trong `AndroidThermalMonitor`. Khi nóng lại sẽ hủy lịch cũ; khi dừng phiên (`stop()`) hủy lịch, gỡ listener và `reset()` policy.
- Mô hình số liệu thuần (`SessionMetrics.kt`): bổ sung `MetricSource` (`HOST_LOCAL`, `VIEWER_WEBRTC`, `THERMAL_API`), `MetricValue<T>` giữ `null` thay vì ép `0` khi thiếu dữ liệu, và `computeBitrateKbps` tự đặt lại đường cơ sở khi đổi SSRC, bộ đếm giảm hoặc thời gian không tăng.
- Đã hoàn thiện cả bảng UI `StatsPanel` tách host/viewer lẫn đối chiếu song song live bên dưới (đã kiểm thử `ThermalPolicyTest` cho nóng lên, nguội 10 s, nóng lại trước mốc phục hồi và `pendingRecoveryDelayMs`).

**Tiến độ hoàn thiện & đối chiếu live ngày 27/12/2026 (chưa commit):**
- Đã thêm `RtcStatEntry`, `SessionStatsSnapshot`, `parseRtcStatsSample`, luồng `stats` trong `LiveKitLiveSession` (lấy mẫu `getRTCStats()` mỗi `1000 ms`, ghi log `LiveLabStats`, hủy lịch khi dừng), và `StatsPanel` bật/tắt bằng nút `Thống kê` / `Ẩn thống kê` trên `LiveLabScreen`. Unit test đạt `57/57`, `lintDebug` `0` lỗi, `assembleDebug` đạt.
- Đã đối chiếu song song trên cùng phòng `live-lab-10fg` giữa Redmi (`HOST_LOCAL` qua `LiveLabStats` và `StatsPanel`) và trình duyệt Mac (`inbound-rtp` qua `RTCPeerConnection.getStats()` trong Playwright Chromium, lưu ý không dùng được `chrome://webrtc-internals` trong Playwright):
  - **VP8 (mốc 1 lớp):**
    - Redmi `HOST_LOCAL` (`06:35:30–34`): `video/VP8`, `720×1280`, `29,00–30,00 FPS`, `2405,8–2568,5 kbps`, `jitter 3,7–5,6 ms`, `RTT 60,3–71,6 ms`, `lost=0`, `drop=--`, `thermal=NORMAL`.
    - Mac `inbound-rtp` (`VP8-1..3`, cùng phiên): `video/VP8` (`libvpx`), `720×1280`, `29,96–30,19 FPS`, `965,0–2315,5 kbps`, `jitter 3–5 ms`, `RTT 54–56 ms`, `lost=0`, `drop=0`.
    - Redmi `HOST_LOCAL` (`06:36:00–02`, cùng cửa sổ `VP8-2/3`): `1092,7–1239,9 kbps`, `30–31 FPS`, `jitter 2,9–4,3 ms`, `RTT 62,0–65,3 ms`, khớp sát phía nhận.
  - **H.264 (mốc 1 lớp):**
    - Redmi `HOST_LOCAL` (`06:36:52–54`): `video/H264`, `720×1280`, `29–31 FPS`, `288,7–295,6 kbps`, `jitter 4,0–6,7 ms`, `RTT 56,2–57,8 ms`, `lost=0`, `drop=--`, `thermal=NORMAL`.
    - Mac `inbound-rtp` (`H264-3`): `video/H264` (`VideoToolboxVideoDecoder`), `720×1280`, `29,98 FPS`, `301,7 kbps`, `jitter 4 ms`, `RTT 54 ms`, `lost=0`, `drop=0`.
- UI `StatsPanel` xác nhận hiển thị đúng `--` cho `Khung bỏ` trên `HOST_LOCAL`, có đơn vị, nguồn (`HOST_LOCAL` / `THERMAL_API`) và mốc thời gian `elapsedRealtime`.

### Chặng 10H. Nghiệm thu phiên dài (P1)

- Bổ sung ba lượt A cùng cấu hình và các lượt B–E ở mục 11 của tài liệu kiến trúc. Đo ít nhất 10 mẫu độ trễ đầu cuối bằng đồng hồ chung. Thử xung âm và chớp sáng ở đầu phiên, phút 15 và cuối phiên. Thử tắt riêng micro và nhạc.
- Chạy lượt F trên Wi-Fi tốt với một host và một viewer trong 30 phút. Ghi kích thước thực ở cả hai đầu, kể cả lúc hạ lớp. Tách bài gây mất mạng khỏi lượt chuẩn.
- **Đạt khi** xác minh được 720p30 thực tế, FPS nhận trung bình ít nhất 27, trung vị độ trễ dưới 1 giây, FPS trung bình năm phút cuối giảm tối đa 10% so với năm phút đầu. Không crash, không tăng bộ nhớ liên tục, không nhân đôi track hoặc trôi hình tiếng tăng dần. Lưu bảng đo theo mẫu bên dưới và nêu phần chưa đo được.

**Kết quả bài bền 30 phút ngày 27/12/2026 (`live-lab-10h-s7`, APK `PUBLISH_MAX_BITRATE_BPS = 1_700_000`, `VP8`, Redmi Note 9 Pro `Camera sau` `1280×720 OES` không sạc -> Mac Chromium `meet.livekit.io`, `62` mẫu Mac / `31` mẫu Android, đã tắt lại Development Token Server):**

| Chỉ số (Mac Chromium `inbound-rtp`, `1830 s`) | Giá trị | Ngưỡng đạt |
|---|---|---|
| Codec / độ phân giải | `video/VP8`, `720 × 1280` (ramp qua `180×320 -> 360×640 -> 540×960` đầu phiên) | `720p30` thực tế |
| FPS nhận trung bình / min / max | **`29,81`** / `22` (lúc ramp) / `31` | `≥ 27 FPS` |
| FPS 5 phút đầu vs 5 phút cuối | `29,18` -> **`29,91`** (**`-2,5%`**, tức tăng nhẹ) | giảm `≤ 10%` |
| Bitrate tb / 5 phút đầu / 5 phút cuối | `1685,1` / `1659,3` / `1688,9 kbps` (`386,8 MB` video) | ổn định |
| Jitter tb / RTT tb | `6,02 ms` / `60,74 ms` | ổn định |
| Mất gói / bỏ khung / freeze | video `lost = 76`, **`dropped = 0`**, `freezes = 30`; audio `lost = 21`, `concealed = 20.532 / 88.222.560` (`0,023%`) | theo dõi |
| Độ trễ đầu cuối (Chặng 2 cùng APK/VP8) | trung vị **`234 ms`**, max **`267 ms`** (`n = 11`) | `< 1000 ms` |

| Mốc (phút) | Pin (không sạc) | Nhiệt (°C) | `Thermal Status` | RAM `TOTAL PSS` | Host `LiveLabStats` (`VP8`, `OMX.qcom.video.encoder.vp8`, `ql=none`) |
|---|---:|---:|---|---:|---|
| `0` | `87%` | `29,8` | `0` (`NORMAL`) | `256,3 MB` | `720×1280`, `30 FPS`, `1668,7 kbps`, `RTT 53,6 ms`, `lost=0` |
| `5` | `84%` | `32,9` | `0` (`NORMAL`) | `266,5 MB` | `720×1280`, `29 FPS`, `1652,6 kbps`, `RTT 52,6 ms`, `lost=0` |
| `10` | `82%` | `34,9` | `0` (`NORMAL`) | `268,3 MB` | `720×1280`, `30 FPS`, `1701,4 kbps`, `RTT 55,8 ms`, `lost=0` |
| `15` | `80%` | `36,2` | `0` (`NORMAL`) | `268,1 MB` | `720×1280`, `31 FPS`, `1788,9 kbps`, `RTT 59,1 ms`, `lost=0` |
| `20` | `78%` | `37,0` | `0` (`NORMAL`) | `276,9 MB` | `720×1280`, `31 FPS`, `1685,6 kbps`, `RTT 60,2 ms`, `lost=0` |
| `25` | `76%` | `37,3` | `0` (`NORMAL`) | `277,3 MB` | `720×1280`, `29 FPS`, `1616,7 kbps`, `RTT 59,3 ms`, `lost=0` |
| `30` | `74%` | `37,6` | `0` (`NORMAL`) | `278,1 MB` | `720×1280`, `30 FPS`, `1696,3 kbps`, `RTT 58,3 ms`, `lost=0` |

- **Đánh giá 10H (VP8):** **đạt** mọi chỉ tiêu định lượng (`29,81 FPS`, không tụt 5 phút cuối, `0` dropped frame, không crash, pin `-13%`/30 phút, nhiệt `+7,8 °C` đỉnh `37,6 °C`, `Thermal Status: 0`, PSS đi ngang `276,9 -> 278,1 MB` ở 10 phút cuối). **Chưa đo:** lượt **30 phút cho `H.264`** để chốt xem có đổi mặc định từ `VP8` sang `H.264` không, và phép đo định lượng ms giữa xung bíp + chớp sáng (không ghi media).

### Chặng 10I. Beauty, AR và hiệu ứng theo nhạc (P2)

- Thử riêng LUT màu, làm mịn da, biến dạng lưới, sticker, phân vùng người, thay nền, vệt chuyển động và hiệu ứng theo nhịp. So sánh mẫu mã nguồn mở ở mục 2 với shader tối giản trước khi chọn.
- **Đạt cho từng hiệu ứng khi** viewer xác nhận đúng chiều trong bài nhảy 60 giây, mất nhận diện và đổi camera đều an toàn. Đổi hiệu ứng không phát lại track. Ghi chi phí AI và GPU riêng, ngưỡng giảm tải, kiểm tra giấy phép model và chạy lại 10H cho cấu hình chọn giữ.

**Tiến độ bước đầu 27/12/2026 (chưa commit):**
- Đã thêm tham số `contrast` (`0.5–1.8`, mặc định `1.0`) vào `EffectConfig` và uniform `uContrast` ngay trong cùng một lượt GLSL fragment shader (cả `OES` và `RGB`, không thêm FBO, texture hay dependency mới). Khi `grayscale=0` và `contrast=1.0` giữ nguyên đường passthrough.
- Đã nối `setContrast` qua `LiveSessionCoordinator`, `LiveLabViewModel`, `MainActivity` và thanh trượt `Tương phản (GPU)` trên `LiveLabScreen`. `testDebugUnitTest` (`60/60`), `lintDebug`, `assembleDebug` đạt.
- **Shader làm mịn da nhẹ (bilateral 4-tap có mặt nạ YCbCr, commit chưa tạo):**
  - Thêm `skinSmoothing` (`0.0–1.0`, mặc định `0.0`, giữ nguyên thứ tự tham số cũ của `EffectConfig` để không vỡ caller vị trí) và uniform `uSkinSmooth` + `uTexelSize` trong cùng một lượt GLSL (`OES` & `RGB`, bỏ qua sớm khi `uSkinSmooth <= 0.001` hoặc ngoài vùng da `mask <= 0.01`).
  - Nối thanh trượt `Làm mịn da (GPU)` trên `LiveLabScreen`.
  - Benchmark `GpuOutputTest` trên Redmi Note 9 Pro (`joyeuse`, Adreno 618, `960 × 540`, làm nóng 8 frame + 40 mẫu/lượt, **`OK (4 tests)`**, `decoded=67 first=[145, 23, 128, 90] last=[145, 78, 128, 90]`):

| Lượt | `B_pass` p50 / p95 (ms) | `C1_gray` p50 / p95 (ms) | `C2_contrast` p50 / p95 (ms) | `C3_skin` p50 / p95 (ms) |
|---|---:|---:|---:|---:|
| 0 | `0,398 / 2,151` | `6,457 / 8,108` | `6,481 / 7,736` | `5,402 / 6,937` |
| 1 | `0,467 / 1,278` | `5,086 / 6,285` | `4,889 / 6,492` | `6,157 / 7,682` |
| 2 | `0,559 / 1,097` | `6,228 / 7,824` | `5,820 / 8,131` | `5,823 / 6,872` |

  - Ghi chú đo: `C3_skin` chạy trên khung tổng hợp đỏ/xanh (ngoài vùng màu da) nên nhánh `early-skip` được kích hoạt; đã unroll trực tiếp 4 mẫu bilateral vào `main()` (bỏ helper/mảng/vòng lặp) để an toàn trên GLSL ES 1.00.
  - **Kiểm chứng live camera thật ngày 27/12/2026 (`live-lab-10i-live`, Redmi Note 9 Pro camera trước `1280×720 OES` có mặt/da thật -> Mac Chromium `meet.livekit.io`, `Tắt AR`, `grayscale=0%`, tắt mic 2 đầu, đã tắt lại Development Token Server):**

| Chế độ (cùng phiên, `720×1280`, `VP8`) | FPS nhận (Mac) | Bitrate (kbps) | `mean RGB` (Mac) | Jitter / Mất / Bỏ |
|---|---:|---:|---|---|
| `baseline` (`contrast=100%, smooth=0%`) | `13,49` | `1192,5` | `109,9 / 100,8 / 94,2` | `6 ms / 0 / 0` |
| `contrast=166%, smooth=0%` | `15,48` | `2573,3` | `95,9 / 77,3 / 65,8` | `10 ms / 0 / 0` |
| `contrast=166%, smooth=85%` (vùng mặt/da thật) | `15,25` | `2458,5` | `92,9 / 74,6 / 64,4` | `17 ms / 0 / 0` |

  - Xác nhận bằng ảnh chụp thật trên Redmi và `inbound-rtp` phía Mac: `contrast=166%` đổi rõ độ tương phản, `skinSmoothing=85%` làm mịn da và giữ nét mắt/lông mày, không tụt FPS, `0` mất gói, `0` khung bỏ, `thermal=NORMAL`, không phát lại track. (Giới hạn ~`13–17 FPS` đến từ phơi sáng camera trước trong nhà; vẫn ghi nhận `box-adb` dọn camera về `[]` sau `force-stop`.)
  - Ghi chú thử nghiệm camera sau lúc ống kính bị che/tối (`rgb=1/1/1`): khi tăng `contrast=166%` hình bị kẹp về `0,0` (`28,3 kbps`), là hành vi đúng của phép tương phản.
  - **Bài chuyển động nhanh ~60 s ngày 27/12/2026 (`live-lab-10i-60s`, APK có `PUBLISH_MAX_BITRATE_BPS = 1_700_000`, `VP8`, camera trước đủ sáng, vung tay/di chuyển nhanh liên tục, đã tắt lại Development Token Server):**

| Pha hiệu ứng (cùng phiên, `720×1280`, `VP8`) | Host `LiveLabStats` (`res` / `fps` / `kbps` / `ql`) | Mac Chromium (`res` / `fps` / `kbps`) | Jitter / Mất / Bỏ / Freeze |
|---|---|---|---|
| `Kính ảo`, `Làm mịn da = 0%` | `720×1280` / `29–30` / `1676,1–1709,5` / `none` | `720×1280` / `30` / `1672,8` | `6 ms / 0 / 0 / 4` (từ lúc ramp) |
| `Kính ảo` + `Làm mịn da = 78%` | `720×1280` / `30–31` / `1617,7–1731,4` / `none` | `720×1280` / `30` / `1652,5` | `7 ms / 0 / 0 / 4` (0 freeze mới) |
| `Vệt tay` + `Làm mịn da = 78%` | `720×1280` / `30` / `1652,6–1778,0` / `none` | `720×1280` / `30` / `1700,2` | `9 ms / 0 / 0 / 4` (0 freeze mới) |

  - Cả 3 pha giữ nguyên **`720 × 1280 @ 30 FPS`**, `ql=none`, `tKbps=1700`, `thermal=NORMAL`, `0` mất gói, `0` bỏ khung và `0` freeze phát sinh khi bật/chuyển `Kính ảo` -> `Làm mịn da (78%)` -> `Vệt tay`. Đã xác nhận `Kính ảo` và `Làm mịn da (GPU): 78%` hiển thị thật qua ảnh chụp màn hình Redmi.
  - **Preset màu 1-pass (`ColorPreset`: `NONE`, `WARM`, `COOL`, `VINTAGE`) ngày 27/12/2026:** thêm vào cuối `EffectConfig` và xử lý ngay trong cùng một lượt GLSL fragment shader (`uniform float uColorPreset`, không thêm texture LUT/FBO/dependency). Benchmark `GpuOutputTest` trên Redmi Note 9 Pro (Adreno 618, `960 × 540`, **`OK (4 tests)`**, `decoded=67 first=[145, 23, 128, 90] last=[145, 78, 128, 90]`):

| Lượt | `B_pass` p50 / p95 (ms) | `C1_gray` p50 / p95 | `C2_contrast` p50 / p95 | `C3_skin` p50 / p95 | `C4_lut_warm` p50 / p95 | `C5_lut_cool` p50 / p95 | `C6_lut_vintage` p50 / p95 |
|---|---:|---:|---:|---:|---:|---:|---:|
| 0 | `0,295 / 1,575` | `2,687 / 4,459` | `2,630 / 5,233` | `5,249 / 7,216` | `5,211 / 6,497` | `5,478 / 6,861` | `5,378 / 6,282` |
| 1 | `0,451 / 0,930` | `5,511 / 6,690` | `5,277 / 6,697` | `5,355 / 6,634` | `5,228 / 6,840` | `5,452 / 6,469` | `5,290 / 6,651` |
| 2 | `0,483 / 0,940` | `6,057 / 7,630` | `6,297 / 8,418` | `5,307 / 7,264` | `5,110 / 6,513` | `4,760 / 7,026` | `5,027 / 6,339` |

  - Chi phí GPU của 3 preset màu (`4,760–5,478 ms` p50) tương đương các shader 1-pass khác (`C1_gray`/`C2_contrast`/`C3_skin`). Đã nối chip chọn `Gốc` / `Ấm` / `Lạnh` / `Vintage` qua `LiveSessionCoordinator`, `LiveLabViewModel`, `MainActivity`, `LiveLabScreen` (`testDebugUnitTest`, `lintDebug`, `assembleDebug` đạt) và xác nhận trực quan đạt (`ok`) trên camera xem trước Redmi Note 9 Pro ngày 27/12/2026 (bản `6d2d768`).
  - **Bóng chuyển động (`afterimage`) trên pose trail ngày 27/12/2026:** thêm tối đa `AFTERIMAGE_COUNT = 4` chấm mờ dần (alpha `0.12..0.42`, kích thước `1.4..2.8× lineW`) ngay trong `drawSingleTrail` (`GpuGrayscaleVideoProcessor.kt`), tái dùng `trailVertices`, không thêm FBO/texture/cấp phát. `testDebugUnitTest`, `lintDebug`, `assembleDebug`, `GpuOutputTest` trên Redmi Note 9 Pro (Adreno 618) đạt **`OK (4 tests)`** (`B_pass` p50 `0,391–0,478 ms`, `C1–C6` p50 `2,547–6,690 ms`, không hồi quy), và xác nhận trực quan đạt (`ok`) khi vung tay trên chế độ **`Vệt tay`**. Chưa đo tách riêng `drawSingleTrail` với `PoseTrailSnapshot` tổng hợp.
- **UI LUT và phổ âm thanh trên Android:** Host có thể chọn tệp `.cube` trước khi vào phòng và gỡ LUT trong lúc phát. Tệp 3D dùng miền màu mặc định, kích thước LUT từ 2 đến 65, giới hạn đọc 16 Mi ký tự. Tệp lỗi giữ cấu hình màu đang dùng. Khi trình chọn tệp đưa ứng dụng ra nền, phiên xem trước dừng theo vòng đời hiện có và cần mở lại bằng tay.
  - Ba thanh trầm, trung, cao hiển thị cục bộ từ baseband sau mixer khi host đang phát và bật mic. FFT chạy khoảng 15 lần/giây trên worker, dừng khi giao diện ra nền và bỏ mẫu khi nhiệt ở mức SEVERE.
  - Giữ shader hiện tại vì hai tính năng dùng được đường xử lý sẵn có. Đối chiếu GPUPixel chỉ đặt ra khi cần thay shader hoặc cần một hiệu ứng tương đương để so sánh.
  - Kiểm chứng bản release trên Redmi Note 9 Pro (Android 12, Adreno 618): chọn LUT xanh hợp lệ, từ chối tệp thiếu dữ liệu và giữ LUT trước đó, mở camera xem trước thấy LUT có hiệu lực, gỡ LUT khôi phục màu. `GpuOutputTest` đạt 5/5, kiểm thử JVM đạt 67/67 và lint release có 0 lỗi, 6 cảnh báo. APK đạt kiểm tra căn chỉnh ZIP 16 KB, sáu thư viện ARM64 có căn chỉnh ELF 16 KB.
  - Chưa kiểm chứng LUT phía máy xem qua LiveKit Cloud, thanh phổ với mic thật trong phiên live và cấu hình mới trong bài 60 giây hoặc lượt 10H kéo dài 30 phút.
  - **Mở rộng P2 ngày 27/12/2026 (`EffectExtras.kt`, `MixerCapturePostProcessor.kt`, `MediaPipeSegmenterAnalyzer.kt`, `GpuGrayscaleVideoProcessor.kt`):**
    - **3D LUT `.cube`:** thêm `CubeLut.parseCube(text)` thuần Kotlin (đóng gói atlas 2D RGBA tối đa 8 ô mỗi hàng, mỗi ô ứng với một lát màu xanh dương, tương thích GLES 2.0, kèm kiểm thử `EffectExtrasTest`).
    - **FFT theo nhịp nhạc (an toàn real-time):** `MixerCapturePostProcessor` ghi vòng `FloatArray(256)` **không lock/alloc/FFT trong callback** (`copyRecentSamples`), còn `AudioSpectrum.analyzeBands` (radix-2 Cooley-Tukey thuần) chạy ngoài callback âm thanh.
    - **Biến dạng lưới (radial warp):** thêm `warpStrength` (`-0.5..0.5`, mặc định `0f`) vào `EffectConfig`, uniform `uWarpStrength` trong 1-pass shader `OES`/`RGB` (bỏ qua sớm khi `abs(uWarpStrength) <= 0.001`) và thanh trượt **`Biến dạng lưới (GPU)`** trên `LiveLabScreen`.
    - **Phân vùng người & thay nền:** tải `android/src/main/assets/selfie_segmenter.tflite` (`244 KB`, **Apache License 2.0**, SHA-256 `191ac9529ae506ee0beefa6b2c945a172dab9d07d1e802a290a4e4038226658b`), thêm `MediaPipeSegmenterAnalyzer` (dùng sẵn `ImageSegmenter` trong `tasks-vision:0.10.33`, dùng chung slot AI bất đồng bộ với Face/Pose), thêm `FaceOverlayMode.BACKGROUND_REPLACE`, chip **`Tách nền`**, và `uBgReplace` + `uMaskTex` trong 1-pass shader `OES`/`RGB`. Đã đạt `testDebugUnitTest`, `lintDebug`, `assembleDebug`, `assembleDebugAndroidTest` và `GpuOutputTest` trên Redmi Note 9 Pro (**`OK (4 tests)`**, **`9,548 s`**).
    - **A/B test độ trễ `Tách nền` ngày 27/12/2026 (Redmi Note 9 Pro `joyeuse`, `1280×720 rot=270`):**
      - Baseline trước khi sửa `applyThermalPlan` (`poseAiIntervalMs=110 ms` khóa nhầm `segmenterAnalyzer`): `inf=36–68 ms` (trung vị `46 ms`), nhịp bị ép ở `110 ms` (~9 FPS).
      - **A (`ThermalDegradationPlan.segmenterAiIntervalMs` = `50L`/`150L`/`500L` + `Delegate.CPU`):** `avg=36–44 ms`, `inf=40–58 ms`, **`fps=10.4–11.6`** (`minIv=50ms`). Giữ cấu hình này làm mặc định.
      - **B (`Delegate.GPU` trên `tasks-vision:0.10.33`):** khởi tạo được (`Initialized ImageSegmenter with Delegate.GPU`), nhưng ngay frame đầu **crash native `SIGABRT`** không thể bắt bằng Kotlin (`image_frame.cc:298] Invalid format: UNKNOWN` trong `PacketGetter_nativeGetImageWidthFromImageList`). Đã **chốt giữ `Delegate.CPU`** (`DEFAULT_USE_GPU_DELEGATE = false`) và giữ fallback CPU cho thử nghiệm tương lai khi nâng SDK MediaPipe.
      - **Tinh chỉnh biên & khe nhỏ ngày 27/12/2026:** siết `smoothstep` trong `MediaPipeSegmenterAnalyzer` lên `0.58..0.82` và thêm `smoothstep(0.25, 0.75, ...)` cho `uMaskTex` (shader `OES`/`RGB`); đã kiểm tra trực quan trên Redmi Note 9 Pro xác nhận khe nhỏ giữa tay và người được tách sạch (`ok`).

### Chặng 10J. Khách mời, đồng phát và PK (P2)

- Thử phòng kín có host, khách và viewer. Ghép bố cục hai người, mô phỏng quà không thanh toán, thử tắt tiếng, chặn và khách rời bất ngờ.
- **Đạt khi** khách vào, rời và nối lại không làm mất track host. Viewer hiển thị đúng người, điểm không tăng hai lần vì sự kiện trùng. Phân biệt chặn cục bộ với quyền điều hành trên dịch vụ. Chưa xác minh quyền thật thì chỉ ghi nhận mô phỏng. Không mở phòng công khai.

**Tiến độ bước đầu 27/12/2026 (chưa commit):**
- Đã thêm miền nghiệp vụ thuần `domain/CoHostModels.kt` (`ModerationScope`: `LOCAL_BLOCK` vs `SERVICE_MODERATE`, `GiftEvent`, `PkScoreState`, `PkScoreLedger` chống trùng theo `(sessionId, sender, id)` FIFO `256` và bỏ quà của người bị chặn cục bộ).
- Kiểm thử `CoHostModelsTest` đạt (nằm trong `61/61` unit test).
- **Nối data channel `livelab-pk` + bố cục chia đôi 2 video (27/12/2026, chưa commit):**
  - `LiveKitLiveSession` thêm topic `livelab-pk` (`RELIABLE`), lấy `sender` từ `event.participant?.identity?.value` và `sessionId` cục bộ; thêm `remoteVideoTracks: StateFlow<List<RemoteVideoTrack>>` (tối đa 2 track).
  - `LiveSessionCoordinator` nối `liveSession.gifts` qua `PkScoreLedger`, thêm `sendGift` / `toggleLocalBlock` (tách riêng `LOCAL_BLOCK` khỏi `SERVICE_MODERATE`), reset khi rời phòng. `LiveLabScreen` tự chia đôi `Row` 2 video khi có khách phát.
  - **Kiểm chứng live (`live-lab-10j`, Redmi Note 9 Pro `Host (Phát)` + Mac `livekit` Python `mac-guest-10j` phát video gradient `360×640 @ 20 FPS`, đã tắt lại Development Token Server):**
    - Ảnh chụp thật trên Redmi xác nhận **chia đôi 2 video** (trái: camera trước host, phải: video gradient xanh-cam của khách).
    - Chống đếm đôi: Mac gửi `g-dup-1` (`5` điểm) **2 lần** + `g-2` (`10` điểm) -> Redmi hiển thị đúng **`PK: 15 điểm`** (không cộng đôi thành `20`).
    - Chiều gửi ngược lại: bấm `Quà +5` trên Redmi -> Redmi lên **`PK: 20 điểm`**, Mac nhận đúng gói `{"v": 1, "id": "98e656b1-0de0-406a-b0dd-297dc6d2602b", "target": "host", "points": 5}` từ `redmi-host-10j`.
    - Sau khi khách rời (`700` khung): host vẫn **`Đang phát`** (`720×1280`, `lost=0`, `thermal=NORMAL`), gỡ ô khách sạch sẽ.
    - **Lỗi UX nhỏ phát hiện qua ảnh chụp:** khi chuyển nhánh Compose từ `Row` 2 video về 1 `VideoPreview`, `SurfaceView` cục bộ của host bị tạo lại và hiển thị nền đen tạm thời -> đã sửa bằng cách giữ `VideoPreview` chính trong cùng một `Row` cố định và **đã chụp kiểm chứng lại ngày 27/12/2026** (`live-lab-10j-fix`, commit `6aae6c4`): ảnh sau khi `mac-guest-10j-fix` rời phòng giữ nguyên `VideoPreview` host toàn màn hình (`Frame: 960×540 · xoay 270° · OES`, `Đang phát`), không bị đen.
- **Kiểm chứng quyền điều hành phía dịch vụ (`SERVICE_MODERATE`) ngày 27/12/2026 (`live-lab-10j-mod`, API key tạm `temp-10j-mod` ký HS256 bằng `crypto.subtle` trong trình duyệt, không lưu secret/token ra đĩa hay log, đã xóa phòng và xóa/thu hồi key tạm ngay sau thử nghiệm):**
  - Token thường (`roomAdmin: false`, `roomJoin: true`): `CreateRoom`, `ListParticipants`, `RemoveParticipant`, `MutePublishedTrack` đều bị từ chối với **HTTP `401` (`{"code":"unauthenticated","msg":"permissions denied"}`)**.
  - Token điều hành (`roomAdmin: true`, `roomCreate: true`): `CreateRoom` trả **HTTP `200`** (`RM_tgtHxJP8FQJh`), `ListParticipants` trả **HTTP `200`**, `RemoveParticipant` và `MutePublishedTrack` (với `victim-10j` không tồn tại) vượt qua bước kiểm tra quyền và trả **HTTP `404` (`{"code":"not_found","msg":"participant does not exist"}`)**, `DeleteRoom` trả **HTTP `200`**.
  - **Kiểm chứng trực tiếp trên người phát đang kết nối thật (`live-lab-10j-live`, 27/12/2026):** tạo API key tạm `temp-10j-live`, truyền qua clipboard rồi xóa ngay (`pbcopy`), kết nối `mac-victim-10j` (`livekit` Python SDK) phát track video thật (`TR_VCyAToEG2Pe6WT`, `muted_before=False`):
    - Token thường (`roomAdmin: false`): `MutePublishedTrack` và `RemoveParticipant` bị từ chối **HTTP `401` (`permissions denied`)**.
    - Token điều hành (`roomAdmin: true`, `roomCreate: true`): `ListParticipants` **HTTP `200` (`count=1`)**; `MutePublishedTrack` **HTTP `200`** (`resp_muted=True`, `victim_pub_muted=True`, `victim` nhận sự kiện `track_muted`); `RemoveParticipant` **HTTP `200`** (`victim` nhận sự kiện `disconnected`, `reason: "4"` / `PARTICIPANT_REMOVED`); `DeleteRoom` **HTTP `200`**.
    - Đã xóa phòng và thu hồi vĩnh viễn `temp-10j-live` trên LiveKit Cloud.
  - Xác nhận tách biệt rõ `LOCAL_BLOCK` (cục bộ, không gọi dịch vụ) và `SERVICE_MODERATE` (LiveKit Cloud thực thi quyền trên Twirp `RoomService`).

**Kiểm chứng ba vai khi khách mất kết nối và quay lại (27/12/2026, bản release `a1767c1`):**

- Phòng kín LiveKit Cloud, Redmi Note 9 Pro làm host VP8, tắt micro. Hai tiến trình LiveKit Python 1.4.0 trên Mac làm khách và viewer. Khách phát khung màu tổng hợp 360 × 640 ở 20 FPS. Gói Build trước thử dùng 209/5.000 phút, 2/50 GB, 0 USD.
- Chủ động buộc dừng tiến trình khách trên Mac để mô phỏng việc khách biến mất đột ngột. Viewer nhận sự kiện rời phòng và gỡ track sau 21,54 giây. Trong 10 giây giữ phòng chỉ còn host và viewer, viewer giải mã 100 khung hình của host. Khi khách vào lại cùng danh tính, viewer nhận track khách mới và vẫn giữ nguyên track host. Cả lượt giải mã 673 khung của host, khoảng cách lớn nhất giữa hai khung quan sát được là 201 ms. Viewer có đúng hai track video khi khách quay lại. Redmi tiếp tục hiện Đang phát và ô khách hiển thị đúng màu mới.
- Hai lần gửi cùng quà 5 điểm ở lần vào đầu cho tổng 5 điểm. Sau khi khách quay lại, gửi lại quà cũ và gửi thêm một quà mới 10 điểm cho tổng 15 điểm.
- Phép thử xác nhận khách khởi động lại tiến trình rồi vào phòng với cùng danh tính. Viewer chạy SDK trên Mac. Chưa thử bố cục viewer native trong cùng kịch bản. Đã tắt Development Token Server sau lượt thử.
- **Kiểm chứng SDK khách tự kết nối lại khi cắt mạng riêng (28/12/2026, bản release `49867c1`):**
  - Host: Redmi Note 9 Pro (`192.168.0.109:38655`, `PID 15975`, VP8 `OMX.qcom.video.encoder.vp8`, `720×1280 @ 9–10 FPS`, `1618–1918 kbps`, `rtt=61–68 ms`, `thermal=NORMAL`, `lost=8`). Không có sự kiện `RECONNECTING` nào phía host (`LiveLab10C` trống), không crash (`exit-info` chỉ có stop thủ công lúc `23:58:24`).
  - Guest: Android 16 giả lập `emulator-5588` (`LiveLabGuest10J`, `PID 7351`, VP8 `libvpx`, `720×1280 @ 11–12 FPS`, `366–392 kbps`, `lost=0`, `rtt=74–78 ms`, tắt AR do `emu64a` gặp `SIGILL` `ILL_ILLOPC` trên luồng `drishti/7266` lúc `00:06:39.858` — lỗi CPU giả lập, không xảy ra trên Redmi Note 9 Pro / Xiaomi 13T thật).
  - Cả **3/3 lượt cắt mạng (8 s, 15 s, 25 s)** tự kết nối lại sạch trên cùng `PID 7351`, giữ `mic_muted=true`:
    - Lượt 1 (`8 s`): `00:08:06.684 RECONNECTING` -> `00:08:08.962 RECONNECTED_START` -> `00:08:09.164 RECONNECTED_LIVE` (**`2,48 s`**, reconcile `202 ms`).
    - Lượt 2 (`15 s`): `00:08:28.767 RECONNECTING` -> `00:08:36.197 RECONNECTED_START` -> `00:08:36.399 RECONNECTED_LIVE` (**`7,63 s`**, reconcile `202 ms`).
    - Lượt 3 (`25 s`): `00:08:57.627 RECONNECTING` -> `00:09:17.749 RECONNECTED_START` -> `00:09:17.951 RECONNECTED_LIVE` (**`20,32 s`**, reconcile `202 ms`).
  - Giới hạn ghi nhận: phiên Codex dừng trước khi lưu JSON stdout từ viewer Mac cho lượt `25 s` (lượt `8 s` và `15 s` viewer đã nhận lại hình sau `~6,4 s`). Đã xác nhận `Development token server` **`Off`**, dừng app trên cả 2 thiết bị, tắt `emulator-5588` và xóa `/tmp/livelab-guest-avd.jVAJa9`.

## Chặng 11. Nghiên cứu nâng cao tùy chọn

| Khi gặp vấn đề | Thí nghiệm tiếp theo |
|---|---|
| CPU bị nghẽn ở một thuật toán | So sánh Rust thông thường với SIMD trên ARM bằng cùng bộ dữ liệu |
| GPU bị nghẽn | Giảm số lượt render và texture trung gian, sau đó mới đánh giá Vulkan hoặc wgpu |
| Camera mặc định thiếu điều khiển cần thiết | Thử bộ thu Camera2 riêng và đo lại số lần sao chép, độ trễ, độ ổn định |
| Muốn nghiên cứu self-host | Chỉ khi chọn bài này mới chạy LiveKit Server trên Mac trong mạng riêng để so sánh với Cloud |
| Cần phát cho đông khán giả | Đánh giá dịch vụ phát HLS có sẵn, so sánh độ trễ và chi phí với WebRTC trước khi cân nhắc tự dựng hạ tầng |
| Cần hỗ trợ iOS | Tách phần Rust ít phụ thuộc Android, dùng cùng bộ kiểm thử và đánh giá Swift, Metal |
| Chuẩn bị mở phòng công khai | Hoàn thành xác thực, phân quyền, giới hạn sử dụng, báo cáo, chặn và kiểm duyệt trước khi mở |

## Mẫu nhật ký đo

Mỗi lần thử ghi ngày, bản build, máy, hệ điều hành, codec thực dùng, mạng, trạng thái sạc, thời lượng, cảnh quay và số người xem. Khi so sánh hai bản, để máy trở về trạng thái nhiệt tương đương. Chạy ít nhất 3 lượt cho bài thử ngắn và ghi cả lượt xấu.

| Chỉ số | Gốc | Bật hiệu ứng | Sau tối ưu |
|---|---|---|---|
| Độ phân giải và FPS thu, gửi, nhận | | | |
| Thời gian xử lý mỗi frame p50 và p95, ms | | | |
| Độ trễ đầu cuối trung vị và lớn nhất, ms | | | |
| Bitrate, jitter, mất gói | | | |
| CPU, GPU nếu đo được, bộ nhớ | | | |
| Trạng thái nhiệt, pin hao trong cùng thời lượng | | | |
| Độ lệch hình tiếng, số lần đứng hình | | | |

p95 là mức mà 95% mẫu không vượt quá. Ở 30 FPS, hai khung hình liên tiếp cách nhau khoảng 33,3 ms. Đây là nhịp tạo hình, không phải giới hạn độ trễ từ điện thoại đến máy xem. Nếu không đo được chỉ số nào, ghi rõ lý do thay vì điền số 0.

Sau mỗi thử nghiệm, trả lời ba câu hỏi. Nút thắt nằm ở đâu? Thay đổi nào có tác dụng? Chất lượng hình ảnh hoặc thời lượng pin phải đánh đổi bao nhiêu?

## Tài liệu trực tiếp cho từng nhóm bài

- [LiveKit Android và VideoProcessor](https://docs.livekit.io/reference/client-sdk-android/livekit-android-sdk/io.livekit.android.room.participant/-local-participant/create-video-track.html), [token phát triển](https://docs.livekit.io/frontends/build/authentication/development-token-server/), [hạn mức Cloud](https://docs.livekit.io/deploy/admin/quotas-and-limits/)
- [CameraX Image Analysis](https://developer.android.com/media/camera/camerax/analyze), [Android OpenGL ES](https://developer.android.com/develop/ui/views/graphics/opengl)
- [Rust cho Android](https://doc.rust-lang.org/rustc/platform-support/android.html), [Rust và JNI](https://source.android.com/docs/setup/build/rust/building-rust-modules/android-rust-patterns), [chi phí giao tiếp JNI](https://developer.android.com/ndk/guides/jni-tips)
- [MediaPipe Face Landmarker](https://developers.google.com/edge/mediapipe/solutions/vision/face_landmarker), [Pose Landmarker](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker)
- [Android System Tracing](https://developer.android.com/topic/performance/tracing), [Thermal API](https://developer.android.com/games/optimize/adpf/thermal)
- [Cấp token trước khi mời người ngoài](https://docs.livekit.io/frontends/build/authentication/endpoint/), [self-host tùy chọn ở chặng 11](https://docs.livekit.io/transport/self-hosting/local/)
