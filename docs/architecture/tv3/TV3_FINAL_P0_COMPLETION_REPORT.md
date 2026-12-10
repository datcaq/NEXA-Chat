# TV3 Final P0 completion report

**P0 PARTIAL — SPECIFIC BLOCKERS REMAIN.** This branch supplies an opt-in DIRECT Media transfer candidate and GROUP membership-period capture with real rejoin via the existing invitation API. It keeps the accepted DIRECT operations and TV1/TV2 Android sources.

| Source | Exact SHA |
| --- | --- |
| TV3 Fast-Track base | `6ce53a584d57d257314e3c7223a36032ceed7313` |
| Final P0 ancestor | `3bd46647e53f3d7a114b760ce1da7e5eed702894` |
| TV1 Android Groups PeopleDirectory | `e70d7ac95f8c89d438d8ea16a1e7a830a5fc729f` |
| TV2 Media and GROUP Android | `725476db9b3f225ebdc6347a1843d2fb52553d4f` |

## Implementation and owner decisions

| Requirement | Previously available | Current status and missing work | Owner / check |
| --- | --- | --- | --- |
| Media transfer | Local streaming storage and validation | PARTIAL. Real authenticated DIRECT upload and PostgreSQL persistence. Linked download uses an explicit disposable fixture. | TV3 transfer implementation, TV1 disclosure review, Media HTTP. |
| Media SEND, history and cleanup | Accepted DIRECT TEXT wire | BLOCKED. Need immutable attachment fingerprint, linked DTO and storage/retention approval. | TV2 SEND/ACK/LIVE and history DTO. TV3 storage and forward migration. |
| GROUP membership | Existing OWNER invitation and membership ACL | PARTIAL. Disposable periods capture termination and real explicit rejoin. Existing active timestamp is recorded without inferring historical visibility. | TV3 PostgreSQL. TV1/TV3 resolve leave/remove authority, owner departure and existing history boundary. |
| GROUP messaging | Active-member fence and client codec | BLOCKED. Exact REST SEND response, subscription dispatch, shared sequence and cursor rollout need owner agreement. | TV2 and TV3. GROUP send/history/realtime NOT RUN. |
| PeopleDirectory | Opt-in backend and scoped picker | ACCEPTED for DTO/route comparison and backend acceptance. Android device integration NOT RUN. | TV1 picker. TV3 Groups HTTP. |
| Combined backend | Existing Auth, Contacts, DIRECT REST/WSS and C5 | PARTIAL. Regression scope includes current backend and isolated candidates. | TV3 regression. |

Source and evidence are published under the integration branch. Exact local and remote SHA are recorded in the evidence directory's `git-heads.txt`. Three pre-existing Auth fixture reports remain local and untracked.

- [Media transfer contract](TV3_MEDIA_CONTRACT_R1_FINAL.md) and [Media backend handoff](TV3_MEDIA_BACKEND_HANDOFF.md).
- [GROUP wire compatibility](TV3_GROUP_CHAT_WIRE_R1_FINAL.md) and [Groups backend handoff](TV3_GROUP_BACKEND_HANDOFF.md).
- [TV1 PeopleDirectory integration](TV3_TV1_PEOPLE_DIRECTORY_INTEGRATION.md) and [TV2 Android compatibility](TV3_TV2_ANDROID_COMPATIBILITY.md).
- [Exact test commands and evidence layout](TV3_POSTGRESQL_TEST_MATRIX.md).

## Verified test results

| Suite | PASS | FAIL | ERROR | SKIPPED | Exit |
| --- | ---: | ---: | ---: | ---: | ---: |
| Media | 6 | 0 | 0 | 0 | 0 |
| Rest | 14 | 0 | 0 | 0 | 0 |
| Groups | 20 | 0 | 0 | 0 | 0 |
| Contacts | 31 | 0 | 0 | 0 | 0 |
| Wss | 16 | 0 | 0 | 0 | 0 |
| Original | 4 | 0 | 0 | 0 | 0 |
| Verify | 278 | 0 | 0 | 0 | 0 |
| Verify-first | 277 | 0 | 1 | 0 | 1 |

