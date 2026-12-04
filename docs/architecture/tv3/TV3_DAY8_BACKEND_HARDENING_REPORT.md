# TV3 Day 8 backend hardening

Base `integration/tv3-day7-final-realtime` at `ea35a1ca2d2565081bdb0c934b49b36fdd40e1eb`. Delivery branch `integration/tv3-day8-backend-hardening`. Tested implementation SHA `43ba64fa9d573c1792671283785ca6d83c410f93`. The final local and remote report commit is pinned in `test-artifacts/day8-backend-hardening/remote-head.txt`.

## D8-01 recipient admission

The adapter accepts a server-verified principal and an exact conversation and committed message ID. It takes the canonical pair lock, captures the committed watermark, reads persistent history with the session and eligibility fences, checks the existing OPEN authorization, and confirms the canonical sender, active membership and atomic original-disclosure evidence. It offers only the admitted projection to a bounded, nonblocking port under the transaction. Dispatch reuses the path with the original account, session, generation, watermark and history revision. The adapter reconstructs the handoff payload from PostgreSQL. JWT expiry is exercised by the existing handshake unit tests.

| Invariant | Day 8 evidence | Verdict scope |
| --- | --- | --- |
| 1. Commit before admission | Active caller transaction is denied. Real HTTP CREATED and persisted message/disclosure precede the enqueue call. | PASS adapter |
| 2. Trusted recipient | Test caller comes from the real JWT decoder and authenticated login. | PASS adapter |
| 3. Account, session and generation | The dispatch entry binds these identifiers. The test queue checks all three atomically before offering. | PASS test seam. TV2 transport BLOCKED. |
| 4–5. Fresh authorization | Recheck blocks stale history revisions and revocation while a request waits under C5. | PASS adapter |
| 6. Conversation, interval and watermark | Wrong or absent message, wrong conversation, hidden interval and watermark mismatches are exercised. | PASS adapter |
| 7. Authority outage | Missing persistent history table yields UNAVAILABLE with no handoff. | PASS adapter |
| 8–10. Sender response independence | Actual sender admission changes from ALLOWED to DENIED after logout. A still-authorized B receives the committed event in the test queue. | PASS adapter. Wire ACK BLOCKED. |
| 11. Replay | REST replay preserves message ID, row and sequence. A repeated offer is suppressed in the test queue. | PASS persistence and test seam. Production rebroadcast BLOCKED. |
| 12. C5 at enqueue and dispatch | PostgreSQL proves the enqueue or dispatch waits for the pair lock. The test handoff runs only after fresh checks. | PASS adapter. Actual transport drain BLOCKED. |

## D8-02 purpose mapping

| Purpose | Current call site and actor | Timing and inputs | Verification |
| --- | --- | --- | --- |
| HISTORY | REST `DirectRestOperations.history → PersistentDirectRestPolicy.history → PostgresHistoryVisibility.read`. Realtime adapter also calls `PostgresHistoryVisibility.read` directly as recipient. | Existing conversation and current session. Actor-specific revision and bounded persisted intervals. Protected event sequence must be within the pinned committed watermark. | Authorized and denied recipient, wrong target, revoked session, block, storage unavailable, interval and watermark checks. |
| OPEN | `DirectRestOperations.open → PersistentDirectRestPolicy` checks the initiating actor before opening or reusing the conversation. The existing TV3 realtime candidate separately checks OPEN as recipient. | Current relationship eligibility, open permission and metadata visibility. OPEN does not read history intervals. | In the same real A/B case, REST HISTORY remains visible while recipient OPEN is denied. Current candidate OPEN semantics preserved. |
| `DirectRestOperations.admitLive` | No declaration or call site at the verified repository baseline. | TV2 final integration point and DTO still pending. | BLOCKED on exact TV2 transport source and Wire R1. |

Contacts and Groups continue using their existing purposes and owner source. The dispatch port supports a local nonblocking handoff. Socket write, actual transport queue cleanup, reconnect, and post-handoff revocation behavior require TV2 integration and a separately verified E2E run.

## D8-03 to D8-07 executable scenarios

The real Spring Boot fixture sends HTTP through the resource server to the existing DIRECT operations on disposable PostgreSQL 16.16. Bounded queue and generation state belong to the integration-test seam. Each result below describes the boundary tested.

| Scenario | Test method | Expected and observed |
| --- | --- | --- |
| A. A/B delivery and history | `day8RestCommitQueueFullAndReplayKeepDurableHistory` | Committed IDs and message body match REST history. Reply is admitted to A independently. |
| B. Sender final admission denied | `day8SenderAdmissionDenialAfterCommitDoesNotGateRecipient` | Sender DENIED after real logout. B still admits the committed ID. No wire ACK is manufactured. |
| C. Recipient revoke | `recipientAdmissionFailsClosedOnBlockEligibilityOrUnavailableAuthority` | Block and eligibility changes deny enqueue. PostgreSQL shows lock contention. |
| D. Recipient logout | `recipientAdmissionSerializesWithLogoutAndDoesNotDependOnSenderSession` | Recipient logout wins before enqueue. One committed message remains. |
| E. Stale generation | `day8ReconnectDuringEnqueueAndRevocationBeforeDispatchFailClosed` | Reconnect while enqueue is waiting, generation replacement while dispatch is waiting, account/session replacement, and logout prevent the old connection handing off data. |
| F. Queue full | `day8RestCommitQueueFullAndReplayKeepDurableHistory` | Capacity remains one. Another recipient can receive. Full queue does not alter persisted rows, ordering or recovery. |
| G. Replay and duplicate offer | `day8RestCommitQueueFullAndReplayKeepDurableHistory` | HTTP replay has the same message ID, watermark and row count. Repeated local offer is rejected. |
| H. Authority unavailable | `recipientAdmissionFailsClosedOnBlockEligibilityOrUnavailableAuthority`, `day8ReconnectDuringEnqueueAndRevocationBeforeDispatchFailClosed` | UNAVAILABLE at enqueue and dispatch, with no protected handoff. |
| I. Revocation after enqueue | `day8ReconnectDuringEnqueueAndRevocationBeforeDispatchFailClosed` | Queued event is denied after block takes effect. A stale history revision is denied even if the event's sequence remains visible. |
| HISTORY and OPEN distinction | `day8HistoryDoesNotImplyOpenAndWrongConversationIsDenied` | HISTORY still returns the message after OPEN is denied. Another conversation cannot admit it. |

