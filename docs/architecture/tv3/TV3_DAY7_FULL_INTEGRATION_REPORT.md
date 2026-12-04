# TV3 Day 7 full integration

## Baselines and owner sources

| Evidence | Exact revision or scope |
| --- | --- |
| TV3 Day 7 base | `4b8c994f3a97d52e7eed7dfa8ac6d654383aa5ff` on `integration/tv3-day7-groups` |
| TV1 Contacts backend | `89b2a51d5e6446bac91e238f489e321db6cf2f9c`. Its four backend files and HTTP test are integrated unchanged. |
| TV1 Android Contacts | `ebd80fae32aa8682ca882a46d61b739e216a519c`. Android remains owned by TV1. Two Contacts wire unit tests passed from this exact revision. Device-level HTTP acceptance was outside that unit run. |
| D4-15 regression source | `52e9030aa503e93d041fea140b311378641d8634`, the immediate parent of the TV1 backend handoff. Cursor runtime and strengthened acceptance assertions are carried into this isolated branch. [D4-15 remains a candidate.](https://github.com/datcaq/NEXA-Chat/pull/36) |
| TV2 latest discovered runtime candidate | `e16005c32d03f3b51b2ddf8eb8750503bfecfc25` from the DIRECT REST integration branch. The existing combined backend retains its DIRECT implementation. |
| TV2 WebSocket | No transport source revision, source manifest or final JSON wire document was found in fetched GitHub branches or matching PRs. The supplied `c2cec3a981dfc2aedfb18faa57ff08ab7727a4d0` tree contains a Day 1 contract handoff. |

Delivery branch `integration/tv3-day7-full-e2e`. Exact tested implementation HEAD `ba29b8d103ba911c83b21b440f0b3bc3ee71858a`. The [final branch HEAD](https://github.com/datcaq/NEXA-Chat/tree/integration/tv3-day7-full-e2e) includes this report, and its exact local/remote SHA is pinned in `remote-head.txt`. The existing pre-integration checkout and artifacts were retained. The combined HTTP fixtures and runner were transferred into the new worktree.

## Changes

| Files | Purpose |
| --- | --- |
| `privacy/ContactsCandidate.java`, `ContactsController.java`, `ContactsFailure.java`, `ContactsService.java`, `ContactsHttpPostgresTest.java` | Import TV1 owner implementation, transport and PostgreSQL acceptance at its published SHA. |
| `groups/GroupController.java`, `GroupDirectory.java`, `GroupService.java`, `InvitationRepository.java` | Carry the trusted JWT session into invitation writes. Lock the group and invitation before relationship checks. Preserve the existing HTTP wire. |
| `GroupServiceTest.java` | Updates mocks for the invitee-scoped lookup, group lock and session-aware directory. Existing authorization assertions are preserved. |
| `privacy/PersistentRelationshipConfiguration.java`, `PostgresGroupDirectory.java`, `RelationshipAuthority.java`, `FencedRelationshipAuthority.java`, `PostgresRelationshipReader.java` | Compose Groups with the existing persistent authority, acquire batch pair locks, lock the current session and sorted eligibility rows, and separately recheck the invitation at acceptance. |
| `messaging/DirectRestRuntimeConfiguration.java`, `DirectRestCursorTest.java`, `CombinedPersistentBackendPostgresTest.java` | Bring RC01–RC05 checks forward and retain the pre-integration HTTP and V1 fixtures. |
| `messaging/DirectRealtimeHostConfiguration.java`, `DirectRealtimeHostConfigurationTest.java` | Prepare an opt-in host boundary on `/realtime` using the existing resource-server principal. |
| `Day7FullE2ePostgresTest.java`, `backend/src/test/resources/day7-preintegration/verify-group-state.sql`, `backend/scripts/run-day7-preintegration.ps1` | Run combined A/B/C REST, race and database verification on disposable PostgreSQL 16.16. |

## REST and persistence verification

| Area | Exercised behavior |
| --- | --- |
| Contacts/Friend | Authenticated A discovers B by E.164 only when B enables discovery. A retries the same operation ID and B alone can see and accept the request. Both friends lists agree. TV1 tests also exercise reject, both block directions, eligibility changes and an authority outage. |
| Groups invitation | A creates a group and invites B. Duplicate invite returns 409. Outsider C cannot invite or resolve. B's pending invitation grants no group reads. Both block directions or eligibility revocation prevent acceptance, and a persistent authority outage returns 503 and leaves the invitation unchanged. Concurrent acceptance produces one 200, one 409 and exactly one new membership. |
| Groups ACL and rejection | A and B read the same roster as OWNER and MEMBER after acceptance. B cannot invite as MEMBER. C receives concealed 404. Reject records a terminal invitation state and leaves the roster unchanged. |
| DIRECT REST | A/B friendship is established by the real Contacts API. Tests provision DIRECT disclosure and history visibility using existing persistence writers, then open/get/list, send and reply, recover history, and verify retry persists two messages total. C's history response is concealed. A logout invalidates A's bearer while B retains access. |
| C5 and regression | PostgreSQL `pg_blocking_pids` records acceptance waiting for the original relationship block transaction and for an independent pair lock while HTTP logout commits. Existing DIRECT send/logout, requested-grant retirement, A10/A13/A16, R08, cursor overlap and HTTP security regressions run in Maven Verify. |

Group invitation eligibility in this candidate requires both accounts eligible and unblocked, active friendship or consent in the inviter-to-invitee direction, and the original invitee's discoverability. Acceptance authenticates the invitee and rechecks the original direction. Single-direction discovery alone does not authorize an invitation. The original inviter's discoverability is independent. The candidate is off unless `nexa.groups.relationship-invitations-candidate.enabled=true` is set alongside the existing candidate directory.

Remove member, leave, transfer ownership, owner succession, invitation expiry and revocation remain open under [GROUP-01 Phase 2A](../../group-01/PHASE2A_MEMBERSHIP_POLICY.md). V1 has existing `LEFT`, `REMOVED` and `CANCELLED` states but this integration adds no new transitions, migrations or wire endpoints. Duplicate invitations and concurrent acceptance use the accepted HTTP routes and database constraints.

## Test results

**DAY 7 REST PASS / REALTIME PENDING**

| Suite | PASS | FAIL | ERROR | SKIPPED | Exit |
| --- | ---: | ---: | ---: | ---: | ---: |
| Full Maven Verify (executions) | 226 | 0 | 0 | 0 | 0 |
| Full Maven Verify (unique scenarios) | 213 | 0 | 0 | 0 | 0 |
| Combined A/B/C REST (focused) | 3 | 0 | 0 | 0 | 0 |
| Contacts HTTP owner cases (during Verify) | 2 | 0 | 0 | 0 | 0 |
| Combined HTTP baseline and pre-integration (during Verify) | 13 | 0 | 0 | 0 | 0 |
| Groups PostgreSQL (during Verify) | 20 | 0 | 0 | 0 | 0 |
| TV1 original regressions (during Verify) | 4 | 0 | 0 | 0 | 0 |
| Cursor (during Verify) | 5 | 0 | 0 | 0 | 0 |
| WSS host guard (focused) | 3 | 0 | 0 | 0 | 0 |
| Android Contacts wire (focused) | 2 | 0 | 0 | 0 | 0 |

Maven and Surefire totals agree. The unique scenario count removes 13 inherited executions shared by the Contacts and combined HTTP classes. Focused runs are not added to the Maven aggregate.

## Realtime host

| Area | Status |
| --- | --- |
| Trusted WSS handshake preparation | Host tests cover default-off registration, `/realtime`, TLS, rejecting query parameters and expired or unverified bearer principals. The guard runs after Spring Security and passes only the verified caller to the handler. |
| WebSocket transport | Pending TV2 exact source and approved wire. No upgrade handler, READY or subscription runtime is delivered here. |
| ACK, per-recipient enqueue, connection generation and revocation | Pending TV2 transport with TV3 integration. A sender ACK decision does not authorize recipient enqueue. The recipient requires its own current pair, session and authorization under C5. |
| WS08 | Single-host best-effort realtime with authoritative REST history recovery is the Day 7 design. Events can be lost during disconnect or restart. Replay and durable outbox delivery remain outside this demo. |

## Environment and reproduction

The Windows C drive had free space again. WSL and Docker Desktop were stopped, so Docker was started and the engine reported 29.4.3 with no active containers at inspection. The runner uses an evidence directory on D for temporary JVM files, generated TLS material, and logs. It verifies PostgreSQL 16.16 before running disposable test hosts and cleans up its own runtime files and database container.

From a clean checkout on Java 21 with Docker and Maven available:

```powershell
$expected = git rev-parse HEAD
./backend/scripts/run-day7-preintegration.ps1 -ExpectedHead $expected `
  -EvidencePath 'D:/Nexa-Day7-Evidence' -Suite Rest,Contacts,Groups,Original,Cursor,Host,Verify
```

Use a new evidence directory. The runner supports `-Maven` and optional `-Offline` with populated caches. `Rest` runs the integrated A/B/C scenario on one combined Spring Boot host and one PostgreSQL database. JUnit starts and stops the demo host. `Verify` runs `mvn.cmd -B -f backend/pom.xml clean verify` and saves Surefire XML and console output.

Artifacts include `contacts/Demo.log`, `final/Rest.log`, `final/Verify.log`, Surefire XML, PostgreSQL lock evidence, `SOURCE.sha256`, `EVIDENCE.sha256` and `remote-head.txt`. No production activation or shared migration is part of the integration.

## Remaining owners

- **TV2** owns WebSocket wire, connection lifecycle, send/ACK and Android realtime delivery. TV3 must wire recipient authorization and test bidirectional WSS, revocation and REST reconciliation when the exact source arrives.
- **TV1/TV3** review the directional Groups invitation candidate and future membership lifecycle. TV1 owns Android Contacts device-level acceptance.
- **TV3** owns the combined disposable demo and regression evidence. Production rollout, durable delivery and shared migrations require their own approval and verification.
