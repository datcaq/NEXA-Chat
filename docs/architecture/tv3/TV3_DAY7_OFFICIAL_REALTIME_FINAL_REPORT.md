# TV3 Day 7 official realtime final report

## Executive summary

The combined backend integrates TV2 Wire R1 on the newer TV3 Day 8 owner source. The isolated Spring Boot host exercises real HTTPS/WSS, JWT, sessions, persistent relationship/history authorization and PostgreSQL. An Android-reachable, approved HTTPS origin and two independent devices remain external acceptance gates.

| Source | Verified revision |
| --- | --- |
| TV3 base | `b0d395bdb9c8c30210a7ab7465611a3b1fc903dc` |
| Day 7 recipient lineage | `ea35a1ca2d2565081bdb0c934b49b36fdd40e1eb` |
| TV2 transport and [Wire R1](../../TV2-D7-WEBSOCKET-WIRE-R1.md) | `e322c2b4dbb770cd83c9650b3d9ed00a16f352e2` |
| TV1 Contacts backend | `89b2a51d5e6446bac91e238f489e321db6cf2f9c` |
| TV1 Contacts Android | `ebd80fae32aa8682ca882a46d61b739e216a519c` |
| TV1 Device B setup | `d8ca865344d07b6ebf8cff2d16d356866bd15799` |

Branch `integration/tv3-day9-websocket-outbox-readiness`. Exact executable implementation SHA `99456395b5a502b816294b1d9eeacb0303b9e62b`. The final report commit and matching remote HEAD are pinned in `test-artifacts/day7-official-realtime/remote-head.txt`.

## Source and ownership

