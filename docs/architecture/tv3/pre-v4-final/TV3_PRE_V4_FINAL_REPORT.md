# PRE_V4_PARTIAL
Tested f392327813ed66b972b6f7124683699be32ab76b. Backend 730ba0c9cfda822ee9e44bd3415f4bbc794d245f. JAR e0d6e391b3feb9f47588c1a0c72c62271cb6d844e299367b4139e216a4e045b4.
Before: TV2-752325C3-ACCEPTANCE.md at 43692fb3ee3aa9bbb86daddbf18e46a8ad386c2f recorded two missed remote events in eight seconds. Local socket iteration missed remote subscribers.
After: a single serving scanner per JVM reads committed rows after the subscription watermark. Delivery still uses the viewer's policy and session at enqueue and dispatch. The two-node tests received 16/16 DIRECT frames before HISTORY, 361–887 ms from request including ACK. No production latency promise.
Opt-in DIRECT receipts verified with explicit ACK, read-before-delivery, restart, block and logout. A previous test hit 429. The test now uses the next database rate window. An intermediate expiry fixture encountered clock rollback. An explicit past expiry restored the test precondition. Historical Media 404 remains unresolved.
Public typed timeline and advanced Premium transports remain disabled. No APK or backup restore acceptance.
