# G14 · TV2 integration

Tested backend revision c5a6de7d3f801fa80485de47f71ed4326bec4f04. Production source matches 1ee61f3. Candidate codec 73194967791c88e806dd19995a579d824605000f is inactive. OWNER_REVIEW_PENDING. UUID placeholders below stand for canonical UUID strings. HTTPS needs the current bearer, WSS needs the same authenticated session. Identity always comes from the verified principal.

## Read authority

GET /api/v1/groups/{g}/membership-authority with no body is a repeatable no-store read. Example 200

```json
{"conversationId":"G","accountId":"A","sessionId":"S","membershipPeriodId":"P","membershipGeneration":"P","eligibilityEpoch":"1","visibilityRevision":"2","firstVisibleSequence":"4","status":"ACTIVE","role":"MEMBER","historyAvailable":true}
```

Generation equals the period UUID. The active role is OWNER, ADMIN or MEMBER. An unknown legacy frontier is null with historyAvailable false. The server can establish a prospective frontier under lock. A missing historical proof alone cannot be interpreted as a current ban. Neither joined_at nor client clocks prove visibility.

## Deliver and recover

Rejoin opens a different period. Under the stream lock the prospective cutoff is the last committed sequence plus one. History uses this inclusive cutoff. Subscription admission samples a second value, liveAfter, while binding the socket under the authority fence. Only later sequences may enter that binding. This internal exclusive watermark is absent from the Android DTO. A send racing registration is either earlier and recoverable by authorized history, or later and eligible for LIVE. After subscribing, fetch and reconcile history by messageId and sequence. WebSocket transport itself cannot guarantee delivery across a disconnect.

GET /api/v1/groups/{g}/messages?limit=50 with optional opaque cursor has no body. 200 example

```json
{"items":[{"messageId":"M","conversationId":"G","senderUserId":"A","serverSequence":"4","createdAt":"2026-12-15T03:00:00Z","messageType":"TEXT","body":"example"}],"nextCursor":null}
```

Limit 1–100. Newest first. The encrypted cursor binds actor, session, group, period, revision, inclusive cutoff, eligibility epoch, fixed watermark, exclusive before sequence, expiry and page size. A new first page may advance. A retired member gets 404. An old cursor after authorized rejoin gets 400 INVALID_CURSOR. Discard it. Legacy history may return 409 HISTORY_UNAVAILABLE. Do not silently return earlier messages.

POST /api/v1/groups/{g}/messages with JSON and current membership

```json
{"membershipPeriodId":"P","clientMessageId":"K","messageType":"TEXT","body":"example"}
```

201 on commit and 200 on admitted exact retry return `{"messageId":"M","clientMessageId":"K","serverSequence":"4","persisted":true}`. Changed payload can return 409 IDEMPOTENCY_CONFLICT. A retired period is concealed. No second LIVE on replay.

WSS /realtime after [subscription](TV3_H06_REVOCATION_CONTRACT.md)

```json
{"type":"group.message.send","schemaVersion":2,"conversationId":"G","connectionGeneration":"N","subscriptionId":"U","payload":{"membershipPeriodId":"P","clientMessageId":"K","body":"example"}}
```

group.message.ack uses schemaVersion 1, conversationId and the same ACK payload. group.message.live uses schemaVersion 1, connectionGeneration, subscriptionId, conversationId and a history item as payload. Stale subscriptions or periods give sync.error with payload.code NOT_FOUND. Never retry an old operation under a newly resolved period. A sample HTTP failure is `{"code":"NOT_FOUND","message":"Group not found","requestId":"R"}`. Other outcomes include 400 INVALID_REQUEST, 401 for invalid authentication and 503 AUTHORITY_UNAVAILABLE. Recheck authority on recovery.

## Regression witnesses

GroupWssCandidatePostgresTest holds sequence 3 before dispatch, removes the recipient and rejoins. The old period cannot send. An old cursor fails, the queued LIVE is dropped, and the new subscription receives sequence 4 with exactly one eligible history item. Stale binding and stale period are tested separately. Further cases exercise voluntary leave, stale mutation racing acceptance, subscribe vs SEND, delayed fanout, two sockets and duplicate operations. See [matrix](TV3_FINAL_TEST_MATRIX.md). No new SQL required.
