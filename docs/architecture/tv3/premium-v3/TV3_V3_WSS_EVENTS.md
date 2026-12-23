# Premium V3 • W1 exact candidate for TV2

No V3 frames are emitted. Existing /realtime, connection.ready, authenticated subscriptions, DIRECT and GROUP v2 continue unchanged. message.ack and group.message.ack mean PERSISTED_ACK only. Discovery of Inbox does not negotiate socket extensions. Require explicit bilateral subprotocol agreement for nexa.premium.v1 on the same authenticated /realtime socket before any V3 event. TV2 must confirm subprotocol compatibility. Without that agreement retain existing frames only. Never open a second socket.

See [TV2 alignment](TV3_V31_PROJECTION_ALIGNMENT.md). Treat these events as invalidations. No base or new snapshot ordering is guaranteed.

## Isolated implementation boundary

TV2 accepted SUMMARY_CHANGED as invalidation only. The disposable progress writer inserts stable IDs for SUMMARY_CHANGED and READ_ADVANCED in the same transaction as read progress. An internal, recipient-scoped consumer revalidates revision and lineage on dispatch. These rows are not socket DTOs. Consumers may observe only some revisions. Deduplicate by event identity and refetch on reconnect rather than infer missing events from arithmetic gaps. Peer receipts remain undisclosed.

## Envelope

See [complete synthetic JSON frames and recovery cases](TV3_V3_WSS_VECTORS.json). Required top-level fields only. eventId is a stable UUID per recipient event across retries. kind is one exact name below. conversationId and lineage are canonical UUIDs. conversationType DIRECT binds lineage to the recipient active directAuthorityId. GROUP binds it to the recipient active membershipPeriodId. visibilityRevision and revision are canonical decimal bigint strings. payload is an object. No user ID, device ID, sender, body, URL, count of GROUP readers or authorization token in an event.

|kind|Recipient scope and payload|Required capability and recovery|
|---|---|---|
|SUMMARY_CHANGED|Current authorized viewer, empty object|inbox.v1. Invalidate the current Inbox pages and fetch the first page again.|
|READ_ADVANCED|Reading account's authorized sessions, throughMessageId UUID and serverSequence decimal string|read-cursor.v1. Refresh current read state. No peer disclosure.|
|DELIVERY_CONFIRMED|Authorized original DIRECT sender only, messageId UUID and deliveredAt UTC instant|read-receipt.v1 and separately approved delivery support. Refresh HISTORY before changing durable presentation.|

All three streams are strictly increasing for distinct committed changes within recipient account, conversation type, conversation, lineage, visibility revision and kind. They are **monotonic, not contiguous**. A jump does not prove loss. Do not compare across domains, order by UUID or compare with Inbox item revision, snapshotRevision or message sequence. Cache by the same tuple plus local session and connection epoch. Dedupe eventId within that cache. Reject duplicate, old or equal revisions. On precondition mismatch hide stale data and reauthorize. A visibility mismatch cannot update local authority. A retired lineage cannot reset a new one. Use snapshots to reconcile. The recipient event ledger, after-commit worker and cross-instance delivery are unimplemented. Require authorization before enqueue and again at dispatch. No durable replay promise.

## Receipt reconciliation

Separate persistence, authenticated recipient delivery and observed read state. No inference between them. LIVE may invalidate but cannot prove delivery. HISTORY may merge only explicit authorized receipt fields from an agreed DTO within the same scope. Neither current HISTORY nor LIVE supplies V3 receipt truth. Missing support means unknown. Never synthesize false, zero, Delivered or Seen.

On reconnect invalidate pending event work, reauthenticate, rediscover, obtain fresh authority and authorized HISTORY/read snapshots, then resubscribe. On session restoration clear previous cache and begin unknown. Require fresh matching authorization before display. Devices share only committed scoped state. Once supported, deduplicate persistent acknowledgments per recipient, lineage and message across devices. Within one current scope retain newer authorized evidence independently for each receipt dimension. An older event or snapshot cannot regress progress. Revocation overrides monotonicity. Purge immediately on logout, account switch, session retirement, block, grant retirement or GROUP departure. Drop queued callbacks from the old epoch. Rejoin starts unknown on a new lineage. Never disclose individual GROUP readers.

The vector checker models these rules offline. No Android transport, negotiated Java socket, read persistence, multi-device test or production delivery is implied.
