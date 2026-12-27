# TV2 / TV3 Premium public contract freeze — pre-V4

## Final decision — serving 752325c3

This decision replaces the earlier wire trial notes below. It binds TV2 to [TV3's contract](https://github.com/datcaq/NEXA-Chat/blob/752325c308ec1d7035ebb24bb98038986f6f407a/docs/architecture/tv3/pre-v4-final/TV3_PUBLIC_CONTRACT_DIFF.md) with TV1's approved privacy, retention and canonical migration policy. APPROVED denotes field agreement within the stated profile. REQUIRES CHANGES identifies a specific executable gap. No new API names or production authorization.

* Android parents 25896921d705b17bc507a8b0df8647316eb701c5 and 0baca2c6e7c9073f9d2b3a7f5882aa76d7f1de49.
* [TV3 schemas](https://github.com/datcaq/NEXA-Chat/tree/752325c308ec1d7035ebb24bb98038986f6f407a/docs/architecture/tv3/final-runtime) and [serving vectors](https://github.com/datcaq/NEXA-Chat/blob/752325c308ec1d7035ebb24bb98038986f6f407a/docs/architecture/tv3/pre-v4-final/public-vectors.json). Serving has 32 paths. All 13 trial paths are isolated even where their spelling starts with /api/v1. Route existence in trial-openapi.json never enables serving.
* Existing authenticated HTTP and one foreground socket. No token, content, location or receipt data in evidence. No automatic historical deletion, alternate grant, generated sequence or synthetic LIVE.

| Surface | Technical decision | Serving boundary |
|---|---|---|
| Typed SEND/HISTORY/LIVE | REQUIRES CHANGES | DirectSend currently accepts TEXT and MEDIA with required null replyToMessageId. DirectMessage and DirectAck lack typed content. Publish the typed discriminators and protected content links in DIRECT/GROUP SEND, ACK, paginated HISTORY and LIVE. Preserve DIRECT type and GROUP messageType. Metadata cannot establish visibility or replace a missing legacy LIVE. |
| Receipt | APPROVED for DIRECT trial PUT delivery (empty, 204) and GET receipt. REQUIRES CHANGES on serving | Publish sender HISTORY evidence including required nullable deliveredAt and readAt bound to messageId. Both null means UNKNOWN. Explicit stored recipient acknowledgment means DELIVERED. Committed read means SEEN, even when deliveredAt is null. Never infer from SEND ACK. No GROUP disclosure. |
| Reply | APPROVED nullable visible replyToMessageId. REQUIRES CHANGES on serving | The null-only SEND field cannot carry a target. Add the same nullable UUID to ACK, LIVE and HISTORY with target in the retry fingerprint. Until then quote lookup and reply writes remain isolated. Erase inaccessible quotes, never use cached excerpts. |
| Reaction | APPROVED trial GET/PUT reactions. REQUIRES CHANGES on serving | operationId, decimal expectedRevision, emoji nullable for removal. Response messageId, revision, mine, counts, scope. DIRECT_VISIBLE or GROUP SELF_ONLY. Publish authorized aggregate invalidation and same-actor-revision peer refresh semantics. No roster. |
| GROUP MEDIA | APPROVED trial PUT/DELETE uploads by operation, GET attachments and whole-stream retrieval. REQUIRES CHANGES on serving | Preserve ordered distinct attachmentIds (1–8), optional caption body and atomic quota settlement. Upload returns attachmentId only. Trial metadata attachmentId, mimeType, sizeBytes, checksum replaces the isolated chunk DTO for this profile. Verify exact size, SHA-256 and signature before returning bytes. Publish serving settlement, quota failure and cancellation behavior. |
| Voice | APPROVED trial voice-uploads, typed detail and authorized audio. REQUIRES CHANGES on serving | audio/wav PCM_S16LE mono 16 kHz, at most 60000 ms and 2000000 bytes. Preserve checksum and stage operation. Publish canonical VOICE send and HISTORY linkage. No automatic capture. |
| Location | APPROVED trial typed detail. REQUIRES CHANGES on serving | Per-send affirmative consent and finite static point. No tracking. Publish LOCATION SEND and protected HISTORY linkage. Typed detail uses messageId, serverSequence, createdAt, kind, latitude, longitude, accuracyMeters, sha256. Voice has null coordinates and accuracy. Location has null digest. Fetch detail before map or playback. |
| Authority and idempotency | APPROVED | New trial projections use X-Visibility-Revision plus exactly one of X-Direct-Authority or X-Membership-Period. Upload includes X-Content-SHA256. Keep existing DIRECT media upload header X-Direct-Authority-Id. Same operation, account, lineage, target and ordered payload on retry. |
| Canonical identity | APPROVED | WireTrial checks positive signed-int64 decimal string serverSequence, UTC RFC3339 createdAt (Z or +00:00), canonical messageId, kind and nullable visible replyToMessageId. Page id and sequence map at the boundary. Deduplicate against verified REST identities per admission. Gaps are allowed. Reconnect rebinds from HISTORY. No timestamp sort or retention migration on the client. |
| WSS and registry | APPROVED trial protocol and exact registered names. REQUIRES CHANGES for serving activation | Single nexa.premium.v1 offer and exact echo on /realtime. timeline.live and timeline.page require matching connectionGeneration, subscriptionId, conversationId, lineage and visibilityRevision. timeline.live is metadata only. Fetch protected details independently. Never persist its quote, reveal a typed body or manufacture a row. |

The reserved registry keys premium-wss.v1, reply.v1, reaction.v1, group-media.v1, voice.v1, location.v1 and canonical-timeline.v1 are absent from the serving capability response. read-receipt.v1 is false. All eight stay OFF. A trial receipt lookup is separate from socket delivery disclosure. No DELIVERY_CONFIRMED processing. Ordinary lab remains on nexa.premium.lab.v1. There is no public typed SEND fallback. Existing isolated lab writes are used only to create trial records.

### TV1 integration

The delivery branch already contains TV1 0baca2c6 and TV2 25896921. On that exact TV1 baseline fast-forward to the published delivery commit after verifying ancestry. Do not cherry-pick the merge, reapply older freezes or merge main. Keep requestRows, ownsRequest, pendingWith and snapshotReady together. Both GROUP pin conflicts were resolved with the verified 752325c3 release digest. No TV1 UI changes relative to 0baca2c6. Leave nexaPremiumWireTrial and nexaStageDisposableLab unset in the final APK. Production OFF, R08 DENY, R05 production REJECTED. See [Android evidence and TV3 reproducer](../acceptance/tv2/TV2-752325C3-ACCEPTANCE.md).

## Historical record

## Wire trial alignment at TV3 8bb8af5b

This section supersedes the earlier blanket negotiation freeze only for the explicit disposable wire trial. The [TV3 diff](https://github.com/datcaq/NEXA-Chat/blob/8bb8af5bfe5174d10a262cab7aaf29a3ad6da7f1/docs/architecture/tv3/pre-v4-final/TV3_PUBLIC_CONTRACT_DIFF.md) references an older Android revision. The Android parent here is 634b11a6889649e5146aa9072e23ef6dc899b20f. Preserve its verified GROUP release pin and G14 evidence. This separate artifact is for the lab trial.

### Gate and field decisions

The [serving OpenAPI](https://github.com/datcaq/NEXA-Chat/blob/8bb8af5bfe5174d10a262cab7aaf29a3ad6da7f1/docs/architecture/tv3/final-runtime/serving-openapi.json) still declares 28 paths. Its required keys are inbox.v1, read-cursor.v1 and read-receipt.v1. Optional keys are session-management.v1, chat-archive.v1, work-classification.v1, global-unread.v1 and password-change.v1. Preserve existing independent checks. Receipt remains false.

TV2 accepts the proposed spellings for discussion only. Missing or unregistered means OFF. No additional capability was added to Android. R and M in the following table mean the conversation or group and its message resource as defined by the TV3 diff. None of the proposed routes below is dispatched.

| Surface | TV2 decision and exact remaining difference |
|---|---|
| read-receipt.v1 | DIRECT only. Empty recipient PUT M/delivery → 204 and sender GET M/receipt are proposals. Existing isolated receipt fields messageId, deliveredAt and readAt match. Both times must be present, each nullable. Both null means UNKNOWN. Committed read permits SEEN with deliveredAt still null. Otherwise only persisted recipient evidence permits DELIVERED. Do not infer from SEND ACK. Sender HISTORY nesting and disclosure remain unsigned. Trial does not request receipt evidence or accept DELIVERY_CONFIRMED. |
| premium-wss.v1 | Only the trial executes exact singleton offer and echo nexa.premium.v1 on authenticated /realtime 101. Ordinary lab retains nexa.premium.lab.v1. Existing connection.ready and POST /realtime/subscriptions supply generation and subscription. premium.sync uses conversationId, lineage, visibilityRevision, afterRead and afterDelivery. Only READ_ADVANCED and SUMMARY_CHANGED reach the existing scoped invalidation parser. Same revision can occur on both. Deduplicate eventId and allow gaps. No push guarantee. |
| reply.v1 | Agree clientMessageId, body and replyToMessageId on TEXT SEND. ACK fields messageId, clientMessageId and nullable replyToMessageId match the lab. Public LIVE and HISTORY lack the nullable target. Keep separate authorized lookup in lab. Remove hidden quotes. Require target in ordered operation fingerprint, concealed 404 for hidden parent and conflict 409 for a changed visible parent. |
| reaction.v1 | Agree GET/PUT M/reactions with operationId, expectedRevision and nullable emoji for remove. Match messageId, revision, mine nullable, counts and scope. Decimal string counts, actor revision, DIRECT_VISIBLE or GROUP SELF_ONLY. No roster. TV3 must confirm same-revision peer aggregate refresh on SUMMARY_CHANGED and publish public schemas. |
| group-media.v1 | Lab upload returns attachmentId distinct from operationId. Cancel by operation before settlement. Proposed R/uploads/{operationId} and R/messages MEDIA must retain X-Content-SHA256, ordered 1–8 distinct attachmentIds, optional body and atomic commitment. Metadata id,mime,length,sha agrees. Decide whole-file streaming versus 65536-byte offset chunks, cutoff on revoke, quota and retry before binding. |
| voice.v1 | Agree audio/wav PCM_S16LE mono 16000 Hz, 60000 ms and 2000000 bytes maximum, mime,codec,rate,samples,millis,bytes,sha256. Public voice-uploads, clientMessageId equal to stage operationId, VOICE SEND and M/audio remain proposed. Preserve checksum across retries and authorized playback. |
| location.v1 | Agree per-send consent true, finite point.latitude, point.longitude and optional accuracyMeters. Typed detail uses accuracy rather than accuracyMeters. VOICE location fields are null. LOCATION sha256 is null. No coordinates in events or Inbox. Public LOCATION SEND and authorized M/typed need approval. |
| canonical-timeline.v1 | Accept the trial mapping id → messageId and sequence → serverSequence solely for validation and invalidation. Typed detail uses seq, page uses sequence, never both. created_at is an instant. Captures include +07:00 offsets despite proposed UTC. Confirm public timestamp format, DIRECT type versus GROUP messageType and FILE/IMAGE/VIDEO preview mapping. Do not merge typed rows into public HISTORY or LIVE. |

Agree in principle to X-Direct-Authority or X-Membership-Period plus X-Visibility-Revision for new subresources only. Keep existing SEND and upload headers unchanged. The lab uses room/lineage/revision in its private path. Do not send an actor field or reuse an operation across actors, resources or lineages. Replay requires the identical ordered payload. The trial does not define new HTTP errors or mutations.

### Trial binding and TV1 integration

Integrate this cumulative branch once on a TV1 integration worktree. Keep the release build unchanged. Do not enable the trial for Final APK. TV1 should preserve the ChatTools subscription overload carrying both UUIDs and both foreground owners. No new dialer, renderer, persisted replay cache or automatic polling. Keep TV1 GROUP history refresh and TV2 retirement. Do not substitute the trial JAR for the GROUP serving pin.

Only for an independently verified isolated stack launched with -Lab -WireTrial use debug properties -PnexaStageDisposableLab=true -PnexaPremiumWireTrial=true -PnexaStageGroup=true and set nexaAuthBaseUrl to the trusted bare HTTPS app or replica origin on 33444 or 33445. Existing authenticated admission and TLS hostname verification remain mandatory. Rebuild without those flags for normal use. No fallback to an alternative protocol.

After current subscription and HISTORY, timeline.sync sends conversationId, lineage, visibilityRevision and afterSequence as strings. timeline.page echoes scope plus connectionGeneration and subscriptionId, not afterSequence. Validate up to 16 ascending canonical rows with id, sequence, created_at, own, kind, quote and lane. No contiguous sequence assumption. Only a complete page may advance the in-memory cursor and invalidate the projection. Subsequent explicit refreshes can request the next page. Reconnect starts at zero after REST recovery. The page is not a durable history or delivery acknowledgment. The [event schema](https://github.com/datcaq/NEXA-Chat/blob/8bb8af5bfe5174d10a262cab7aaf29a3ad6da7f1/docs/architecture/tv3/final-runtime/events.schema.json) puts timelineSync and timelinePage in $defs, outside the invalidation oneOf.

### Evidence

[Release tv3-pre-v4-wire-8bb8af5bfe](https://github.com/datcaq/NEXA-Chat/releases/tag/tv3-pre-v4-wire-8bb8af5bfe), tested source b04ba34a638a91a6ce7047a6a24c36742dc66c11.
ZIP SHA-256 d9346191279e61f0b085aeb5617359a8e78a9ded20c694f179afbcb4a2ec6f66.
JAR SHA-256 67b3af28eba6de94a7490c4266abe1d318b99c34f9887070a8dceac69116fea7. Verified ZIP, JAR, three mounted JARs and disposable CA with 127.0.0.1 SAN.

* Official host Python probe.py --wire-trial against Java completed with 33 PASS checkpoints. Unauthenticated offer 401, mixed offer 400. DIRECT and GROUP singleton negotiation and two replay positions matched REST, including typed preview, unread and cursor. No Android live claim.
* Focused Android JVM and MockWebServer with trial build flags 107 passed. Default build 82 passed. Suites overlap. Seven WireTrialTest cases use synthetic [captured vectors](https://github.com/datcaq/NEXA-Chat/blob/8bb8af5bfe5174d10a262cab7aaf29a3ad6da7f1/docs/architecture/tv3/pre-v4-final/contract-vectors.json). Release Java compile passed. No G14 rerun or device acceptance in this delivery.

## Earlier freeze record

**Decision: freeze the existing boundary. Public Premium transport OFF.** This is the TV2 compatibility proposal for joint sign-off. TV3 has published no new serving fields. TV1 may consume the existing baseline and the [Android G14 retest](../handoffs/tv2/TV2-V4-GROUP-LIFECYCLE.md). This document neither registers an operation nor claims joint approval.

## Immutable inputs

* TV2 `e2a961e75e6eb8720cf2579a728b13ca75091b68`, [P2](../handoffs/tv2/TV2-P2-PREMIUM.md). Android paths below are relative to `app/src/main/java/com/nexa/chat/feature/messaging/`. Lab classes live exclusively under `app/src/debug/java/com/nexa/chat/lab/`.
* [TV3 publication](https://github.com/datcaq/NEXA-Chat/tree/b0c42bf09f5fe21baef8ea929545363f3a0615e9/docs/architecture/tv3) tested source `748d769244c0e83f7b632e41849108e17ba29664`. Under that docs root, use `pre-v4-final/TV3_PREMIUM_PUBLIC_CONTRACT.md`, `pre-v4-final/contract-vectors.json` (C = captured), `final-runtime/serving-openapi.json` (public), `final-runtime/openapi.json` (isolated), `final-runtime/events.schema.json` (lab replay only) and `final-runtime/vectors.json` (V, zero-based). Lab evidence below is supplied by TV3 and previous P2 fixtures. This retest ran serving G14 only.
* Server implementation references below are relative to `backend/src/main/java/com/nexa/chat/backend/messaging/` at that publication. Suffixes in the lab descriptions are private operations within an authenticated room, lineage and revision. Never mount them under serving, derive public URLs from them or select by probing.

## Admission and registry

GET `/api/v1/capabilities` returns a `capabilities` object of booleans. The required keys in serving Capabilities are `inbox.v1`, `read-cursor.v1`, `read-receipt.v1`. The optional set is `session-management.v1`, `chat-archive.v1`, `work-classification.v1`, `global-unread.v1`, `password-change.v1`. See `inbox/PremiumInboxWire.capabilities`. The reference serving probe expects receipt false, cursor true on app/replica and false on legacy. A cursor never authorizes receipt disclosure.

| Surface | Exact current public gate | Required TV3 publication before enabling |
|---|---|---|
| Receipt | read-receipt.v1 false | Existing key true plus authenticated recipient operation and sender HISTORY schema |
| WSS | No Premium registry entry. Protocol token alone grants nothing | Register supported scope, upgrade and replay policy, publish public event schema and handshake vectors |
| Reply | None | Capability allocation and SEND, ACK, LIVE, HISTORY extensions for each allowed conversation type |
| Reaction | None | Capability allocation and scoped mutation, aggregate read and invalidation schemas |
| GROUP MEDIA | None. DIRECT attachments and GROUP text confer no access | GROUP-specific capability, upload, cancel, settle, projection, stream and budget schemas |
| Voice | None | Capability, codec policy, upload, cancel, typed send, timeline and playback schemas |
| Location | None | Capability, consent, typed send, timeline and visibility schemas |

No unofficial string keys. TV3 must allocate each missing registry entry once, define DIRECT/GROUP applicability and publish it with positive, missing, false and malformed registry vectors. TV1 must approve visible controls, lifetime and privacy behavior per row. TV2 must bind a current authenticated scope, validate DTOs and pass Android tests against the same serving artifact. All three conditions are required. Unknown or disabled means unavailable. `LabTransport.disposable` checks DEBUG, STAGE_DISPOSABLE_LAB, explicit opt-in, isolated origin, authenticated server session and current admission. It cannot supply production ports.

Bind account, session and epoch, conversation type and UUID, DIRECT authority or GROUP membership period, visibility revision and active subscription generation. Recheck at dispatch, callback and render. Drop stale work, cancel streams and clear projections on scope loss. Validate canonical UUIDs, decimal strings without leading zeros and UTC timestamps. Reject unsupported numeric ranges without rounding. Reject duplicate keys, wrong types, cross-scope IDs and unknown discriminators. No implicit retry after an ambiguous write. Reconcile with current authorized reads.

## 1. DIRECT receipts

**Android.** `inbox/DirectReceiptClient` uses outgoing message UUID to sequence, `Evidence.recipientAck(messageId,deliveredAt)` and `Evidence.committedRead(serverSequence)`. Its nullable seen result distinguishes unknown from confirmed. No public sender HISTORY parser. A timestamp for one message cannot advance a conversation-wide cursor.

**Lab.** Recipient PUT delivery/{message} with empty body → 204. Authorized sender GET history/{message}/receipt → required `{messageId,deliveredAt,readAt}`, both times independently nullable ISO instants. Concealed 404 invalidates evidence. No persistence ACK, local read, socket event or recipient HTTP status establishes sender delivery.

**Proposed minimum.** TV3 publishes authorization, retry semantics and the same per-message projection on sender HISTORY. Reuse the existing row messageId. Preserve explicit nulls. Missing required fields are malformed. Both null → UNKNOWN, delivery alone → DELIVERED, read present → SEEN even with null delivery. No state field or fabricated time. Add a per-message read input only once approved, keep sequence evidence independent. TV1 hides indicators when unknown or retired.

**Vectors.** C.unknown-receipt, C.read-before-ack, C.receipt-vector. Require public fixtures for delivery only, both set, read without delivery, recipient replay, other sender, revoked authorization, missing time key and old period.

## 2. Foreground WSS

**Android.** `inbox/PremiumEvents.negotiated` checks HTTPS upgrade on /realtime, 101, exactly one offer and one exact echo of `nexa.premium.v1`. Default deliveryApproved is false. Existing `realtime/DirectRealtimeClient` and GROUP delivery stay on the current owner. No second socket. Missing, duplicate or different echo leaves Premium off.

**Lab.** `LabSocket` uses only `nexa.premium.lab.v1`. Explicit sync after subscription uses V.valid[3]. Exact envelope has eventId, kind, conversationType, conversationId, lineage, visibilityRevision, revision, payload. UUIDs identify event, conversation and lineage. Revisions are decimal strings. No extra envelope fields. Payloads follow the three oneOf branches in events.schema.json.

| kind | payload | scope |
|---|---|---|
| READ_ADVANCED | throughMessageId UUID, serverSequence positive decimal string | DIRECT/GROUP with cursor access |
| DELIVERY_CONFIRMED | messageId UUID, deliveredAt UTC instant | authorized DIRECT only |
| SUMMARY_CHANGED | empty object | DIRECT/GROUP with inbox access |

**Proposed minimum.** Publish the three branches separately as a serving schema with the official protocol. Explicitly confirm reuse of `{type:"premium.sync",conversationId,lineage,visibilityRevision,afterRead,afterDelivery}` and replay limits before sending it. Lab batches up to eight delivery events. Deduplicate eventId per scope, track monotonic revision per kind, allow read and summary at equal revision. Non-contiguous numbers do not prove loss. Events invalidate projections only. A visibility mismatch triggers reauthorization, never payload disclosure. On reconnect discard the old binding, resolve authority, subscribe freshly, buffer eligible LIVE while fetching HISTORY and REST projections, then deduplicate by messageId and validate sequence. Restore replay cursors only for the same authorized lineage. On retirement or replay expiry invalidate and refetch. Server liveAfter is distinct from firstVisibleSequence. No durable socket ACK guarantee. TV1 owns exclusive foreground socket lifetime.

**Vectors.** C.wss-vector and V.valid[3]. TV3 must add public handshake accept/reject, same-revision different kinds, duplicate replay, expired cursor, mismatched scope, GROUP delivery denial, stale generation and reconnect with missing LIVE.

## 3. Reply

**Android.** `advanced/MessageActions.Pending` stores clientMessageId, replyToMessageId and body. Row stores messageId, replyToMessageId and clientMessageId. Only resolve a currently visible quote. `realtime/GroupChatWire.Message` reads an optional target. `mapper/DirectTextMapper` rejects non-null targets today.

**Lab.** POST reply `{clientMessageId,body,replyToMessageId}` → `{messageId,clientMessageId,replyToMessageId}`. GET history/{message}/reply → `{replyToMessageId}`.

**Proposed minimum.** Extend existing SEND and persisted ACK, LIVE and HISTORY with exactly one nullable UUID replyToMessageId. Keep canonical messageId and existing clientMessageId disclosure rules. No second target name, nested quote or leaked preview. TV3 defines target authorization, response on hidden/deleted target and conflict for retargeted replay. TV1 clears stale quotes. C.direct-actions and C.group-actions (ack/reply), V.valid[0]. Require public four-surface ID equality, null, hidden target, cross-room, changed-target retry and stale-rejoin vectors.

## 4. Reaction

**Android.** `advanced/ReactionRepository.Port.change` takes admission, operationId, message, nullable emoji and expectedRevision long. Decode counts as positive decimal strings into BigInteger. Revision must fit nonnegative Java long. Validate response scope before decode. Serialized refresh may change peer counts without changing the actor revision.

**Lab.** GET/PUT reactions/{message}. PUT `{operationId,expectedRevision,emoji}` with revision as a decimal string and null for removal. Aggregate `{messageId,revision,mine,counts,scope}`. mine nullable, counts keyed by emoji. Reactions.java allows ❤️ 😆 😮 😢 😡 👍. DIRECT_VISIBLE counts authorized direct participants. GROUP SELF_ONLY must never expose peer identities or aggregate peer counts.

**Proposed minimum.** Reuse these shapes. TV3 freezes emoji set, stale revision conflict, exact-operation replay and same-revision refresh rules. TV1 enables only confirmed choices for visible rows and refetches on conflict. C.direct-actions.reactions and C.group-actions.reactions, V.valid[1], V.invalid[1]. Require public add/change/remove, duplicate op, stale revision, numeric revision rejection, zero-count omission and peer leakage negatives.

## 5. GROUP MEDIA

**Android.** `media/GroupMediaTransfer.Port` uploads one frozen operation, commits one attachment, downloads by message and attachment, cancels by operation. Result binds owner, operation and AttachmentMetadata. Require UPLOADED then LINKED for the correct message, length and SHA-256 before export. Lab's bare attachmentId cannot populate the full metadata alone. No public multi-attachment coordinator.

**Lab.** PUT uploads/{op} with raw MIME, content length and X-Content-SHA256 → attachmentId. DELETE by operation before linking → 204. POST media with clientMessageId, ordered 1–8 distinct attachmentIds and optional nullable body (PremiumLab.body normalizes an omitted body to the empty string) → messageId. Preserve caption presence and exact text, never stringify null. Changed order or changed caption on replay → 409. GET history/{message}/media → ordered array of {id,mime,length,sha}. Download via media/{upload}?offset=N under that history item or stream/{upload}. Chunks up to 65536 bytes. Authorize current membership, period, revision and message visibility again on access.

Lab limits from stack.py, TransferBudget.java and LabMedia: PNG/JPEG 8 MiB, PDF 16 MiB, MP4 32 MiB. Budget in bytes staged 40000000, stored 80000000, max_file 33554432, active 3, pending 12, capacity 200000000, reserve 20000000. Lease 120 s, staging TTL 900 s, 429 STORAGE_BUDGET. No public quota guarantee.

**Proposed minimum.** TV3 publishes the existing attachment metadata representation, idempotent upload/cancel, atomic ordered settlement, authenticated projection, stream and limits. Map lab id/mime/length/sha once to existing attachmentId/mimeType/sizeBytes/checksum, never accept parallel aliases. Do not fabricate expiry, filename, link or ACK. TV1 cancels on scope loss and releases bytes only after verification. No MEDIA WSS SEND. C.group-media-vector, V.invalid[2], V.labResponses[0]. Require public vectors for metadata, valid order, duplicate IDs, replay conflict, expiry, quota, checksum, cancellation race and mid-stream removal.

## 6. Voice

**Android/lab.** Debug LabAudio and LabTyped record and play canonical mono audio/wav PCM_S16LE, 16000 Hz, 16 bit. PUT voice/{operation} with SHA header → {mime,codec,rate,samples,millis,bytes,sha256}. VoiceCandidate.java checks canonical 44-byte WAV header, no tail, SHA-256 over the complete file, samples=(bytes−44)/2 and millis rounded up. Lab policy 2000000 bytes and 60000 ms maximum. DELETE same operation before settlement. Empty POST typed/{operation}/VOICE → typed detail. GET typed/{message}/audio requires visible message and matching digest before playback.

**Proposed minimum.** Keep metadata and MIME exactly. TV3 publishes authorized upload, replay, cancel, settlement, detail and playback operations with limits and retention. TV1 requires microphone consent and stops recording/playback on scope loss. V.labResponses[1] is a timeline example only. Require public binary vectors for canonical WAV, wrong rate, truncated data, digest mismatch, duration boundary, cancelled operation, hidden message and revoked playback.

## 7. Location and typed projection

**Android/lab.** LabTyped sends POST typed/{operation}/LOCATION only on deliberate confirmation with `{"consent":true,"point":{"latitude":0,"longitude":0,"accuracyMeters":5}}`. Require finite latitude in [−90,90], longitude in [−180,180] and optional finite nonnegative accuracyMeters. No implicit consent or background submission. The location detail has null sha256. Voice has null location fields.

Lab typed detail GET typed/{message} and typed send responses use {id,seq,created_at,kind,latitude,longitude,accuracy,sha256}. The typed list uses {id,sequence,created_at,kind}. Keep lab translations at the boundary.

**Proposed minimum.** TV3 confirms one mapping from id/seq or sequence/created_at to canonical messageId/serverSequence/createdAt, accuracy to accuracyMeters and kind to the message content discriminator (keep conversationType for DIRECT/GROUP). Reuse point and the voice metadata above. Do not send lab and canonical names together. TV3 must define audience, precision, retention, hidden-history behavior, idempotency and authorization on every projection before timeline integration. TV1 confirms consent per send, preview and explicit map opening. Never log coordinates. V.valid[2], V.invalid[0]. Require public vectors for omitted accuracy, limits, out-of-range, missing or false consent, hidden coordinates, wrong recipient and stale period.

## Release boundary

TV3 must publish versioned public OpenAPI with request/response examples, statuses, denial and retry semantics, capability discovery and event JSON Schema plus the missing positive/negative JSON vectors above. TV1 reviews session ownership, privacy and interaction states. TV2 then validates Android transport and lifecycle against the approved revision. Until then preserve existing disabled ports, R08 default deny and R05 rejection. The G14 serving result cannot enable any Premium surface.
