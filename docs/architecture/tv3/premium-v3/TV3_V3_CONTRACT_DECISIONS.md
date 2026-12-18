# Owner decisions • Premium V3.1/V3.2

## Runtime update from TV1

TV1 approved no implicit marking, authenticated recipient acknowledgment for Delivered, committed progress for Seen, DIRECT-only initial disclosure and opt-in nexa.premium.v1 over the existing exclusive /realtime socket. The 500 ms proposal remains client policy only. No TV2 approval was inferred for acknowledgment format, peer receipt transport or bilateral socket negotiation. Those gates remain closed. These decisions supersede earlier status rows.

## TV2 accepted isolated REST Inbox

TV3 candidate always includes title as string or null. Null means no authorized title is available. Exclude denied conversations completely. Never cache a title across scope changes or infer participant information. Use a neutral localized fallback only after checking current access. title and avatarRef are required nullable fields. SUMMARY_CHANGED only invalidates cached projections.

TV1 reference codex/tv1-premium-v31-inbox-binding at `20f10302ac7498f2e6a735e9a9029730c0c51673`, tree `530da646530032270ae57052317cead137eb46e5`. Existing DirectConversationListView calls getTitle().trim() and InboxRow.bind returns early for null or empty titles. Do not feed the nullable wire value directly to that legacy path. Verify an authorized neutral fallback and revoked-row removal with the immutable projection. Reported TV1 results are 625/625 JVM, 6/6 Inbox, 76/76 device B and 14/14 staging configuration. TV3 verified the branch SHA and tree only. TV2 published [ac39dba](TV3_V31_PROJECTION_ALIGNMENT.md) on that parent. TV3 verified the pin and ran the six published JUnit tests. TV2 reports focused and full Gradle JVM success. Network parser and live acceptance remain pending.

TV1 proposed 500 ms as Android presentation policy. TV1/TV2 agreement is pending. No backend timing field, timer or authorization condition.

The owner update supplied by Phuc supersedes the original queue below. TV1 reports 625/625 Android JVM presentation tests. TV3 has not repeated that run or verified live binding.

|ID|TV1|TV2|TV3 action|
|---|---|---|---|
|I1|Approved with conditions|Approved|Disposable Inbox. Immutable projection, visible persisted preview, nullable unsupported fields.|
|I2|Agreed|Approved|Absolute 300 seconds. Signed session-bound snapshot with invalidation.|
|R1|Approved with conditions|Approved with C1 clarification|Foreground rendered visible prefix only. [C1](TV3_V3_C1_READ_THRESHOLD_CONTRACT.md) fields accepted. TV1 approves a valid observed prefix only.|
|R2|Agreed|Approved|Recipient proof and privacy remain mandatory. No receipt provider yet.|
|D1|Agreed|Approved|TV3 has not certified migration lineage, initialization or restart. No version allocated.|
|C2|REST agreed|Discovery accepted|[Discovery](TV3_V3_C2_CAPABILITY_CONTRACT.md) accepted. [Socket negotiation](TV3_V3_WSS_EVENTS.md) remains pending.|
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
