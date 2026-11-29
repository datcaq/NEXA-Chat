# TV1 Day 1 Handoff — 30/11/2026 ICT

**TV1 HANDOFF READY — SHARED DAY 1 EXIT PENDING.** Ngày 1 chính thức theo chỉ định là 30/11/2026. Evidence hoàn thành trước mốc được ghi riêng. [Checklist 14 ngày](https://github.com/datcaq/NEXA-Chat/blob/2e804c033631049683cffd1d7500bb7406658bfa/docs/PROJECT_14_DAY_CHECKLIST.md) · [Auth/User/Friend](auth-user-friend-v1.md) · [Session/Host](session-host-v1.md)

Nguồn đối chiếu là MASTER SPEC v2.0 và Tài liệu kỹ thuật 02, đã đọc toàn văn. Baseline main `8b730dccc171c6d55fd8ae127448ed2b6c5f23a4`. #16, #17 và #19 giữ nguyên lịch sử. Trạng thái dưới đây tại preflight 29/11; tất cả đều Draft, OPEN.

| PR | Exact HEAD | GitHub review |
| --- | --- | --- |
| [#6](https://github.com/datcaq/NEXA-Chat/pull/6) | `2e804c033631049683cffd1d7500bb7406658bfa` | Chờ review |
| [#9](https://github.com/datcaq/NEXA-Chat/pull/9) | `73447e8e786090582abf3c4bd9a86b5c388f92fe` | Chờ review |
| [#13](https://github.com/datcaq/NEXA-Chat/pull/13) | `5f8c081c6fadeb135fea8adcc9f22f493c13dce7` | APPROVED đúng HEAD |
| [#14](https://github.com/datcaq/NEXA-Chat/pull/14) | `bbc14221b182db3deb522b0514eafe1e0a14a2b2` | Approval ở b448991 |
| [#15](https://github.com/datcaq/NEXA-Chat/pull/15) | `f3456179e01ec4d49c5088da07fd12f061a25910` | APPROVED đúng HEAD |
| [#16](https://github.com/datcaq/NEXA-Chat/pull/16) | `c48f75eacf3b9f428c1f683e4a612d7ec9638d63` | Chờ review |
| [#17](https://github.com/datcaq/NEXA-Chat/pull/17) | `89dbc824c76618d278398a96dd4777dcf8ee3f3b` | COMMENTED |
| [#18](https://github.com/datcaq/NEXA-Chat/pull/18) | `75a6f973f158d19e8f3acd9e64e81813ec2440d2` | Chờ review |
| [#19](https://github.com/datcaq/NEXA-Chat/pull/19) | `8c9375f57ae31d0cde59e7d86cf90b4da3cd7fa0` | Chờ review |
| [#20](https://github.com/datcaq/NEXA-Chat/pull/20) | `e033cdc85b198b3d09a70bac405ed91f022569fd` | Chờ review |
| [#21](https://github.com/datcaq/NEXA-Chat/pull/21) | `85859bdf4deb34219dadd68d4b4ba7bed795b669` | Chờ review |

## Scoped decision record

| Evidence | Disposition theo yêu cầu TV1 DAY 1 FINAL COMPLETION, §V.1 |
| --- | --- |
| A–G | TV1 đề xuất; TV2 AGREE; TV3 AGREE theo xác nhận người dùng cung cấp. |
| D05/D06/D26 | TV2 và TV3 AGREE ở policy boundary; exact wire còn pending. |
| Final Async Decision Record | TV2 AGREE theo xác nhận người dùng cung cấp. Chưa có bằng chứng riêng để ghi TV3 AGREE bản Final. |

Đây là human-provided evidence, tách khỏi GitHub review phía trên. Không dựng lại bản chữ ký hoặc mapping A–G khi nguyên văn không có trong bộ input xác nhận. Trước shared sign-off cần lưu thông điệp/revision và scope exact. #16 ghi lựa chọn TV1; [#17](https://github.com/datcaq/NEXA-Chat/blob/89dbc824c76618d278398a96dd4777dcf8ee3f3b/docs/architecture/tv3/TV3_OWNER_DECISION_RECORD_01E3.md) ghi lựa chọn domain TV3; [#19](https://github.com/datcaq/NEXA-Chat/blob/8c9375f57ae31d0cde59e7d86cf90b4da3cd7fa0/docs/architecture/tv2/README.md) ghi scoped sign-off pending. FIX3 lịch sử vẫn 21 OPEN/9 CONFLICT/0 APPROVED.

## CONTRACT-01F và kế hoạch Ngày 2

| Slice / owner / file hoặc module dự kiến | Scope và dependency | Acceptance cần có / blocker |
| --- | --- | --- |
| Auth/User/Session/Security — TV1; feature/auth, core/session, backend auth/security | UI/fixture đã có; production cần lệnh riêng sau Auth/identity wire, provider/password, JWT/revoke và bootstrap | E.164/OTP/password, trusted principal, restore/refresh/revoke, lỗi và account switch trên backend thật. BLOCKED |
| Shell/Home/Contacts/Profile — TV1; launcher, Home, feature/contacts/profile | Chỉ phần test host đã thực hiện. Cần approve exact scope trước wiring, cùng Session runtime, Host port và Directory/Friend/Block wire | Không bypass Auth, UI/insets/Back, account isolation, disclosure/consent/block và self-profile version. Production BLOCKED |
| Conversation/Message/ACK/replay/media — TV2; feature/messaging và backend messaging | TV2 báo IMP-06/02A/02B/01 COMPLETED; #9 có UI/presentation và fixtures. Production cần canonical DIRECT/authority, wire, ordering/replay và adapter | Authenticated create/send/history/ACK, ordering, dedup/crash, REST/WSS actual admission và terminal cleanup. Production NOT RUN/BLOCKED |
| Groups/Membership/Backend Foundation — TV3; feature/groups, backend groups và registry migration | #6 Android/backend + PostgreSQL evidence có theo TV3. Một backend, TV3 điều phối Flyway theo policy; shared G0/G1, exact role/invite/period và DB custodian cần xác nhận | Accept/leave/rejoin races, no pre-join leak, fresh và populated upgrade, checksum/restore. Shared deployment BLOCKED |

**OPEN/DEFER:** C1 technical alignment, exact wire pending; message cursor S khác event H. C2 receipt privacy/mapping OPEN. C3 giữ full P0. C4 invitation atomicity/unknown-commit OPEN. C5 physical transaction DEFER, admission/revocation runtime OPEN và NOT RUN. C6 DB lineage UNKNOWN/OPEN. G0 phải có wire, principal/authority và transaction decision phù hợp trước dependent REST/schema; G1 cần period, membership/receipt/invitation invariant và lineage trước migration. Exact endpoints, DTO, schema, migration và shared interfaces chưa freeze.

## Day 1 Exit

- [x] **TV1 handoff docs COMPLETE theo phạm vi chuẩn bị review.** D01-TV1 trong checklist nhóm còn PARTIAL cho đến khi các owner ký scope cần thiết. Auth E.164/UI, AuthRepository/AuthViewModel, Session V2 và Home foundation đã có; Coordinator #13, Contacts #14, password preview #18, Profile #20 và Shell fixture #21 có evidence theo HEAD của từng PR.
- [x] **Evidence trước Ngày 1:** candidate TV1 từ main, tree `9b29e360b8b4ba8fa9575dd79ca5799a73060488`, sáu PR #13/#14/#15/#18/#20/#21 theo pins ở trên, 86/86 JVM, 27/27 instrumentation, không conflict. Launcher vẫn Auth. Evidence build/UI/fixture, production Auth/Messaging/Groups E2E NOT RUN.
- [ ] **TV2 Day 1 shared scope:** ghi COMPLETED cho các milestone độc lập theo người dùng báo; #19 vẫn chờ scoped approval. TV2 xác nhận exact Auth/credential handoff, DIRECT/consent/ACK/replay và terminal transport.
- [ ] **TV3 Day 1 shared scope:** có Groups/backend foundation và PostgreSQL tests theo evidence được cung cấp. TV3 xác nhận Final Async Record riêng nếu có, decoder/ACL, invitation/period mapping, backend extraction và custodian/lineage.
- [ ] **Shared Day 1 Exit PENDING.** Cần exact owner sign-off cho CONTRACT-01F slice, xử lý/ghi defer C1–C6, và lệnh scoped implementation nêu branch, file, test bắt buộc. Lượt docs này cấp quyền review và chuẩn bị; chưa cấp quyền bắt đầu production slice Ngày 2. Không đánh lại lịch, không merge.
