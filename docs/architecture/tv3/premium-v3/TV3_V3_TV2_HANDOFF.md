# TV2 transport review

Confirm I1/I2, read lineage and envelope version before implementing a mapper. Omit the initial cursor. On invalidation discard cached scope before fresh lookup. The prototype rejects changed snapshots, it does not replay deltas. No UI adapter should consume the Java record or create a second socket.

Preserve R1 X-Direct-Authority and the exact SEND object with clientMessageId, type, body, attachmentIds and replyToMessageId null. No replyToId. Keep ordered MEDIA IDs and atomic storage. GROUP remains TEXT on its own period. Existing error DTO retains code, message, requestId, details and retryAfterSeconds. Preserve 401 for invalid authentication, concealed 404, conflict 409 and 503 for unavailable authority. New cursor errors have no approved wire mapping. See [decisions](TV3_V3_CONTRACT_DECISIONS.md).

Input archive TV1-Premium-V3-Handoff.zip contains proposals and historical tests. Review current [events](TV3_V3_WSS_EVENTS.md), [draft OpenAPI](TV3_V3_OPENAPI.yaml) and [sample vectors](TV3_V3_VECTORS.json). Do not enable a client capability based on this package.
