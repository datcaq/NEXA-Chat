# G14 correction and TV3 handoff

Baseline `2161e647c388b63ab5167330f9cce9800e3c80ef`. TV1 authorized the prospective cutoff in the execution brief. The prior G14 handoffs and their manifests remain available for the earlier runtime.

## H01–H05 prospective cutoff and period authority

The authenticated conversation lock serializes GROUP writers, invitation acceptance, retirement and current history. For an active period with a NULL cutoff, SEND or SUBSCRIBE first acquires the authoritative stream row lock and stores `last_sequence + 1` with a visibility revision increment. The migration trigger validates the same allocator value and inserts a cutoff audit row in that transaction. SEND or SUBSCRIBE starts a new transaction only after the cutoff commits and confirms the same period. History of that period starts at the inclusive cutoff, and its pagination watermark is a separate upper bound. A history read before initialization returns `409 HISTORY_UNAVAILABLE`. Temporary allocator or audit failure returns `503 AUTHORITY_UNAVAILABLE` and rolls back initialization.

New invitation periods obtain their own boundary under the existing allocator lock. Role transfer keeps the existing period and boundary. The OWNER can remove an ADMIN, an active ADMIN cannot remove another member, and an outsider receives concealed denial. Current authorization uses the persisted period, eligibility and authenticated session. Those checks also apply at LIVE enqueue and dispatch.

Apply `db/groups-candidate/g14-prospective-cutoff.sql` after membership periods, GROUP TEXT and current-send SQL in an isolated candidate. Preflight verifies stored sequences do not exceed the allocator. The migration changes the existing guard and creates an audit table without changing existing periods. Postflight should check each audited period has a cutoff of at least `audited_last_sequence + 1` and no historical sequence was rewritten. Contain an issue by disabling candidate GROUP messaging. Preserve the audit table and established boundaries for review before any forward remediation.

## Candidate GROUP REST for TV2 review

The existing disposable profile and explicit history/SEND flags govern route registration. SEND uses `nexa.messaging.group-send-candidate.enabled`. Resolve an authorized membership period through `GET /api/v1/groups/{group}/members/{self}/current-period` when the lifecycle candidate is enabled. Keep that exact period and operation ID with each pending operation. A newly joined period requires a new operation.

`POST /api/v1/groups/{group}/messages`

```json
{"membershipPeriodId":"55c0199d-c7af-4dfc-880d-cadfb6914aca","clientMessageId":"b7b77d25-40f9-433b-a377-e8f175480018","messageType":"TEXT","body":"Example"}
```

```json
{"messageId":"6f1cb395-101f-4fac-a86b-30d4230cc905","clientMessageId":"b7b77d25-40f9-433b-a377-e8f175480018","serverSequence":"23","persisted":true}
```

The server derives the actor from the authenticated principal. GROUP UUID is the canonical conversation ID. For TEXT the stored operation binds group, actor, period, client message ID and exact body. A fresh commit returns 201. Exact authorized replay returns 200 with the original ACK. Changed body under the same key returns 409 when the original operation is within scope. A stale period returns concealed 404. Fresh committed operations alone fan out LIVE, and response admission runs after commit.

`GET /api/v1/groups/{group}/messages?limit=50&cursor=...` returns items and nullable `nextCursor`. The existing [compatibility contract](TV3_G14_COMPATIBILITY_CONTRACT.md) records the item DTO, ordering and cursor bindings. Success and candidate errors carry `Cache-Control: no-store`.

| Condition | HTTP / candidate error | Recovery |
| --- | --- | --- |
| Legacy frontier pending initialization | 409 HISTORY_UNAVAILABLE | Wait for valid SEND or subscription admission, then reload. |
| Malformed, expired or stale cursor | 400 INVALID_CURSOR | Discard the cursor and restart from the first page. |
| Retired, ineligible, wrong period or unknown group | 404 NOT_FOUND | Discard the affected subscription or pending operation. Refresh current authorization before recovery. |
| Missing, revoked or expired authentication | 401 UNAUTHENTICATED | Refresh authentication as allowed by Auth. WSS follows existing session policy. |
| Actual authority outage | 503 AUTHORITY_UNAVAILABLE | Retry with backoff. A history failure has no page payload. |
| Changed operation body | 409 IDEMPOTENCY_CONFLICT | Resolve the pending operation before using a new operation ID. |

