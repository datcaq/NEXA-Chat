# TV3 Media P0 contract

Status **PARTIAL**. The wire contract below is proposed for TV1 and TV2 review. The local storage implementation has no HTTP registration. The TV3 integration base is `4a042d46cd971e81587b8da54b7fc4f1778d2abf`. Use the authenticated source manifest in the [Final P0 handoff](TV3_FINAL_P0_HANDOFF.md) to resolve the branch tip and each implementation commit.

The Android model carries attachment identifiers. At unified Android HEAD `72b99743a5e6e034c66415fc5aee20254f957485`, `DirectTextMapper` rejects nonempty attachment IDs. The current server handles TEXT messages in `DirectRestOperations` and `DirectWebSocketGateway`. The shared V1, DIRECT candidate and verified owner pins show no Media binary or attachment persistence implementation.

## Proposed wire

| Operation | Proposed request | Proposed response |
| --- | --- | --- |
| Upload | `POST /api/v1/conversations/{conversationId}/attachments`. Authenticated bearer, UUID `Idempotency-Key`, one declared allowed media type, validated file name as metadata and streamed bytes. On DIRECT, carry the same binding identifier required by the agreed DIRECT wire. | `201` for new upload, `200` for exact current authorized replay. Return `attachmentId`, `conversationId`, `kind`, `contentType`, `sizeBytes`, safe `fileName`, `state` and `expiresAt` while unlinked. |
| Link | Media-enabled send in the existing Messaging operation. Include the uploaded attachment IDs in the operation fingerprint. | The existing message ACK carries the committed message ID and sequence. Exact retry returns the admitted original result. |
| Download | `GET /api/v1/conversations/{conversationId}/messages/{messageId}/attachments/{attachmentId}`. Current authenticated bearer. | `200` with verified Content-Type, `Content-Disposition: attachment` using a sanitized name, `Cache-Control: no-store` and `X-Content-Type-Options: nosniff`. Range support is deferred. |

The initial accepted type candidates are JPEG or PNG for IMAGE, PDF for FILE, and ISO Base Media file with an MP4 brand for VIDEO. Defaults for one file are 8 MiB IMAGE, 16 MiB FILE, and 32 MiB VIDEO. Deployment limits must be supplied externally with matching reverse-proxy limits. The binary checks identify recognized formats and structure. Android decoding, video codecs, playback and security scanning are outside that validation. Unrecognized MIME returns `415 UNSUPPORTED_MEDIA_TYPE`, invalid claimed bytes `422 INVALID_MEDIA`, and size over the configured limit `413 MEDIA_TOO_LARGE`.

## Authorization and persistence

- Upload uses the currently fenced caller and permitted conversation write scope. DIRECT uses the existing SessionAuthority, current pair policy, and active exact binding. GROUP requires active membership and the agreed GROUP writer protocol. The committed upload is owned by the actor and bound to the conversation. Upload never adds a message or allocates a sequence.
- Pending metadata is actor-scoped. It records an opaque UUID, verified media facts, digest, operation key and expiration. PostgreSQL stores metadata and references. Local single-host staging stores binary objects in a dedicated operator-owned directory with no web server mount. Clients see neither storage keys nor paths. The binary staging code validates a streamed, bounded file before exposing a handle.
- The Messaging transaction verifies every attachment remains uploaded, unexpired, owned by the sender and bound to the same conversation. It links the attachment to the committed message in that same transaction. The existing send operation owns sequence allocation and performs final admission after commit. A failed send leaves the upload pending and eligible for configured orphan cleanup.
- A committed upload replay matches caller, conversation, operation key, descriptor and content digest. Changed content for the same key returns `409` after current authorization. Concurrent duplicates converge under a unique operation key and transaction locking. A lost message ACK uses the existing exact retry, with the attachment IDs included in its fingerprint. R08 retired replay stays deny by default.
- Download takes the current authorization and exact message-to-attachment lookup together. Apply DIRECT actor-specific HISTORY intervals or agreed GROUP membership/history rules and conceal unauthorized, unlinked, expired or inaccessible attachments with the same `404`. Apply current revocation before admitting a new download. The transport contract must define how an already-admitted stream drains when revocation commits.
- Use the existing typed `401` for invalid/revoked sessions, `404` for concealed denial and `503 AUTHORITY_UNAVAILABLE` for authority or storage outage. No stale subscription authorizes a download. Cleanup claims only expired, unlinked objects under the same metadata lock used by linkage. Physical deletion can retry and must preserve post-commit idempotency.

## Owner handoff

TV1 reviews the caller, visibility and revocation behavior. TV2 reviews the message wire, operation fingerprint, ACK and client mapping, and chooses how the client handles unsupported formats and playback. TV3 owns metadata schema coordination, transaction boundaries, binary store and tests. Publishing this proposal supplies source material for review. Enabling upload, message linkage or download requires the reviewed Messaging wire and an approved metadata lineage.
