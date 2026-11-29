# TV3-IMP-01 — Implementation work package

29/11/2026. Source Groups pin `2e804c033631049683cffd1d7500bb7406658bfa`. Architecture policy pin `89dbc824c76618d278398a96dd4777dcf8ee3f3b`. Messaging pin `73447e8e786090582abf3c4bd9a86b5c388f92fe`, public checkpoint docs pin `8c9375f57ae31d0cde59e7d86cf90b4da3cd7fa0`. Xem [baseline và test evidence](TV3_IMP01_BASELINE_REVALIDATION.md) và [dependency matrix](TV3_IMPLEMENTATION_DEPENDENCY_MATRIX.md).

**Task đầu tiên: TV3-WP-001.** Bổ sung test regression cho behavior đã có trong Groups #6. Base đề xuất cho nhánh triển khai riêng là Groups HEAD được kiểm tra lại khi bắt đầu. Nhánh báo cáo dựa trên main và không chứa backend Groups. READY mô tả phạm vi có thể làm độc lập, không phải kết quả test hoặc trạng thái rollout. Mọi command trong bảng dưới đây là command dự kiến, **NOT RUN, exit N/A** trong IMP-01. Các báo cáo sau khi chạy phải lưu SHA tested, command, exit, environment và kết quả thực tế.

## Ưu tiên và trạng thái

| Priority | Task | Category | Status |
| --- | --- | --- | --- |
| 1 | TV3-WP-001 — Accept/Reject regression | Independent implementation, test only | READY |
| 2 | TV3-WP-002 — Flyway lineage and rollout plan | Database/migration dependent | BLOCKED |
| 3 | TV3-WP-003 — Authority transaction and final disclosure | Shared-contract dependent | BLOCKED |
| 4 | TV3-WP-004 — Membership periods and latest history | Database/migration dependent, shared-contract dependent | BLOCKED |
| 5 | TV3-WP-005 — Controlled invitation and rejoin | Shared-contract dependent, database/migration dependent | BLOCKED |
| 6 | TV3-WP-006 — Per-message receipts | Shared-contract dependent, database/migration dependent | BLOCKED |
| 7 | TV3-WP-007 — Production Groups adapters and lifecycle | Production integration dependent | BLOCKED |
| 8 | TV3-WP-008 — Receipt aggregation and production activation | Shared-contract dependent, production integration dependent | DEFERRED |

## TV3-WP-001 — Accept/Reject regression

| Field | Work |
| --- | --- |
| Task ID | TV3-WP-001 |
| Objective | Bảo vệ hiện trạng `respond` khi invitee gửi Accept và Reject gần đồng thời trên cùng PENDING invitation |
| Implementation scope | Chỉ thêm integration coverage qua Spring service proxy hoặc HTTP fixture hiện có và isolated PostgreSQL. Dùng hai transactions/connections độc lập, test synchronization có deadline. Đảm bảo quan sát lock contention nếu claim đã kiểm tra waiting. Chạy hai thứ tự thắng bằng điều phối test-side và đọc committed state sau khi cả hai settle. Không sửa production để thêm synchronization hook |
| Files/modules affected | `backend/src/test/java/com/nexa/chat/backend/groups/GroupPostgresTest.java` và test-only helpers nếu cần |
| Dependencies | Existing Groups service, V1 và fixture tại #6. Java 21, Maven, Docker/Testcontainers có thể dùng khi thực thi. Không cần TV1/TV2 contract, shared DB hay version mới |
| Owner | TV3 |
| Acceptance criteria | Accept thắng: một ACCEPTED và đúng một ACTIVE MEMBER cho invitee. Reject thắng: một REJECTED và không có member row của invitee. Loser nhận `409 INVITATION_PROCESSED`. Cùng một invitation ID, một terminal transition, response timestamp phù hợp và không còn test worker/transaction treo. Không so sánh dựa trên sleep hoặc chỉ đếm HTTP responses |
| Unit tests | Tái sử dụng `GroupServiceTest.alreadyProcessedIsConflict`, `acceptanceCreatesMember` và `rejectionDoesNotCreateMember` làm reference. Không thêm mock test cho DB locking |
| Integration tests | Hai ordered cases Accept-before-Reject và Reject-before-Accept trên cùng invitation per case, khởi chạy overlap có quan sát. `mvn -B -Dtest=GroupPostgresTest#concurrentAcceptAndReject test` từ `backend/` nếu dùng tên method đó. Điều chỉnh selector theo tên thực tế khi implement |
| Required test evidence | Commit SHA, Maven command/exit, Surefire XML đúng method/case, zero skips, PostgreSQL version, ordered barrier/lock observation đã sanitize, status/code, row assertions và worker settlement. Exit 0 với Docker skip không đạt acceptance |
| Risks | Scheduler timing làm test flaky nếu thiếu barriers/deadlines. Test fixture không chứng minh production Auth, revocation, allocator hoặc future accept/cancel/remove |
| Status | READY — first independent task |

