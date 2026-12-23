# NEXA Chat

Ứng dụng Android nhắn tin cá nhân và theo nhóm. Đồ án kết hợp giao diện Android, dịch vụ Spring Boot và PostgreSQL trong cùng một kho mã nguồn.

[Hướng dẫn Android](app/README.md) · [Tài liệu kỹ thuật](docs/README.md) · [Bản tích hợp được duyệt](https://github.com/datcaq/NEXA-Chat/pull/45)

## Mục tiêu và điểm nổi bật

Một người dùng có thể tìm bạn bằng số điện thoại, mở cuộc trò chuyện và xem lại lịch sử sau khi kết nối lại. Ba nguyên tắc xuyên suốt là bảo vệ dữ liệu giữa các tài khoản, kiểm tra quyền trước khi hiển thị nội dung và phân biệt tin đã lưu với tin đã nhận hoặc đã xem.

## Giao diện ứng dụng

| Tạo nhóm | Chi tiết nhóm | Lời mời |
| :---: | :---: | :---: |
| ![Chọn thành viên khi tạo nhóm](docs/group-01/screenshots/02-create-selected.png) | ![Thông tin và thành viên nhóm](docs/group-01/screenshots/03-group-details.png) | ![Các lời mời đang chờ](docs/group-01/screenshots/04-pending-invitations.png) |

Ảnh chụp từ [kiểm thử Espresso của GROUP-01](docs/group-01/verification.md) trên giả lập với dữ liệu thử. Đây là giao diện giai đoạn đầu, không phải ảnh nghiệm thu V4 trên điện thoại thật.

## Chức năng

| Phạm vi | Trạng thái và cách kiểm tra |
|---|---|
| Tài khoản và danh bạ | Đã triển khai đăng nhập, hồ sơ, ảnh đại diện, tìm theo số, kết bạn, quyền riêng tư và chặn. Xem [mã Android](app/src/main/java/com/nexa/chat/feature/) và [API](docs/architecture/tv3/final-runtime/openapi.json). |
| DIRECT và GROUP | Có mã xử lý gửi, lịch sử, Inbox, số chưa đọc và quyền thành viên. [Kết quả GROUP-01](docs/group-01/verification.md) chỉ áp dụng cho phạm vi ghi trong báo cáo. |
| Nội dung đa phương tiện | Có triển khai tệp đính kèm, ảnh, tin thoại và vị trí. Cần kiểm tra quyền tải và khả năng hỗ trợ theo từng loại hội thoại trên máy chủ đang dùng. |
| Trải nghiệm Android | Có lựa chọn ngôn ngữ, giao diện sáng/tối và xử lý thay đổi cấu hình. Xem [kiểm thử trên thiết bị](app/src/androidTest/). |
| Gọi thoại và video | Có mã tích hợp WebRTC và LiveKit. Nghiệm thu hai chiều phụ thuộc thiết bị, quyền camera/micro và hạ tầng TURN/SFU. Xem [bàn giao Calling](docs/handoffs/tv2/TV2-V4-CALLING-HANDOFF.md). |

## Kiến trúc

```text
Android ── HTTPS ──► Spring Boot REST ──► PostgreSQL
        └─ WSS ───► Sự kiện thời gian thực
        └─ WebRTC ► Đường truyền media và dịch vụ cuộc gọi
```

Máy chủ xác minh phiên và quyền truy cập. Khi nhận thông báo thay đổi, ứng dụng tải dữ liệu theo quyền của phiên hiện tại. Việc nhận sự kiện không tự đánh dấu tin đã xem.

## Công nghệ

- Android Java/Kotlin, XML, AndroidX, OkHttp, Retrofit và Gradle Wrapper.
- Spring Boot, Java 21, Maven, PostgreSQL, Flyway và Testcontainers.
- WebRTC, LiveKit, ZXing và ML Kit cho các tính năng tương ứng.

## Cấu trúc repository

| Thư mục | Nội dung |
|---|---|
| [app/](app/) | Ứng dụng Android, tài nguyên và kiểm thử |
| [backend/](backend/) | Máy chủ, cấu hình, migration và kiểm thử tích hợp |
| [docs/](docs/README.md) | Kiến trúc, hợp đồng, bàn giao và bằng chứng |
| [gradle/](gradle/) | Gradle Wrapper |
| [scripts/](scripts/) | Công cụ hỗ trợ kiểm thử |

## Cài đặt và chạy Android

Mở thư mục gốc bằng Android Studio. Cài JDK 21, Android SDK Platform 37, Build Tools 36.0.0 và Platform Tools. Đặt `JAVA_HOME` và `ANDROID_HOME`. Thiết bị cần Android 8.0 (API 26) trở lên.

Từ thư mục gốc, chạy trong PowerShell:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

Chọn thiết bị trong Android Studio và chạy module `app`. APK debug nằm tại `app/build/outputs/apk/debug/app-debug.apk`. Bản mặc định không cấu hình máy chủ thật. Để thử nhiều tài khoản, chuẩn bị backend trước rồi làm theo [hướng dẫn cấu hình HTTPS và Contacts](app/README.md). Không bỏ qua xác minh TLS.

## Chạy backend trong môi trường thử nghiệm

Cài Docker, JDK 21 và Maven 3.9.16. Bộ kiểm thử dùng PostgreSQL 16.16 biệt lập. Từ thư mục gốc của bản Git đầy đủ, chạy:

```powershell
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead (git rev-parse HEAD) -Suite Verify -Online
```

`-Online` cho phép Maven tải dependency. [Script](backend/scripts/run-tv3-final-p0.ps1) kiểm thử snapshot đã commit rồi thu dọn môi trường tạm. Để duy trì dịch vụ cho Android, dùng [hướng dẫn runtime](docs/architecture/tv3/final-runtime/README.md) và chứng chỉ phù hợp với tên máy chủ. Không trỏ kiểm thử vào cơ sở dữ liệu đang sử dụng.

## Kiểm thử và bằng chứng

- [JVM](app/src/test/) kiểm tra xử lý dữ liệu và trạng thái. [Android instrumentation](app/src/androidTest/) kiểm tra giao diện trên thiết bị.
- [Ma trận PostgreSQL](docs/tv3-full-p0/TV3_POSTGRESQL_TEST_MATRIX.md) ghi kết quả theo commit. [Handoff TV3](docs/tv3-full-p0/TV3_TV2_EVIDENCE_HANDOFF.md) liên kết tới bản ghi gốc.
- [Hướng dẫn hai điện thoại](docs/handoffs/tv1/TV1-PHYSICAL-HANDOFF.md) nêu những tình huống cần kiểm tra thêm. Kết quả fixture không thay thế nghiệm thu trên thiết bị thật.

## Team Members

| Thành viên | Phạm vi đóng góp | Tham khảo |
|---|---|---|
| TV1 • [datcaq](https://github.com/datcaq) | Tài khoản, danh bạ, giao diện và tích hợp Android | [Commit](https://github.com/datcaq/NEXA-Chat/commits/main/?author=datcaq) · [Bàn giao](docs/handoffs/tv1/TV1-PHYSICAL-HANDOFF.md) |
| TV2 • [Tender0603](https://github.com/Tender0603) | Nhắn tin, đa phương tiện và cuộc gọi Android | [Commit](https://github.com/datcaq/NEXA-Chat/commits/main/?author=Tender0603) · [Bàn giao](docs/handoffs/tv2/TV2-FINAL-DELIVERY.md) |
| TV3 • [hphuc032](https://github.com/hphuc032) | Backend, PostgreSQL, nhóm và hạ tầng thời gian thực | [Commit](https://github.com/datcaq/NEXA-Chat/commits/main/?author=hphuc032) · [Bàn giao](docs/tv3-full-p0/TV3_TV2_EVIDENCE_HANDOFF.md) |

## Tài liệu kỹ thuật

Bắt đầu từ [mục lục](docs/README.md), [OpenAPI](docs/architecture/tv3/final-runtime/openapi.json) và [schema sự kiện](docs/architecture/tv3/final-runtime/events.schema.json). [Ghi chú GROUP-01](docs/group-01/historical-overview.md) mô tả mốc cũ.

## Giới hạn hiện tại

- Chưa triển khai push FCM cho trường hợp tiến trình bị kết thúc. Cập nhật khi chạy nền phụ thuộc vòng đời ứng dụng.
- Không coi việc kết nối cuộc gọi là bằng chứng hai bên đã nghe và thấy nhau. Cần đối chiếu đúng phiên bản và thiết bị.
- Không bật mặc định production, Public Extensions hoặc Live SMS. Một số thao tác chỉ khả dụng khi máy chủ công bố hỗ trợ và người dùng có quyền.

## Khai báo sử dụng AI

Nhóm sử dụng OpenAI Codex để hỗ trợ triển khai, kiểm thử và tổ chức tài liệu, bao gồm GROUP-01 và migration. Thành viên nhóm chịu trách nhiệm kiểm tra mã, giao dịch, bảo mật và kết quả nghiệm thu. Xem [khai báo gốc](docs/group-01/historical-overview.md).