## H06 retirement and Android observation

The GROUP-only idle sweep revalidates bindings independently of DIRECT heartbeat. Its configurable delay is `nexa.messaging.group-candidate.idle-revalidation-seconds`, default 15 seconds and clamped to 1–30. The delay runs between scans and total scan time depends on active subscriptions and database latency. Invalid bindings release their subscription slots. Enqueue and dispatch remain independently fenced. The socket can still serve unrelated subscriptions.

Foreground and reconnect refresh use the existing HTTP subscription mechanism. A successful refresh replaces the binding and captures a new LIVE watermark. The client should reconcile authorized history after replacement to cover messages committed during the transition. No unsolicited frame currently guarantees that an idle Android client learns of retirement within a deadline. TV2 needs to agree to periodic refresh or review a push contract. Proposed event for review only is `subscription.closed` with `schemaVersion`, `connectionGeneration`, `subscriptionId`, `conversationId` and a concealed `NOT_FOUND` reason. Include the authoritative period only if TV2 and TV1 approve its disclosure. An older client can retain the existing refresh behavior. Upon an approved signal the client would drop the binding and pending operations for its period, discard the affected history cursor and resubscribe on reconnect only with current authorization.

The current Android WSS SEND payload has no period field. Reuse of a persisted old operation key is denied by its stored period. A first delivery of an unpersisted old WSS operation after rejoin cannot be distinguished from a new operation with the same payload. TV2 must approve a period-bound envelope or client recovery protocol. The REST candidate binds the period explicitly.

## Attachment scope

GROUP attachment SEND and download remain blocked pending the approved GROUP attachment wire and linkage contract from TV2. Existing DIRECT Media runs independently. Before activating GROUP media, require the persisted message and attachment linkage, current period visibility, and a fresh authority check at each download chunk. In-flight GROUP revocation remains unverified until an executable GROUP attachment path exists.

## Verified runtime evidence

- Exact executable source 909227a9330717569969697081ea33f896a2cfc4. All publication changes above this source are handoff and manifest documents.
- JAR SHA-256 7f19b9eb9eb2f0d66bd91a9a19765ddfb8426959d0544abaf1a12d77e3ddf891.
- Java 21, Maven 3.9.16 and PostgreSQL 16.16. Exact commands, sanitized logs, Surefire reports and JAR are under test-artifacts/tv3-g14-correction-01/. Source-manifest paths resolve against its tested-source folder.
- DIRECT HTTPS/WSS exact-JAR loopback and isolated cleanup passed. Mounted identity and TLS evidence are under test-artifacts/tv3-g14-correction-mounted-01/. GROUP HTTP/TLS WSS uses the disposable integration host.
- The prior cutoff slice 1c13f5f21a5afde8b694ab0778a3b07ea65bd201 has its own evidence under test-artifacts/tv3-g14-cutoff-01/.

[Source manifest](TV3_G14_CORRECTION_SOURCE_MANIFEST.sha256) · [Evidence manifest](TV3_G14_CORRECTION_EVIDENCE_MANIFEST.sha256) · [Mount manifest](TV3_G14_CORRECTION_MOUNT_MANIFEST.sha256) · [Reconstructed plan](TV3_G14_RECONSTRUCTED_SUCCESSOR_REGRESSION_PLAN.md)

- GroupWss — 16 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- Groups — 36 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- DirectWss — 19 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- Media — 20 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- Verify — 324 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.

- Cutoff slice Groups — 36 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- Cutoff slice GroupWss — 14 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- Cutoff slice Verify — 322 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
