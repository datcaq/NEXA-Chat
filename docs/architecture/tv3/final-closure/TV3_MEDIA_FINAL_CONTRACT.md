# DIRECT MEDIA · TV2 review

Candidate 73194967791c88e806dd19995a579d824605000f implements an inactive attachment-only codec. Its request, six-field items, order comparison and persisted ACK fields agree with the inspected backend. Android execution, contract activation and ownership acceptance remain OWNER_REVIEW_PENDING. WSS input stays TEXT. No GROUP attachment endpoint exists. Do not treat a GROUP membership change as authority over an unrelated DIRECT download.

## Upload

Use HTTPS bearer on each call, active DIRECT grant and authenticated owner. POST /api/v1/conversations/{G}/attachments accepts raw bytes, not JSON. Set X-Direct-Authority-Id to the grant UUID, Idempotency-Key to an upload operation UUID, Content-Type, X-File-Name and X-Content-SHA256 for the bytes. 201 fresh, 200 admitted replay. Example with abbreviated placeholder identifiers and digest

```json
{"attachmentId":"F","conversationId":"G","messageId":null,"mediaType":"FILE","mimeType":"application/pdf","originalFileName":"a.pdf","sizeBytes":321,"checksum":"H","uploadState":"UPLOADED","createdAt":"2026-12-15T03:30:00Z","expiresAt":"2026-12-15T03:40:00Z"}
```

Use server expiry. Changed filename or digest with the same operation conflicts. Possible responses include 400 INVALID_REQUEST, 409 IDEMPOTENCY_CONFLICT, 413 MEDIA_TOO_LARGE, 415 UNSUPPORTED_MEDIA_TYPE, 422 INVALID_MEDIA or CHECKSUM_MISMATCH, and 503 AUTHORITY_UNAVAILABLE. Upload alone does not allocate a message sequence.

## Commit and replay

POST /api/v1/conversations/{G}/messages uses X-Direct-Authority (different from upload). Require 1–10 distinct canonical UUIDs in client order. replyToMessageId is null. Empty body is valid for MEDIA. Nonempty caption must pass text validation and use fewer than 16000 UTF-8 bytes.

```json
{"clientMessageId":"K","type":"MEDIA","body":"","attachmentIds":["F"],"replyToMessageId":null}
```

Fingerprint input is compact UTF-8 JSON `["nexa-direct-media-r1","A","G","grant","K","MEDIA","",[["F","H"]]]`. Substitute actual UUIDs and lowercase SHA-256 content hashes. Hash with SHA-256. Array order matters. [Known answers](../p0-blocker-closure/ATTACHMENT_FINGERPRINT_VECTORS.md) are tested against the implementation. Acquire row locks by sorted ID, then reconstruct the original order. Check unpurged, unlinked, not expired, correct owner, conversation, binding and generation. Sequence, immutable projection, fingerprint, disclosure and links share one commit. A failed claim rolls them all back.

201 committed response, 200 exact authorized replay. A fresh key cannot reclaim a linked ID. Same key and changed order yield 409 only after requested and original disclosure. Failure of final authorization conceals the response without undoing a committed message. R08 remains denied by default.

```json
{"message":{"messageId":"M","clientMessageId":"K","conversationId":"G","senderId":"A","serverSequence":"3","createdAt":"2026-12-15T03:30:01.000000Z","type":"MEDIA","body":"","attachments":[{"attachmentId":"F","originalFileName":"a.pdf","mimeType":"application/pdf","sizeBytes":321,"checksum":"H","mediaType":"FILE"}]},"acknowledgement":{"messageId":"M","clientMessageId":"K","conversationId":"G","senderId":"A","serverSequence":"3","createdAt":"2026-12-15T03:30:01.000000Z","persisted":true,"attachments":[{"attachmentId":"F","originalFileName":"a.pdf","mimeType":"application/pdf","sizeBytes":321,"checksum":"H","mediaType":"FILE"}]}}
```

GET /api/v1/conversations/{G}/messages is a repeatable authorized read, no body. Each visible items entry uses the same message projection, with nextCursor at page level. LIVE is recipient scoped, with no clientMessageId inside the payload.

```json
{"type":"message.live","schemaVersion":1,"connectionGeneration":"N","subscriptionId":"U","conversationId":"G","payload":{"messageId":"M","senderId":"A","serverSequence":"3","createdAt":"2026-12-15T03:30:01.000000Z","type":"MEDIA","body":"","attachments":[{"attachmentId":"F","originalFileName":"a.pdf","mimeType":"application/pdf","sizeBytes":321,"checksum":"H","mediaType":"FILE"}]}}
```

Example concealed DIRECT error `{"code":"NOT_FOUND","message":"Resource not found","requestId":"R","details":null,"retryAfterSeconds":null}`. Unauthorized bearer is 401. Invalid payloads are rejected before allocation. Overload or an unavailable authority is 503. Never infer readability from a previous successful response.

## Download

GET or HEAD /api/v1/conversations/{G}/messages/{M}/attachments/{F} without a request body. 200 returns no-store bytes or headers only. Upload/download errors have code, message and requestId. An unrelated account gets 404 NOT_FOUND. Recheck the session, current grant and message visibility at chunk admission. A block or retirement can cut the response short after an earlier chunk was authorized. Discard incomplete content and verify the entire digest. A repeated read must reauthorize. Tests exercise logout, block, DIRECT grant retirement, authority failure, tombstones and cleanup protecting committed bytes. See [matrix](TV3_FINAL_TEST_MATRIX.md).
