# TV3-IMP-01 — Baseline revalidation

Snapshot 29/11/2026, Asia/Saigon. Phạm vi gồm đọc GitHub, Git objects, source và evidence đã có. **Việc đầu tiên đủ điều kiện là bổ sung regression test cho hai thao tác Accept/Reject đồng thời trên cùng lời mời hiện tại.** Chi tiết và tiêu chí giao việc nằm trong [work package](TV3_IMPLEMENTATION_WORK_PACKAGE.md) và [dependency matrix](TV3_IMPLEMENTATION_DEPENDENCY_MATRIX.md).

## A. Git và PR

`git fetch origin` exit 0. GitHub branches API và `origin/main` cùng `8b730dccc171c6d55fd8ae127448ed2b6c5f23a4`, trùng main lịch sử. Local `main` ở `2b8ac61`, chậm 13 commits tại preflight. Hai nhánh TV3 đã có là `feature/group-01-create-group` và `docs/tv3-day01-close`, local và tracking refs cùng SHA tương ứng trong bảng. Không thấy remote ref hay open PR cho `docs/tv3-implementation-readiness` tại preflight. Tạo nhánh mới từ `origin/main` để diff PR mới gồm ba báo cáo. SHA publication được xác minh và ghi trong kết quả giao việc.

Checkout ban đầu ở `docs/tv3-day01-close` với tracked tree/index sạch. Có `backend/` chứa artifacts cũ và bốn bản nháp `docs/PHASE1_*.md` untracked. Chúng được giữ tại workspace. Backend được đọc bằng Git objects từ PR #6, không lấy thư mục untracked làm source.

