# Owner decisions • Premium V3.1/V3.2

The owner update supplied by Phuc supersedes the original queue below. TV1 reports 625/625 Android JVM presentation tests. TV3 has not repeated that run or verified live binding.

|ID|TV1|TV2|TV3 action|
|---|---|---|---|
|I1|Approved with conditions|Approved|Disposable Inbox. Immutable projection, visible persisted preview, nullable unsupported fields.|
|I2|Agreed|Approved|Absolute 300 seconds. Signed session-bound snapshot with invalidation.|
|R1|Approved with conditions|Approved with C1 clarification|Foreground rendered visible prefix only. [C1](TV3_V3_C1_READ_THRESHOLD_CONTRACT.md) needs TV2 field and observation evidence confirmation.|
|R2|Agreed|Approved|Recipient proof and privacy remain mandatory. No receipt provider yet.|
|D1|Agreed|Approved|TV3 has not certified migration lineage, initialization or restart. No version allocated.|
|C2|Agreed with TV2 pending exact specification|Exact discovery and WSS requested|[Discovery](TV3_V3_C2_CAPABILITY_CONTRACT.md) candidate and [event contract](TV3_V3_WSS_EVENTS.md) awaiting targeted TV2 confirmation.|
|W1|No additional verdict supplied|Exact contract requested|No new frames or negotiated transport binding.|

## Historical proposals, superseded where updated above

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
