# Realtime review

EXISTING one authenticated /realtime socket. Re-establish connection.ready and authorized subscriptions after reconnect. Refresh history through scoped REST after a gap. Ignore stale connection generations. message.ack and group.message.ack confirm persistence only. Keep current v2 GROUP and DIRECT retirement behavior unchanged.

PROPOSED, no new events emitted. Each event has eventId, kind, conversationId, conversationType, lineage, revision, visibilityRevision and payload. Require version negotiation. Deduplicate by eventId in session scope. Order by actor, conversation, lineage and stream. Revisions in unrelated streams cannot be compared.

|Kind|Candidate payload|Recovery|
|---|---|---|
|SUMMARY_CHANGED|empty invalidation|Read approved summary again|
|READ_ADVANCED|readThrough and unreadCount|Reload current actor state|
|DELIVERY_CONFIRMED|messageId and deliveredAt|Reconcile durable recipient acknowledgments|
|REACTION_CHANGED|messageId and authorized aggregate|Reload visible message|

Require atomic mutation plus durable state, after-commit publication, recipient authorization before enqueue and dispatch, idle revoke checks and stale generation rejection. Snapshot invalidation can lose notifications and therefore requires authoritative reads on reconnect. An outbox would require transactionally stored rows, worker leases, deduplication, retry and retention across instances. No guaranteed replay or V3 fanout implementation.
