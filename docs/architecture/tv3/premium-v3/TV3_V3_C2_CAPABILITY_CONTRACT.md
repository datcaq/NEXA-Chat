# C2 • Candidate discovery and Inbox failures

TV3 confirms the three capability names. TV2 accepted REST discovery and names. Bilateral socket negotiation remains open. No Android binding or production enablement.

## Authenticated discovery

After login, session restoration, account switch and reconnect, before enabling V3, issue GET /api/v1/capabilities with Authorization Bearer, no body or query. Uses existing resource-server JWT and the database session fence. No second authentication mechanism. 200 application/json with Cache-Control no-store. Booleans have positive meaning only within the current account, session and connection epoch. Discard late results from previous epochs.

```json
{"capabilities":{"inbox.v1":true,"read-cursor.v1":false,"read-receipt.v1":false}}
```

No prior extensible bootstrap field was found. Isolate negotiation from existing login, users/me, DIRECT/GROUP and connection.ready DTOs. Only configure discovery on hosts whose handoff explicitly includes C2. On older hosts or absent keys use existing behavior. Never probe feature endpoints to guess support. Failure to obtain discovery is unknown, withhold V3 and handle authentication/retry separately. Do not persist affirmative capability across sessions. No capability authorizes an individual operation.

## Candidate gates

Requires direct-disposable-test profile and nexa.premium.discovery.enabled=true. Otherwise neither route registers. Defaults off. The combined host must provision its disposable schemas first. Never supply key values in Git, command arguments or logs.

|Capability|Property under nexa.premium|Additional dependencies|
|---|---|---|
|inbox.v1|inbox.enabled|Independent of reads. Dedicated inbox.cursor-key as base64 of 32 secret random bytes shared by candidate instances. Auth and privacy postgres-candidate, GROUP postgres-directory-candidate and membership-period-candidate, messaging group-candidate, group-history-candidate and direct-rest enabled.|
|read-cursor.v1|read-cursor.enabled|Requires enabled Inbox and migrated isolated storage. Use only with a progress-aware decoder. Android 399dc958 rejects populated progress.|
|read-receipt.v1|read-receipt.enabled|Requires read-cursor.v1, R2 persistence and disclosure policy. Startup rejects inconsistent flags. No delivery or socket support implied.|

Disabled discovery has no route. With discovery enabled and Inbox disabled, the authenticated Inbox route returns 404 NOT_FOUND. Never translate unavailability into an empty Inbox. With Inbox enabled GET /api/v1/inbox accepts only filter ALL (default) or GROUP, limit 1–100 (default 20), and optional cursor. Each parameter may occur once. Omit cursor initially. With read-cursor.v1 also allow UNREAD and nullable progress fields. Unknown state does not qualify for UNREAD. Preserve filter and limit. Absolute TTL 300 seconds from initial snapshot issuance in epoch seconds. Reuse does not extend expiry. Invalid signature or scope is rejected before revealing expiry. Key replacement invalidates outstanding tokens. No prior-key overlap claimed.

## C2 compatibility vectors

```json
[
  {"discovery":null,"expected":"legacy"},
  {"discovery":{"capabilities":{}},"expected":"legacy"},
  {"discovery":{"capabilities":{"inbox.v1":false,"read-cursor.v1":false,"read-receipt.v1":false}},"expected":"legacy"},
  {"discovery":{"capabilities":{"inbox.v1":true,"read-cursor.v1":false,"read-receipt.v1":false}},"expected":"inbox-only"},
  {"readCursorFlag":false,"readReceiptFlag":true,"expected":"startup-rejected"}
]
```

## Stable Inbox errors

R1 fields code, message, requestId, details and retryAfterSeconds. The last two are null. Every row below discards the old continuation. Hide stale protected rows while reauthorizing. No changed identity or revision is returned.

|HTTP|Code|Reason|Retry|Discard snapshot|Page one|
|---|---|---|---|---|---|
|400|INVALID_REQUEST|Invalid query|Correct input|Yes|Yes|
|400|INVALID_CURSOR|Malformed, altered, different filter, limit, session or key|Once without token|Yes|Yes|
|409|CURSOR_EXPIRED|Now at or past deadline|Refresh|Yes|Yes|
|409|MEMBERSHIP_CHANGED|Changed snapshot, visibility, grant, period or retired lineage|Reauthorize and refresh|Yes|Yes|
|401|UNAUTHENTICATED|JWT or session invalid|Restore authentication and discover|Yes|Yes|
|404|NOT_FOUND|Unavailable resource or concealed denial|No blind retry|Yes|Only after discovery and authorization|
|503|AUTHORITY_UNAVAILABLE|Authority or storage unavailable|Bounded backoff|Yes|After recovery|

snapshotRevision is an opaque decimal HMAC fingerprint for equality only. Item revision is the latest visible sequence or 0 for an empty room. visibilityRevision belongs to the current actor and lineage. Never order snapshots globally. Compare only within the same visibility context.

## Independent V4 P1 candidate flags

The [serving OpenAPI](../final-runtime/serving-openapi.json) extends discovery with optional positive flags.
Omission means OFF. The isolated controller needs discovery enabled and direct-disposable-test or serving-candidate.
Apply the [V4 schema](../v4-p1-implementation/TV3_V4_P1_MIGRATION_REPORT.md) before enabling flags.

| Capability | Setting | Dependency |
|---|---|---|
| session-management.v1 | nexa.v4.sessions.enabled | database Auth |
| chat-archive.v1 | nexa.v4.archive.enabled | inbox.v1 |
| work-classification.v1 | nexa.v4.work.enabled | inbox.v1 |
| password-change.v1 | unavailable | awaiting proof policy |

Default OFF. No additional WSS protocol, receipts or Premium lab features.
