# H06 · observation and recovery

TV2 7319496 GroupCandidateWire checks type, schemaVersion, code, conversation, generation, subscription, period and revision. No new Android field. Opt-in is still OWNER_REVIEW_PENDING. Before connecting, validate the CA and hostname. Send the bearer in the WSS /realtime handshake. A valid READY yields a fresh connectionGeneration. Only one current connection per account and session. A second connection replaces the first.

POST /realtime/subscriptions uses that session's bearer, X-Realtime-Connection containing the READY generation and X-Nexa-Retirement set to 1. Body `{"conversationId":"G"}`. A 201 result `{"subscriptionId":"U","connectionGeneration":"N"}` creates a binding. Do not treat another POST as replay of the same UUID. A stale generation, inaccessible conversation or retired membership returns concealed 404. Invalid credentials return 401. Capacity or unavailable authority can return 503. No event subscription for legacy clients without opt-in.

```json
{"type":"subscription.retired","schemaVersion":1,"connectionGeneration":"N","subscriptionId":"U","conversationId":"G","membershipPeriodId":"P","visibilityRevision":"2","code":"NOT_FOUND"}
```

Match all fields to the current binding. Ignore stale and duplicate events. On a match invalidate visible data, pending sends and cursors. Do not infer the reason. On foreground, reconnect, network loss or delayed events suspend the old binding. GET /api/v1/groups/{g}/membership-authority, no body, as in [G14](TV3_GROUP_FIRST_DELIVERY_CONTRACT.md). A 404 clears the scope. A 503 keeps it suspended. A new authority requires fresh subscription and history. The WSS error envelope for a stale bound send is

```json
{"type":"sync.error","schemaVersion":1,"payload":{"code":"NOT_FOUND","message":"Resource not found","requestId":"R","details":null,"retryAfterSeconds":null}}
```

## Observation objective

The configured GROUP idle sweep is fixed delay after the preceding scan, 1–30 seconds, default 15, tested and staged at 2. An 8 second request-to-event ceiling is a disposable test criterion under healthy conditions. It is not a network SLA. Scan work, a stalled client, connectivity loss or a full queue preclude a guaranteed maximum. Admission checks remain mandatory before enqueue and dispatch. Never use a timer as authorization.

Remote test runs the HTTPS writer in a separate JVM. The server test JVM uses System.nanoTime before DELETE, immediately after 204, and when its WSS observer consumes the matching event. The latter interval measures time from HTTP acknowledgement, not the exact PostgreSQL commit instant. GET and stale resubscription also return 404, a repeated DELETE returns 204. An interrupted generation is closed before opening the live observer. The test also opens a new generation after retirement. [Measurements](TV3_FINAL_TEST_MATRIX.md).

DIRECT uses a separate per-conversation epoch in V6. Block and epoch mutation commit together. An opt-in remote socket sees subscription.retired with generation, subscription, conversation and NOT_FOUND, without GROUP period fields. A one-second scanner and current delivery fences consult PostgreSQL. Duplicate PUT then DELETE cannot revive the old epoch. Local precommit cancellation can invalidate a socket without a retirement notification. Require refresh on interruption. No claim of cross-node message fanout or guaranteed Android receipt.
