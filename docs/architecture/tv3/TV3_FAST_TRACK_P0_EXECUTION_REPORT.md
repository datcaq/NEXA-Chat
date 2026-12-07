# TV3 Fast-Track P0 execution

**PARTIAL.** PeopleDirectory and the accepted combined Auth, Contacts, Groups and DIRECT backend have regression evidence. Media storage verifies the supplied digest. The GROUP writer can require current membership under the existing locks. Media and GROUP message routes await owner decisions and forward schema review. Physical Android A/B remains pending.

## Source pins

| Source | Verified revision |
| --- | --- |
| TV3 Final P0 base | `3bd46647e53f3d7a114b760ce1da7e5eed702894` |
| Previous accepted executable source | `0ac94a533e5d1a9be1d608312fae6b6bfa2af82e` |
| Fast-Track contract and handoff checkpoint | `4c5c494e8fb0b6b7956c3bc0890e3bdf99fb479c` |
| Tested Fast-Track implementation | `6ba524ec5e87845bc60ff7faa89656d09d31597d` |
| TV1 unified Android | `72b99743a5e6e034c66415fc5aee20254f957485` |
| TV1 Contacts/Auth Rotation | `a4a011516ad0fe8fc2e80e6fb540af832a146e51` |
| TV2 Messaging Android | `680d80291f6ec7e6d697c3363a84cd9aa70ec93b` |
| TV2 Media Foundation | MISSING in the accessible Git refs. `08292167f50362cb2502504f3dcd8ccca4bf0f47c195c6ebdc2ab7249417b160` is the checkpoint SHA-256, supplied without a Git revision. |

Fast-Track branch is `integration/tv3-fast-track-p0`. The publication check in the evidence directory records the exact local and remote tips. [Source manifest](TV3_SOURCE.sha256).

## Inventory

| Task | Status | Verified scope or dependency |
| --- | --- | --- |
| [Media Contract R1](TV3_MEDIA_CONTRACT_R1.md) | PARTIAL | Published DTO, routes, errors, retry, linkage and history/LIVE rules. TV2 reviews SEND/ACK/DTO compatibility and provides the Android source. TV1 reviews download admission and concurrent revocation. |
| Media storage | PARTIAL | Existing bounded streaming, MIME/content validation and error cleanup now support a mandatory expected SHA-256 through the verified staging entry point. Local tests cover invalid syntax, mismatch, cleanup and success. |
| Media HTTP and PostgreSQL | BLOCKED | Approved metadata lineage and retention, current disclosure at download, durable idempotency, atomic message linkage, history mapping and cleanup worker. TV3 owns implementation after owner review. Media HTTP/PostgreSQL tests remain pending. |
| [Group Chat Wire R1](TV3_GROUP_CHAT_WIRE_R1.md) | PARTIAL | Published GROUP-specific SEND, HISTORY, ACK and LIVE proposal. TV2 reviews the transport contract and TV1 reviews membership and privacy policy. |
| GROUP mutation admission | PARTIAL | Verified principal, conversation lock, existing account/session fence and persistent ACTIVE membership run in the caller's transaction. PostgreSQL evidence covers A/B admission, concealed C denial, retirement while the worker waits, unavailable authority and revoked session. |
| GROUP messaging lifecycle | BLOCKED | SEND, sequence allocation, actor-period history, cursor and recipient fan-out depend on the approved GROUP wire and membership lineage. Leave/remove/transfer, owner departure and treatment of blocks between active members require owner decisions. |
| [PeopleDirectory and Groups invitation](TV3_PEOPLE_DIRECTORY_HANDOFF.md) | COMPLETE | Approved opt-in backend scope. TV1 owns picker binding and device acceptance. |
| Combined backend | PARTIAL | Accepted surfaces passed PostgreSQL regression. Media and GROUP messaging remain pending. |
| LAN/WSS staging | PARTIAL | Existing executable only. Host and peer checks below. |

The runtime patch changes `LocalMediaStaging.java` and introduces `GroupMessageMembershipFence.java`. `LocalMediaStagingTest.java` and `Day7FullE2ePostgresTest.java` cover their additions. Flyway files, the original TV1 A10/A13/A16 tests, Android sources, Auth, DIRECT transport and production flags are unchanged.

## Acceptance evidence

Recorded on Windows 11 with Java 21, Maven 3.9.16 and disposable PostgreSQL 16.16. Counts were reconciled against Surefire XML.

