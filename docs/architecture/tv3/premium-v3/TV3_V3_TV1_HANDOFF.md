# TV1 immutable rendering handoff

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
