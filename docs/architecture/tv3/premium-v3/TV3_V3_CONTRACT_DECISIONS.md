# Owner decision queue

EXISTING covers current R1 and GROUP v2. APPROVED CONTRACT applies only to their existing behavior. IMPLEMENTED for the internal batch and continuation does not imply approval of the V3 wire. No V3 owner acceptance recorded.

|ID|Owner|PROPOSED decision to accept or amend|
|---|---|---|
|I1|TV2 + TV1|GET /api/v1/inbox with version negotiation before use. Require both keys. DIRECT directAuthorityId is an active grant UUID and membershipPeriod null. GROUP reverses this. Confirm authority generation handling, revision domain, nullable title, empty preview and fallback timestamp.|
|I2|TV2 + TV3|Choose invalidation on visibility, watermark or membership changes versus fixed historical snapshot. Approve mixed lock order, snapshotRevision scope, cursor TTL, error mapping and multi-instance key rotation.|
|I3|TV1 + TV3|Peer avatar opt-in, size, MIME, expiry, revocation. Keep owner-only route unchanged.|
|R1|TV1 + TV2|Define foreground rendered threshold. Use separate GROUP read-cursor route. On new lineage return unknown until authorized initialization. Reject future, stale, hidden, pre-cutoff and unobserved gaps. Duplicate or older valid acknowledgments cannot regress. Count visible messages by others only.|
|R2|TV2 + TV3|Authenticated recipient acknowledgment per message and device, dedup by recipient/lineage/message. Confirm aggregation and privacy. Never disclose GROUP member identities by default.|
|Q1|TV2|Negotiate reply capability first. Only replyToMessageId. Bind target and lineage to fingerprint, conceal missing and cross-chat references, redact every quote field on visibility loss.|
|E1|TV1 + TV2|One current reaction per actor/message? Confirm ❤️ 😆 😮 😢 😡 👍, expectedRevision, DELETE precondition, superseded replay, aggregate privacy and GROUP paths.|
|W1|TV2|Choose event version, revision scope, invalidation and recovery. See WSS notes.|
|M1|TV2 + TV3|GROUP upload authority, period, expiry and download. Choose media caption display, preview kind for multiple attachments and ACK/HISTORY/LIVE parity.|
|L1|TV1 + TV2|Manual consent only. Finite latitude ±90, longitude ±180, accuracy nonnegative. Confirm precision, retention, map provider and redaction.|
|V1|TV1 + TV2|Choose voice MIME, codec, duration, byte cap, server decoding, cancellation and playback ACL. No FILE alias.|
|T1|TV1 + TV3|Approve provider, languages, per-request consent, retention and costs. Disabled today with zero requests, zero budget, no languages and no external retention. Target locale only. Load authorized content server-side and revalidate before response.|
|D1|DB owners|Confirm supported lineage, backfill, migration allocation and rollback rehearsal.|

Do not infer owner signoff from proposed vectors. No request was sent externally.