## TV3-WP-002 — Flyway lineage and rollout plan

| Field | Work |
| --- | --- |
| Task ID | TV3-WP-002 |
| Objective | Xác lập target lineage có thể kiểm chứng và tương thích upgrade theo một canonical history |
| Implementation scope | Cùng custodian đối chiếu sanitized schema history, drift và tool versions. Chuẩn bị validation, populated upgrade, restart, restore và quy tắc reservation. Thử trên bản sao hoặc container được cấp phép khi có target baseline |
| Files/modules affected | `backend/pom.xml`, `application.yml`, `compose.yaml`, migration inventory và Flyway readiness evidence. V1 là input bất biến |
| Dependencies | C6, D08 affected-owner charter, named custodian, target config/history và môi trường test được cấp quyền. Separate approval trước mọi reservation/deploy |
| Owner | TV3 điều phối. Custodian cấp evidence và quyền environment, TV1/TV2 duyệt schema impact |
| Acceptance criteria | Có installed version/script/checksum/success cho target, đối chiếu V1 source, policy drift, backup/restore và HĐ rollout đã xác định. Không suy ra lineage từ file hash |
| Unit tests | Nếu có registry validator đã được duyệt, fixtures duplicate reservation/version và mismatch manifest. Nếu chỉ review evidence thì unit N/A |
| Integration tests | Isolated `mvn -B verify` từ `backend/` cho fresh baseline sau khi có thay đổi liên quan. Upgrade fixture từ snapshot lineage được phép, restart và restore exercise theo runbook, mỗi lần lưu exact command |
| Required test evidence | Sanitized history/config, tool versions, fixture lineage, before/after rows, validate/restore logs, exact SHA/commands/exits, no skips |
| Risks | Shared DB có thể đã dùng baseline khác. Fresh isolated migration không đại diện upgrade. Số version do nhiều nhánh đề xuất có thể trùng |
| Status | BLOCKED — chưa có authorized target evidence và full shared ADR |

## TV3-WP-003 — Authority transaction and final disclosure

| Field | Work |
| --- | --- |
| Task ID | TV3-WP-003 |
| Objective | Thống nhất protocol cho mutation ordering, current authority, durable publication và revocation completion |
| Implementation scope | Inventory read/write/admission paths và compare ordered locks, persisted generations hoặc SERIALIZABLE với proof về missing roots, ordering, crash, retries, barrier và capacity. Chỉ sau joint selection mới hiện thực transaction coordinator hoặc equivalent theo contract được duyệt |
| Files/modules affected | Groups `GroupService`/repositories, TV2 allocator/outbox, TV1 account/block authority, backend transport admission và transaction test fixtures |
| Dependencies | C4/C5, D08/D12/D13/D20; TV1 authority, TV2 sequence/outbox; transaction selection của cả ba |
| Owner | TV3 foundation + TV1 security + TV2 Messaging |
| Acceptance criteria | Complete authority set, explicit final disclosure/revoke completion, durable facts atomic, bounded resource usage, xử lý unknown commit giữ identity. Failures không xuất bản event chưa commit |
| Unit tests | Error classification và bounded recovery state rules khi protocol đã duyệt. Unknown commit tách known rollback |
| Integration tests | Separate transactions và app instances, both race orders, missing-row case, fail after writes, crash/restart, response loss, publication/barrier saturation. Chạy Maven selector trên suite được duyệt khi có implementation |
| Required test evidence | Exact approved protocol refs, commit/command/exit, bounded barriers/timing, committed state/outbox assertions, logical vs physical completion trace |
| Risks | Local row locking không chứng minh final disclosure. Queue eventual drain và signed/in-flight disclosures cần giới hạn đã thống nhất |
| Status | BLOCKED — physical candidate DEFER |

