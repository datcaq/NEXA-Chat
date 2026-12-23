# Android coordination

TV1 reference c6c2498445db72f995e2a30cf5851cd85c54007c. Show controls by current role, protect OWNER departure, clear the retired room and refresh Inbox, Archive, Work and global unread after success. Never restore preferences from the old period. Archived unread is retained but excluded from the global count. Unknown is null.

TV2 reference 91b59f45b799b46e052c2ba105b3a5b5c9b45e09. Keep /realtime v2. POST /realtime/subscriptions with conversationId, X-Realtime-Connection from connection.ready and X-Nexa-Retirement: 1. Match subscription.retired by generation, subscription, conversation and period. Drop old queued data. Preserve unrelated rooms and the signed-in session. On reconnect, refresh current authority before resubscribing and reconcile history. Never infer liveAfter from firstVisibleSequence. Deduplicate ACK, LIVE and HISTORY by canonical messageId. Replay identical POST messages by clientMessageId with the same membershipPeriodId. A stale history cursor is 400 INVALID_CURSOR. Refetch from scratch after a new period.

Owner decision still needed before adding a new discovery key. No Android code changed. Complete device A/B verification separately.
