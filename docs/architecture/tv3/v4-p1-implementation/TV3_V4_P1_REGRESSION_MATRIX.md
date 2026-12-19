# V4 P1 regression

Maven 3.9.16, Java 21, PostgreSQL 16.16. The archived backend at fdfaad02fd4f36f4fa92006bb34fe4f86a986b88 completed clean verify with exit 0. Both the 34 original Surefire XML files and their runner copies total 375 PASS, 0 FAIL, 0 ERROR, 0 SKIP. See [suite counts and XML hashes](evidence/surefire.tsv). Runtime probes are separate from these totals.

| Check | Result | Evidence |
|---|---|---|
| Active devices, foreign concealment, duplicate revoke, REST, refresh, subscribed WSS on second replica | PASS | managedDevices, vectors1.log.txt, authority3.log.txt |
| Current password, invalid inputs, rollback, old/new login, cross-account, revoked families | PASS internal | passwordRotationRetiresEveryFamily |
| Simultaneous password changes | PASS internal | internal.log.txt |
| DIRECT friendship consent, WSS send, Work and Archive replay, cross-replica races, account isolation | PASS | vectors1.log.txt |
| Fresh DIRECT grant after block and unblock | PASS | authority3.log.txt, lineage4.log.txt |
| Unfriend and refriend | PASS with internal unfriend writer and HTTP friendship acceptance | internal.log.txt, after2.log.txt |
| GROUP create, classification, unchanged Inbox and outsider denial | PASS HTTP | authority3.log.txt |
| GROUP member leave and fresh period | PASS mixed fixture only | lineage4.log.txt. SQL sets LEFT, the real trigger retires the period, HTTP invitation acceptance rejoins and both old operations get 404. No HTTP leave E2E. |
| Stale archive cursor, signed long ceiling, rollback, uniqueness | PASS | bounds5.log.txt |
| Avatar multipart, replica read, rejected storage write, malformed and oversized upload, DB and API restart | PASS | restart2.log.txt |
| Migration on populated schema, repeat and validate | PASS | GroupWssCandidatePostgresTest |
| Production profile registration guard, existing messaging, media and privacy regressions | PASS in Maven | surefire.tsv |

Initial evidence retained outside Git. Maven 3.9.11 did not satisfy the runner. Commit 5f1d0fb had a test compilation error. Commit 0d1099c had 372 passes and two lock observation failures. The final run includes the refresh lock fix. The unrelated DIRECT advisory lock observation passed unchanged on rerun. No assertions were relaxed. The original post-unfriend harness expected three accounts despite the fourth rotation fixture. Its corrected run verified both boundaries.

Still unverified as public flows are password reauthentication, GROUP HTTP leave and physical Android acceptance. Restart checked persisted tombstones and preferences, without replaying the exact pre-restart revoked JWT after restart.