TV2 still owns queue concurrency under its runtime, wire ACK and replay/rebroadcast behavior. The local seam establishes duplicate suppression only in one test connection generation. No transport delivery guarantee is inferred.

## D8-06 feature flags

| Feature | Default | Test profile | Production profile | Verdict |
| --- | --- | --- | --- | --- |
| DIRECT REST | Absent and false leave controller and operations absent. | Explicit REST, Auth and persistent privacy flags plus cursor key. | No production opt-in is declared. | PASS unit and HTTP. |
| WSS host guard | Absent and false leave the guard absent. | Explicit host flag registers `/realtime` guard. Authenticated HTTP with the default configuration returns 404 at that path. | No production opt-in is declared. | PASS guard. The generic 500 mapping for missing routes was corrected to 404. Wire handshake response BLOCKED. |
| Recipient admission | Requires both host and persistent privacy flags. | Both true in real test fixture. Host-only case has no recipient bean. | No production opt-in is declared. | PASS. |
| Groups | Existing Groups HTTP routes are registered. Persistent directory and relationship invitation behavior are opt-in. | Combined tests opt into candidate directory and invitations where required. | No automatic candidate activation. | PASS scope audit and regression. |
| Cursor | The REST runtime gate controls creation. Enabled runtime requires explicit key and key ID. | Fixture key and prior-key tests are isolated. | No cursor key is configured by default. | PASS. |
| Queue and WSS transport | No production transport source is registered. | Test-only bounded seam. | No activation configured. | BLOCKED on TV2. |

## D8-08 and D8-09 verification

| Suite | PASS | FAIL | ERROR | SKIPPED | Exit |
| --- | ---: | ---: | ---: | ---: | ---: |
| Feature flags and host unit | 6 | 0 | 0 | 0 | 0 |
| Combined REST and recipient focused | 10 | 0 | 0 | 0 | 0 |
| Combined HTTP focused (final source) | 13 | 0 | 0 | 0 | 0 |
| Day 8 adapter methods (subset of focused) | 4 | 0 | 0 | 0 | 0 |
| Day 8 PostgreSQL C5 races (within focused) | 3 | 0 | 0 | 0 | 0 |
| Original TV1 regressions (during Verify) | 4 | 0 | 0 | 0 | 0 |
| Maven Verify executions | 235 | 0 | 0 | 0 | 0 |
| Maven Verify unique scenarios | 222 | 0 | 0 | 0 | 0 |

Maven and Surefire totals agree. The unique count removes inherited Contacts fixture executions. The initial focused run exposed a fixture that provisioned the original-disclosure permission before its row existed. The corrected fixture seeds the disclosure row first. The first Verify found a 500 on the disabled route due to the generic exception handler. The final source maps missing resources to 404 and includes the HTTP regression.


The focused runner and Maven Verify use Java 21 and disposable PostgreSQL 16.16. Evidence under `test-artifacts/day8-backend-hardening/` contains commands, exit codes, Maven logs, Surefire XML and `pg_blocking_pids` evidence. Source checksums are in [TV3_DAY8_SOURCE.sha256](TV3_DAY8_SOURCE.sha256). The four original TV1 regression methods, Flyway V1, existing Auth/C5 semantics, TV2 REST and R08 default DENY are preserved.

From the clean delivery branch:

```powershell
$head = git rev-parse HEAD
./backend/scripts/run-day7-preintegration.ps1 -ExpectedHead $head `
  -EvidencePath 'D:/Nexa-Day8-Evidence' -Suite Rest,Http,Verify
```

## Acceptance gates

| Gate | Tested scope |
| --- | --- |
| G1 | PASS recipient adapter. Production generation/queue integration BLOCKED. |
| G2 | PASS existing HISTORY/OPEN behavior. The named TV2 admitLive hook is BLOCKED. |
| G3 | PASS bounded queue seam and persisted recovery. |
| G4 | PASS stale generation and session on the seam, including the two C5 races. |
| G5 | PASS persistence and local duplicate suppression. Production wire rebroadcast BLOCKED. |
| G6 | PASS default-off regression for REST, host guard and recipient bean. |
| G7 | PASS HTTP → PostgreSQL → recipient → test seam. Production WebSocket E2E BLOCKED. |
| G8 | PASS original TV1 regression preservation. |
| G9 | PASS accepted DIRECT, Auth, Groups and Contacts regression preservation. |
| G10 | PASS Maven Verify with zero unexplained skips. |

Implementation files are `DirectRealtimeRecipientAdmission.java`, `GroupErrors.java`, `Day7FullE2ePostgresTest.java`, `Day8FeatureFlagTest.java`, `CombinedPersistentBackendPostgresTest.java` and `run-day7-preintegration.ps1`.

## Remaining gates

The TV3 adapter, test seam and verified profile coverage are independently testable. Actual connection lifecycle, production queue overflow and dispatch, WSS ACK, reconnect and wire E2E remain **BLOCKED** until TV2 publishes exact transport SHA, Wire R1 and the integration API. TV1 owns final recipient policy review and device acceptance. Production flags remain off. No shared database was used.
