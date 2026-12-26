# Quy ước làm việc trong Live Lab

Áp dụng cho toàn bộ kho mã. Live Lab phát triển ứng dụng livestream Android native trước, chuẩn bị cho iOS. Ưu tiên hình và tiếng ổn định trong phiên dài, bảo vệ quyền riêng tư và đo hiệu năng trên thiết bị thật.

## Trước khi thay đổi

1. Đọc chặng liên quan và tiêu chí hoàn thành trong [ROADMAP.md](ROADMAP.md). Đối chiếu quyết định kỹ thuật trong [ARCHITECTURE.md](ARCHITECTURE.md). Phân biệt thiết kế đề xuất với tính năng đã chạy và số liệu đã đo.
2. Kiểm tra trạng thái Git, phiên bản công cụ đã khóa và hướng dẫn gần tệp cần sửa. Khi kho đã được lập chỉ mục, dùng đồ thị codebase-memory để lần từ điểm vào đến nơi sở hữu trạng thái hoặc tài nguyên. Đối chiếu với mã hiện hành.
3. Xác định hành vi phải giữ, lỗi cần tái hiện và phép thử nhỏ nhất chứng minh kết quả. Giới hạn thay đổi ở chặng được yêu cầu. Với tác vụ tài liệu, không tạo khung ứng dụng, cài SDK hay thêm thư viện.

## Hạ tầng trong giai đoạn nghiên cứu

- Dùng LiveKit Cloud trong hạn mức miễn phí và WebRTC tích hợp trong SDK. Thử kín bằng Development Token Server của LiveKit Cloud rồi tắt sau buổi thử. Không tự dựng máy chủ, triển khai WebRTC riêng hay tạo backend cho bản thử này.
- Chỉ thêm dịch vụ khi tính năng thực sự cần. Ưu tiên dịch vụ có sẵn do nhà cung cấp vận hành, có gói miễn phí phù hợp. Nếu còn thiếu chức năng, ghi rõ giới hạn và chỉ bổ sung phần tối thiểu, chẳng hạn hàm cấp token an toàn trước khi mời người ngoài.
- Kiểm tra hạn mức và điều kiện tính phí trước khi chạy thử. Nếu không đủ, giảm quy mô hoặc hoãn phép thử. Không tự bật tính năng trả phí, nâng gói hoặc chuyển sang self-host để xử lý việc hết hạn mức.
- Self-host chỉ thuộc bài nghiên cứu nâng cao tùy chọn ở chặng 11 khi người dùng yêu cầu. Không đưa việc cài Docker, chạy LiveKit Server hoặc thuê VPS vào điều kiện thiết lập hay nghiệm thu ứng dụng.

## Tái sử dụng trước khi tự viết

- Kiểm tra lần lượt mã hiện có, API nền tảng, SDK đã dùng rồi các dự án mã nguồn mở trong mục 2 của ARCHITECTURE.md. Với tính năng mới, tra tài liệu, mẫu chính thức, bản phát hành và lỗi liên quan trước khi tự triển khai thuật toán hoặc hạ tầng.
- Ưu tiên giải pháp miễn phí, được bảo trì và có ví dụ chạy được cho đúng đường dữ liệu. Số sao chỉ là một tín hiệu. So sánh cả khả năng tích hợp Android và iOS, số lần sao chép, độ trễ, mức dùng bộ nhớ, kích thước gói và khả năng gỡ bỏ.
- Kiểm tra giấy phép tại phiên bản định dùng, gồm LICENSE, NOTICE, phụ thuộc bắc cầu, model, tài nguyên và tệp nhị phân. Tách chi phí dịch vụ Cloud khỏi giấy phép mã nguồn. Chưa rõ quyền phân phối thì chưa đóng gói thành phần đó.
- Trước khi thêm thư viện xử lý media, thử riêng trên cùng đầu vào với phương án đơn giản nhất. Ví dụ, thử bộ trộn sẵn có của LiveKit trước DSP riêng và kiểm tra đường texture của GPUPixel trước khi nhận làm thư viện beauty.
- Khi chọn thư viện mới hoặc quyết định tự viết phần phức tạp, ghi ngắn gọn phương án đã xét, lý do, nguồn, phiên bản, kết quả đo và cách quay lại trong tài liệu kiến trúc liên quan. Khóa phiên bản đã kiểm chứng. Không thêm phụ thuộc chỉ để dùng một hàm đơn giản.

## Clean Architecture và khả năng mở rộng sang iOS