| PR | Latest HEAD | GitHub status | Submitted review / scope |
| --- | --- | --- | --- |
| [#6 Groups](https://github.com/datcaq/NEXA-Chat/pull/6) | `2e804c033631049683cffd1d7500bb7406658bfa` | OPEN / Draft / unmerged | Chưa có review. `datcaq` requested |
| [#9 Messaging](https://github.com/datcaq/NEXA-Chat/pull/9) | `73447e8e786090582abf3c4bd9a86b5c388f92fe` | OPEN / Draft / unmerged | Chưa có submitted review. PR body ghi nhận independent publication review |
| [#13 Coordinator](https://github.com/datcaq/NEXA-Chat/pull/13) | `5f8c081c6fadeb135fea8adcc9f22f493c13dce7` | OPEN / Draft / unmerged | `Tender0603` APPROVED đúng HEAD. CHANGES_REQUESTED cũ tại `1c459c5` thuộc revision trước |
| [#14 Contacts](https://github.com/datcaq/NEXA-Chat/pull/14) | `bbc14221b182db3deb522b0514eafe1e0a14a2b2` | OPEN / Draft / unmerged | `Tender0603` APPROVED tại `b448991`, trước bản sửa chờ locale recreation. Chưa có approval mới trên HEAD |
| [#15 Home test](https://github.com/datcaq/NEXA-Chat/pull/15) | `f3456179e01ec4d49c5088da07fd12f061a25910` | OPEN / Draft / unmerged | `Tender0603` APPROVED đúng HEAD, phạm vi instrumentation host |
| [#16 TV1 architecture](https://github.com/datcaq/NEXA-Chat/pull/16) | `c48f75eacf3b9f428c1f683e4a612d7ec9638d63` | OPEN / Draft / unmerged | Chưa có submitted review. Owner policy record có phạm vi trong tài liệu |
| [#17 TV3 architecture](https://github.com/datcaq/NEXA-Chat/pull/17) | `89dbc824c76618d278398a96dd4777dcf8ee3f3b` | OPEN / Draft / unmerged | `Tender0603` COMMENTED đúng HEAD, verdict B có C1–C6. `datcaq` còn requested |
| [#18 Password UI](https://github.com/datcaq/NEXA-Chat/pull/18) | `75a6f973f158d19e8f3acd9e64e81813ec2440d2` | OPEN / Draft / unmerged | Chưa có submitted review. Sign-in preview |
| [#19 TV2 docs](https://github.com/datcaq/NEXA-Chat/pull/19) | `8c9375f57ae31d0cde59e7d86cf90b4da3cd7fa0` | OPEN / Draft / unmerged | Chưa có submitted review. Tám tài liệu checkpoint được publish trên branch |
| [#20 Profile](https://github.com/datcaq/NEXA-Chat/pull/20) | `e033cdc85b198b3d09a70bac405ed91f022569fd` | OPEN / Draft / unmerged | Chưa có submitted review. Standalone Profile UI |
| [#21 Shell fixture](https://github.com/datcaq/NEXA-Chat/pull/21) | `85859bdf4deb34219dadd68d4b4ba7bed795b669` | OPEN / Draft / unmerged | Chưa có submitted review. Session V2 shell trong androidTest |

- Groups HEAD giữ nguyên và cách `origin/main` 7 commit phía main, 5 commit phía Groups theo `git rev-list --left-right --count origin/main...2e804c0`. Backend tree giữ nguyên từ `d2141e2` qua `2e804c0`. Không suy ra tích hợp main từ trạng thái `mergeable` do API trả.
- Messaging HEAD trùng pin được cung cấp. So với `ea239b9`, ba commit `21c566e`, `8093314`, `73447e8` thêm test host, lifecycle instrumentation và UI độc lập. Delta 12 file Android, không có backend. So với `origin/main`, hai phía lệch 4/8 commits. PR body còn giữ một quan sát `mergeable=false` lịch sử. API lần đọc này trả true cho #9 và #6, với base SHA snapshot khác live main. Không thực hiện merge thử hay khẳng định trạng thái tích hợp của các nhánh đó.
- PR #17 giữ HEAD đã publish nhưng có review chính thức dạng COMMENTED mới. C1 đồng thuận kỹ thuật giữa TV2/TV3 theo clarification nhận được và summary #19. Tại J=41, S=41, H=900, floor=42, history vẫn rỗng và giữ future floor. S là message snapshot, H là event snapshot. Cần phản ánh phân biệt này trong contract đúng revision khi được duyệt. C2–C6 và shared wire sign-off còn mở. [Technical positions và summary ở #19](https://github.com/datcaq/NEXA-Chat/tree/8c9375f57ae31d0cde59e7d86cf90b4da3cd7fa0/docs/architecture/tv2).
- PR #9 ghi lịch checkpoint 28/11/2026. Các PR và artifact đã kiểm tra cung cấp tài liệu chuẩn bị và review, chưa cung cấp biên bản có scoped sign-off để đóng C2–C6. FIX3 vẫn 21 OPEN / 9 CONFLICT / 0 APPROVED. TX DEFER, DB lineage UNKNOWN, P0 giữ nguyên.

## B. Backend foundation

Phân loại dùng **EXISTS** cho thứ tìm thấy trong revision đã ghi, **PARTIAL** cho năng lực đã có một phần, **MISSING** cho thành phần chưa tìm thấy, **BLOCKED** cho việc tích hợp còn phụ thuộc quyết định hoặc evidence. `origin/main` không có tracked `backend/`. Toàn bộ backend bên dưới thuộc [Groups #6, pin 2e804c0](https://github.com/datcaq/NEXA-Chat/tree/2e804c033631049683cffd1d7500bb7406658bfa/backend).

| Hạng mục | Status | Source và giới hạn |
| --- | --- | --- |
| Spring Boot | EXISTS | `backend/pom.xml`, `NexaBackend.java`. Một Maven application, Spring Boot 3.5.16, Java 21, Web/JPA/Validation/OAuth resource server |
| Package boundaries | PARTIAL | `backend.conversation` và `backend.groups`, controller/service/mapper/repository tách theo layer. Cùng app/datasource, chưa có TV1 security composition và TV2 server Message/sequence module |
| PostgreSQL | EXISTS | `application.yml` dùng env datasource, mặc định URL local, password qua env. `compose.yaml` phục vụ local. Hibernate `validate`, open-in-view false |
| Entities/repositories | EXISTS | `Conversation`, `ConversationMember`, `GroupInvitation`, `GroupCreationKey`, repository/SQL write budget. V1 có users UUID, group membership và indexes. Message/period/receipt store MISSING |
| Security | PARTIAL | `GroupConfiguration` có stateless JWT issuer/audience và chain yêu cầu xác thực. Thiếu issuer thì từ chối. `GroupController` parse UUID `sub`. Production shared principal/sid revocation/eligibility adapter BLOCKED. Directory mặc định trả 503 |
| Errors và limits | PARTIAL | `GroupErrors` map business/validation/integrity/unexpected tới JSON `code/message/requestId`. `GroupRequestLimit` giới hạn body Groups, `WriteBudget` dùng DB. Common error/metadata contract và TV1 integration còn mở |
| Transactions | PARTIAL | `GroupService` create/invite/respond là transaction viết, reads read-only. Idempotency create, conversation lock ở invite, invitation lock ở respond. Initial accept đổi lời mời và insert member cùng transaction. Global authority ordering, allocator và durable publication MISSING. Chọn physical strategy BLOCKED (DEFER) |
| Unit/integration/Testcontainers | EXISTS | `GroupServiceTest` và `GroupPostgresTest`. PostgreSQL `16-alpine` isolated container, datasource override. Testcontainers có `disabledWithoutDocker=true`, nên exit 0 thiếu actual integration counts chưa đủ evidence |
| Flyway | PARTIAL | Maven Flyway core + PostgreSQL support, một default migration location và V1. Điều phối registry có ADR và lựa chọn TV3. Full shared adoption, reservation protocol và lineage BLOCKED |

## C. Groups và membership

Phạm vi policy TV3 đã ghi tại [Owner Decision Record](https://github.com/datcaq/NEXA-Chat/blob/89dbc824c76618d278398a96dd4777dcf8ee3f3b/docs/architecture/tv3/TV3_OWNER_DECISION_RECORD_01E3.md). C1 được đọc cùng review #17 và #19. Source pointers dưới đây tương ứng pin PR #6.

| Quyết định / năng lực | Status | Hiện trạng và điều kiện |
| --- | --- | --- |
| Stable membership identity | PARTIAL | `ConversationMember` có UUID, V1 unique conversation/user. Chưa có rejoin để duy trì UUID qua period transition |
| Fresh period khi JOIN/REJOIN | MISSING | Current accept từ chối mọi existing row, kể cả LEFT/REMOVED. Chưa có period UUID, revision và rejoin flow |
| Committed J+1 và latest-period history | MISSING | Không có message counter/history service. C1 yêu cầu committed J, đối chiếu message snapshot S, giữ future floor khi rỗng. H chỉ cho event. Phụ thuộc TV2 allocator/wire và TX |
| Separate GroupInvitation | PARTIAL | Separate row, PENDING, accept/reject, OWNER invite, processed409. Pending chưa là member. Current accept check inviter ACTIVE, chưa check ACTIVE OWNER. Chưa có cancel/rejoin routes. CLOSED states không tự cấp API hoặc role authority |
| Privacy-first receipts | MISSING | `last_read_message_id` UUID không phải receipt store/sequence proof. C2 cần per-message sender/own views, immutable audience-at-send nội bộ, former/peer deny, device evidence. C3 giữ P0 và explicit no aggregate phase |
| ACTIVE membership authorization | PARTIAL | `GroupService.requireMember`, list/detail/member metadata kiểm ACTIVE. Chưa có latest-period gates cho history/message/replay/media/receipt và final disclosure/revoke proof |
| Account-scope invalidation | PARTIAL | Android `GroupsAccountScope`, `GroupsIntegration`, `GroupsViewModel` giữ UUID + local epoch, suspend cùng epoch, close scope cũ và chặn late apply. Test fixtures bao phủ phần local. Production TV1 host/principal/credential admission BLOCKED |
| Logical invalidation và physical cleanup | PARTIAL | `GroupsCleanup` tách lane, `RemoteGroupRepository` theo dõi owned calls và settlement. Logical closure có thể xảy ra khi tác vụ đã được nhận vẫn còn tồn tại. Real HTTP/WS termination và cross-instance revoke/final disclosure BLOCKED |

## D. Database, Flyway và evidence test

V1 source `backend/src/main/resources/db/migration/V1__shared_conversations_and_group_invitations.sql`: Git blob `03e3057ee5c6bbaaf0696ed271767991c205eb8c`, 2297 raw bytes, SHA-256 `BDE9DCD689CBC86D4966A6C0E1327950AE89D67440E6986C0B054BAB19018E60`. Raw bytes trùng ở `d2141e2`, `45c90a7`, `2e804c0` theo `git show` và SHA-256. Đây là provenance của file. Flyway installed checksum và installed history của mỗi target cần riêng từ custodian.

Local compose configuration tồn tại. Chưa xác minh local persistent DB đã chạy gì. Evidence 25/11 cho thấy Testcontainers tạo PostgreSQL 16-alpine mới, Flyway validate một migration rồi apply V1 tới `public`. Test run dùng JWT decoder và directory fixtures. Shared development/production lineage **UNKNOWN**, chưa có target ID, Flyway/PostgreSQL versions per environment, sanitized `flyway_schema_history`, installed checksum, drift hoặc restore evidence. Full ADR D08 còn review, không thấy version reservation ledger vận hành trong source đã kiểm tra. Không kết nối database trong lần audit này.

### Test evidence đã đối chiếu

Các exit dưới đây thuộc lần chạy lịch sử, được ghi tại [Phase2A.1 report §13.8](https://github.com/datcaq/NEXA-Chat/blob/2e804c033631049683cffd1d7500bb7406658bfa/docs/group-01/PHASE2A_LIFECYCLE_REPORT.md#L259). File local ghi theo tên trong `test-artifacts`, không publish raw logs.

| Revision / run | Command | Exit và kết quả lịch sử | Evidence |
| --- | --- | --- | --- |
| Groups `2e804c0`, backend tree trùng `d2141e2` | `mvn -B verify` từ `backend/` | 0 theo §13.8; 25 executed, 0 failure/error/skip, 12 unit và 13 PostgreSQL | `phase2a1-backend.log` có BUILD SUCCESS, test counts, validate/apply V1. SHA-256 `AD00E99C8D65A8868AE57C5DC3EF8EB82BFB6CE340ACEF17E30C5089505C89A4` |
| Groups `2e804c0`, final Android JVM/APK | `gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest --rerun-tasks --no-build-cache --no-daemon --max-workers=2` với JVM args ở §13.8 | 0 theo §13.8; 93 JVM reported, test APK build | `phase2a1-android-final.log` SHA-256 `11BAE9E9665BFD8D8BDD39330BC7B5F99A8BBF3EFCD6EA39972C8A6ABC993983` |
| Groups `2e804c0`, final API37 fixture | `gradlew.bat :app:connectedDebugAndroidTest --no-build-cache --no-daemon --max-workers=2` với JVM args ở §13.8 | 0 theo exit artifact, XML 13 tests, 0 failure/error/skip | `phase2a1-instrumentation-passed/results.xml` SHA-256 `F99BC8159FDBDBBE8E29341414EECAD00D8B3A36E781335770E91AC80261084C` |
| Earlier instrumentation attempts | `gradlew.bat :app:connectedDebugAndroidTest` theo report/attempt options | Exit 1 mỗi lần theo report. First 11/10 failures, second 13/3 failures | XML `phase2a1-instrumentation-first/results.xml` và `phase2a1-instrumentation-second/results.xml`. Lịch sử failure giữ riêng với final run |
| Messaging `73447e8` | Command và exit code không có trong evidence PR body đã dùng | Chủ PR báo cáo 183 JVM, 5 smoke, 8 lifecycle và 19 full instrumentation. Smoke/lifecycle là subsets | [PR #9, verification evidence](https://github.com/datcaq/NEXA-Chat/pull/9). Tách khỏi các run Groups và CI |
| TV3-IMP-01 hiện tại | Không gọi Maven/Gradle/Android runtime | NOT RUN, exit N/A | Static source, XML/log inventory và Git checks. Giữ evidence cũ đúng phạm vi, không rerun suite chỉ để tái xác nhận SHA không đổi |

### Khoảng trống kiểm thử độc lập

`GroupPostgresTest` có accept/accept đồng thời, initial accept, reject riêng và rollback khi insert member lỗi. Chưa thấy test kiểm chứng Accept/Reject cạnh tranh trên cùng PENDING row và đối chiếu cả terminal row lẫn membership invariant. Gap này thuộc behavior đang tồn tại ở `respond`, độc lập với cancel/period/allocator mới. Lấy nó làm công việc đầu tiên, trên source revision #6 và một nhánh triển khai riêng khi bắt đầu. Các giao việc khác đi theo điều kiện trong dependency matrix.