Focused counts overlap the full verification. PostgreSQL 16.16, Java 21 and Maven 3.9.16 are recorded in the runtime evidence. All four original TV1 regression bodies remain byte-identical and pass.

The first full verify recorded one timeout in the existing WSS rate-limit close assertion. The focused suites passed, and the fresh-container rerun passed without weakening the assertion. Both full runs are included in the manifest.

The evidence directory is `test-artifacts/tv3-final-p0-completion-evidence/`. The executable built by successful verify has SHA-256 `c13047a99aee21b734123f8297cc7ed1c2e9262021660559747151f18207b3a1`. The candidate was exercised in the isolated HTTP test host. [Source SHA-256](SOURCE.sha256) · [Evidence SHA-256](EVIDENCE.sha256).

## December 10 checkpoint

Status **PARTIAL**. The [master tracker](TV3_MASTER_P0_EXECUTION_TRACKER.md) records owner gates and exact baseline pins. Both TV2 revisions still reject nonempty attachment lists. [Attachment SEND proposal and vectors](TV3_ATTACHMENT_SEND_R1_DECISIONS.md).

Media transfer at b763f04a2d8e75d9f209db0252a06115f9f953ef allows lower byte limits per type within the R1 ceilings of 8/16/32 MiB. Configure image-max-bytes, file-max-bytes and video-max-bytes under nexa.media.direct-candidate. Rollback uses the prior disposable JAR or removal of the overrides.

PostgreSQL 16.16 recorded Media 16 PASS and full Verify 310 PASS. Both exited 0 with zero failures, errors or skips. Candidate JAR SHA-256 is dfb1605bdcbf835a208094e195b03ac5b9733642e6e08a4a5f3a117e045efbbf.

Exact commands, logs, Surefire XML and the executable are in test-artifacts/tv3-master-p0-media-limits-01. [Source manifest](TV3_MASTER_P0_MEDIA_SOURCE.sha256) · [Evidence manifest](TV3_MASTER_P0_MEDIA_EVIDENCE.sha256) · [Staging and rollback](TV3_FINAL_P0_ACCEPTANCE_REPORT.md).

## Continuation checkpoint

The focused test source is 6dbdeb7ea7fdcc23e32baa67b90a7558c154ab7e. Maven 3.9.16 ran the fingerprint and linkage feasibility suites on Java 21 with disposable PostgreSQL 16.16 for the linkage fixture. Result 7 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0. The published JAR remains the prior b763f04 build. This slice changes test sources only.

The fixture verifies rollback of the inserted message, allocated sequence and first attachment update when a second upload is expired. A later transaction links both valid uploads and a distinct message cannot claim them again. The three published SHA-256 vectors pass. Attachment SEND runtime and owner approval remain pending.

The GROUP audit confirms existing coverage for period-bound history, reconnect, replay and retirement against SEND, enqueue and dispatch. Actual leave/remove/transfer routes await TV1 policy. PeopleDirectory coverage includes eligibility, blocks, owner-only invitation, concurrent invitation and acceptance, outsider isolation and retired session. Android A/B awaits a shared trusted origin. TV2 notification remains unconfirmed following the prior GitHub 403.

See test-artifacts/tv3-continuation-attachment-01 for the exact command, test logs and Surefire reports. [Source manifest](TV3_ATTACHMENT_CONTINUATION_SOURCE.sha256) · [Evidence manifest](TV3_ATTACHMENT_CONTINUATION_EVIDENCE.sha256).

## Verified handoff checkpoint

Focused source 9a5d82ad7b87c500c1f4702d7253a28eb6462590 produced 8 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0. Disposable PostgreSQL 16.16 confirmed a second transaction blocked while the first claimed the attachment. The losing message and sequence rolled back. The fixture uses distinct operation IDs and the existing test schema. Same-operation Media SEND, REST/WSS projection and owner acceptance remain blocked.

Both original JAR identities, the verified historical loopback files and the new test command, log, XML and manifests are bundled in test-artifacts/tv3-verified-handoff-01. [Runtime handoff and owner decisions](TV3_VERIFIED_RUNTIME_HANDOFF.md).
