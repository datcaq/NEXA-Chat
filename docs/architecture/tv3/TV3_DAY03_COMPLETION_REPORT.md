# TV3 Day 3 — Groups UI and API integration

30/11/2026 ICT · TV3 · D03-TV3. Mục tiêu là hoàn thiện List/Create/Detail trên luồng Android → ViewModel → Groups Repository → API hiện có và chuẩn bị bàn giao cho TV1 tích hợp từ Home.

## Baseline

- GitHub [PR #6](https://github.com/datcaq/NEXA-Chat/pull/6) là Draft, HEAD `2e804c033631049683cffd1d7500bb7406658bfa`. Nhánh `feature/tv3-day03-groups-ui-api` dùng descendant `89c3658532ad3635587c0c4e7ce8950a0ed35adc` làm base. Commit này thuộc `test/tv3-group-invitation-response-race` và chỉ thêm test WP-001. Evidence Day 2 ghi 2 PostgreSQL tests, exit 0. Checkout riêng giữ các thay đổi chưa track của workspace chính ngoài branch.
- Scope theo [checklist 14 ngày](../../PROJECT_14_DAY_CHECKLIST.md#day-3-auth-chat-và-groups-ui), nghiệp vụ UI08/UI09/GROUP-01 từ Master Spec và các gate trong [IMP-01](https://github.com/datcaq/NEXA-Chat/pull/22). Kiểm tra service, controller, conversation/member repositories, GroupInvitation, mapper/contracts và luồng Android trước khi sửa.

## Implementation

| Surface | Kết quả và file |
| --- | --- |
| Groups List | `GroupsActivity.java`, `GroupRowsAdapter.java`, `groups_strings.xml`. RecyclerView/ListAdapter hiện loading, empty CTA, content với placeholder, tên, count, role và thời gian nếu có; localized lỗi mạng, quyền và server. Retry đúng trang đã yêu cầu. |
| Create Group | Dùng PeopleDirectory hiện có. `GroupsViewModel.java` trim Unicode whitespace, loại payload rỗng hoặc sai, chặn self/duplicate IDs. Draft và selection giữ theo account epoch. Khi outcome chưa rõ, form khóa chỉnh sửa để Retry giữ key và snapshot payload. Phản hồi validation dứt khoát của lần gửi đầu cho phép sửa. |
| Group Detail | Lấy summary rồi roster phân trang bằng API hiện có. Hiển thị tên, placeholder, count, role và dữ liệu member được trả. Current DTO chỉ có member ID/role/status, chưa có display name để render. Lỗi quyền khi tải roster xóa detail và dữ liệu list cache liên quan. |
| Navigation | Cả system Back và toolbar Back quay về list hoặc detail trong feature. List giữ trang và vị trí cuộn khi mở detail, quay lại hoặc recreate. Tạo thành công tải roster theo groupId đã commit, refresh list khi trở về. |
| API Create/List và Repository | Giữ `POST/GET /api/v1/groups`, detail và members routes. Client dùng Groups Repository/Retrofit hiện có. Server giữ actor từ JWT, ACTIVE authorization, transaction group/OWNER/pending invites, idempotency và unique membership. API/schema/migration delta bằng 0. |
| Coverage | `GroupsViewModelTest.java` cho loading/error/retry, từ chối detail, frozen retry và account fixtures. `GroupsFlowTest.java` thêm list retry/detail/Back/recreate với test-only fixture. |

## Evidence

Source SHA `9ac4dbbe869b72e5e7f3dc7ddbb2b11a261208f8`. Gradle 9.6.0, daemon JDK 25, compile SDK 37. Log dưới đây nằm trong `test-artifacts` của workspace. Commit tài liệu sau commit source để ghim evidence.

| Suite | Command | Result / exit |
| --- | --- | --- |
| Groups JVM và instrumentation APK | `gradlew.bat :app:testDebugUnitTest --tests 'com.nexa.chat.feature.groups.*' :app:assembleDebugAndroidTest --offline --no-daemon --max-workers=2 '-Dorg.gradle.jvmargs=-Xmx768m -XX:MaxMetaspaceSize=384m -Dfile.encoding=UTF-8'` | Exit 0. 89 tests, 0 failures/errors/skipped, 8 result XML dưới `app/build/test-results/testDebugUnitTest`. APK build thành công. Log `tv3-day03-verify.log`. |
| GroupsFlowTest trên API 37 | `gradlew.bat :app:connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.nexa.chat.feature.groups.GroupsFlowTest' --offline --no-daemon --max-workers=2 '-Dorg.gradle.jvmargs=-Xmx512m -XX:MaxMetaspaceSize=384m -Dfile.encoding=UTF-8'` | Exit 1. Android SystemUI ANR chiếm focus, 7 test báo lỗi focus và runner dừng trước khi chạy hết suite. Giữ log `tv3-day03-ui.log` và XML trong `app/build/outputs/androidTest-results/connected/debug`. |
| GroupsFlowTest chạy lại trên API 37 | `adb -s emulator-5580 shell am instrument -w -r -e class com.nexa.chat.feature.groups.GroupsFlowTest com.nexa.chat.test/androidx.test.runner.AndroidJUnitRunner` | Exit 0, runner `OK (11 tests)`, 0 failures. Cài lại cả hai APK đã build ở trên sau khi phục hồi AVD. Log `tv3-day03-ui-retry.log`. Android chạy UI thật với fixture test-only.  |
| Backend và WP-001 | NOT RUN cho Day 3 | Exit N/A. Giữ evidence PostgreSQL trước đây theo base, backend diff trống. |

Ảnh từ AVD nằm trong `test-artifacts/tv3-day03-screenshots/group01-screenshots/` của workspace. Có `01-groups-empty.png`, `02-create-selected.png`, `03-group-details.png`, `04-pending-invitations.png`, `05-groups-list-scrolled.png` và `06-group-detail-member.png`.

## Acceptance

| ID | Scope | Status |
| --- | --- | --- |
| D3-01 | List loading, empty, content, error | JVM và instrumentation fixture verified |
| D3-02 | Validation, member selection và fallback danh bạ | JVM và instrumentation fixture verified. Real PeopleDirectory BLOCKED |
| D3-03 | Create qua Repository/API | JVM MockWebServer và ViewModel fixtures. Real credentials BLOCKED |
| D3-04 | Frozen key/payload retry | JVM verified, có regression qua recreation |
| D3-05 | Detail và authorized member information | JVM success và access denial, instrumentation xác nhận hiển thị roster. Real account BLOCKED |
| D3-06 | UI qua ViewModel và repository | Verified source wiring. API do Retrofit repository sở hữu |
| D3-07 | Back/scroll/draft retention | JVM và instrumentation fixture verified, gồm Back, recreate và scroll |
| D3-08 | Preserve server authorization | Diff không thay backend. Evidence Groups #6 giữ nguyên phạm vi |
| D3-09 | Regression | 89 JVM và 11 instrumentation tests đạt ở lượt có kết quả cuối |
| D3-10 | TV1 integration boundary | Existing GroupsIntegration/GroupsAccountScope/PeopleDirectory ports. Wiring thật BLOCKED |

## Dependencies và Day 4

D03-TV3 product acceptance từ Home bằng authenticated account thật vẫn **BLOCKED**. TV1 cần cung cấp trusted identity, Session V2/host composition, production PeopleDirectory và authoritative server directory. TV3 dùng các ports hiện có khi scope đó được duyệt. TV2 ChatNavigator chỉ cần cho mở hội thoại, không chặn List/Create/Detail độc lập. WP-002/004–007 tiếp tục theo gate, physical TX DEFER, aggregation và các feature ngoài Day 3 hoãn. DB lineage UNKNOWN.

AUD-GRP-01/02/04 đã có hardening trên baseline và evidence local trong Phase2A.1. Shared admission, owner review và production integration vẫn là dependency. AUD-GRP-03 còn cần physical termination evidence qua transport thật. Contract Session, callback và cleanup không đổi trong Day 3.

Day 4 đề xuất chốt Auth/PeopleDirectory adapter và backend scope với TV1, sau đó nghiệm thu hai account thật tạo/invite/accept cùng current ACL trên môi trường được phép. Đây là bước theo D04-TV3, không phải xác nhận nghiệm thu production hiện tại.
