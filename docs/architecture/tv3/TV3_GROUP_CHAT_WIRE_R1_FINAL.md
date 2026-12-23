# GROUP Chat R1 compatibility

**APPROVE WITH CONDITIONS for the Android codec.** TV2 `725476db9b3f225ebdc6347a1843d2fb52553d4f` matches the draft REST URL and GROUP frame shapes. Its codec is dormant. Subscription routing and persistent messaging runtime need an owner decision. [R1 wire](TV3_GROUP_CHAT_WIRE_R1.md).

| Operation | Wire verified against TV2 |
| --- | --- |
| REST SEND | `POST /api/v1/groups/{conversationId}/messages`, JSON `{clientMessageId,body}`. Proposed 201 created and 200 replay remain pending REST response acceptance. |
| REST HISTORY | `GET /api/v1/groups/{conversationId}/messages?limit=50&cursor=<opaque>`. JSON `{items,nextCursor}`. Cursor may be null. Limit 1–100. |
| WSS SEND | `group.message.send`, numeric schemaVersion 1, canonical conversation UUID, payload `{clientMessageId,body}`. |
| WSS ACK | `group.message.ack`, same version and conversation, payload `{messageId,clientMessageId,serverSequence,persisted:true}`. |
| WSS LIVE | `group.message.live`, same version and conversation, payload `GroupMessage`. |

Each `GroupMessage` has canonical UUIDs `messageId`, `conversationId` and `senderUserId`, positive decimal-string `serverSequence`, UTC `createdAt`, `messageType: "TEXT"` and non-null `body`. The Android codec accepts these fields and retires a stale generation. A new membership period must invalidate an old cursor and subscription. Proposed history cursor claims are actor, conversation, current period, visibility revision and committed watermark. Period, cursor and existing message UUID are server-controlled.

Admission is active-member and session scoped. Reconnect establishes a new generation before requesting authoritative history. Exact replay may reveal the admitted original only inside the same current period and must allocate zero additional sequences and broadcast zero additional LIVE events. Changed body produces a conflict only under current authorization. ACK follows commit. Each recipient is checked independently at enqueue and dispatch. Existing concealment applies to inactive members and unrelated users. Proposed 401/404/409/503 use the existing error envelope.

The candidate does not register these message routes. TV2 and TV3 must identify the shared subscription and error dispatch hook, and agree on the REST SEND response. TV1 and TV3 must resolve owner departure, remove authority and history boundaries for existing groups before activation. [Groups backend handoff](TV3_GROUP_BACKEND_HANDOFF.md).
