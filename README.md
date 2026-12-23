<h1 align="center">NEXA CHAT</h1>
<p align="center"><strong>Từ cuộc trò chuyện riêng đến nhóm làm việc</strong><br>
Ứng dụng nhắn tin thời gian thực trên Android · Đồ án môn Lập trình di động</p>
<p align="center">
<img alt="Android API 26+" src="https://img.shields.io/badge/Android-API%2026%2B-24634B">
<img alt="Spring Boot 3.5.16" src="https://img.shields.io/badge/Spring_Boot-3.5.16-365A29">
<img alt="PostgreSQL" src="https://img.shields.io/badge/PostgreSQL-336791">
</p>
<p align="center">
<a href="#giao-diện">Giao diện</a> · <a href="#chức-năng-và-tiêu-chí-đồ-án">Chức năng</a> · <a href="#kiến-trúc">Kiến trúc</a> · <a href="#cài-đặt">Cài đặt</a> · <a href="#kiểm-thử">Kiểm thử</a> · <a href="#nhóm-phát-triển">Nhóm</a> · <a href="docs/README.md">Tài liệu</a>
</p>

## Giới thiệu

NEXA Chat giúp người dùng tìm bạn bằng số điện thoại, trao đổi riêng và phối hợp trong nhóm. Khi nhiều cuộc trò chuyện cùng diễn ra, người dùng có thể lọc tin chưa đọc, tách việc nhóm vào **Work** và tìm lại tệp trong hội thoại.

Đồ án tập trung vào hai tình huống dễ gây nhầm lẫn trên thiết bị di động. Khi mất mạng, ứng dụng cần phân biệt tin đã lưu với tin người nhận đã xem. Khi chuyển tài khoản, ứng dụng phải ngăn dữ liệu từ phiên trước xuất hiện trong Inbox mới.

## Giao diện

<p align="center">
<img width="32%" src="docs/screenshots/9df28506/inbox.png" alt="Inbox với bộ lọc chưa đọc, nhóm và công việc">
<img width="32%" src="docs/screenshots/9df28506/menu.png" alt="Menu kết nối, tài khoản, giao diện và ngôn ngữ">
</p>

