# TV3 DIRECT Media backend handoff

Use the isolated runner documented in the [test matrix](TV3_POSTGRESQL_TEST_MATRIX.md). The REST test enables `nexa.media.direct-candidate.enabled` with profile `direct-disposable-test`, the existing Auth, privacy and DIRECT REST dependencies, and an absolute existing staging directory. The runner supplies a private temporary directory. Apply the Media test schema after V1 and test-local DIRECT V2. It is outside production Flyway. No shared migration version is allocated.

`DirectMediaController` projects the existing verified Spring principal. `DirectMediaR1` checks the existing pair lock, session and active grant before opening the request body and again before committing. Local staging validates the content and digest. The candidate promotes bounded chunks and metadata atomically in PostgreSQL, so no externally visible filesystem path or separately committed blob exists. This PostgreSQL storage choice is confined to disposable acceptance. TV3 still needs storage and forward migration review before wider rollout.

Example using synthetic placeholders

```http
POST /api/v1/conversations/<conversationUuid>/attachments
Content-Type: application/pdf
Idempotency-Key: <operationUuid>
X-Direct-Authority-Id: <grantUuid>
X-Content-SHA256: <lowercase-sha256>
X-File-Name: R%C3%A9sum%C3%A9.pdf
Authorization: Bearer <current-test-bearer>
```

Disposable E2E uses a committed DIRECT TEXT message and a controlled fixture link to verify download. The FK enforces message, conversation, original sender and binding. No app SEND route can create that link yet. TV2 must agree on the attachment SEND fingerprint and HISTORY/LIVE DTO. TV3 then implements linkage in the same message transaction and an expiry worker that preserves operation-key tombstones. Normal temporary-file cleanup is exercised. Crash cleanup and long-term retention remain pending.
