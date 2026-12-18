# TV1 immutable rendering handoff

Use [tested executable and evidence](v32/README.md) for current scope. TV2 accepted isolated discovery, Inbox, C1 fields and C2 names. Android reference 3bdb48b1d5c93d0ebc340e482322c59dede57a59. Treat SUMMARY_CHANGED as invalidation only. Keep unread unknown and Seen/Delivered hidden when discovery disables progress. No new Android transport acceptance is implied.

## Earlier handoff superseded where different

## Nullable title decision requested

TV3 candidate always includes title as string or null. Null means no authorized title is available. Exclude denied conversations completely. Never cache a title across scope changes or infer participant information. Use a neutral localized fallback only after checking current access. Confirm the required nullable field and rendering behavior before binding.

TV1 reference codex/tv1-premium-v31-inbox-binding at `20f10302ac7498f2e6a735e9a9029730c0c51673`, tree `530da646530032270ae57052317cead137eb46e5`. Existing DirectConversationListView calls getTitle().trim() and InboxRow.bind returns early for null or empty titles. Do not feed the nullable wire value directly to that legacy path. Verify an authorized neutral fallback and revoked-row removal with the immutable projection. Reported TV1 results are 625/625 JVM, 6/6 Inbox, 76/76 device B and 14/14 staging configuration. TV3 verified the branch SHA and tree only. TV2 published [ac39dba](TV3_V31_PROJECTION_ALIGNMENT.md) on that parent. TV3 verified the pin and ran the six published JUnit tests. TV2 reports focused and full Gradle JVM success. Network parser and live acceptance remain pending.

TV1 proposed 500 ms as Android presentation policy. TV1/TV2 agreement is pending. No backend timing field, timer or authorization condition.

TV2 supplies immutable rows only for the current account, session, connection epoch, conversation, authority lineage and visibility revision. A missing or false inbox.v1 keeps the current DIRECT and GROUP views. Null unreadCount, readThrough or avatarRef stays unknown. Never derive unread from ordering, a timestamp, a local pending item or an ACK. Unsupported read or receipt capabilities must hide those indicators. TV1 reported 625/625 presentation JVM tests. Live integration remains unverified.

|State|Presentation|
|---|---|
|Loading|Keep the current scoped loading indicator. Do not flash empty content or data from another account.|
|Empty|Show empty only after an authorized successful empty result. A room with null lastVisibleMessage retains its title and creation timestamp, with no preview.|
|Error|Offer bounded retry after authorization. Hide protected content if validity is uncertain.|
|Unsupported|Retain existing DIRECT and GROUP behavior. No feature probing or fabricated badges.|
|Unknown|No read, unread, Seen or Delivered inference. Use a neutral avatar and omit unavailable sender names.|
|Revoked|Clear rows, preview, selection, cursors and cached receipt state before refresh or account switch.|

Only the latest visible persisted message supplies a preview. Display authorized text or a localized kind label for the first attachment, without filename or path. own is a boolean. senderDisplayName remains null. No peer identity inference or owner avatar reuse. Render current title and visibleUpdatedAt without constructing a preview from that date. A foreground visible item can contribute to an observed prefix only after rendering under the same current authority. No Android changes are requested before TV2 confirms binding.
