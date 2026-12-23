# G14 candidate compatibility contract

Current membership is tied to conversation UUID, actor UUID, period UUID and eligibility epoch. Auth supplies the current account and session. WSS additionally binds its connection generation and subscription UUID, and captures the last committed stream sequence while holding the conversation lock. A recipient can receive LIVE above that subscription watermark, subject to fresh period, visibility revision, authorization and session checks at enqueue and dispatch. The watermark scopes live delivery. It does not establish history eligibility.

Opt-in `GET /api/v1/groups/{group}/messages?limit=50&cursor=<opaque>` returns `{"items":[],"nextCursor":null}` for verified empty history. Items carry `messageId`, `conversationId`, `senderUserId`, `serverSequence` as a positive decimal string, UTC `createdAt`, `messageType` and `body`. Ordering is descending by sequence. The cursor authenticates conversation, actor, session, period, eligibility epoch, visibility revision, lower bound, snapshot watermark, exclusive page boundary, page size and expiry. Clients must discard a rejected cursor and request a fresh page with current authority.

| Result | Wire |
| --- | --- |
| Verified history | 200 with `items` and nullable `nextCursor` |
| Current member with NULL history frontier | 409 `HISTORY_UNAVAILABLE` |
| Invalid, expired or stale cursor for admitted history | 400 `INVALID_CURSOR` |
| Revoked or ineligible membership | Concealed 404 `NOT_FOUND` |
| Temporary database/authority failure | 503 `AUTHORITY_UNAVAILABLE` |

History responses carry no-store. The route requires the disposable profile and explicit GROUP history opt-in. An unverified frontier never becomes a history grant. Post-migration SEND marks new persisted rows internally so a legacy period cannot replay unverifiable historical rows.

Subscription retirement uses the existing shared transport. A queued item is rechecked and discarded on failure. Invalid group admission removes its subscription. A late fanout for a message at or below the subscription watermark is ignored before admission and leaves the new subscription active. There is no unsolicited retirement event. During idle time the client may have no immediate signal. On foreground refresh or reconnect, submit the existing subscription request with the current connection generation. A revoked member receives concealed denial. An old subscription ID is rejected when used with a new connection generation. TV2 review is required for any push retirement signal or new Android DTO.