- Miền nghiệp vụ giữ quy tắc về vai trò, trạng thái phiên, hiệu ứng và giảm tải bằng kiểu dữ liệu thuần. Lớp ứng dụng điều phối các quy tắc và định nghĩa hợp đồng cần gọi ra ngoài. Hai lớp này không phụ thuộc Compose, SwiftUI, LiveKit, JNI, EGL hay Metal.
- UI gửi ý định và hiển thị trạng thái đã tính. Adapter chuyển đổi giữa hợp đồng bên trong và API cụ thể. Ghép các adapter tại điểm khởi tạo. Không đưa frame, texture hoặc đối tượng SDK qua trạng thái UI.
- Dùng Kotlin `interface` và Swift `protocol` cho trách nhiệm cần thay thế hoặc kiểm thử độc lập. Cùng mục đích thì thống nhất hành vi, lỗi, đơn vị đo, quyền sở hữu và điều kiện dừng. Cho phép kiểu buffer và cơ chế bất đồng bộ khác nhau. Xem bảng hợp đồng ở mục 3 của ARCHITECTURE.md.
- Ví dụ, `EffectControl` nhận mã hiệu ứng và cường độ chuẩn hóa, báo đã áp dụng hoặc không hỗ trợ. Android có thể dùng OpenGL ES, iOS dùng Metal. Cả hai phải giữ cấu hình hợp lệ trước đó nếu hiệu ứng mới không khả dụng.
- Dùng chung bộ tình huống kiểm thử, dữ liệu mẫu, quy ước tọa độ, thời gian và dung sai. Chỉ đưa thuật toán thuần sang Rust khi có lợi ích về hiệu năng, an toàn hoặc tái sử dụng. Tách JNI và cầu nối Swift khỏi lõi Rust.
- Ưu tiên kết hợp các thành phần nhỏ. Chỉ dùng lớp trừu tượng khi thực sự có thuật toán hoặc vòng đời chung trong cùng ngôn ngữ. Không tạo trước lớp iOS rỗng, module, framework DI hoặc lớp bọc cho từng API khi chưa có nhu cầu.

## Vòng đời và an toàn phiên live

- Một bộ điều phối tuần tự quản lý phiên. Mỗi nguồn camera và micro có một chủ sở hữu. Mặc định để LiveKit quản lý. Không mở thêm CameraX hoặc bộ thu âm độc lập cho cùng nguồn.
- Phân biệt xem trước và phát lên mạng. Ở bản đầu, dừng thu khi ra nền hoặc mất quyền. Chỉ phát lại theo thao tác người dùng. Dừng nhiều lần phải an toàn, kể cả khi đang kết nối lại hoặc mới phát được một phần.
- Gắn mã phiên và thế hệ nguồn cho tác vụ bất đồng bộ. Bỏ kết quả cũ sau đổi camera, tạo lại context hoặc rời phòng nhưng vẫn trả tài nguyên. Ngăn tác vụ mới, kết thúc lượt đang dùng rồi giải phóng đúng thứ tự và đúng luồng.
- Khi mất hiệu ứng che nội dung riêng tư, che toàn khung hoặc tạm ngưng video. Không tự gửi hình gốc. Không lưu hình, tiếng hay tọa độ nhận diện theo mặc định.
- Chỉ dùng token phát triển trong thử nghiệm kín. Khi có người ngoài, máy chủ xác thực và cấp quyền theo phòng, vai trò và nguồn phát. Không đưa API secret vào ứng dụng, không ghi token hay bí mật vào Git, log hoặc tài liệu.

## Hiệu năng trên đường xử lý media

- Áp dụng hiệu ứng cần truyền tại track trước mã hóa. Xác nhận trên máy xem. Tách nút điều khiển và hiệu ứng chỉ dành cho giao diện khỏi video phát đi.
- Giữ texture trên GPU khi khả thi. Tái sử dụng buffer, texture và framebuffer có giới hạn. Chỉ khẳng định zero-copy tại ranh giới đã kiểm tra. Không đọc ngược toàn ảnh hay chuyển ảnh thô qua JNI mỗi frame nếu chưa có số đo biện minh.
- Ghi rõ ai sở hữu, ai mượn và khi nào trả từng buffer. Không tái sử dụng đầu ra trước khi GPU hoàn tất và mọi bên đã trả. Tuân thủ luồng sở hữu EGL, vòng đời texture và cơ chế đồng bộ của SDK.
- Tách AI khỏi nhịp video. Lấy ảnh nhỏ độc lập khi bộ nhận diện rảnh, trả nguồn sớm, giới hạn hàng đợi và bỏ mẫu quá hạn. Không giữ texture camera để đợi suy luận. Giữ timestamp gốc, kiểm tra crop, xoay và soi gương ở cả hai đầu.
- Callback âm thanh chỉ dùng dữ liệu đã chuẩn bị. Tránh chờ khóa, cấp phát, ghi log, I/O và FFT trong callback. Phân biệt tắt micro, tắt nhạc, tắt kiểm âm và dừng thu.
- Qua JNI hoặc FFI, gọi theo lô, kiểm tra độ dài, đơn vị, dữ liệu lỗi và thời hạn tham chiếu. Không truyền JNIEnv qua luồng hoặc để panic vượt biên FFI. Giới hạn vùng unsafe và giải thích điều kiện an toàn tại chỗ.
- Phân biệt nghẽn CPU, GPU, nhiệt và mạng trước khi giảm chất lượng. Khi máy quá tải, giảm AI và hiệu ứng trang trí trước. Để WebRTC thích ứng với mạng. Giữ tiếng và lớp che riêng tư trong mọi chế độ giảm tải.

## Quy tắc triển khai sau review 10A–10J

