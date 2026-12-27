# TV3 → TV2 independent review evidence handoff

Review target: `integration/tv3-full-p0-completion` at publication HEAD `6929a82b62b8bde91c9437ba1219269eda3a3d85`.

The backend implementation exercised by the recorded disposable run is the exact archived backend HEAD `d2ed57b8f5e73259093378c9e0621576d2f1cfc9`. The commits between that tested backend snapshot and publication HEAD contain reports, evidence and manifests only; no backend source changed. This distinction is recorded so TV2 can reproduce the test provenance without treating publication metadata as a second runtime test.

The candidate remains **PARTIAL**. This handoff separates executable behavior and passing evidence from proposed contracts and blocked owner decisions. It does not claim Media or GROUP P0 completion, Android acceptance, production migration approval, or TV2 contract acceptance.

## Evidence package

| Item | Location / command | Status |
| --- | --- | --- |
| Source diff | `git diff --name-status 5e66f4be6ff3c8806e22ceffe104c9fb3db49e53..6929a82b62b8bde91c9437ba1219269eda3a3d85 -- backend` | Available; owner source and Flyway V1 unchanged |
| Source manifest | [`SOURCE.sha256`](https://github.com/datcaq/NEXA-Chat/blob/6929a82b62b8bde91c9437ba1219269eda3a3d85/SOURCE.sha256) and [`evidence/.../SOURCE.sha256`](https://github.com/datcaq/NEXA-Chat/blob/6929a82b62b8bde91c9437ba1219269eda3a3d85/evidence/tv3-full-p0-final-11/SOURCE.sha256) | Available |
| Evidence manifest | [`EVIDENCE.sha256`](https://github.com/datcaq/NEXA-Chat/blob/6929a82b62b8bde91c9437ba1219269eda3a3d85/EVIDENCE.sha256) and [`evidence/.../EVIDENCE.sha256`](https://github.com/datcaq/NEXA-Chat/blob/6929a82b62b8bde91c9437ba1219269eda3a3d85/evidence/tv3-full-p0-final-11/EVIDENCE.sha256) | Available; excludes the manifest itself to avoid a circular hash |
| Test matrix/counts | [`TV3_POSTGRESQL_TEST_MATRIX.md`](TV3_POSTGRESQL_TEST_MATRIX.md), [`test-totals.csv`](https://github.com/datcaq/NEXA-Chat/blob/6929a82b62b8bde91c9437ba1219269eda3a3d85/evidence/tv3-full-p0-final-11/test-totals.csv) | 309/309 PASS, 0 fail/error/skipped |
| Focused logs/XML | [`evidence/tv3-full-p0-final-11`](https://github.com/datcaq/NEXA-Chat/tree/6929a82b62b8bde91c9437ba1219269eda3a3d85/evidence/tv3-full-p0-final-11) | Sanitized Maven logs and Surefire XML |
| Runtime | [`runtime-versions.txt`](https://github.com/datcaq/NEXA-Chat/blob/6929a82b62b8bde91c9437ba1219269eda3a3d85/evidence/tv3-full-p0-final-11/runtime-versions.txt), [`postgresql-image.txt`](https://github.com/datcaq/NEXA-Chat/blob/6929a82b62b8bde91c9437ba1219269eda3a3d85/evidence/tv3-full-p0-final-11/postgresql-image.txt) | Java 21, Maven 3.9.16, PostgreSQL 16.16 |
| Exact commands | `Media.command`, `Groups.command`, `Wss.command`, `Verify.command` in the evidence directory | Available |

The evidence runner archived the committed backend into an isolated directory, used a uniquely named loopback-only PostgreSQL container and ephemeral TLS material, sanitized logs, and removed only its own runtime artifacts. Pre-existing untracked reports/build artifacts were preserved.

## Media

### Executable transfer contract and DTO

The current executable transfer route is `POST /api/v1/conversations/{conversationId}/attachments` in [`DirectMediaController.java`](../../backend/src/main/java/com/nexa/chat/backend/messaging/DirectMediaController.java). The immutable transfer metadata record is `Metadata` in [`DirectMediaR1.java:61`](https://github.com/datcaq/NEXA-Chat/blob/d2ed57b8f5e73259093378c9e0621576d2f1cfc9/backend/src/main/java/com/nexa/chat/backend/messaging/DirectMediaR1.java#L61). Its fields are:

```text
attachmentId, conversationId, messageId, mediaType, mimeType,
originalFileName, sizeBytes, checksum, uploadState, createdAt, expiresAt
```

The current transfer request uses raw bytes and these headers: `Content-Type`, canonical UUID `Idempotency-Key`, canonical UUID `X-Direct-Authority-Id`, lowercase 64-hex `X-Content-SHA256`, and `X-File-Name`. The response is `201` for a new upload or `200` for an exact authorized replay. A successful transfer has `messageId: null`, `uploadState: "UPLOADED"`, and does not create a message or message sequence.

Executable transfer behavior and limits are specified in [`TV3_MEDIA_CONTRACT_FINAL.md`](TV3_MEDIA_CONTRACT_FINAL.md) and [`TV3_MEDIA_BACKEND_HANDOFF.md`](TV3_MEDIA_BACKEND_HANDOFF.md). The real HTTP/PostgreSQL cases are in [`Day7FullE2ePostgresTest.java`](../../backend/src/test/java/com/nexa/chat/backend/messaging/Day7FullE2ePostgresTest.java), especially `directMediaHttpUploadReplaysAndDownloadUsesCurrentMessageVisibility`, `mediaHttpRejectsInvalidBodiesAndNeverDisclosesThroughRangeOrHead`, and `mediaActualHttpTransferStopsOnLogoutBlockRetirementAndAuthorityFailure`.

### Fingerprint and attachment SEND boundary

**BLOCKED / NOT RUN:** the approved immutable message attachment fingerprint does not exist in the pinned TV2 source. The current TV2 `DirectTextMapper` rejects a nonempty `attachmentIds` list, and the current TV3 `DirectRestContracts` parser accepts only an empty attachment list before creating a TEXT request ([`DirectRestContracts.java:30-50`](https://github.com/datcaq/NEXA-Chat/blob/d2ed57b8f5e73259093378c9e0621576d2f1cfc9/backend/src/main/java/com/nexa/chat/backend/messaging/DirectRestContracts.java#L30)). Therefore TV3 does not invent:

- an attachment-only SEND request or response;
- an immutable message fingerprint;
- attachment ordering/reference fields in ACK, HISTORY or LIVE;
- attachment message retry vectors;
- a message/attachment atomic link writer.

The upload checksum and idempotency operation are **transfer** integrity/identity fields, not the missing message fingerprint. The available transfer test vectors cover concurrent same-key retry, exact replay, SHA mismatch, invalid MIME/content, oversize input, unauthorized/cross-account admission, storage failure rollback and in-flight logout/block/retirement/authority-outage revocation. They do not prove attachment SEND settlement.

The current TEXT DTOs are in [`DirectRestContracts.java:122-145`](https://github.com/datcaq/NEXA-Chat/blob/d2ed57b8f5e73259093378c9e0621576d2f1cfc9/backend/src/main/java/com/nexa/chat/backend/messaging/DirectRestContracts.java#L122): `TextMessage`, `Acknowledgement`, and `SendResult`. They contain no approved attachment metadata extension. The only fixture linkage used by media download tests is deliberately seeded test data; it is not a production SEND implementation and must not be interpreted as one.

### Retention, expiry and cleanup

**EXECUTABLE / PASS in disposable scope:** [`DirectMediaMaintenance.java`](../../backend/src/main/java/com/nexa/chat/backend/messaging/DirectMediaMaintenance.java) provides bounded operator-invoked cleanup, tombstone retention, linked-record protection, retry/rollback and checksum reconciliation. The schema is [`schema-candidate.sql`](../../backend/src/test/resources/db/media-candidate/schema-candidate.sql), including `storage_purged_at`, the linked-record check and the unlinked-expiry index. Focused XML is [`DirectMediaMaintenancePostgresTest.xml`](https://github.com/datcaq/NEXA-Chat/blob/6929a82b62b8bde91c9437ba1219269eda3a3d85/evidence/tv3-full-p0-final-11/Media-xml/TEST-com.nexa.chat.backend.messaging.DirectMediaMaintenancePostgresTest.xml) with 5/5 PASS.

**BLOCKED for production activation:** the inherited disposable upload expiry is 24 hours. No approved production staging/unlinked retention duration or policy identifier has been supplied. No timer or public cleanup route is registered.

## GROUP

### Internal executable operation

`GroupCandidateOperations` is the executable disposable PostgreSQL candidate at [`GroupCandidateOperations.java`](../../backend/src/main/java/com/nexa/chat/backend/groups/GroupCandidateOperations.java):

- `send(caller, conversationId, clientMessageId, body)` commits an immutable TEXT row and sequence;
- exact same-period replay returns the same message without allocating another sequence;
- `history(caller, conversationId, limit, cursor)` returns an internal page;
- `subscribe` and `requireDelivery` perform current membership/session/period admission;
- `Message` and `Membership` records are defined at [lines 33-36](https://github.com/datcaq/NEXA-Chat/blob/d2ed57b8f5e73259093378c9e0621576d2f1cfc9/backend/src/main/java/com/nexa/chat/backend/groups/GroupCandidateOperations.java#L33).

The database schema is [`membership-periods.sql`](../../backend/src/test/resources/db/groups-candidate/membership-periods.sql) followed by [`group-text.sql`](../../backend/src/test/resources/db/groups-candidate/group-text.sql). It contains the GROUP stream, one active period index, period boundary/revision guards, sender-period composite foreign key, immutable message trigger, unique operation key and unique conversation sequence.

The focused PostgreSQL source is [`GroupCandidateOperationsPostgresTest.java`](../../backend/src/test/java/com/nexa/chat/backend/messaging/GroupCandidateOperationsPostgresTest.java). Its XML is [`GroupCandidateOperationsPostgresTest.xml`](https://github.com/datcaq/NEXA-Chat/blob/6929a82b62b8bde91c9437ba1219269eda3a3d85/evidence/tv3-full-p0-final-11/Groups-xml/TEST-com.nexa.chat.backend.messaging.GroupCandidateOperationsPostgresTest.xml): 12/12 PASS. Covered vectors include concurrent replay, payload conflict, cursor binding/tamper/revision, account eligibility epoch fencing, rejoin period isolation, sender/recipient revocation, lock timeout, insert rollback, cross-account FK rejection, NUL rejection and legacy NULL-boundary fail-closed behavior.

### GROUP REST boundary

**BLOCKED / NOT RUN:** no public GROUP REST SEND or HISTORY route is registered in this candidate. Consequently there is no executable REST request/response DTO to hand to TV2. The internal `Page` is not a public HTTP contract. TV2 must approve status/body, ordering and cursor semantics before route exposure.

### Shared WSS proposal and evidence

The existing `/realtime` transport is extended only behind disposable opt-in flags in [`DirectWebSocketGateway.java`](../../backend/src/main/java/com/nexa/chat/backend/messaging/DirectWebSocketGateway.java). The proposed request is:

```json
{"type":"group.message.send","schemaVersion":1,"conversationId":"<group-uuid>","payload":{"clientMessageId":"<operation-uuid>","body":"Hello"}}
```

The proposed ACK payload is `{messageId,clientMessageId,serverSequence,persisted:true}`. The proposed LIVE frame is `group.message.live` with the same immutable TEXT message plus `connectionGeneration`, `subscriptionId` and `conversationId`. These frames are implemented and exercised only in the disposable candidate; TV2 wire acceptance remains open.

The subscription request reuses the existing endpoint:

```http
POST /realtime/subscriptions
Authorization: Bearer <current-session-token>
X-Realtime-Connection: <connectionGeneration>
Content-Type: application/json

{"conversationId":"<group-uuid>"}
```

The response is `201` with `{subscriptionId,connectionGeneration}`. The endpoint and response record are in [`DirectWebSocketGateway.java:149-186`](https://github.com/datcaq/NEXA-Chat/blob/d2ed57b8f5e73259093378c9e0621576d2f1cfc9/backend/src/main/java/com/nexa/chat/backend/messaging/DirectWebSocketGateway.java#L149). This is an executable proposal, not TV2 acceptance.

The focused WSS source is [`GroupWssCandidatePostgresTest.java`](../../backend/src/test/java/com/nexa/chat/backend/messaging/GroupWssCandidatePostgresTest.java). Its XML is [`GroupWssCandidatePostgresTest.xml`](https://github.com/datcaq/NEXA-Chat/blob/6929a82b62b8bde91c9437ba1219269eda3a3d85/evidence/tv3-full-p0-final-11/Wss-xml/TEST-com.nexa.chat.backend.messaging.GroupWssCandidatePostgresTest.xml): 6/6 PASS. The combined DIRECT WSS cases are in the same WSS evidence directory; the WSS suite total is 22/22 PASS.

### Cursor and membership-period binding

The cursor is AES-256-GCM authenticated with a GROUP-specific purpose and fresh nonce. Its authenticated plaintext binds actor account, session, conversation, period UUID, visibility revision, first-visible sequence, account eligibility epoch, fixed watermark, descending continuation, expiry and page limit. Admission checks current membership before opening the cursor. Cross-account/session/group reuse, tampering, expiry, epoch changes, period changes and revision changes fail closed.

New periods capture `last_sequence + 1` under the conversation/stream lock. Existing legacy periods retain `first_visible_sequence = NULL` and fail closed; no timestamp-derived history boundary is fabricated. The exact SQL guards are in `group-text.sql` and the cursor vectors are in `GroupCandidateOperationsPostgresTest`.

### Replay, lifecycle and recipient revocation boundary

**EXECUTABLE / PASS:** same-period replay returns the same message/sequence and no second LIVE; reconnect replaces the old socket generation; recipient admission is checked at queue reservation and dispatch; sender logout after commit still permits an independently authorized recipient; retirement before enqueue/dispatch suppresses protected LIVE; queue overflow closes the slow recipient with 1013. These are covered by the 6/6 GROUP WSS tests and 12/12 GROUP PostgreSQL tests.

**BLOCKED / NOT RUN:** MEMBER leave, OWNER removal, OWNER transfer, dissolution and public lifecycle routes are not implemented. Tests use a trusted SQL retirement fixture under the conversation lock. Rejoin period isolation is tested, but it does not constitute an approved lifecycle API. TV1 policy and TV2 wire/REST acceptance are required before activation.

## Acceptance map for TV2

| Requested item | Classification at `6929a82` | Evidence / next decision |
| --- | --- | --- |
| Exact attachment SEND DTO/fingerprint | BLOCKED / NOT RUN | TV2 must approve immutable fingerprint, ordered references and DTO extension |
| Attachment-only SEND/link/ACK/HISTORY/LIVE | BLOCKED / NOT RUN | No runtime writer or approved DTO exists; transfer fixture is not settlement evidence |
| Upload/download/retry/expiry/tombstone/cleanup | EXECUTABLE; PASS in disposable scope | Media focused/combined XML; production retention approval still required |
| GROUP REST SEND/HISTORY | BLOCKED / NOT RUN | Approve public route/status/body/order/cursor before registration |
| GROUP WSS proposal/subscription/ACK/LIVE | EXECUTABLE candidate; PASS in disposable scope; owner acceptance pending | WSS XML/logs; validate exact TV2 parser/runtime behavior |
| GROUP cursor/period/replay/revocation | EXECUTABLE candidate; PASS in disposable scope | GROUP PostgreSQL/WSS XML/logs |
| Leave/remove/rejoin | Rejoin/retirement evidence PASS; public lifecycle BLOCKED | TV1 lifecycle policy and endpoint contract required |
| Android combined integration | NOT RUN by TV3 | TV2/TV1 combined Android gate |

TV3 will process only incompatibilities confirmed by TV2 review. Until then, Flyway V1, Auth owner source, R08 default DENY and production runtime default-off remain unchanged.
