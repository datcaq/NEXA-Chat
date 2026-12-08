# DIRECT Media R1 transfer contract

**APPROVE WITH CONDITIONS for the disposable candidate.** The transfer fields match TV2 `725476db9b3f225ebdc6347a1843d2fb52553d4f`. The SEND extension and production storage still require review. [R1 wire and examples](TV3_MEDIA_CONTRACT_R1.md).

| Request | Contract |
| --- | --- |
| Upload | `POST /api/v1/conversations/{conversationId}/attachments`. Raw bytes with `Content-Type`, `Idempotency-Key`, `X-Direct-Authority-Id`, `X-Content-SHA256` and `X-File-Name`. IDs are canonical UUIDs. |
| Upload result | 201 new, 200 exact authorized retry. Fields are `attachmentId`, `conversationId`, `messageId`, `mediaType`, `mimeType`, `originalFileName`, `sizeBytes`, `checksum`, `uploadState`, `createdAt` and `expiresAt`. Pending uploads have null `messageId`, state UPLOADED and a UTC expiry. Linked metadata has its exact `messageId`, state LINKED and null `expiresAt`. |
| Download | `GET /api/v1/conversations/{conversationId}/messages/{messageId}/attachments/{attachmentId}`. HEAD uses the same admission. A Range header does not change the response or admission. The response uses the verified MIME, full length, attachment disposition, no-store and nosniff. |
| Errors | Media handlers return `{code,message,requestId}`. The existing authentication filter can append null `details` and `retryAfterSeconds` before Media runs. Stable statuses are 400 invalid fields, 401 unauthenticated, concealed 404, 409 key conflict, 413 size, 415 MIME, 422 invalid content/digest and 503 unavailable. |

Limits are 8 MiB PNG/JPEG, 16 MiB PDF and 32 MiB MP4. The lowercase 64-digit SHA-256 is calculated over the actual streamed bytes. Filename is percent-encoded UTF‑8. Decode once, reject directory separators and controls and limit its UTF‑8 representation to 255 bytes. The filename is display metadata. Internal PostgreSQL chunk keys never appear in DTOs. UTC timestamps serialize with a `Z` suffix.

The upload key is scoped to actor and conversation. Pending replay compares validated checksum, measured length, MIME and decoded filename after rechecking the exact current grant UUID and generation. Pending records expire after 24 hours. An expired or already linked upload is concealed at this route. The upload creates neither a message nor a sequence. Download uses current DIRECT HISTORY rules, actor-specific visible sequence intervals, exact linkage and a fixed admission revision. Each chunk is at most 65,536 bytes. The server revalidates before reading each chunk and releases the transaction before writing. At most one already-admitted chunk can reach the output across revocation, in addition to bytes already buffered by the transport. A stale revision ends the stream even if visibility is restored. The client verifies full length and digest before exposing bytes.

Example metadata for a pending synthetic PDF upload

```json
{
  "attachmentId": "00000000-0000-4000-8000-000000000004",
  "conversationId": "00000000-0000-4000-8000-000000000001",
  "messageId": null,
  "mediaType": "FILE",
  "mimeType": "application/pdf",
  "originalFileName": "Résumé.pdf",
  "sizeBytes": 70017,
  "checksum": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
  "uploadState": "UPLOADED",
  "createdAt": "2026-12-08T06:00:00Z",
  "expiresAt": "2026-12-09T06:00:00Z"
}
```

TV2's pinned source has no attachment SEND writer or attachment-carrying HISTORY/LIVE parser. Ordered attachment IDs in the immutable operation fingerprint, message/attachment commit together, ACK after final admission, LIVE after recipient admission and the linked metadata in history remain pending that wire review. The existing TEXT path keeps its accepted behavior. [Backend handoff](TV3_MEDIA_BACKEND_HANDOFF.md).
