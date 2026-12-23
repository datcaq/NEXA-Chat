<h1 align="center"><img src="docs/screenshots/showcase/hero.png" width="100%" alt="NEXA CHAT — Chuyện riêng, việc nhóm, cùng một nơi."></h1>

**NEXA Chat** là ứng dụng nhắn tin thời gian thực trên Android. Từ một danh bạ, bạn có thể trao đổi riêng, lập nhóm làm việc, chia sẻ tài liệu và tìm lại những cuộc trò chuyện chưa đọc.

<p align="center">
<img alt="Android API 26+" src="https://img.shields.io/badge/Android-API%2026%2B-24634B">
<img alt="Spring Boot 3.5.16" src="https://img.shields.io/badge/Spring_Boot-3.5.16-365A29">
<img alt="PostgreSQL" src="https://img.shields.io/badge/PostgreSQL-336791">
</p>
<p align="center">
<a href="#giao-diện">Giao diện</a> · <a href="#tính-năng-chính">Tính năng</a> · <a href="#đối-chiếu-tiêu-chí-đồ-án">Rubric</a> · <a href="#kiến-trúc">Kiến trúc</a> · <a href="#cài-đặt">Cài đặt</a> · <a href="#kiểm-thử">Kiểm thử</a> · <a href="#nhóm-phát-triển">Nhóm</a> · <a href="docs/README.md">Tài liệu</a>
</p>

## Giao diện

Theo chân nhóm sinh viên chuẩn bị thuyết trình, từ lúc tìm bạn đến khi cùng xem bản thảo.

| Đăng nhập | Hộp thư | Danh bạ |
|:---:|:---:|:---:|
| ![Đăng nhập](docs/screenshots/showcase/login.png) | ![Hộp thư](docs/screenshots/showcase/inbox.png) | ![Danh bạ](docs/screenshots/showcase/contacts.png) |

| Chat với Tiến Đạt | Nhóm đồ án | Ảnh và tài liệu PDF |
|:---:|:---:|:---:|
| ![Chat với Tiến Đạt](docs/screenshots/showcase/direct.png) | ![Nhóm đồ án](docs/screenshots/showcase/group.png) | ![Ảnh và tài liệu PDF](docs/screenshots/showcase/media.png) |

| Trả lời và biểu cảm | Hồ sơ Quốc Đạt | Hộp thư tối |
|:---:|:---:|:---:|
| ![Trả lời và biểu cảm](docs/screenshots/showcase/reaction.png) | ![Hồ sơ Quốc Đạt](docs/screenshots/showcase/profile.png) | ![Hộp thư tối](docs/screenshots/showcase/dark.png) |