## TV3-WP-004 — Membership periods and latest history

| Field | Work |
| --- | --- |
| Task ID | TV3-WP-004 |
| Objective | D09 stable member, fresh period, latest authorized ACTIVE history và committed J+1 |
| Implementation scope | Sau approvals, hiện thực period transitions, revisions, committed J/L watermark và eligibility giao với message snapshot S. Giữ H cho event, floor khi empty, no P1 inheritance và conservative legacy cutover |
| Files/modules affected | `conversation/ConversationMember`, `MemberRepository`, Groups service/history projection, TV2 allocator/query/wire, forward schema chỉ sau authorization |
| Dependencies | WP-002/003, C1 exact wire, TV2 committed allocator và cutover, TV1 privacy. DIRECT riêng |
| Owner | TV3 periods, TV2 allocator/model, TV1 disclosure review |
| Acceptance criteria | J=41/S=41/H=900 cho empty kết quả và floor42. Join/rejoin tạo period UUID mới giữ member UUID. Role update giữ period. Remove đóng audit ở L và deny access. Overflow/unproven legacy fail closed |
| Unit tests | Floor, interval, empty close, revision/rejoin, overflow và X-account/P1 scope checks |
| Integration tests | Join/send và remove/send hai thứ tự, rollback counter, empty snapshot rồi later valid message, stale page/replay token, rejoin và restart. Suite Maven tại Groups backend sau khi approved schema/contract có mặt |
| Required test evidence | SHA/commands/exits, deterministic sequence+row state, exact S/H wire fixtures, zero skips, audited cutover evidence |
| Risks | So H với message floor có thể mở dữ liệu sai. Legacy timestamps không chứng minh J. Role/rejoin drift có thể làm sai ACL |
| Status | BLOCKED — allocator, wire, schema/lineage và physical protocol |

## TV3-WP-005 — Controlled invitation and rejoin

| Field | Work |
| --- | --- |
| Task ID | TV3-WP-005 |
| Objective | D25 ACTIVE OWNER management/cancel/current inviter, fresh invite và fresh period cho rejoin |
| Implementation scope | Áp dụng lifecycle đã chọn khi approved interface/schema có mặt. Atomic invite consume, member, period, floor và durable facts. No auto expiry, existing ACTIVE/processed409, no ADMIN escalation. Xử lý response loss qua cơ chế đã thống nhất |
| Files/modules affected | Groups `GroupService`, `GroupController`, invitation/member repositories và test suites. Event/schema/route chỉ theo affected-owner approval |
| Dependencies | WP-003/004, C4, TV1 eligibility/account/block, TV2 durable projection và recovery semantics |
| Owner | TV3 lifecycle, TV1 authority, TV2 publication |
| Acceptance criteria | Pending không grant access. Current ACTIVE OWNER mới quản lý, inviter phải vẫn ACTIVE OWNER. Rejoin cùng stable member qua new invite, fresh period; reject/cancel thắng không tạo period; duplicate409, no partial facts |
| Unit tests | Lifecycle/role/eligibility matrix, former owner, invalid state, processed and active conflicts |
| Integration tests | Current Accept/Reject regression ref WP-001. New accept/cancel, accept/remove, demotion/block, reinvite and lost response, rollback per coupled write. Maven targeted integration suite sau approval |
| Required test evidence | SHA/commands/exits, precise status/error, database invariants, outbox/counter outcomes and final admission traces |
| Risks | Stale invite có thể đảo ngược removal nếu thiếu persistent authority. 409 không đủ để client kết luận outcome cũ |
| Status | BLOCKED — lifecycle contract/wire, authority và transaction |

## TV3-WP-006 — Per-message receipts

