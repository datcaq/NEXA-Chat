# Tài liệu NEXA Chat

[Trang chính](../README.md) · [Kế hoạch 14 ngày](PROJECT_14_DAY_CHECKLIST.md) · [PR tích hợp](https://github.com/datcaq/NEXA-Chat/pull/45)

Khi đối chiếu một kết quả, hãy kiểm tra commit, cấu hình và thiết bị ghi trong chính tài liệu đó. Các bản đề xuất và kết quả cũ không xác nhận tính năng đã được bật trong bản hiện tại.

| Chủ đề | Đọc trước | Đối chiếu |
|---|---|---|
| Kiến trúc | [Thiết kế TV3](architecture/tv3/) | [Runtime](architecture/tv3/final-runtime/) |
| API và hợp đồng | [OpenAPI](architecture/tv3/final-runtime/openapi.json) · [Sự kiện](architecture/tv3/final-runtime/events.schema.json) | [Hợp đồng Premium trước V4](contracts/TV2-PREMIUM-PUBLIC-CONTRACT-FREEZE.md) |
| Xác thực và hồ sơ | [User API](TV1-user-api-review.md) | [Avatar](architecture/tv3/TV3_AVATAR_STORAGE_CONTRACT.md) · [Block và Privacy](architecture/tv3/TV3_BLOCK_PRIVACY_API_CONTRACT.md) |
| Nhắn tin | [Quy ước WebSocket](TV2-D7-WEBSOCKET-WIRE-R1.md) · [Tin nhắn chờ](TV1-V4-MESSAGE-REQUESTS-POLICY.md) | [Bàn giao Message Requests](handoffs/tv2/TV2-P2-MESSAGE-REQUESTS.md) · [DIRECT 404](contracts/TV2-TV3-V4-DIRECT-404.md) |
| Nhóm | [Vòng đời GROUP](handoffs/tv2/TV2-V4-GROUP-LIFECYCLE.md) | [Quyền thành viên](architecture/tv3/TV3_GROUP_AUTHORITY_FINAL_CONTRACT.md) |
| Đa phương tiện | [Media backend](architecture/tv3/TV3_MEDIA_BACKEND_HANDOFF.md) | [Gắn tệp vào tin nhắn](architecture/tv3/TV3_MEDIA_ATTACHMENT_SETTLEMENT_FINAL.md) |
| Cuộc gọi | [Đề xuất hợp đồng](contracts/TV2-TV3-V4-CALLING-CONTRACT.md) | [Android Calling](handoffs/tv2/TV2-V4-CALLING-HANDOFF.md) |
| Kiểm thử nghiệm thu | [Android theo phiên bản](acceptance/tv2/) | [PostgreSQL](tv3-full-p0/TV3_POSTGRESQL_TEST_MATRIX.md) · [Thiết bị B](TV1-DAY7-DEVICE-B.md) |
| Bằng chứng | [G14 Android](evidence/tv2/TV2-G14-ANDROID-EVIDENCE.txt) | [TV3 và nhật ký gốc](tv3-full-p0/TV3_TV2_EVIDENCE_HANDOFF.md) |
| Mốc lịch sử | [GROUP-01](group-01/historical-overview.md) · [Ảnh Espresso](group-01/verification.md) | [P0](TV1-P0-execution-20261214.md) · [TV3 Full P0](tv3-full-p0/) |

## Bàn giao theo thành viên

- **TV1** — [Giao diện](TV1-premium-ui.md), [đề xuất tích hợp](TV1-premium-v3-messaging-contract-request.md), [nghiệm thu điện thoại](handoffs/tv1/TV1-PHYSICAL-HANDOFF.md).
- **TV2** — [Bàn giao Android](handoffs/tv2/TV2-FINAL-DELIVERY.md), [Package 2](handoffs/tv2/TV2-PACKAGE2-ANDROID.md), [giới hạn public](handoffs/tv2/TV2-V4-PUBLIC-READINESS.md), [tất cả handoff](handoffs/tv2/).
- **TV3** — [Tài liệu máy chủ](architecture/tv3/), [nghiệm thu P0](architecture/tv3/TV3_FINAL_P0_ACCEPTANCE_REPORT.md), [bàn giao kiểm thử](tv3-full-p0/TV3_TV2_EVIDENCE_HANDOFF.md).

## Kết nối ứng dụng với máy chủ

Để chạy lâu dài trong môi trường thử nghiệm, chuẩn bị PostgreSQL riêng với schema tương thích, cấu hình xác thực và TLS theo hồ sơ runtime được cấp. [application.yml](../backend/src/main/resources/application.yml) đọc `DATABASE_URL`, `DATABASE_USER` và `DATABASE_PASSWORD`. Không lưu bí mật vào Git. Chỉ chạy khi đã có cấu hình đầy đủ, bao gồm HTTPS và các dịch vụ phụ thuộc. Lệnh sau không tự cấp chứng chỉ hoặc tạo tài khoản.

```powershell
mvn -f backend/pom.xml spring-boot:run
```

Trong cửa sổ thứ hai, đặt `NEXA_HTTPS_ORIGIN` thành origin HTTPS đã xác minh, không kèm đường dẫn hoặc thông tin đăng nhập. Với giả lập dùng máy chủ loopback, ánh xạ cổng bằng ADB nếu tên máy khớp SAN. Với điện thoại thật, dùng địa chỉ HTTPS mà thiết bị truy cập được và tin cậy. Kiểm tra WSS trên cùng origin.

```powershell
$origin = [uri]$env:NEXA_HTTPS_ORIGIN
if (!$origin.IsAbsoluteUri -or $origin.Scheme -ne 'https' -or $origin.UserInfo -or $origin.Query -or $origin.Fragment -or $origin.AbsolutePath -ne '/') { throw 'Cần HTTPS origin' }
# Chỉ dùng với localhost và một giả lập kết nối qua ADB
if ($origin.IsLoopback) { adb reverse "tcp:$($origin.Port)" "tcp:$($origin.Port)" }
.\gradlew.bat "-PnexaAuthBaseUrl=$($origin.AbsoluteUri)" -PnexaContactsRemote=true -PnexaContactsDemo=false :app:assembleDebug
```

## Ảnh giao diện

Chương 5 của **NEXA-Chat-V4-Bao-Cao-Do-An.docx** ghi nhận ảnh chụp trên Android `7f2a5eb4`. Các tài khoản, tên và cuộc trò chuyện dùng cho phần minh họa. Bảng dưới đối chiếu [bản sao nguyên gốc](screenshots/showcase/) với thư mục `word/media/` trong báo cáo.

| Màn hình | Tệp trong DOCX |
|---|---|
| Đăng nhập, hộp thư, danh bạ | image17.png, image19.png, image21.png |
| Chat cá nhân, nhóm, đa phương tiện | image23.png, image25.png, image30.png |
| Biểu cảm, hồ sơ, chế độ tối | image29.png, image36.png, image39.png |

Banner dùng ảnh 19 và 25 cùng đường nét từ [biểu tượng Android](../app/src/main/res/drawable/ic_launcher_foreground.xml). [Ảnh Inbox và Menu cũ](screenshots/9df28506/) thuộc hồ sơ `9df28506`.
