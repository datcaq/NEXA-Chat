# CONTRACT-01F — Baseline revalidation

TV3 · 29/11/2026 ICT · **COMPLETE cho preflight**. Ngày 30/11 là mốc Day 1 chính thức theo TV1. Acceptance của preflight là live ref, Git object và evidence gắn revision có thể đối chiếu.

`git fetch origin` exit 0. GitHub branches API và `origin/main` đều ở `8b730dccc171c6d55fd8ae127448ed2b6c5f23a4`. Local main vẫn `2b8ac61`, chậm 13 commits. Checkout đầu vào `docs/tv3-implementation-readiness` tại `4a5b05f809baa25bd2a35203663521d176a25dea`, index và tracked tree sạch. Có backend build artifacts và bốn Phase1 draft untracked. Nhánh finalization riêng dựa trên live main. Đối chiếu refs local/remote xác nhận TV3 Groups, Day 1 close và readiness vẫn lần lượt ở #6, #17 và #22 dưới đây. Fetch bổ sung hai nhánh TV1/TV2 handoff.

| PR | Exact HEAD | GitHub review tại preflight |
| --- | --- | --- |
| [#6](https://github.com/datcaq/NEXA-Chat/pull/6) | `2e804c033631049683cffd1d7500bb7406658bfa` | Chưa có |
| [#9](https://github.com/datcaq/NEXA-Chat/pull/9) | `73447e8e786090582abf3c4bd9a86b5c388f92fe` | Chưa có submitted review |
| [#16](https://github.com/datcaq/NEXA-Chat/pull/16) | `c48f75eacf3b9f428c1f683e4a612d7ec9638d63` | Chưa có |
| [#17](https://github.com/datcaq/NEXA-Chat/pull/17) | `89dbc824c76618d278398a96dd4777dcf8ee3f3b` | TV2 COMMENTED đúng HEAD, điều kiện C1–C6 |
| [#18](https://github.com/datcaq/NEXA-Chat/pull/18) | `75a6f973f158d19e8f3acd9e64e81813ec2440d2` | Chưa có |
| [#19](https://github.com/datcaq/NEXA-Chat/pull/19) | `8c9375f57ae31d0cde59e7d86cf90b4da3cd7fa0` | Chưa có. TV2 checkpoint docs |
| [#20](https://github.com/datcaq/NEXA-Chat/pull/20) | `e033cdc85b198b3d09a70bac405ed91f022569fd` | Chưa có |
| [#22](https://github.com/datcaq/NEXA-Chat/pull/22) | `4a5b05f809baa25bd2a35203663521d176a25dea` | Chưa có. TV3 work package |
| [#23](https://github.com/datcaq/NEXA-Chat/pull/23) | `22289efd7600af365fdcf9db599149c4446b4393` | TV2 COMMENTED đúng HEAD, D01 prefix-only approval |
| [#24](https://github.com/datcaq/NEXA-Chat/pull/24) | `c2cec3a981dfc2aedfb18faa57ff08ab7727a4d0` | Chưa có submitted review. CONTRACT-01F-r3 |

Tất cả PR trên OPEN / Draft / unmerged tại thời điểm kiểm tra. #23/#24 giữ đúng pin lịch sử. Sáu artifact được liệt kê trong SHA256SUMS của #24 khớp raw Git blob. Manifest là artifact thứ bảy, không tự chứa hash.

- Groups #6 đã có local backend và Android scope fixtures. Historical `mvn -B verify` exit 0, 25 tests (13 PostgreSQL). Android build/JVM exit 0, 93 tests. Instrumentation API37 exit 0, 13 tests. Hai attempt instrumentation trước đó thất bại, có lưu evidence riêng. Không rerun các suite đã có kết quả phù hợp. [Source và exact commands §13.8](https://github.com/datcaq/NEXA-Chat/blob/2e804c033631049683cffd1d7500bb7406658bfa/docs/group-01/PHASE2A_LIFECYCLE_REPORT.md#L259).
- TV2 IMP-06/02A/02B/01 hoàn thành trong phạm vi độc lập. #9 ghi 183 JVM, 19 instrumentation và 9 visual states. TV1 #23 ghi candidate tree `9b29e360b8b4ba8fa9575dd79ca5799a73060488` với 86 JVM và 27 instrumentation, phạm vi fixture. Đây là evidence do owner bàn giao. [TV1 handoff](https://github.com/datcaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/README.md#day-1-exit) · [TV2 handoff](https://github.com/datcaq/NEXA-Chat/blob/c2cec3a981dfc2aedfb18faa57ff08ab7727a4d0/docs/architecture/tv2/day1/TV2_DAY1_HANDOFF.md).
- Các milestone TV3 đã có gồm GROUP-01 baseline, Phase2A.1 local lifecycle, 01E.3 policy record và IMP-01 readiness. Finalization dùng các file đã publish ở các pin trên. Phần production authority, membership period/history, receipt, Flyway lineage và transaction vẫn theo [readiness](TV3_DAY2_READINESS.md).