| Field | Work |
| --- | --- |
| Task ID | TV3-WP-006 |
| Objective | D10 privacy-first, sender eligible per-message và own receipts, no aggregate phase |
| Implementation scope | Sau sign-off, lưu/reconcile evidence theo actor/period/history revision và project exact allowed receipt. Immutable audience-at-send chỉ là eligibility nội bộ, author excluded. Chặn peer/former và hidden cursor disclosure |
| Files/modules affected | TV2 message/receipt/device projection, TV3 Groups ACL, approved storage mapping và backend/mobile tests |
| Dependencies | WP-003/004, C2/C3, D16/D17, TV1 privacy, TV2 persistence/wire/durable viewport-device evidence |
| Owner | TV3 audience policy, TV2 receipt path, TV1 privacy |
| Acceptance criteria | READ<=DELIVERED, no high cursor, no P1/new revision/account merge, former subject hidden, empty audience không phát READ, no aggregate label |
| Unit tests | Sender/own/peer/former/hidden matrix, NONE/UNKNOWN/WITHHELD, period/revision device reconciliation |
| Integration tests | Durable device evidence + viewport, removal/rejoin current-authority race, replay/tombstone, account switch và multi-device schedules. Targeted Maven and Android suites khi wiring sẵn sàng |
| Required test evidence | Approved DTO examples, SHA/exits/raw test reports, sanitized projection and durable persistence assertions, no suppressed or skipped required cases |
| Risks | Metadata/denominator có thể lộ former membership. Snapshot và wire chưa chuẩn có thể gây stale projection |
| Status | BLOCKED — privacy/wire and phase acceptance |

## TV3-WP-007 — Production Groups adapters and lifecycle

| Field | Work |
| --- | --- |
| Task ID | TV3-WP-007 |
| Objective | Tích hợp current trusted account, directory, navigation và transport settlement cho Groups |
| Implementation scope | Wire existing TV3 boundary với approved TV1 App Shell/session/principal/directory và TV2 navigation/transport. Kiểm tra deny sau revoke/account switch, bounded cleanup và resource ownership |
| Files/modules affected | `GroupsIntegration`, `GroupsAccountScope`, `GroupsCleanup`, `RemoteGroupRepository`, `GroupConfiguration` adapter boundary và production integration tests sau review |
| Dependencies | WP-003, TV1 composition/credential/principal/sid/authoritative GroupDirectory, TV2 handoff/transport, scoped runtime approval. #13/#15 reviews và #21 fixture dùng làm evidence riêng |
| Owner | TV3 Groups adapter, TV1 host/Auth, TV2 navigation/WS |
| Acceptance criteria | Logout/replacement closes old admission and rejects stale UI/apply. Confirm actual transport settlement and accounting without closing shared client, current server authorization and safe same-epoch resume |
| Unit tests | Same-epoch suspend/resume, stale callback, exact owner, duplicate close, bounded overload using existing fixture extensions where needed |
| Integration tests | Two real accounts on authorized dev environment, blocked directory, session revoke, rotate and account switch with in-flight request. `gradlew.bat :app:connectedDebugAndroidTest` with selected real-wiring test class once available |
| Required test evidence | SHA, device/commands/exits/XML, sanitized client/server trace showing deny and real settlement, no test JWT/fixture presented as production evidence |
| Risks | Valid local epoch does not prove current sid. Cancellation acknowledgement and socket termination are distinct |
| Status | BLOCKED — production adapters and approved authority paths |

## TV3-WP-008 — Aggregate receipts and production activation

| Field | Work |
| --- | --- |
| Task ID | TV3-WP-008 |
| Objective | Xem xét aggregate và full P0 acceptance trong milestone có authorization riêng |
| Implementation scope | Chỉ khi được mở lại, đánh giá aggregate audience/denominator, privacy, capacity và rollout checklist. Hiện phase chọn per-message only, giữ full P0 obligations |
| Files/modules affected | Future receipt/aggregate projection, product review, production acceptance docs và suites nếu scope được chốt |
| Dependencies | C3, WP-002–007, actual checkpoint and phase authorization |
| Owner | TV3 + TV1 privacy + TV2 Messaging and product scope |
| Acceptance criteria | Explicit product/owner selection, named phases and separate full P0 verification. No aggregate on empty/withheld evidence and no silent denominator change |
| Unit tests | Future approved denominator semantics for leave/rejoin, author/empty/unknown/withheld |
| Integration tests | Future end-to-end aggregate plus full acceptance matrix. Commands chosen with authorized design and device/backend scope |
| Required test evidence | Decision refs, exact SHA/commands/exits and full runtime results at the appropriate gate |
| Risks | Treating scoped demo/no aggregate as full P0 completion can hide unmet acceptance |
| Status | DEFERRED — deliberate phase choice |
