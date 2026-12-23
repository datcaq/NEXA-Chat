# DIRECT MEDIA candidate for TV2 review

Proposed only. Enable direct-disposable-test with nexa.media.direct-candidate.enabled and nexa.media.settlement-candidate.enabled after disposable DIRECT V2, media schema and media-settlement-candidate/V5. No production activation.

POST /api/v1/conversations/{conversationId}/messages with bearer and X-Direct-Authority. Exact body keys clientMessageId (UUID), type MEDIA, body (empty for attachment only), attachmentIds (1..10 unique ordered UUIDs), replyToMessageId null. WSS input remains TEXT. See [vectors](p0-blocker-closure/ATTACHMENT_FINGERPRINT_VECTORS.md).

Lock uploads by sorted ID under the active grant, then preserve request order. SHA-256 over compact UTF-8 JSON array [nexa-direct-media-r1, sender, conversation, grant, client ID, MEDIA, body, ordered pairs of ID and checksum]. Store immutable metadata with the message and update upload links in the same transaction. Retry compares body, binding and ordered IDs against the immutable operation. Reordering yields authorized 409. A fresh key cannot reuse linked uploads.

201 on create, 200 on replay. message.attachments, acknowledgement.attachments, history item attachments and message.live payload attachments carry attachmentId, originalFileName, mimeType, sizeBytes, checksum and mediaType. Download requires separate authorization. No signed URL or blob in projections.

Settlement runner tv3-user-closure-m05 passed 3/3 on disposable PostgreSQL. Android compatibility and shared staging remain unaccepted.
