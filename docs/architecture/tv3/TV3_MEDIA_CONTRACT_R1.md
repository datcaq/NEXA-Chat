# TV3 Media Contract R1

**For client integration review.** R1 extends the [Final P0 proposal](TV3_MEDIA_P0_CONTRACT.md). The upload, linkage and download routes require a reviewed metadata schema and the TV1/TV2 decisions below. The deployed DIRECT TEXT contract remains the baseline.

## Upload

`POST /api/v1/conversations/{conversationId}/attachments` uses the current bearer and a raw binary request body. UUIDs are lowercase canonical strings. For DIRECT use `X-Direct-Authority-Id` with the exact current binding returned by DIRECT OPEN/GET. Resolving a conversation and binding is a server authorization decision. GROUP upload waits for the GROUP authorization policy.

| Header | Type and constraint |
| --- | --- |
| `Authorization` | Current `Bearer` credential |
| `Idempotency-Key` | UUID generated per upload and retained across exact retries |
| `Content-Type` | One allowed MIME, without parameters |
| `X-Content-SHA256` | Lowercase hexadecimal string of exactly 64 characters, computed over raw request bytes |
| `X-File-Name` | UTF-8 filename percent encoded as ASCII. Server rejects path separators, control characters and encoded names longer than 768 bytes. Decoded names may use up to 255 UTF-8 bytes. |
| `X-Direct-Authority-Id` | Required for DIRECT. UUID supplied from the existing conversation binding. |

The server counts actual streamed bytes, independently computes SHA‑256, and checks recognized content structure. Limits per attachment are 8 MiB for `image/png` or `image/jpeg` (IMAGE), 16 MiB for `application/pdf` (FILE), and 32 MiB for `video/mp4` (VIDEO). The MP4 validation checks approved container brands and box bounds. Android codec and playback support needs separate evidence.

For illustration, the two UUID headers identify a synthetic operation and a synthetic binding. The SHA-256 placeholder represents the digest of the binary body.

```http
POST /api/v1/conversations/00000000-0000-4000-8000-000000000001/attachments
Authorization: Bearer <session-token>
Content-Type: image/png
Idempotency-Key: 00000000-0000-4000-8000-000000000002
X-Direct-Authority-Id: 00000000-0000-4000-8000-000000000003
X-Content-SHA256: <64-lowercase-hex-digits>
X-File-Name: photo.png
```

`201` creates an upload. `200` returns the same admitted attachment for an exact retry. The response DTO follows this shape. UUIDs, timestamps (UTC ISO 8601) and SHA-256 are strings. `sizeBytes` is an integer. `messageId` and `expiresAt` are nullable.

```json
{
  "attachmentId": "00000000-0000-4000-8000-000000000004",
  "conversationId": "00000000-0000-4000-8000-000000000001",
  "messageId": null,
  "mediaType": "IMAGE",
  "mimeType": "image/png",
  "originalFileName": "photo.png",
  "sizeBytes": 1024,
  "checksum": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
  "uploadState": "UPLOADED",
  "createdAt": "2026-12-08T03:00:00Z",
  "expiresAt": "2026-12-09T03:00:00Z"
}
```

An exact replay is scoped to caller, conversation and operation UUID. It verifies MIME, sanitized filename, measured length, digest and the original authorization binding. Changed bytes or metadata under the same key cause `409` after current authorization. Concurrent retries converge to one durable record. A retired grant never acquires a new binding through a retry.

## Message commit and download

Client flow is `LOCAL_SELECTION → UPLOADING → UPLOADED → MESSAGE_COMMIT → ACKNOWLEDGED`. The proposed media SEND extension adds an ordered `attachmentIds: UUID[]` to the immutable send operation fingerprint. The existing TEXT DTO and behavior stay available during rollout. The current candidate has no Media SEND extension enabled. On commit, validate attachment ownership, conversation, expiration and state in the same transaction that commits the message and assigns its sequence. A successful upload stays pending if send fails. The existing post-commit ACK determines SENT. A lost ACK retries the same client message ID and attachment array.

REST history and WSS LIVE for a media-enabled message would carry `attachments: AttachmentMetadata[]` on the message. Linked replies use the exact committed `messageId`, state `LINKED` and `expiresAt: null`. Legacy TEXT history and LIVE keep their existing shape.

`GET /api/v1/conversations/{conversationId}/messages/{messageId}/attachments/{attachmentId}` serves the full binary with authenticated current message visibility. Verify current session, relationship or membership and actor-specific visibility before sending response metadata or bytes. Existence, expiration and revocation map to the same concealed denial. Response headers include the server-verified MIME, safe `Content-Disposition: attachment`, `Cache-Control: no-store` and `X-Content-Type-Options: nosniff`. R1 defers ranges. The stream already admitted before a concurrent revoke remains an owner decision before activation.

| HTTP | Code |
| --- | --- |
| 400 | `INVALID_REQUEST` for invalid UUIDs, filename or checksum syntax |
| 401 | `UNAUTHENTICATED` |
| 404 | `NOT_FOUND` for concealed denial or unavailable attachment identity |
| 409 | `IDEMPOTENCY_CONFLICT` after current authorization |
| 413 | `MEDIA_TOO_LARGE` |
| 415 | `UNSUPPORTED_MEDIA_TYPE` |
| 422 | `INVALID_MEDIA` or `CHECKSUM_MISMATCH` |
| 503 | `AUTHORITY_UNAVAILABLE` for failed authority, metadata or storage dependencies |

Errors use `{code,message,requestId}`. The local store removes temporary data on rejected content, digest mismatch and interrupted input. For durable uploads, the proposed 24-hour initial expiry is server-controlled. A cleaner must claim expired unlinked metadata using the same lock as message linkage before deleting blobs. A cleanup operation must survive a crash and retry safely.

## Owner review gate

TV2 reviews ordered attachment IDs, history/LIVE DTO evolution and ACK compatibility, then wires the Android Media Foundation once the backend is available. TV1 reviews the current authority boundaries including in-flight download behavior. TV3 owns reviewed PostgreSQL metadata lineage, authorized HTTP routes, atomic linkage and cleanup. The pinned TV2 Media checkpoint is a SHA-256 artifact digest. The Git remote supplied no `feature/tv2-final-p0-media` ref during preflight, so its actual Android files await a source commit or artifact.
