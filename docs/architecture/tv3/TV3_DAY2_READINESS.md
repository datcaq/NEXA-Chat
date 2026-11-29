# TV3 Day 2 readiness

29/11/2026 ICT · TV3 · **COMPLETE readiness assessment, Day 2 activation chưa được cấp quyền**. Pins `2e804c033631049683cffd1d7500bb7406658bfa`, `89dbc824c76618d278398a96dd4777dcf8ee3f3b`, `22289efd7600af365fdcf9db599149c4446b4393`, `c2cec3a981dfc2aedfb18faa57ff08ab7727a4d0`. Acceptance là trạng thái dựa trên evidence, mỗi blocker có owner. [Ownership matrix](TV3_IMPLEMENTATION_OWNERSHIP_MATRIX.md).

| Area | Status | Condition to proceed |
| --- | --- | --- |
| Isolated GROUP-01 baseline | COMPLETED trong scope hiện có | Reuse #6 evidence, rerun only changed behavior |
| WP-001 Accept/Reject regression | COMPLETED trong test slice | TV3 đã chạy và lưu kết quả dưới đây |
| Shared schema, authority và wire | BLOCKED G0/G1 | TV1/TV2/TV3 exact affected-owner records, principal/directory, C1 period/allocator, C2 receipt, C4 lifecycle |
| Physical TX và publication | DEFER / dependent work BLOCKED | All-owner selection, bounds, C5 cross-instance admission/rollback/crash/unknown-commit evidence |
| Flyway target | BLOCKED | C6 named custodian, installed lineage UNKNOWN, full D08 adoption, no reservation |
| Host, WSS, GroupDirectory và runtime | BLOCKED | G2/G4 production adapters, server revoke/current authority, device evidence, final admission/physical termination |
| Translation P1 và aggregate activation | DEFER | Separate G5/provider/privacy scope and C3 product phase. Full P0 obligations retained |

## WP-001 execution record

- Baseline `2e804c033631049683cffd1d7500bb7406658bfa`, tested source committed at `89c3658532ad3635587c0c4e7ce8950a0ed35adc`. Scope is one integration test file, no changes to production source or schema. [Test-only commit](https://github.com/datcaq/NEXA-Chat/commit/89c3658532ad3635587c0c4e7ce8950a0ed35adc).
- From isolated Groups checkout `backend/`, command `mvn -B '-Dtest=GroupPostgresTest#concurrentAcceptAndReject' test`. Maven 3.9.11, Java 21, Docker 29.4.3, Testcontainers PostgreSQL 16.16 via `postgres:16-alpine`, Flyway 11.7.2. Exit **0**, 2 executed, **0 failures, 0 errors, 0 skipped**. 29/11/2026 ICT.
- Test parameter true/false covers Accept-first and Reject-first. First operation runs through the service proxy in a held transaction, then the independent contender blocks. PostgreSQL `pg_blocking_pids` confirms the blocker before commit. Both cases assert processed409, terminal persisted status/timestamp, expected MEMBER:ACTIVE row or no row, and worker termination. Service-level exception status/code exercised. No separate new mock tests because existing service tests already cover processed/accept/reject transitions.
- Local evidence `test-artifacts/tv3-wp001-targeted.log` SHA-256 `53ab8cd68eeceae3eee62670f2b5e060e8b1136212c03337dd441eb8d16db36c`. Surefire `TEST-com.nexa.chat.backend.groups.GroupPostgresTest.xml` SHA-256 `e1c82dfe3c8476bf11083eb5fa7b67e23ddf4fc283e2d4072f2045e47d3d8fc2`. Raw logs/XML retained locally. Unit/full suites were not rerun because production behavior and baseline fixtures are unchanged.

Production runtime, integrated rejoin/cancel/receipt/sequence, real Auth/WS and shared DB acceptance remain **NOT RUN**. Day 1 Exit remains **PENDING** for TV1 consolidation and all relevant owner confirmations.
