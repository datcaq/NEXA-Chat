# TV3 Media backend handoff

Status: **PARTIAL**. Upload/download and cleanup infrastructure are executable in an isolated PostgreSQL candidate. Attachment SEND/HISTORY/LIVE integration is **BLOCKED**. Production retention activation and Android acceptance are **NOT ACCEPTED**. Use the final completion report for exact candidate commits and final test totals; the exploratory results below are not a substitute for tests against the published implementation HEAD.

## Implementation audit

| Feature | Actual source state | Remaining work / owner | Acceptance evidence |
| --- | --- | --- | --- |
| Streamed upload | Existing `DirectMediaR1` + `LocalMediaStaging`: bounded file staging, format/digest validation, current DIRECT grant checks, atomic PostgreSQL metadata/chunks | Production schema rollout decision, TV3 | Actual HTTP/PostgreSQL upload/replay/concurrency; local content/size/digest rejection |
| Storage failure | Binary and metadata share a PostgreSQL transaction; staging closes on failure | Production storage policy, TV3 | Cleanup synthetic metadata outage rolls back chunk deletion and retries |
| Temporary cleanup | New generated filenames, cross-process sidecar leases, explicit bounded abandoned cleanup | Approve staging retention before operator invocation | Active lease protected, old partial/orphan lease recovered, unrelated/recent files retained |
| Unlinked cleanup | New `DirectMediaMaintenance`, row locks, tombstone, linked/purged database constraint | Approve policy ID and duration before activation | PostgreSQL expiry, linked retention, concurrent linkage, rollback/retry tests |
| Reconciliation | New bounded checksum/chunk inspection; at most one 64-KiB payload in memory | Operator decides recovery of reported corruption | Missing/corrupt linked chunks detected without deletion |
| Download | Existing independent session/history/link/revision admission at each bounded chunk | Actual message creation/link writer remains blocked | Fixture-based HTTP download and actual interrupted transfer tests; no SEND claim |
| Message linkage | Existing DIRECT TEXT path rejects nonempty attachments | TV2: approved immutable attachment fingerprint + SEND/HISTORY/LIVE DTO; TV3: transactional writer after approval | **BLOCKED / NOT RUN** |
| Android | TV2 pinned transfer parser matches fields/headers | TV2 combined build and TV1 independent privacy acceptance | **NOT RUN** by TV3 |

## Isolated setup and requests

Keep all production flags absent/default-off. Disposable evaluation requires profile `direct-disposable-test`, the existing Auth/privacy/PostgreSQL candidate flags, `nexa.messaging.direct-rest.enabled=true`, `nexa.media.direct-candidate.enabled=true`, and an existing absolute operator-owned `nexa.media.direct-candidate.staging-directory`. The inherited fixture uses the JVM temp directory in tests. Never mount that directory as a public web root.

Apply shared V1, the test-local DIRECT V2 candidate, Auth/privacy fixture schemas, then `backend/src/test/resources/db/media-candidate/schema-candidate.sql` only in a new disposable database. The Media schema is test-local and does not allocate a production Flyway version. Existing candidate databases require the reviewed forward addition of `storage_purged_at`, its CHECK and cleanup index; do not rerun CREATE TABLE over existing data or reset a shared database.

After authenticating A/B and opening their DIRECT conversation under current authority, use the exact conversation and binding returned by OPEN. The following examples contain placeholders; bearer values belong only in ephemeral process memory.

```http
POST /api/v1/conversations/<conversationId>/attachments
Authorization: Bearer <current-session-token>
Content-Type: application/pdf
Idempotency-Key: <canonical-upload-operation-uuid>
X-Direct-Authority-Id: <current-open-binding-uuid>
X-Content-SHA256: <sha256-of-exact-request-bytes>
X-File-Name: test.pdf

<raw validated PDF bytes>
```

Repeat the exact operation and bytes to obtain the same attachment ID with `200`; change the digest/bytes/name under a currently authorized identical key to test conflict. A successful upload is UPLOADED and creates no message. There is no approved executable attachment SEND request; do not seed a fixture link and report it as message settlement.

For the explicitly marked linked fixture used in tests:

```http
GET /api/v1/conversations/<conversationId>/messages/<fixtureMessageId>/attachments/<attachmentId>
Authorization: Bearer <current-recipient-session-token>
Accept-Encoding: identity
```

HEAD uses identical admission. A Range request follows identical admission and currently returns the complete `200` object. Outsider C, retired session, missing linkage or an excluded HISTORY interval must not retrieve attachment data. To reproduce transfer revocation, pause after the first flushed 65,536-byte chunk, commit the tested revocation, resume, and assert no next chunk is delivered. Already-transmitted bytes cannot be recalled.