Ảnh từ hồ sơ Android [9df28506](https://github.com/datcaq/NEXA-Chat/commit/9df28506d704f37374199bac5bde51d484d8a8ff), trước khi hợp nhất vào main. Menu cho thấy máy chủ lúc chụp chưa hỗ trợ lời mời QR. [Ảnh GROUP-01](docs/group-01/verification.md) dùng dữ liệu thử Espresso ở giai đoạn đầu.

## Chức năng và tiêu chí đồ án

**Đã kiểm chứng** chỉ áp dụng cho mốc và phạm vi ghi trong bằng chứng. **Có mã** cho biết đã có triển khai nhưng chưa xác nhận lại toàn bộ luồng trên main. Liên kết đến mã kiểm thử cho biết cách kiểm tra, không đại diện cho kết quả chạy.

| Tiêu chí | Trải nghiệm và phạm vi | Trạng thái và đối chiếu |
|---|---|---|
| Chat trực tiếp | Gửi, nhận, lịch sử, trạng thái nhận và xem | Có mã · [Giao thức](docs/TV2-D7-WEBSOCKET-WIRE-R1.md) |
| Chat nhóm | Tạo nhóm, mời thành viên, gửi tin theo quyền | Đã kiểm chứng một phần ở [GROUP-01](docs/group-01/verification.md) · [Composer](app/src/androidTest/java/com/nexa/chat/feature/groupshost/GroupComposerDeviceTest.java) |
| Tìm và thêm bạn | Chọn vùng, chuẩn hóa số quốc tế E.164, gửi và nhận lời mời | Có mã · [Danh bạ](app/src/androidTest/java/com/nexa/chat/feature/contacts/FriendshipContactsTest.java) |
| Tài khoản và quyền riêng tư | Đăng nhập, khôi phục phiên, hồ sơ, avatar, chặn và đăng xuất | Có mã · [Hồ sơ](app/src/androidTest/java/com/nexa/chat/feature/profile/) · [Quyền riêng tư](docs/architecture/tv3/TV3_BLOCK_PRIVACY_API_CONTRACT.md) |
| Quản lý hội thoại | Inbox, tìm hội thoại, Unread, Work, lưu trữ và tin nhắn chờ | Có mã, tùy khả năng máy chủ · [Inbox](app/src/androidTest/java/com/nexa/chat/feature/messaging/v4/InboxExtensionsDeviceTest.java) |
| Đa ngôn ngữ | Chuyển ngôn ngữ giao diện độc lập với nội dung người dùng | Có [tài nguyên Android](app/src/main/res/) · Dịch tin nhắn trên thiết bị giới hạn ở [debug](app/src/debug/java/com/nexa/chat/feature/translation/OnDeviceTranslation.java) |
| Multimedia và tệp | Ảnh, video, tài liệu và tin nhắn thoại | Có mã, cần quyền truy cập từng tệp · [Media](docs/architecture/tv3/TV3_MEDIA_BACKEND_HANDOFF.md) |
| Xoay màn hình | Khôi phục bản nháp và kiểm tra phiên khi Activity được tạo lại | Có [kịch bản Profile](app/src/androidTest/java/com/nexa/chat/feature/profile/ProfilePatchRotationTest.java), chưa xác nhận mọi màn hình |
| Sáng tạo | Trả lời có trích dẫn, reaction, QR, chia sẻ vị trí và mở bản đồ | Có mã, tùy quyền và máy chủ · [Maps](app/src/androidTest/java/com/nexa/chat/feature/messaging/inbox/MapLaunchDeviceTest.java) |
| Gọi thoại và video | DIRECT qua WebRTC, GROUP qua LiveKit | Một phần · [Bàn giao](docs/handoffs/tv2/TV2-V4-CALLING-HANDOFF.md) và giới hạn bên dưới |
| Giao diện và kiểm thử | Sáng/tối, điều hướng, kiểm thử giao diện và trạng thái | [Ảnh](#giao-diện) · [Instrumentation](app/src/androidTest/) |

## Kiến trúc

```mermaid
flowchart LR
  UI[Android UI] <--> VM[ViewModel]
  VM <--> R[Repository và adapter]
  R --> S[Trạng thái cục bộ theo phiên]
  R <-->|HTTPS| API[REST API]
  R <-->|WSS| WS[WebSocket Gateway]
  API --> A[Xác thực và kiểm tra quyền]
  WS --> A
  A --> B[Dịch vụ Spring Boot]
  B --> DB[(PostgreSQL)]
  B --> M[Lưu trữ media]
  R -->|Điều khiển cuộc gọi| C[WebRTC và LiveKit client]
  C <-->|Media nhóm| SFU[LiveKit SFU]
```

Khi gửi tin, ứng dụng theo dõi yêu cầu cho đến khi máy chủ xác nhận đã lưu. ACK không xác nhận người nhận đã đọc. Sự kiện đến có thể làm mới Inbox, còn việc cập nhật vị trí đã đọc phụ thuộc tin thực sự hiển thị trong hội thoại.

## Công nghệ

| Thành phần | Công nghệ | Vai trò |
|---|---|---|
| [Android](app/build.gradle.kts) | Java, AndroidX, XML, ViewModel | Giao diện và vòng đời |
| [Cuộc gọi nhóm](app/src/main/kotlin/com/nexa/chat/feature/calling/) | Kotlin, LiveKit | Phòng gọi và giải phóng tài nguyên |
| Kết nối | Retrofit, OkHttp, WebRTC | REST API, WebSocket và media cuộc gọi |
| Thiết bị | libphonenumber, ZXing, ML Kit | Số điện thoại, QR và dịch thử nghiệm |
| [Backend](backend/pom.xml) | Java 21, Spring Boot, Maven | API, nghiệp vụ và phân quyền |
| [Dữ liệu](backend/src/main/resources/) | PostgreSQL, Flyway, Testcontainers | Lưu trữ, migration và kiểm thử cô lập |

## Cấu trúc repository

| Thư mục | Nội dung |
|---|---|
| [app/](app/) | Ứng dụng Android, tài nguyên và kiểm thử |
| [backend/](backend/) | Máy chủ, cấu hình, migration và kiểm thử tích hợp |
| [docs/](docs/README.md) | Kiến trúc, hợp đồng, bàn giao và bằng chứng |
| [gradle/](gradle/) | Gradle Wrapper |
| [scripts/](scripts/) | Công cụ hỗ trợ kiểm thử |

Các tệp Gradle ở gốc cấu hình dự án. README này giới thiệu sản phẩm, còn [mục lục](docs/README.md) dẫn tới tài liệu từng module.

## Cài đặt

Các lệnh PowerShell dưới đây được đối chiếu tĩnh với mã nguồn. Đợt cập nhật tài liệu không chạy build hay kiểm thử.

```powershell
git clone https://github.com/datcaq/NEXA-Chat.git
Set-Location NEXA-Chat
```

### Android

Mở thư mục gốc bằng Android Studio. Cài JDK 21, Android SDK Platform 37, Build Tools 36.0.0 và Platform Tools. Đặt `JAVA_HOME` và `ANDROID_HOME`. Thiết bị cần Android 8.0 (API 26) trở lên.

Từ thư mục gốc, chạy trong PowerShell:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

Chọn thiết bị trong Android Studio và chạy module `app`. APK debug nằm tại `app/build/outputs/apk/debug/app-debug.apk`. Bản mặc định không cấu hình máy chủ thật. Để thử nhiều tài khoản, chuẩn bị backend trước rồi làm theo [hướng dẫn cấu hình HTTPS và Contacts](app/README.md). Không bỏ qua xác minh TLS.

### Chạy backend trong môi trường thử nghiệm

Cài Docker, JDK 21 và Maven 3.9.16. Bộ kiểm thử dùng PostgreSQL 16.16 biệt lập. Từ thư mục gốc của bản Git đầy đủ, chạy:

```powershell
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead (git rev-parse HEAD) -Suite Verify -Online
```

`-Online` cho phép Maven tải dependency. [Script](backend/scripts/run-tv3-final-p0.ps1) kiểm thử snapshot đã commit rồi thu dọn môi trường tạm. Để duy trì dịch vụ cho Android, dùng [hướng dẫn runtime](docs/architecture/tv3/final-runtime/README.md) và chứng chỉ phù hợp với tên máy chủ. Không trỏ kiểm thử vào cơ sở dữ liệu đang sử dụng.

### Kết nối ứng dụng với máy chủ

Để chạy lâu dài trong môi trường thử nghiệm, chuẩn bị PostgreSQL riêng với schema tương thích, cấu hình xác thực và TLS theo hồ sơ runtime được cấp. [application.yml](backend/src/main/resources/application.yml) đọc `DATABASE_URL`, `DATABASE_USER` và `DATABASE_PASSWORD`. Không lưu bí mật vào Git. Chỉ chạy khi đã có cấu hình đầy đủ, bao gồm HTTPS và các dịch vụ phụ thuộc. Lệnh sau không tự cấp chứng chỉ hoặc tạo tài khoản.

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

## Kiểm thử

| Phiên bản và môi trường | Kết quả đã ghi nhận |
|---|---|
| Backend `d2ed57b8`, PostgreSQL 16.16 cô lập | **PASS** trong [ma trận HTTP/WSS và PostgreSQL](docs/tv3-full-p0/TV3_POSTGRESQL_TEST_MATRIX.md). Không bao gồm Android. |
| Android `9df28506`, hồ sơ thử nghiệm bật Calling | **FAIL** khi nghiệm thu DIRECT thoại và video. TV1 chưa tái lập đầy đủ media nhóm hai chiều. Chưa nghiệm thu Redmi Note 8 và Live 4 ở mốc này. |
| main sau [PR #45](https://github.com/datcaq/NEXA-Chat/pull/45) | **NOT RUN** trong PR tài liệu. Kết quả cũ không xác nhận tình trạng bản hợp nhất. |



- [JVM](app/src/test/) kiểm tra xử lý dữ liệu và trạng thái. [Android instrumentation](app/src/androidTest/) kiểm tra giao diện trên thiết bị.
- [Ma trận PostgreSQL](docs/tv3-full-p0/TV3_POSTGRESQL_TEST_MATRIX.md) ghi kết quả theo commit. [Handoff TV3](docs/tv3-full-p0/TV3_TV2_EVIDENCE_HANDOFF.md) liên kết tới bản ghi gốc.
- [Hướng dẫn hai điện thoại](docs/handoffs/tv1/TV1-PHYSICAL-HANDOFF.md) nêu những tình huống cần kiểm tra thêm. Kết quả fixture không thay thế nghiệm thu trên thiết bị thật.

## Bảo mật và quyền riêng tư

Máy chủ kiểm tra phiên, quyền thành viên nhóm và quyền truy cập media. Android giới hạn dữ liệu theo tài khoản và loại bỏ kết quả đến muộn của phiên cũ. HTTPS/WSS bảo vệ đường truyền. Dự án không tuyên bố mã hóa đầu cuối (E2EE).

## Nhóm phát triển

| Thành viên | Phạm vi đóng góp | Tham khảo |
|---|---|---|
| TV1 · Quốc Đạt · [datcaq](https://github.com/datcaq) | Giao diện, tài khoản, danh bạ, tích hợp Android và nghiệm thu thiết bị | [Commit](https://github.com/datcaq/NEXA-Chat/commits/main/?author=datcaq) · [PR](https://github.com/datcaq/NEXA-Chat/pulls?q=is%3Apr+author%3Adatcaq) · [Bàn giao](docs/handoffs/tv1/TV1-PHYSICAL-HANDOFF.md) |
| TV2 · Tiến Đạt · [Tender0603](https://github.com/Tender0603) | Kiến trúc nhắn tin, media, gọi Android và kiểm thử giao thức | [Commit](https://github.com/datcaq/NEXA-Chat/commits/main/?author=Tender0603) · [PR](https://github.com/datcaq/NEXA-Chat/pulls?q=is%3Apr+author%3ATender0603) · [Bàn giao](docs/handoffs/tv2/TV2-FINAL-DELIVERY.md) |
| TV3 · Nguyễn Hoàng Phúc · [hphuc032](https://github.com/hphuc032) | Backend, PostgreSQL, nhóm, realtime và tài liệu kiểm thử | [Commit](https://github.com/datcaq/NEXA-Chat/commits/main/?author=hphuc032) · [PR](https://github.com/datcaq/NEXA-Chat/pulls?q=is%3Apr+author%3Ahphuc032) · [Bàn giao](docs/tv3-full-p0/TV3_TV2_EVIDENCE_HANDOFF.md) |

[PR #45](https://github.com/datcaq/NEXA-Chat/pull/45) ghi lại việc review và tích hợp chung. Lịch sử lọc theo tài khoản có thể thiếu commit dùng email chưa liên kết.

## Tài liệu kỹ thuật

Bắt đầu từ [mục lục](docs/README.md), [OpenAPI](docs/architecture/tv3/final-runtime/openapi.json) và [schema sự kiện](docs/architecture/tv3/final-runtime/events.schema.json). [Ghi chú GROUP-01](docs/group-01/historical-overview.md) mô tả mốc cũ.

## Giới hạn hiện tại

- Chưa triển khai push FCM cho trường hợp tiến trình bị kết thúc. Cập nhật khi chạy nền phụ thuộc vòng đời ứng dụng.
- Không coi việc kết nối cuộc gọi là bằng chứng hai bên đã nghe và thấy nhau. Cần đối chiếu đúng phiên bản và thiết bị.
- Không bật mặc định production, Public Extensions hoặc Live SMS. Một số thao tác chỉ khả dụng khi máy chủ công bố hỗ trợ và người dùng có quyền.

- Chưa đủ bằng chứng nghiệm thu Dual Chat Mode, Smart Group, trợ lý AI, OTP quốc tế qua SMS thật hoặc trình biên tập ảnh/video. Cần xác minh riêng trước khi giới thiệu các chức năng này.

## Khai báo sử dụng AI

Nhóm sử dụng OpenAI Codex để hỗ trợ triển khai, kiểm thử và tổ chức tài liệu, bao gồm GROUP-01 và migration. Thành viên nhóm chịu trách nhiệm kiểm tra mã, giao dịch, bảo mật và kết quả nghiệm thu. Xem [khai báo gốc](docs/group-01/historical-overview.md).


## Thông tin học thuật

NEXA Chat là đồ án môn Lập trình di động. Các tài liệu nghiệm thu mô tả môi trường thử nghiệm của nhóm.