The diff contains the TV2 Spring WebSocket dependency, gateway, Wire R1, REST operation hooks and acceptance tests. TV3 adds typed limits, persistent recipient evidence, current-session generation replacement, disposable provisioning and integration tests. Spring Security retains the existing JWT and session authority. The exact TV1 backend/Android source and accepted regressions are preserved. [Published diff](https://github.com/datcaq/NEXA-Chat/compare/b0d395bdb9c8c30210a7ab7465611a3b1fc903dc...integration/tv3-day9-websocket-outbox-readiness).

- `DirectWebSocketGateway`, `DirectWssProperties`, `DirectRestOperations`, `DirectRestRuntimeConfiguration` and `DirectResponseAdmission` compose the owner gateway, resource limits and commit/ACK hooks.
- `DirectRealtimeRecipientAdmission` verifies persistent original-disclosure evidence and ACTIVE canonical recipient membership inside the existing C5 transaction. The WSS path uses `PersistentDirectRestPolicy.history` and `PostgresHistoryVisibility` for the current recipient, actor-specific revision and exact stored message within its visible interval and watermark.
- `GroupConfiguration` applies the existing sensitive 401/503 response treatment to realtime requests. The default-off authenticated upgrade returns the existing 404 envelope.
- The combined PostgreSQL harness exercises the real gateway and bounded queue. The expiry fixture uses two independent sessions for the same account so it still tests both send and receive expiry while successful reconnect on one session replaces that session's older generation.
- `run-day7-preintegration.ps1` exposes a focused WSS suite. `day7-android-fixtures.sql` provisions disposable A/B/C accounts and setup for post-OPEN history.

## Authorization and delivery

READY runs after trusted bearer authentication, the current session and persistent account eligibility checks, resource setup and UUID generation registration. Reconnect atomically replaces the same account/session registry entry. Old subscriptions lose their generation, and the stale queue is cleared. A new bearer session has its own connection.

Only WSS CREATED invokes live fanout. Recipient admission uses current HISTORY without an OPEN condition. The transport reserves capacity under C5, then publishes only after the transaction succeeds. Before handing off to the socket, it repeats session, history and message-specific authorization and checks current generation and subscription. Network writes are outside the database transaction. The last local decision is the revocation boundary. A sender ACK denial after commit can coexist with LIVE to an authorized recipient. Replay returns its admitted ACK and does not allocate a new row, sequence or LIVE frame.

Queue capacity covers both reserved and queued entries. Saturation closes the slow connection with 1013 and preserves the committed message for REST recovery. Related tests exercise disconnect, reconnect, exact retry and stale generation. Durable process-death recovery, a broker and a server outbox remain separate scope.

## H01–H06 handoff

| Item | Status and operator material |
| --- | --- |
| H01 source | Branch and executable commit above. Loopback test build is tied to the same source under Maven Verify. Android host build identifier remains BLOCKED. |
| H02 backend | Java 21, Spring Boot 3.5.16, PostgreSQL 16.16. Run the command below. Wire R1 uses UUID generations. See the focused WSS XML and C5/barrier log. |
| H03 connectivity | Test HTTPS and WSS bind to `127.0.0.1:<ephemeral TLS port>`. WSS route is `/realtime`. The harness explicitly trusts its disposable public certificate with SANs `127.0.0.1` and `localhost`. The public certificate details are in evidence. Android origin, WSS URL and approved CA chain are **BLOCKED**. There was no approved shared endpoint and ADB listed no devices. |
| H04 accounts | Use the disposable provisioning procedure below. A and B have independent credentials and must complete Contacts friendship before OPEN. C has no relationship or DIRECT policy with either. |
| H05 support | Use the existing authenticated logout flow to revoke one session. Compare the ACK/LIVE IDs and sequences with authenticated REST history and the read-only correlation query below. WSS/HTTP logs and actor-specific revocation evidence are linked through the evidence manifest. |
| H06 fixtures | TV1’s [Device B instructions](https://github.com/datcaq/NEXA-Chat/blob/d8ca865344d07b6ebf8cff2d16d356866bd15799/docs/TV1-DAY7-DEVICE-B.md) define isolated app IDs and Switch, Remote, Demo and RevocationRelay modes. Use the existing serial-specific relay if approved and available. The fixture credential exchange, relay endpoint and instrumented devices await TV1 and the environment owner. |

### Disposable provisioning and host configuration

1. Build the exact branch on an authorized test machine. Create a dedicated PostgreSQL 16.16 database named `nexa_day7_android_disposable`. Initialize only this fresh database with V1, the test-only DIRECT V2, the Auth candidate schema and the relationship candidate schema. Apply each SQL file with `psql -X -v ON_ERROR_STOP=1 -1 -f <file>` so the relationship schema’s local search path applies in one transaction.
2. Use backend-compatible `{bcrypt}` hashes for independently issued test credentials. Set `NEXA_DAY7_HASH_A`, `NEXA_DAY7_HASH_B` and `NEXA_DAY7_HASH_C` through the approved secret channel and apply `backend/scripts/day7-android-fixtures.sql` with `psql -X -v ON_ERROR_STOP=1 -f backend/scripts/day7-android-fixtures.sql` on that database. The script refuses another database name or an existing Auth population. Fixture phones end in 0151 (A), 0152 (B) and 0153 (C). B is discoverable. The script provisions no friendship, DIRECT grant or production credentials.
3. Use a trusted HTTPS certificate matching the approved host SAN, with runtime keystore material outside Git, and an HTTPS JWKS origin trusted by the JVM. Configure Auth through the existing issuer, signing key ID, PEM files and JWKS URI. Enable the isolated Auth, privacy, Contacts, DIRECT REST and DIRECT WSS candidate properties explicitly. Configure an external cursor key and key ID. Enable the persistent Groups candidates only if the Android run covers Groups. Preserve the disabled production defaults.
4. A searches B by E.164 and sends a request. B accepts. Both OPEN the canonical DIRECT pair using the authenticated REST API. Before sending any message, apply the same SQL script using `psql -X -v history=1 -v ON_ERROR_STOP=1 -f backend/scripts/day7-android-fixtures.sql` on the disposable database. It takes the existing pair fence and provisions the initial actor-specific visibility intervals. Fixture verification checks 3 accounts, 1 discoverable account, 2 disclosure policies, 0 pre-created friendships and repeatable creation of 2 history intervals.
5. For a shared lab run, explicitly configure the endpoint binding and firewall only after the network owner approves the origin and ports. Use the typed `nexa.messaging.direct-wss.*` settings, with the established defaults of 32 connections, queue 16, 8 subscriptions, 16 KiB frames, 8 inbound messages/s, 15 s heartbeat, 60 s idle and 5 s send timeout. Set a bounded JVM heap, small Hikari pool and rotating disposable logs on the provisioned host. Provision only the fixture users and deliver passwords privately. Only install the approved CA on disposable Android devices, using TV1’s debug opt-in. Keep normal hostname validation.
6. Reset by tearing down the isolated environment, discarding its disposable keys and recreating the fixture database. Never reset a shared database. For a Contacts Remote instrumentation case requiring a common test password, use a separately provisioned fresh fixture bank and follow TV1’s documented private fixture inputs.

Example correlation query for the isolated operator session, with a permitted conversation UUID supplied through psql’s `conversation_id` variable:

```sql
SELECT conversation_id, id AS message_id, client_message_id, sender_id,
       server_sequence, created_at
FROM public.direct_text_messages
WHERE conversation_id = :'conversation_id'::uuid
ORDER BY server_sequence;
```

## Verification

| Suite | PASS | FAIL | ERROR | SKIPPED | Exit |
| --- | ---: | ---: | ---: | ---: | ---: |
| Focused WSS/HTTPS/PostgreSQL | 16 | 0 | 0 | 0 | 0 |
| Original TV1 regressions (within Verify) | 4 | 0 | 0 | 0 | 0 |
| Maven Verify executions | 268 | 0 | 0 | 0 | 0 |
| Maven Verify unique scenarios | 239 | 0 | 0 | 0 | 0 |

The unique execution count removes inherited Contacts executions. The focused suite is not added to the full Maven aggregate. No Android device tests ran. A forced socket write failure was not independently injected.


```powershell
$expected = git rev-parse HEAD
./backend/scripts/run-day7-preintegration.ps1 -ExpectedHead $expected `
  -Suite Wss,Verify -EvidencePath 'D:/Nexa-Day7-Official-Evidence'
```

Evidence remains under `test-artifacts/day7-official-realtime/`. It contains Maven commands, exits, Surefire XML, focused WSS logs, verified public TLS certificate details, fixture SQL validation, PostgreSQL/C5 and source/evidence SHA-256 manifests. The first transport integration run exposed a same-session expiry fixture that relied on two live generations. A second focused run exposed a new test fixture missing the B-side grant required to subscribe. These runs are preserved with the final evidence.

## Acceptance and remaining ownership

| Gates | Status |
| --- | --- |
| G1–G4 | Integrated transport, UUID compatibility, persistent HISTORY and C5 enqueue/dequeue covered by combined tests. |
| G5–G8 | ACK/LIVE independence, bounded queue, retry, reauthorization and local PostgreSQL/WSS covered. Android wire/device acceptance remains separate. |
| G9 | Local trusted HTTPS/WSS PASS. Android-reachable trusted HTTPS origin BLOCKED on network/certificate approval and available devices. |
| G10 | Disposable A/B/C provisioning and history SQL PASS on isolated PostgreSQL. Device credentials have not been distributed. |
| G11 | H01/H02/H04/H05 provided. H03 and device/relay execution in H06 BLOCKED. |
| G12–G13 | Accepted backend regressions and Maven Verify PASS. TV2’s reported isolated counts and TV1’s reported independent privacy counts are upstream results, not added to these executions. |
| G14 | Implementation and report pushed. Exact remote verification is in the evidence bundle. |

TV3 needs an approved shared HTTPS origin and certificate, plus the network and machine scope. TV2 owns compatible realtime Android builds and Wire R1 client acceptance. TV1 owns device B/Auth/Contacts fixture acceptance. Production REST/WSS stay default-off. Flyway V1, shared schemas and historical baselines are preserved.
