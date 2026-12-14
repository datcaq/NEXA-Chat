# GROUP authority candidate

GET /api/v1/groups/{group}/membership-authority with authenticated bearer. 200 no-store. conversationId is the group UUID. accountId and sessionId come from the verified token. membershipGeneration equals the membershipPeriodId UUID. status is ACTIVE and role comes from the active conversation member. eligibilityEpoch, visibilityRevision and nullable firstVisibleSequence are decimal strings. historyAvailable is false for a null frontier. A change in membership, session or visibility invalidates cached access.

[History contract](TV3_G14_COMPATIBILITY_CONTRACT.md). No timestamp inference. On first eligible prospective admission, the locked stream watermark plus one becomes the inclusive frontier. An old period cannot read or send. Owner transfer alone does not grant older history. POST /api/v1/groups/{group}/messages with membershipPeriodId, clientMessageId, messageType TEXT and body. WSS group.message.send v2 carries the period in payload and connectionGeneration and subscriptionId on the envelope. Recheck under the current writer fence. ACK follows storage commit. No mandatory v2 activation.

GroupWss snapshot tv3-user-closure-g01 passed 18 tests on PostgreSQL 16.16. TV1 and TV2 review pending.
