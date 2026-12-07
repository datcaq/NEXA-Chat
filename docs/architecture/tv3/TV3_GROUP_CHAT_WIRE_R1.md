# TV3 Group Chat Wire R1

**For TV1/TV2 review.** This wire uses the existing verified principal, shared conversation UUID and realtime connection. GROUP has its own authorization and visibility policy. DIRECT wire behavior and grant semantics remain separate. Source basis is the [approved direction for membership periods](../../group-01/PHASE2A_MEMBERSHIP_POLICY.md).

| Operation | Proposed R1 contract |
| --- | --- |
| REST SEND | `POST /api/v1/groups/{conversationId}/messages`, body `{clientMessageId: UUID, body: string}`. First committed message returns `201`; authorized exact retry returns `200`. |
| REST HISTORY | `GET /api/v1/groups/{conversationId}/messages?cursor=<opaque>&limit=50`. Response `{items: GroupMessage[], nextCursor: string|null}`. `limit` is 1–100. |
| WSS subscription | Existing `/realtime` session and generation. Use the existing subscription request for the GROUP conversation UUID after support is reviewed and enabled. |
| WSS SEND | `{type:"group.message.send",schemaVersion:1,conversationId,payload:{clientMessageId,body}}`. Dispatch to the same operation as REST. |
| WSS ACK | `{type:"group.message.ack",schemaVersion:1,conversationId,payload:{messageId,clientMessageId,serverSequence,persisted:true}}`, after commit and current admission. |
| WSS LIVE | `{type:"group.message.live",schemaVersion:1,conversationId,payload:GroupMessage}`, after commit and recipient admission. |

`GroupMessage` uses canonical UUID strings for `messageId`, `conversationId` and `senderUserId`, a positive decimal string for `serverSequence`, UTC ISO 8601 `createdAt`, `messageType: "TEXT"` and `body`. The sender identity derives from the server. Message v1 is TEXT. Attachment extension follows the reviewed Media wire.

| Condition | Proposed result |
| --- | --- |
| Missing, expired or revoked bearer | `401 UNAUTHENTICATED` |
| Hidden conversation or missing active membership | Concealed `404 NOT_FOUND` |
| Invalid input or cursor | `400 INVALID_REQUEST` or `400 INVALID_CURSOR` |
| Same operation with a different body | `409 IDEMPOTENCY_CONFLICT` following current authorization |
| Session, membership or DB dependency failure | `503 AUTHORITY_UNAVAILABLE` |

Use the same existing error-envelope shape with a GROUP-specific correlation. Ownership, body limits and cursor settings must be enforced on the server. WSS errors include the client operation ID only where it can be safely disclosed.

## Sequence, replay and recovery

Coordinate writers on the group conversation so membership changes and send commit have a deterministic order. The current session, active membership period, key conflict, persistence and positive sequence allocation are checked in that transaction. The retry key is scoped to the conversation, sender and client operation UUID, and immutable evidence includes the original membership period. Identical authorized retry returns the existing message and sequence. It never re-allocates a sequence or broadcasts a second LIVE. Recheck current admission before emitting ACK and queued LIVE. Release database locks before network writes.

History starts at the caller's latest active membership period. Cursor binds actor, conversation, period, visibility revision and fixed committed watermark. A reconnect uses authoritative history and the new realtime generation. A committed revoke invalidates new sends, history and delivery under an old subscription. In-flight transport guarantees must be specified at acceptance.

## Membership policy and open decisions

- Active membership gates GROUP resources. Pending invitations use their own invitee endpoints. GROUP-01 owner-only invitation and roster behavior remains available.
- Approved direction calls for a fresh membership period after an explicit new invitation, with history visible only from the latest period. Existing V1 per-user uniqueness precludes that implementation without a reviewed forward schema.
- Leave, remove, transfer and succession need an explicit transaction and role contract before routes are activated. TV1 and TV2 must review treatment of owner departure, admin powers, blocks between active members, retention and already-admitted traffic.
- TV2 reviews shared dispatch and Android mapping. TV1 reviews session, membership and privacy policy. TV3 owns the eventual GROUP database writes and transport admission. This branch publishes the wire for implementation review. No GROUP SEND/HISTORY or membership-transition API is registered here.
