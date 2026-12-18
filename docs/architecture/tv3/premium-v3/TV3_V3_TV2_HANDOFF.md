# TV2 targeted C1/C2 confirmation

Use [tested executable and evidence](v32/README.md) for current scope. TV2 accepted isolated discovery, Inbox, C1 fields and C2 names. Android reference 3bdb48b1d5c93d0ebc340e482322c59dede57a59. Treat SUMMARY_CHANGED as invalidation only. Keep unread unknown and Seen/Delivered hidden when discovery disables progress. No new Android transport acceptance is implied.

## Earlier handoff superseded where different

## Nullable title decision requested

TV3 candidate always includes title as string or null. Null means no authorized title is available. Exclude denied conversations completely. Never cache a title across scope changes or infer participant information. Use a neutral localized fallback only after checking current access. Confirm the required nullable field and rendering behavior before binding.

TV1 reference codex/tv1-premium-v31-inbox-binding at `20f10302ac7498f2e6a735e9a9029730c0c51673`, tree `530da646530032270ae57052317cead137eb46e5`. Existing DirectConversationListView calls getTitle().trim() and InboxRow.bind returns early for null or empty titles. Do not feed the nullable wire value directly to that legacy path. Verify an authorized neutral fallback and revoked-row removal with the immutable projection. Reported TV1 results are 625/625 JVM, 6/6 Inbox, 76/76 device B and 14/14 staging configuration. TV3 verified the branch SHA and tree only. TV2 published [ac39dba](TV3_V31_PROJECTION_ALIGNMENT.md) on that parent. TV3 verified the pin and ran the six published JUnit tests. TV2 reports focused and full Gradle JVM success. Network parser and live acceptance remain pending.

TV1 proposed 500 ms as Android presentation policy. TV1/TV2 agreement is pending. No backend timing field, timer or authorization condition.

Start isolated V3.1 REST transport implementation against the published [binding matrix](TV3_V31_PROJECTION_ALIGNMENT.md) and [test evidence](v32/README.md). Confirm nullable title and C2 before enabling binding. C1 and receipt work can proceed separately. Snapshot tokens cannot drive delta. Keep read flags off.

1. [C1](TV3_V3_C1_READ_THRESHOLD_CONTRACT.md) uses persisted messageId, throughMessageId, visibilityRevision and the complete observedMessageIds prefix, X-Direct-Authority or GROUP membershipPeriodId. Confirm the exact fields, gap handling, initialization and error codes before any write binding.
2. [C2](TV3_V3_C2_CAPABILITY_CONTRACT.md) uses authenticated GET /api/v1/capabilities and the three agreed names, absolute cursor TTL and R1 error shape. Confirm discovery placement, equality-only snapshot revision, item sequence and invalidation behavior. See [OpenAPI](TV3_V3_OPENAPI.yaml) and [Inbox vectors](TV3_V3_VECTORS.json).
3. [W1](TV3_V3_WSS_EVENTS.md) requires explicit bilateral negotiation on the existing socket. Confirm subprotocol, event names, recipient-specific non-contiguous revision domains, deduplication and recovery [vectors](TV3_V3_WSS_VECTORS.json). No new frames enabled.

Keep existing DIRECT and GROUP transport until exact binding is confirmed. No aliases or second socket. Do not treat receipt or cursor capabilities as available. Current ACK means persistence only. See [source and evidence](v32/README.md).