> Ảnh chụp trực tiếp trên Android [7f2a5eb4](https://github.com/datcaq/NEXA-Chat/commit/7f2a5eb4a779a043517772efa13970c3e9764de1) với dữ liệu minh họa của nhóm. [Nguồn ảnh](docs/README.md#ảnh-giao-diện) và [kết quả kiểm thử](#kiểm-thử) được ghi riêng.

## Tính năng chính

- **Tìm đúng cuộc trò chuyện.** Tìm bạn theo số điện thoại, lọc nhóm hoặc tin chưa đọc và đưa hội thoại vào mục Công việc.
- **Trao đổi theo ngữ cảnh.** Trích dẫn một tin cụ thể, thả biểu cảm hoặc gửi ảnh và tài liệu ngay trong phòng chat.
- **Kiểm soát kết nối.** Quản lý lời mời, tin nhắn chờ, quyền riêng tư và danh sách chặn. Máy chủ kiểm tra quyền theo phiên và tư cách thành viên.

## Đối chiếu tiêu chí đồ án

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

Để kết nối thiết bị, xem [cấu hình PostgreSQL, HTTPS, WSS và ADB](docs/README.md#kết-nối-ứng-dụng-với-máy-chủ).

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

<table>
<tr>
<td width="33%" align="center" valign="top">
<a href="https://github.com/datcaq"><img src="https://avatars.githubusercontent.com/u/239517475?v=4" width="84" alt="datcaq"><br><strong>TV1 – Quốc Đạt</strong><br>@datcaq</a>
<p>Quản lý chung, phát triển ý tưởng, định hướng sản phẩm, kiến trúc Android, UI/UX, xác thực, quản lý phiên, danh bạ, hồ sơ, tích hợp realtime, kiểm thử và tích hợp toàn hệ thống.</p>
<a href="https://github.com/datcaq/NEXA-Chat/commits/main/?author=datcaq">Commit</a> · <a href="https://github.com/datcaq/NEXA-Chat/pulls?q=is%3Apr+author%3Adatcaq">PR</a> · <a href="docs/handoffs/tv1/TV1-PHYSICAL-HANDOFF.md">Bàn giao</a>
</td>
<td width="33%" align="center" valign="top">
<a href="https://github.com/Tender0603"><img src="https://avatars.githubusercontent.com/u/184982405?v=4" width="84" alt="Tender0603"><br><strong>TV2 – Tiến Đạt</strong><br>@Tender0603</a>
<p>Kiến trúc nhắn tin, chat cá nhân và nhóm, giao thức realtime, multimedia, gọi thoại/video, tích hợp API và kiểm thử Android.</p>
<a href="https://github.com/datcaq/NEXA-Chat/commits/main/?author=Tender0603">Commit</a> · <a href="https://github.com/datcaq/NEXA-Chat/pulls?q=is%3Apr+author%3ATender0603">PR</a> · <a href="docs/handoffs/tv2/TV2-FINAL-DELIVERY.md">Bàn giao</a>
</td>
<td width="33%" align="center" valign="top">
<a href="https://github.com/hphuc032"><img src="https://avatars.githubusercontent.com/u/184419478?v=4" width="84" alt="hphuc032"><br><strong>TV3 – Nguyễn Hoàng Phúc</strong><br>@hphuc032</a>
<p>Kiến trúc backend, Spring Boot, PostgreSQL, REST API, WebSocket, xác thực, phân quyền, xử lý nghiệp vụ, kiểm thử backend và triển khai môi trường máy chủ.</p>
<a href="https://github.com/datcaq/NEXA-Chat/commits/main/?author=hphuc032">Commit</a> · <a href="https://github.com/datcaq/NEXA-Chat/pulls?q=is%3Apr+author%3Ahphuc032">PR</a> · <a href="docs/tv3-full-p0/TV3_TV2_EVIDENCE_HANDOFF.md">Bàn giao</a>
</td>
</tr>
</table>

[PR #45](https://github.com/datcaq/NEXA-Chat/pull/45) ghi lại việc review và tích hợp chung. Lịch sử lọc theo tài khoản có thể thiếu commit dùng email chưa liên kết.

## Tài liệu kỹ thuật

Bắt đầu từ [mục lục](docs/README.md), [OpenAPI](docs/architecture/tv3/final-runtime/openapi.json) và [schema sự kiện](docs/architecture/tv3/final-runtime/events.schema.json). [Ghi chú GROUP-01](docs/group-01/historical-overview.md) mô tả mốc cũ.

## Giới hạn hiện tại

- Chưa triển khai push FCM cho trường hợp tiến trình bị kết thúc. Cập nhật khi chạy nền phụ thuộc vòng đời ứng dụng.
- Không coi việc kết nối cuộc gọi là bằng chứng hai bên đã nghe và thấy nhau. Cần đối chiếu đúng phiên bản và thiết bị.
- Không bật mặc định production, Public Extensions hoặc Live SMS. Một số thao tác chỉ khả dụng khi máy chủ công bố hỗ trợ và người dùng có quyền.
- Chưa đủ bằng chứng nghiệm thu Dual Chat Mode, Smart Group, trợ lý AI, OTP quốc tế qua SMS thật hoặc trình biên tập ảnh/video. Cần xác minh riêng trước khi giới thiệu các chức năng này.

## Khai báo sử dụng AI

Nhóm sử dụng OpenAI Codex để hỗ trợ đọc và tích hợp mã, chuẩn bị kiểm thử, tổng hợp nhật ký, tạo dữ liệu minh họa và biên soạn tài liệu, bao gồm GROUP-01 và migration. Thành viên nhóm chịu trách nhiệm kiểm tra mã, giao dịch, bảo mật và kết quả nghiệm thu. Xem [khai báo gốc](docs/group-01/historical-overview.md).


## Thông tin học thuật

NEXA Chat là đồ án môn Lập trình di động. Các tài liệu nghiệm thu mô tả môi trường thử nghiệm của nhóm.
