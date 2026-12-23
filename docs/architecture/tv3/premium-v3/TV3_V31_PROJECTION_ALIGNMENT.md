# V3.1 • Android projection alignment

TV3 fetched codex/tv2-premium-v31-inbox-projection at [ac39dba931c549da8ce657af834fd95cb43c4cc5](https://github.com/datcaq/NEXA-Chat/commit/ac39dba931c549da8ce657af834fd95cb43c4cc5) with parent [20f10302ac7498f2e6a735e9a9029730c0c51673](https://github.com/datcaq/NEXA-Chat/commit/20f10302ac7498f2e6a735e9a9029730c0c51673). TV2 reports successful focused and full Android Gradle JVM runs without numeric totals. TV3 independently compiled the published [state](https://github.com/datcaq/NEXA-Chat/blob/ac39dba931c549da8ce657af834fd95cb43c4cc5/app/src/main/java/com/nexa/chat/feature/messaging/inbox/PremiumInboxState.java) and [tests](https://github.com/datcaq/NEXA-Chat/blob/ac39dba931c549da8ce657af834fd95cb43c4cc5/app/src/test/java/com/nexa/chat/feature/messaging/inbox/PremiumInboxStateTest.java) from Git blobs in a temporary directory. JUnitCore executed those six tests successfully. The [projection probe](v32/tv2_projection_probe.py) constructs the published classes from synthetic fixture values. It does not deserialize network responses or run the Android app.

## Binding decisions

|Input|TV2 mapping and required behavior|
|---|---|
|GET /api/v1/capabilities|Check inbox.v1 in the authenticated account and session epoch. Keep existing paths when absent or false. No read or receipt capability in V3.1. [C2 flags and errors](TV3_V3_C2_CAPABILITY_CONTRACT.md).|
|GET /api/v1/inbox|ALL or GROUP. Fetch every nextCursor with identical filter and limit. Accumulate by request generation and snapshotRevision, never call snapshot for each page because it replaces all rows. Discard incomplete pages on change. A GROUP-only response must not replace a complete ALL cache.|
|conversationId and type|Canonical UUID and DIRECT or GROUP. Reject duplicate IDs. DIRECT requires directAuthorityId and null membershipPeriod, GROUP requires the reverse. Both keys required.|
|title, avatarRef|Required keys. Null title remains null in Summary. Never disclose a private name. Apply localized fallback at render time for authorized rows only. avatarRef is null. Denied rows are absent. Avoid calling trim on null in the legacy list.|
|lastVisibleMessage|Null for no visible message. Map wire id to Preview.messageId. Pass sequence as a decimal string, own as boolean, senderDisplayName null, kind and excerpt as supplied. For media use first item kind and null excerpt. Ignore pending items and never infer content from the timestamp.|
|visibleUpdatedAt|Parse RFC 3339 UTC with Instant.parse. Preserve fractional seconds. Sort descending then canonical UUID string ascending, consistent with PostgreSQL UUID ordering.|
|unreadCount and readThrough|Both required null in this candidate. The Java backend reserves Long fields while Android expects Integer and decimal String respectively. Before enabling, serialize readThrough as a decimal string and agree on unread overflow handling. Never narrow silently. UNREAD is local projection capability only, unavailable from current REST.|
|revision and visibilityRevision|Unsigned decimal strings. Row revision is the latest visible sequence or zero. It can stay unchanged when metadata changes. Visibility is actor and lineage scoped. Replace snapshots on changes. Never compare row revisions across visibility boundaries.|
|snapshotRevision|A decimal HMAC digest is compatible with snapshot validation. It is not monotonic. TV2 delta requires increasing snapshot revisions, matching base and a complete row. **Do not call delta with these tokens.** Use snapshot after complete authorized refetch. No incremental transport contract or deterministic gap inference.|
|Event identity and stale data|[WSS proposals](TV3_V3_WSS_EVENTS.md) carry eventId, per-kind monotonic non-contiguous revisions and lineage. They are not complete Summary deltas. Drop duplicates and old events. Invalidate and reload for authorized changes. No negotiated V3 event is active.|
|Account, epoch and session|Build Scope from trusted active Android identity before dispatch and compare it again on return. Server uses authenticated principal and session fence. A foreign-scope delta returns INVALIDATED without necessarily clearing the previous state. Explicitly invalidate the old reducer on logout, switch, reconnect or retirement. Reject callbacks from prior scopes.|
|Failure|For a 400 INVALID_CURSOR or 409 CURSOR_EXPIRED or MEMBERSHIP_CHANGED, clear snapshot and restart page one after reauthorization. TTL is absolute 300 seconds. See C2 for 401/404/503. No fallback to cached titles.|

## Reproduction

Run from the publication checkout with the TV2 pin fetched, Python 3.10+, JDK 21, JUnit 4.13.2 and Hamcrest Core 1.3. Arguments are the JDK root and paths to the two jars.

```powershell
python docs/architecture/tv3/premium-v3/v32/tv2_projection_probe.py $env:JAVA_HOME $junit $hamcrest
python docs/architecture/tv3/premium-v3/v32/check_contracts.py
```

[REST cases](TV3_V3_VECTORS.json) cover 1–10. Zero and positive unread counts appear in projectionOnly and are negative current-wire cases. [Event vectors](TV3_V3_WSS_VECTORS.json) cover 11–14 and reconnect. cursorErrors in the REST file covers 15–16. Stale and duplicate delta cases test reducer behavior only. No real network parser, live device or combined acceptance claimed.
