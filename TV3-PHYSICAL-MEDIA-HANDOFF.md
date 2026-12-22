# NEXA V4 | Bàn giao media hai máy thật

## Nguồn đã nghiệm thu

- TV1 integration/official-completion tại 6ef03cbe193dfa744f572bca97a252db1da5dde7.
- Commit Android đã test f727ac1dde15b0fc254ac7e3c29f3adbe88c22ca. Chỉ thay RtcEngine.java, RtcPeer.java và GroupCalling.kt.
- Backend 2585baa979dfd27da0cc38bc88c0eb023800c61b giữ nguyên. SHA-256 JAR 91027e06b00d538e0f13b57793191ba70b3ccbd9e4322fc567260504470909e8.
- SHA-256 APK debug đã đối chiếu trên Redmi Note 8 và Live 4 bằng nhau
  9a44bfaf97199b9ad15ce8ad62ad5d27eb9fe5a801b39b035e4f6d1433e6191c.

## TV1 | Tích hợp trên nhánh thử riêng từ bản Android chính thức

Kiểm tra working tree sạch và lịch sử trước khi lấy commit. Nếu có xung đột, giữ thay đổi mới của từng owner và đối chiếu ba file trước khi tiếp tục.

~~~sh
git fetch origin codex/tv3-usb-physical-media
git show --stat f727ac1dde15b0fc254ac7e3c29f3adbe88c22ca
git cherry-pick f727ac1dde15b0fc254ac7e3c29f3adbe88c22ca
~~~

Dùng kit physical của TV1 trong bản sao riêng, ghim HEAD mới sau tích hợp và CA công khai đúng lab. Build một APK dùng chung hai máy. Giữ signing key cũ nếu cài đè. Điều kiện RtcPeer.physicalUsb() phải đồng thời thỏa DEBUG, STAGE_CALLING, APPLICATION_ID=com.nexa.chat.physical2585 và AUTH_BASE_URL=https://127.0.0.1:36444. Gói khác sẽ không kích hoạt nhánh này. Giữ cấu hình giả lập và release độc lập. Không bỏ kiểm tra TLS, không đưa khóa, token hay chứng thư riêng của lab vào Git.

## TV2 và TV3 | Điều kiện chạy lại

- TV3 duy trì lab. Mỗi máy chạy adb -s SERIAL reverse tcp:PORT tcp:PORT cho từng cổng 36444, 5349, 37446, 37881 sau khi kết nối lại USB. Thay SERIAL và PORT bằng giá trị thật.
- Lease DIRECT trả turns:127.0.0.1:5349. Chứng thư lab có cả IP SAN và DNS SAN 127.0.0.1, hạn 2026-12-27 18:03:18 UTC. Kiểm tra lại hạn và cấp lại trước khi dùng nếu cần.
- LiveKit cấp wss://nexa-stage.test:446. Client thử ánh xạ nội bộ sang 37446 qua USB, giữ hostname và xác minh TLS. Proxy chuyển đến listener WSS nội bộ 447. Client signaling tách khỏi bearer ứng dụng.
- USB TCP riêng đã gặp ICE failed. Để tái hiện GROUP cần thêm Wi-Fi Private, SFU quảng bá IP LAN máy chủ, UDP 37882 qua cầu nối cục bộ tới cổng Docker loopback cùng số. Firewall và cầu nối chỉ nhận hai IP điện thoại đã kiểm tra. Dùng lab TV3 đang chạy, không mở DB, quản trị hoặc Internet. Cấu hình máy chủ và cầu nối theo máy nằm ngoài commit.
- TV2 kiểm thử lại cả hai chiều trên đúng SHA APK tích hợp. Kiểm tra audio, video chuyển động, tắt mic, loa, đổi camera, kết thúc và dọn phòng. Thử thêm mất mạng, reconnect và session retirement. Không suy ra kết quả media từ signaling.

## Kết quả trên APK thử

Người thử xác nhận DIRECT thoại, DIRECT video, GROUP thoại và GROUP video đều có âm thanh hai chiều. Hai bài video có hình chuyển động hai chiều và đổi camera. Mic và loa DIRECT hoạt động, mic GROUP hoạt động. LiveKit ghi hai track VP8 trong lượt video, hai phòng đóng lúc 18:11:50.879Z và 18:13:16.399Z ngày 2026-12-22.

SHA-256 evidence do TV3 giữ tại lab, không kèm dữ liệu thiết bị trong Git

- MEDIA-RETEST.md 2B857E3499528346AAA0213A58FCAFE9374BC3E55945EAA01E9D50DCE7BE7C45
- RESULTS.json D266CE19735C76E1BB14692DCEB0D7EE688C5A5EB3B46569DBD7B4EC005FAC49

Chưa nghiệm thu APK tích hợp cuối, mạng ngoài lab, cross-NAT hoặc production. Không dùng loopback làm endpoint phát hành. Bản dùng độc lập cần endpoint TURN/TLS và LiveKit có DNS, chứng thư và đường ICE thực sự đến được từ thiết bị.
