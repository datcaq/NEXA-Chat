# DIRECT block enforcement

Source `884ac9b00bff99b6b944dd4fd6dbaffca8e32b63`. Scope is a single disposable backend process with persistent PostgreSQL. The [owner endpoints](TV3_BLOCK_PRIVACY_API_CONTRACT.md) reuse PostgresRelationshipWriter.

1. Derive account and session from the resource-server principal. Sort the pair in PostgreSQL UUID order. Acquire the existing transaction advisory lock in namespace 0x4e584441. Where applicable, message operations order multiple actual lock keys, then lock the sender idempotency key.
2. Lock and verify the Auth account and session. Read current eligibility under the existing account fences where required. Directional block writes use the same transaction and pair lock as DIRECT authorization. An effective block retires active grants and revises history visibility. Pair-first ordering prevents a SEND waiting behind block from allocating a sequence.
3. FencedRelationshipAuthority requires an eligible unblocked pair in either direction for OPEN, SEND_NEW, METADATA, HISTORY, REQUESTED_SCOPE, ORIGINAL_OPERATION and discovery. SEND needs an exact active grant and current consent or friendship. Original disclosure separately matches the grant and operation. History additionally requires current disclosure and A16 intervals. R08 stays default deny. Existing messages remain stored.
4. An earlier committed SEND can survive later disclosure denial. No rollback of committed messages. DELETE does not revive grants, subscriptions or queued frames. Explicit OPEN can obtain a fresh grant under current policy. Existing history remains subject to independent authorization.

## Live delivery and observation

The HTTP PUT publishes an internal DirectBlocked event for the affected direct_pairs conversation. A BEFORE_COMMIT listener retires matching DIRECT subscriptions across local connections while the pair fence is held. Reserved and queued entries for that subscription are removed. Dispatch rechecks admission and compares subscription identity under the same monitor as retirement at the final socket write. An already admitted write can finish first. A rollback after invalidation can require resubscription. GROUP bindings, other conversations and account sessions remain separate.

No new unsolicited wire event. Existing subscription.closed only acknowledges explicit client closure. A blocked send uses the existing error shape below. The request ID is server generated.

```json
{"type":"sync.error","schemaVersion":1,"payload":{"code":"NOT_FOUND","message":"Resource not found","requestId":"<uuid>","details":null,"retryAfterSeconds":null}}
```

Protected REST reads, OPEN, SEND and resubscribe can return concealed 404. Authentication and authority errors retain existing 401/503 mapping. Existing terminal WSS errors use 1008 for invalid session and 1011 for authority failure. Reconnect requires a current authenticated generation and new subscription admission. On foreground refresh state, discard a denied binding and re-fetch authorized history. Idle heartbeat validates sessions. There is no guaranteed client observation deadline or push notification for silent block. The internal listener is JVM-local. A distributed retirement mechanism and cross-node ordering are prerequisites before scaling out. Other internal writer calls do not publish this controller event. They still use the persistent admission checks.

## Media and GROUP

DirectMediaR1 validates active authority before staging and again during insertion and final disclosure. A revoked upload cannot finalize under its old grant. Download checks linkage, HISTORY and the expected revision at admission and per 65,536-byte chunk. Stop at the next failed check. Previously admitted or buffered bytes cannot be recalled. No new attachment SEND or queued attachment wire is introduced. Existing linked test fixtures do not prove attachment SEND settlement.

G14 membership, OWNER and GROUP history are unchanged. Existing GROUP_INVITE and GROUP_ACCEPT rules require an eligible, discoverable and unblocked pair. No automatic removal, period retirement or GROUP SEND denial arises solely from a DIRECT block. See [matrix](TV3_P0_USER_API_TEST_MATRIX.md).
