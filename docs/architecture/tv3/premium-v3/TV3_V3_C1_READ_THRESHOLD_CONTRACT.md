# C1 • TV3 read threshold specification

C1 request fields accepted by TV2. The first visible prefix is a test-only initialization policy pending owner decision. The disposable controller executes both routes against isolated Flyway storage. There is no public mutation route or renderer signal. TV1 proposed an Android observation threshold of 500 ms. This remains unapproved and supplies no server evidence. No timing field is accepted.

## Identity and observation

DIRECT DirectRestContracts.TextMessage and GROUP GroupCandidateOperations.Message both expose messageId and serverSequence. Resolve the persisted messageId from authorized HISTORY in the current scope. Inbox lastVisibleMessage.id represents that same identity. Never send serverMessageId as an alias. Only the database server_sequence (positive bigint, decimal string on the wire) orders progress. UUID ordering, local timestamps, positions, pending items, LIVE alone and persistence ACK confer no read evidence.

The client must have a foreground conversation, the current account/session/authority and actually rendered visible content. Buffer observations until they form a contiguous prefix in **visible order**. The server can verify current visibility, identity, ordering and completeness of a claimed prefix. It cannot attest Android rendering. A highest ID alone does not suffice. observedMessageIds is required. Reject missing evidence rather than inferring it.

## Exact candidate requests

PUT /api/v1/conversations/{conversationId}/read-cursor with authenticated bearer and X-Direct-Authority (active grant UUID). For GROUP use PUT /api/v1/groups/{group}/read-cursor with bearer and membershipPeriodId in JSON, matching GROUP SEND. No actor ID, timestamp, sequence, aliases or other fields. UUIDs are canonical lowercase. visibilityRevision is a nonnegative canonical decimal bigint string.

DIRECT example with visible sequences 2 and 9 and hidden 3–8

```json
{"throughMessageId":"00000000-0000-4000-8000-000000000001","visibilityRevision":"17","observedMessageIds":["00000000-0000-4000-8000-000000000009","00000000-0000-4000-8000-000000000001"]}
```

GROUP example for a fresh active period with a single observed visible message

```json
{"membershipPeriodId":"00000000-0000-4000-8000-000000000005","throughMessageId":"00000000-0000-4000-8000-000000000001","visibilityRevision":"17","observedMessageIds":["00000000-0000-4000-8000-000000000001"]}
```

200 after commit and final revalidation, same response shape for both types. Return the current committed threshold even on an older valid retry.

```json
{"throughMessageId":"00000000-0000-4000-8000-000000000001","serverSequence":"9","visibilityRevision":"17","revision":"3"}
```

Negative example, missing the earlier visible sequence 2

```json
{"throughMessageId":"00000000-0000-4000-8000-000000000001","visibilityRevision":"17","observedMessageIds":["00000000-0000-4000-8000-000000000001"]}
```

```json
{"code":"INVALID_REQUEST","message":"Invalid request","requestId":"00000000-0000-4000-8000-000000000010","details":null,"retryAfterSeconds":null}
```

Unknown or foreign message vector

```json
{"throughMessageId":"00000000-0000-4000-8000-000000000099","visibilityRevision":"17","observedMessageIds":["00000000-0000-4000-8000-000000000099"]}
```

```json
{"code":"NOT_FOUND","message":"Resource not found","requestId":"00000000-0000-4000-8000-000000000011","details":null,"retryAfterSeconds":null}
```

## Required storage behavior before activation

1. Fence current session, account, conversation and authority using existing owner order. Resolve actor only from authentication. Scope storage by actor, conversation type and ID, and current lineage. Start unknown on rejoin or replacement. Require approved initialization before mutation. Never copy retired progress.
2. Unknown, future, unpersisted, hidden, cross-conversation or old-authority-only targets return identical 404 NOT_FOUND. Check access before revision. Changed visibility on an otherwise current scope returns 409 MEMBERSHIP_CHANGED. Clear observations, re-fetch and reauthorize. Missing auth returns 401 UNAUTHENTICATED and authority failure returns 503 AUTHORITY_UNAVAILABLE.
3. Lock the scoped cursor and compare against current persisted visible rows. For forward progress require a nonempty unique observed list ending at the target, in ascending visible order covering every visible message above current progress through target. A hidden interval creates no obligation. Any visible gap, duplicate ID or out-of-order evidence returns 400 INVALID_REQUEST. Split long prefixes into consecutive requests. Never count a hidden target.
4. Valid duplicate or lower target is a no-op without revision bump. For simultaneous devices serialize writes. Re-evaluate against committed progress, retry stale overlapping forward evidence after refetch. Never regress. Increment revision only for committed advancement. Return no retired threshold if access changes before disclosure.
5. ObservedReadWindow tests the prefix calculation with scoped server inputs only. It does not initialize state, perform persistence or enforce transport validation. The separate RecipientProgress disposable test adapter treats the first complete visible prefix as initialization. This is a test policy only. It cannot authorize application activation.
