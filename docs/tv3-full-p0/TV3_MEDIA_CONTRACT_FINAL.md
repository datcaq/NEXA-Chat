# TV3 Media contract: final executable candidate and owner gates

Status: **PARTIAL / APPROVE WITH CONDITIONS** for disposable backend evaluation. Attachment SEND, ACK, HISTORY metadata and LIVE metadata remain **BLOCKED** on TV2 approval of the immutable attachment fingerprint and message DTO extension. Android integration is **NOT RUN** by TV3. This document does not grant production activation or retention approval.

The audited backend base is `5e66f4be6ff3c8806e22ceffe104c9fb3db49e53`. TV2 remote `feature/tv2-fast-track-p0` was verified at `725476db9b3f225ebdc6347a1843d2fb52553d4f`; TV1 remote `codex/tv1-groups-people-p0` was verified at `e70d7ac95f8c89d438d8ea16a1e7a830a5fc729f`. TV2 `AttachmentMetadata` and `MediaTransferClient` define the following executable transfer contract. They do not implement attachment-carrying message settlement or parsing.

| Operation | Exact current contract | Evidence limit |
| --- | --- | --- |
| Upload | `POST /api/v1/conversations/{conversationId}/attachments`, raw bytes, authenticated current bearer | Executable HTTP/PostgreSQL candidate; creates no message or sequence |
| Download | `GET /api/v1/conversations/{conversationId}/messages/{messageId}/attachments/{attachmentId}` | Executable with a deliberately seeded message link; production message linkage is absent |
| HEAD | Same download path and admission, no binary body | Current session and actor-specific message visibility required |
| Range | Same GET/HEAD admission; range is ignored and the full `200` response is served | Partial-content/range resume is not implemented |
| Attachment SEND | Existing TEXT SEND rejects nonempty `attachmentIds` | **BLOCKED**; do not interpret successful upload as SENT |
| Attachment HISTORY/LIVE | Existing TEXT DTO has no approved attachment metadata extension | **BLOCKED**; no Android compatibility acceptance |

Upload headers are `Content-Type`, canonical UUID `Idempotency-Key`, canonical UUID `X-Direct-Authority-Id`, lowercase 64-hex `X-Content-SHA256`, and `X-File-Name`. Filename metadata is UTF-8 percent encoded once; decoded bytes must be at most 255 bytes and contain neither path separators nor control characters. MIME has no parameters. Allowed content is PNG/JPEG up to 8 MiB, PDF up to 16 MiB, and recognized MP4 up to 32 MiB. Server-side format, length and SHA-256 checks operate on streamed bytes; client metadata cannot select a storage path.

Successful upload returns `201` for a new record or `200` for exact authorized replay:

```json
{
  "attachmentId": "00000000-0000-4000-8000-000000000004",
  "conversationId": "00000000-0000-4000-8000-000000000001",
  "messageId": null,
  "mediaType": "FILE",
  "mimeType": "application/pdf",
  "originalFileName": "test.pdf",
  "sizeBytes": 32,
  "checksum": "<actual-lowercase-sha256-of-bytes>",
  "uploadState": "UPLOADED",
  "createdAt": "2026-12-08T00:00:00Z",
  "expiresAt": "2026-12-09T00:00:00Z"
}
```

The JSON illustrates the schema; values are not a recorded successful response. The actual checksum must be 64 hexadecimal characters. UUIDs are canonical strings; timestamps use UTC `Z`. LINKED fixture metadata has the exact `messageId`, `uploadState: "LINKED"`, and `expiresAt: null`.

The immutable upload operation is scoped to actor, conversation and operation UUID. Replay checks the original grant UUID and generation plus verified MIME, measured size, SHA-256 and decoded filename. A changed operation returns concealed denial when authorization is retired, or `409 IDEMPOTENCY_CONFLICT` under current admission. Concurrent duplicates create one metadata record and one chunk set. Upload metadata and all PostgreSQL binary chunks commit atomically; local staging is removed after completion or rejection. No successful upload allocates a DIRECT message sequence.

Download independently checks current session/account, conversation pair, message linkage, actor-specific HISTORY sequence interval, watermark and visibility revision. It returns verified MIME, full `Content-Length`, `Content-Disposition: attachment`, `Cache-Control: no-store`, and `X-Content-Type-Options: nosniff`; physical storage keys and paths are absent. Each chunk is at most 65,536 bytes. The server revalidates before reading the next chunk and releases the transaction before writing. Revocation ends transfer at the next boundary. A chunk already admitted and bytes already handed to the transport cannot be recalled. An old admission revision remains invalid after visibility restoration. TV2 checks complete length and digest before exposing downloaded bytes.

| HTTP | Code |
| --- | --- |
| 400 | `INVALID_REQUEST` |
| 401 | `UNAUTHENTICATED` |
| 404 | `NOT_FOUND` for concealed denial |
| 409 | `IDEMPOTENCY_CONFLICT` |
| 413 | `MEDIA_TOO_LARGE` |
| 415 | `UNSUPPORTED_MEDIA_TYPE` |
| 422 | `INVALID_MEDIA` or `CHECKSUM_MISMATCH` |
| 503 | `AUTHORITY_UNAVAILABLE` |

Media errors use `{code,message,requestId}`. The existing authentication filter can include null `details` and `retryAfterSeconds`. These public errors contain no attachment existence details, keys, paths or bearer values.

## Explicit retention gate

The inherited disposable schema sets pending upload expiry to 24 hours. That inherited fixture value is **not approved production retention**. It is unchanged for the existing transfer client contract. Linked messages are never eligible for expiry cleanup.

New PostgreSQL cleanup is a bounded, operator-invoked service with no HTTP route or timer. It is absent unless both `nexa.media.direct-candidate.enabled=true` and `nexa.media.direct-candidate.cleanup.enabled=true` are set under `direct-disposable-test`. Instantiation also requires explicit `cleanup.approved-policy-id` and positive ISO-8601 `cleanup.unlinked-retention`. No production policy ID or duration is supplied by this change. Activation remains **BLOCKED** pending the owner decision.

Cleanup requires both persisted upload expiry and the configured unlinked retention to have elapsed. It locks at most 100 unlinked records using `FOR UPDATE SKIP LOCKED`, deletes their binary chunks, and writes `storage_purged_at` in the same transaction. Metadata remains as an operation tombstone, so an expired key cannot create a new attachment identity. A database check prohibits linking a purged record. Failed deletion or metadata writes roll back together and can be retried. Read-only integrity inspection reports missing, extra, mis-sized or digest-mismatched chunks; it does not delete linked or corrupt objects.

Local staging cleanup separately requires an explicit approved policy ID, positive retention and batch bound. Only generated `nexa-media-...part` paths and orphan lease sidecars qualify. Sidecar file locks protect live staging across processes; symbolic links and unrelated paths are not followed or deleted. No staging cleanup runs automatically. Failed cleanup is counted for retry.

TV2 must approve the attachment identity/integrity fields included in the frozen SEND fingerprint, ordered attachment representation and exact HISTORY/LIVE metadata. TV1/TV3 must approve retention activation. Until those decisions are explicit, the transfer candidate remains independently executable and the message extension remains disabled. See [backend handoff](TV3_MEDIA_BACKEND_HANDOFF.md).