| Suite | PASS | FAIL | ERROR | SKIPPED | Exit |
| --- | ---: | ---: | ---: | ---: | ---: |
| LocalMediaStagingTest | 6 | 0 | 0 | 0 | 0 |
| Day7FullE2ePostgresTest | 12 | 0 | 0 | 0 | 0 |
| GroupPostgresTest | 20 | 0 | 0 | 0 | 0 |
| CombinedPersistentBackendPostgresTest# wss methods | 16 | 0 | 0 | 0 | 0 |
| Full Maven verify | 276 | 0 | 0 | 0 | 0 |

Focused runs overlap with full verify. Its 27 Surefire reports include all four original TV1 regressions. `group-membership-fence.txt` records holder PID 61 and waiter PID 62 after `pg_blocking_pids` confirmed dependency. PostgreSQL committed the test-only membership status change before the queued admission returned concealed denial. Existing DIRECT tests retain the separate original-disclosure witness, C5 send/revoke and retired-replay denial.

Evidence files are in `test-artifacts/tv3-fast-track-p0/` outside the checkout. The locally built candidate JAR has SHA-256 `175376a5bcaa19a8b36bcd8dd1496fc6414aa4d44fdd4c2a21e54dd6e20bff61`. The live staging JAR is identified separately below.

## Reproduction

Use Windows PowerShell, Docker, JDK 21 (`JAVA_HOME`) and Maven 3.9.16. Run from a clean checkout at the published Fast-Track tip with a fresh evidence directory outside the checkout. The existing runner verifies the PostgreSQL 16.16 server version and initializes the disposable schemas and TLS fixtures. It uses loopback-only database ports and removes the disposable runtime after the run. Its generated credentials stay local.

```powershell
$candidate = (git rev-parse HEAD).Trim()
$evidence = Join-Path ([IO.Path]::GetTempPath()) ("nexa-tv3-fast-track-" + [guid]::NewGuid().ToString("N"))
& ./backend/scripts/run-day7-preintegration.ps1 -Suite @('Rest','Groups','Wss','Verify') `
    -ExpectedHead $candidate -EvidencePath $evidence -Maven 'mvn.cmd'
mvn.cmd -B -f backend/pom.xml '-Dtest=LocalMediaStagingTest' test
```

Use `-Offline` with a populated Maven cache to reproduce the recorded commands exactly. The recorded runner used the checkpoint as its Git pin with `-CandidateWorktree` while testing the four implementation files subsequently committed. Maven commands, exit codes, XML and exact runtime versions are in the [evidence manifest](TV3_EVIDENCE.sha256).

For LAN test fixtures, authenticated probes, revocation procedure and parameterized read-only database correlation use the [staging runbook](TV3_DAY7_LAN_STAGING_REPORT.md). Obtain the original test credentials through the existing private handoff. The Fast-Track acceptance used the disposable runner independently of staging.

## Staging observation

The mounted JAR SHA-256 was `a147894d5f3265450926c3ba5f2e7fde1c3a7194a78e0140fdeded2c30326929`, the published artifact of `99456395b5a502b816294b1d9eeacb0303b9e62b`. Compose project `nexa-day7-android-local` was healthy. Its `nexa_day7_android_disposable` PostgreSQL 16.16 instance stayed on an internal Docker network with no host port.

On December 8, 2026 ICT the laptop used `192.168.1.17/24` with gateway `192.168.1.1` on its Private Wi-Fi profile. Inbound TCP 18443 remained scoped to `192.168.1.0/24`. On that laptop, `https://192.168.1.17:18443` verified with the pinned CA and IP SAN. A new test session got login and profile 200 and WSS `connection.ready` at `/realtime`. Logout returned 204, then both HTTPS and WSS rejected the old bearer with 401. The initial probe verified TLS but exited before login due to a client wrapper error. The corrected authenticated probe exited 0.

ARP for the previous TV2 peer IP was incomplete. ICMP and the TCP probe failed, and a listening service on that peer was unverified. ADB showed no attached devices. TV1 unified Android source has opt-in debug trust for the disposable user CA. Loaded APK and device trust remain unverified. Effective TLS chain expiry for the observed certificate set is December 8, 2026 at 22:33:52 ICT. Confirm actual device topology and use a valid approved chain before external device acceptance.