## Maintenance activation and recovery

No cleanup timer or route is registered. After explicit policy approval, an operator may configure the disposable maintenance bean with:

```properties
nexa.media.direct-candidate.enabled=true
nexa.media.direct-candidate.cleanup.enabled=true
nexa.media.direct-candidate.cleanup.approved-policy-id=<actual-approved-policy-record>
nexa.media.direct-candidate.cleanup.unlinked-retention=<approved-positive-ISO-8601-duration>
```

Invoke package-scoped `DirectMediaMaintenance.purgeExpiredUnlinked(batchSize)` through an operator harness; batch size is 1–100. The result reports uploads/chunks/bytes purged without identities or secrets. Persisted expiry and approved retention must both have elapsed. A linked record is excluded even after its old upload TTL. `storage_purged_at` retains the expired operation tombstone and a CHECK rejects later linkage. Deletion and the tombstone are one transaction, so failure requires retry rather than a compensating filesystem action. A future message-link writer must lock the same upload row and reject `storage_purged_at != null` before commit.

`inspect(afterAttachmentId,batchSize)` returns checked/inconsistent counts plus an internal continuation UUID. It checks chunk order/count/length and SHA-256 without modifying data. Keep that operator result private; it is not a public endpoint. Corruption requires owner investigation/recovery from an approved source, never automatic deletion of a message-linked attachment.

For staging, call `LocalMediaStaging.cleanupAbandoned(approvedPolicyId,approvedRetention,batchSize)` with batch size 1–1000. Old incomplete files and orphan lease sidecars are recovered; current lease holders are skipped across JVMs. The result counts examined/deleted/active/failed entries. Repeat failed cleanup later. Files generated by older staging code without the new prefix are preserved for explicit operator review.

## PostgreSQL correlation

Run only on the disposable fixture. Supply parameters using a database client; avoid embedding live secrets in logs.

```sql
SELECT id, conversation_id, owner_id, operation_id, message_id,
       mime_type, size_bytes, checksum, upload_expires_at, storage_purged_at
FROM media_candidate_uploads
WHERE conversation_id = :conversation_id AND owner_id = :actor_id;

SELECT attachment_id, count(*) AS chunks,
       sum(octet_length(payload)) AS stored_bytes
FROM media_candidate_chunks WHERE attachment_id = :attachment_id
GROUP BY attachment_id;

SELECT a.id, a.message_id, m.server_sequence
FROM media_candidate_uploads a
JOIN direct_text_messages m ON m.id = a.message_id
WHERE a.id = :attachment_id AND a.conversation_id = :conversation_id;

SELECT count(*) AS illegal_linked_purge
FROM media_candidate_uploads
WHERE message_id IS NOT NULL AND storage_purged_at IS NOT NULL;
```

The final query must return zero; the database constraint also prevents that state. Metadata/chunks queries are operator correlation, not authorization APIs.

## Verification and owner handoff

Exploratory isolated source-copy tests passed on Java 21, Maven 3.9.16 and PostgreSQL 16.16: `LocalMediaStagingTest` 8 PASS and `DirectMediaMaintenancePostgresTest` 5 PASS, with no failures/errors/skips. The initial sandbox dependency-resolution attempt failed before tests; escalation used the established Maven cache. Evidence is under `test-artifacts/tv3-media-agent-check/`; final exact-HEAD evidence belongs to the release evidence manifest.

Focused final command selection is `-Dtest=LocalMediaStagingTest,DirectMediaMaintenancePostgresTest,Day7FullE2ePostgresTest`. The full disposable harness supplies TLS/Auth fixture variables for the HTTP tests. Preserve failed runs, Surefire XML and exact command/head/database version. Final results are reported centrally after the candidate is committed.

TV2 decision request: approve the attachment identity/integrity fingerprint, SEND attachment representation, and exact linked HISTORY/LIVE DTO; the pinned client has only transfer metadata and no message extension. Recommendation: keep the existing transfer fields and agree an ordered immutable attachment descriptor before extending settlement. Security impact is replay identity, account/conversation binding and integrity; Android impact is SEND retry, ACK reconciliation and HISTORY/LIVE parsing.

TV1/TV3 decision request: supply explicit retention policy ID and approved unlinked/staging durations. Recommendation: retain default-off cleanup until those values are recorded; the inherited 24-hour disposable upload expiry is not a production retention decision. Linked data remains retained. Independent upload/download/security verification can continue while these decisions are pending.
