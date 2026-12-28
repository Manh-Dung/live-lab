# Live Lab cho iOS

App SwiftUI dành cho iPhone, hỗ trợ iOS 17 trở lên. Project dùng LiveKit Swift 2.21.0 qua Swift Package Manager và được xây dựng bằng Xcode 27.1.

## Cấu trúc

- `LiveLab/Domain` giữ kiểu dữ liệu, trạng thái và lỗi của phiên.
- `LiveLab/Application` điều phối phiên và định nghĩa hợp đồng `SessionAccess`, `LiveSession`.
- `LiveLab/Adapters` giữ LiveKit, nguồn thu, quyền hệ điều hành và renderer.
- `LiveLab/Presentation` trình bày trạng thái và chuyển thao tác người dùng vào bộ điều phối.
- `LiveLab/App` ghép các lớp và chuyển sự kiện vòng đời ứng dụng.
- `LiveLab/Resources` chứa bản địa hóa. `LiveLabTests` kiểm thử quy tắc và vòng đời bằng adapter giả.

## Thử iPhone phát, Mac xem

1. Mở [LiveLab.xcodeproj](LiveLab.xcodeproj) trong Xcode. Chọn nhóm ký của bạn trong **Signing & Capabilities**, chọn iPhone thật và chạy scheme **LiveLab**. Nếu nhóm ký không dùng được bundle ID `com.livelab.app`, đổi sang một ID thuộc nhóm của bạn.
2. Kiểm tra hạn mức của dự án LiveKit Cloud trước buổi thử. Dùng [Development Token Server](https://docs.livekit.io/frontends/build/authentication/development-token-server/) của dự án thử kín để lấy URL `wss://` và hai token ngắn hạn cho cùng một phòng. Dùng hai danh tính khác nhau. Token của iPhone cần quyền phát camera và micro, token của Mac cần quyền nhận.
3. Trên Mac, mở [LiveKit Meet](https://meet.livekit.io/), chọn **Custom**, nhập URL cùng token người xem. Giữ camera và micro phía Mac tắt.
4. Trên iPhone, chọn **Mở camera xem trước** và cấp quyền camera. Xác nhận Mac chưa nhận track. Nhập URL cùng token người phát, chọn **Bắt đầu phát** và cấp quyền micro. Khi iPhone báo **Đang phát trực tiếp**, xác nhận Mac nhìn thấy hình và nghe được tiếng.
5. Thử đổi camera, tắt rồi bật micro, sau đó chọn **Dừng**. Mac phải mất cả hai track. Thử đưa iPhone ra nền trong khi phát và xác nhận khi quay lại app cần thao tác mới để phát. Tắt Development Token Server sau buổi thử.

App giữ token người phát trong bộ nhớ cho lần kết nối. Cấu hình dự án, mã nguồn và tài liệu không chứa token hoặc API secret. Khi nối lại, app kiểm tra đủ track trước khi báo đang phát. Nếu SDK bỏ qua micro đang mute khi nối lại toàn bộ, app dừng phiên và chờ thao tác mới. Đường thu từ camera cần iPhone thật.

## Thử đường truyền bằng simulator

1. Chạy scheme **LiveLab** trên iPhone Simulator, chọn **Mở tín hiệu thử** và kiểm tra ô trắng di chuyển trên các dải màu. Chế độ này không yêu cầu quyền camera hay micro.
2. Dùng cùng cách vào phòng LiveKit Cloud ở trên. Chọn **Bắt đầu phát** và kiểm tra trên Mac rằng ô trắng tiếp tục di chuyển và có tiếng bíp ngắn khoảng mỗi giây.
3. Chọn **Tắt tiếng bíp**, xác nhận Mac vẫn có hình. Bật lại để kiểm tra tiếng, rồi chọn **Dừng** và kiểm tra nguồn phát biến mất khỏi LiveKit Meet.

Nguồn thử chỉ biên dịch cho simulator. Adapter gửi hình dọc 320 × 480 ở nhịp mục tiêu 15 FPS qua `BufferCapturer` và đưa tiếng bíp 880 Hz vào bộ trộn LiveKit ở chế độ không mở thiết bị âm thanh. Luồng thử dùng chung điều phối phiên, công bố track, mute và dọn dẹp với luồng iPhone. Kết quả dùng để kiểm tra vận chuyển hình tiếng. Bài thử camera, micro vật lý và hiệu năng 720p30 vẫn cần iPhone thật.

Đã kiểm tra với iPhone 16 Pro Simulator iOS 27.0 qua LiveKit Cloud. LiveKit Meet trên Mac hiển thị nguồn simulator trong phòng khi phát và gỡ nguồn sau khi bấm **Dừng**. Trong một cửa sổ 4 giây, trình nhận LiveKit trên Mac giải mã 60 khung hình 320 × 480 với 36 vị trí ô trắng khác nhau và đo được tín hiệu 880 Hz trong track tiếng.

Trong bài thử năm vòng trên simulator sạch cùng phiên bản, trình nhận LiveKit trên Mac giữ kết nối trong cùng một phòng. Cả 5 vòng đều nhận đúng một track hình 320 × 480 và một track tiếng có tín hiệu 880 Hz, sau đó về 0 track khi nguồn phát rời. Bài thử reconnect dùng API debug của LiveKit Swift qua Cloud. Nối nhanh giữ mute và Mac không phát hiện tín hiệu 880 Hz. Nối toàn bộ với tiếng đang bật cho Mac nhận lại đủ hai track. Nối toàn bộ khi mute dừng an toàn nếu SDK bỏ track tiếng. Dừng giữa lúc nối lại kết thúc phiên và Mac trở về 0 track.

## Nghiệm thu theo roadmap

Với Xcode 27.1 và iPhone 16 Pro Simulator iOS 27.0, đã chạy đạt 28 lượt kiểm thử. Năm vòng xem trước ngoại tuyến dùng track LiveKit thật và xác nhận track dừng sau mỗi vòng. Các ca lỗi kết nối, phát video và phát audio thay kết quả lời gọi SDK tại adapter, rồi kiểm tra bộ điều phối dọn phiên và dừng track xem trước. Bản Release cho iPhone biên dịch thành công.

Bài giao diện xác nhận bấm Home khi đang xem trước sẽ dừng nguồn thử. Khi quay lại, app về trạng thái **Sẵn sàng** và không tự mở lại nguồn. Sau khi từ chối quyền camera, nút **Mở Cài đặt** mở trang Cài đặt chung trên simulator. Kết quả mở trang quyền riêng trên iPhone được ghi ở phần bên dưới.

| Mốc | Chạy trên simulator | Phạm vi kiểm thử trên iPhone |
|---|---|---|
| Chặng 1 | Đã lặp xem trước ngoại tuyến và chạy đủ 5 vòng Cloud với nguồn tổng hợp. | Phát camera và micro thật liên tục 10 phút. Vào và rời phòng 5 lần, đổi camera trước và trong lúc phát. Kiểm tra chữ ở camera trước không bị lật phía Mac, mute micro và nhả nguồn khi dừng. |
| 10A | Tiêm lỗi và dừng tại ba điểm gọi SDK là kết nối, phát video và phát audio. Kiểm tra ca audio lỗi sau bước video thành công, dừng lặp và kết quả muộn. | Đối chiếu chỉ báo camera, micro và track phía Mac sau các vòng phát thật. |
| 10C | Đã kiểm tra xin quyền bị từ chối hoặc trả lời muộn, thu hồi quyền khi đang kết nối và dừng trong trạng thái nối lại. Đã thử Home và chạy nối lại nhanh, toàn bộ và dừng giữa lúc nối lại qua Cloud. | Thử thu hồi quyền, khóa máy, ra nền khi đang phát, cuộc gọi, đổi tai nghe, Wi-Fi sang mạng di động, mất mạng ngắn và dài. Kiểm tra số track và trạng thái mute sau nối lại. |
| Chặng 2 và 10H | Kiểm tra công cụ thu số liệu phía nhận bằng nguồn tổng hợp. | Đo riêng đường truyền cơ sở và chạy bài 720p30 trong 30 phút theo tiêu chí của [chặng 10H](../ROADMAP.md#chặng-10h-nghiệm-thu-phiên-dài-p1). |

### Kết quả trên iPhone 11

Ngày 28/12/2026, dùng iPhone 11 chạy iOS 18.5, Live Lab 0.1.0 (build 1, bản Debug từ `15ca8e6`) và trình nhận LiveKit SDK trên Mac. Phòng LiveKit Cloud dùng hai danh tính thử riêng. Trình nhận chỉ đếm track, khung hình và mức tín hiệu âm thanh. Development Token Server được tắt ngay sau khi cấp token thử.

| Ca kiểm thử | Kết quả |
|---|---|
| Camera, micro và Cài đặt | Camera thật hiển thị xem trước. Từ chối micro hoặc thu hồi camera đưa app về **Sẵn sàng** và hiện hướng dẫn cấp quyền tương ứng. Nút **Mở Cài đặt** mở trang quyền của Live Lab với đúng công tắc camera và micro. Đã bật lại cả hai quyền. |
| Vào và rời phòng | Đạt 5/5 vòng. Mỗi vòng Mac nhận đúng một track hình và một track tiếng, giải mã được hình 720 × 1280, nhận được tín hiệu micro và còn 0 track sau khi dừng. Lệnh đổi camera trong lượt đầu giữ cùng publication video. Mức tín hiệu ở Mac về 0 sau khi tắt micro và trở lại sau khi bật. |
| Ra nền | Chuyển từ Live Lab sang Cài đặt khi xem trước và khi đang phát đều dừng phiên. Khi quay lại, app ở **Sẵn sàng** và chờ thao tác mới. Trong ca đang phát, Mac còn 0 track. Thao tác Home riêng mới đến bộ chuyển ứng dụng trên thiết bị này. |
| Mất mạng thực tế | Bật Chế độ máy bay từ Trung tâm điều khiển trong lúc phát, xác nhận Wi-Fi và dữ liệu di động đều tắt. App báo **Đang nối lại với phòng**. Sau khi có mạng, Mac nhận một publication mới cho mỗi nguồn và giải mã lại cả hình lẫn tiếng. Đã khôi phục Wi-Fi và dữ liệu di động sau lượt thử. |

Các lượt tiếp theo trên cùng iPhone, gồm chiều chữ, Home, khóa màn hình, cuộc gọi và khôi phục mạng, được ghi theo từng ca trong [chặng 1](../ROADMAP.md#chặng-1-phát-được-buổi-live-đầu-tiên) và [chặng 10C](../ROADMAP.md#chặng-10c-quyền-vòng-đời-và-nối-lại-p0).

### Tiến độ các chặng 3–10F trên iPhone 11

| Chặng | Trạng thái | Ghi chú thực tế trên iPhone 11 (iOS 18.5) |
|---|---|---|
| Chặng 3 (`e82232a`) | Đã chạy | `GrayscaleVideoProcessor` (`CIContext` + `CIColorControls` + `CVPixelBufferPool`, `0%` passthrough). Đạt `21/21` test; chưa đo tách chi phí GPU `0%` vs `100%`. |
| Chặng 4 (chưa commit) | Đã tích hợp & đo trên máy thật | `MotionCore.xcframework` (`ios-arm64` + `ios-arm64_x86_64-simulator`, C ABI `livelab_motion_smooth_batch`, `scripts/build_ios_motion_xcframework.sh`) nối vào `PoseTrailAnalyzer`. Trên iPhone 11 thật (`maxErr=0,0`, `mismatchFlags=0`): Swift `-O` vs Rust `n=64` `p50 1,33 vs 1,88 µs`, `n=1024` `p50 18,83 vs 21,38 µs`. Giữ vì dùng chung thuật toán với Android. |
| Chặng 5 (`e2fd594`) | Đã chạy | Apple Vision `VNDetectFaceLandmarksRequest` (`0 MB` model ngoài, `≤ 256 px`), điểm mốc + kính ảo nghiêng, giữ `150 ms` / mờ `350 ms`. Đạt `23/23` test, đã xác nhận trực quan trên máy thật. |
| Chặng 6 (`bc45599`) | Đã chạy | Apple Vision `VNDetectHumanHandPoseRequest` (`≤ 384 px`, `33 ms`), sửa đảo màu 2 vệt tay theo trục `y` trên cảm biến xoay dọc (`._90` / `._270`) + ghép láng giềng gần nhất. Đạt `25/25` test, đã xác nhận trực quan. |
| Chặng 7 (`bb61be3`) | Đã chạy | `AudioMixerProcessor` (`AudioCustomProcessingDelegate`, planar sub-band `band 0`, bước phân số `Double`). Live FFT Mac: tắt mic/nhạc `rms=0,00012–0,00030`, nhạc `~80%` `rms=0,0487–0,0612`, `peak=0,237–0,346`. Đạt `27/27` test. |
| Chặng 8 / 10D (`2218a73`) | Đã chạy | `InteractionPolicy` + `InteractionWire` (`v=1`, `topic="livelab-interaction"`, FIFO `256`, throttle `250 ms`, chat cooldown `500 ms`, TTL `30 s`). Đã test live 2 chiều qua Cloud. Đạt `30/30` test. |
| Chặng 9 / 10G (`b2fc523`) | Đã chạy | `ThermalPolicy` (`ProcessInfo.thermalStateDidChangeNotification`, hysteresis `10 s`), `StatsPanel` (`nil` -> `--`), `reportStatistics: true`. Đạt `32/32` test; chưa chạy bài bền 30 phút (`10H`). |
| Chặng 10E (`f3eb795`) | Đã chạy | Chế độ `Viewer (Xem)` (`autoSubscribe: true`, không xin quyền camera/micro); đã sửa chữ ký 3 tham số `didSubscribeTrack` / `didUnsubscribeTrack` của LiveKit Swift `2.21.0`. Live với Mac host hiển thị `Host đang phát`, `Người tham gia: 1`, chat và tim `4`. Đạt `33/33` test. |
| Chặng 10F (chưa commit) | Đã kiểm chứng Release | `PublishCodec` (`VP8`/`H.264`) + `Simulcast`/`Dynacast`/`Adaptive Stream`, khóa ngoài `.idle` và giữ state sau `Dừng`. Live Mac observer nhận **`video/H264`**, `simulcasted: true`, `720×1280`, `~30 FPS`, `dropped=0`, `lost=0`, `freezes=0`. Đạt `34/34` test. |

## Kiểm tra bằng Xcode

```sh
xcodebuild -project ios/LiveLab.xcodeproj -scheme LiveLab \
  -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build

xcodebuild -project ios/LiveLab.xcodeproj -scheme LiveLab \
  -destination 'platform=iOS Simulator,name=iPhone 16 Pro' test
```