Đọc tiêu chí của chặng trong [ROADMAP.md](ROADMAP.md) và mục 14 của [ARCHITECTURE.md](ARCHITECTURE.md). Giữ các chặng ở trạng thái đề xuất cho đến khi có bằng chứng. Chỉ triển khai phạm vi được giao.

- P0 (10A–10C) ưu tiên an toàn nguồn thu, vòng đời phiên và bộ nhớ GPU trước bài thử dài. Với mỗi lỗi, thêm phép thử tái hiện ở lớp sở hữu và kiểm tra đường hoàn tác. Không giữ mutex qua I/O mạng. Kiểm tra cả kết quả false và ngoại lệ của từng lần publish. Hủy phiên cũ không được đóng phòng mới.
- Dừng phải ngắt được thao tác đang kết nối. Không dựa vào coroutine mới trong scope đã bị hủy để dọn dẹp. Tách dừng phiên và đóng hẳn analyzer. Khi reconnect, đối chiếu track và mute trước khi báo LIVE. Kiểm thử mất quyền, chuyển mạng, cuộc gọi và dừng khi SDK đang phục hồi.
- Với pool texture, chỉ cho ghi lại khi đã trả hết tham chiếu và hoàn tất đồng bộ GPU. Thử giữ frame, trả muộn, đổi kích thước, hết pool và mất context. Báo số frame bỏ, số buffer còn mượn và đỉnh bộ nhớ.
- P1 (10D–10H) yêu cầu bằng chứng từ viewer. Gắn mã phiên khi nhận sự kiện, dùng danh tính SDK, giới hạn hàng đợi và kiểm tra kết quả gửi. Throttle nhịp gửi tim sau khi cộng dồn. Chỉ debounce tác vụ có thể thay bằng đầu vào mới. Gom cập nhật chat theo lô, tách UI khỏi renderer. Kiểm thử bằng đồng hồ giả cho giới hạn gửi, hết hạn tin và phục hồi nhiệt.
- Giữ cấu hình một lớp làm mốc trước khi thử simulcast, Dynacast hoặc Adaptive Stream. Phân biệt cấu hình yêu cầu với độ phân giải thực nhận. Đo mạng xấu riêng với lượt 30 phút trên Wi-Fi tốt. Không dùng RTT thay độ trễ đầu cuối hoặc kết quả ở trạng thái nghỉ thay phiên live.
- P2 (10I–10J) thử từng hiệu ứng và vai trò sau khi có mốc 10H. Kiểm tra mẫu mã nguồn mở, giấy phép, hỗ trợ SDK Android và iOS trước khi tự viết. Giữ hợp đồng chung, đo riêng từng nền tảng. Không coi quyền ẩn nút trên UI, điểm mô phỏng hay chặn cục bộ là bằng chứng thực thi quyền trên dịch vụ.

## Kiểm chứng và bàn giao

- Chạy kiểm tra tương ứng với phần thay đổi. Tài liệu cần kiểm tra liên kết nội bộ, cấu trúc và tính nhất quán. Với mã, dùng công cụ dự án đã khóa để chạy lint, biên dịch và kiểm thử liên quan. Thay đổi native cần kiểm tra cả bản release, ABI và khả năng tương thích trang nhớ 16 KB trên Android.
- Dùng kiểm thử thuần cho quy tắc nghiệp vụ, kiểm thử hợp đồng cho adapter và dữ liệu mẫu chung cho thuật toán. Với thay đổi vòng đời, thử từ chối quyền, đổi camera, ra nền, dừng giữa lúc kết nối lại và mở phiên mới.
- Với thay đổi hiệu năng, đo trước và sau trên cùng thiết bị, cùng điều kiện, mỗi lượt đổi một yếu tố. Dùng mẫu nhật ký trong ROADMAP.md và các lượt A–F tại mục 11 của ARCHITECTURE.md. Chạy ít nhất ba lượt cho phép đo ngắn, giữ cả kết quả xấu.
- Mốc kiểm chứng phiên dài là 720p30 trong 30 phút trên Wi-Fi tốt. Mục tiêu ban đầu là trung bình ít nhất 27 FPS phía nhận, độ trễ trung vị dưới một giây và FPS năm phút cuối giảm tối đa 10% so với năm phút đầu. Theo dõi thêm nhiệt, bộ nhớ, pin, khung bị bỏ và độ lệch hình tiếng. Không coi mục tiêu là kết quả thực đo.
- Báo rõ thay đổi, phép thử, thiết bị, giới hạn và phần chưa kiểm chứng. Khi thiếu máy thật hoặc chưa có dự án build, ghi cụ thể kiểm tra nào chưa chạy. Không suy rộng kết quả Android sang iOS.
- Viết tài liệu và giải thích bằng tiếng Việt có dấu, giữ nguyên tên API. Khi thay đổi quyết định kỹ thuật hoặc tiêu chí hoàn thành, cập nhật đúng tài liệu liên quan. Chỉ commit hoặc push khi người dùng yêu cầu, giữ thay đổi ngoài phạm vi nguyên vẹn.
