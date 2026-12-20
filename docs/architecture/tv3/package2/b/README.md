# Package 2 account candidate

All routes OFF. No accepted capability key or Android wire was found on TV1 Final. The proposal in vectors.json uses application/json, POST under /api/v1, only the fields shown are required and non-null. Responses have no body. Invalid or expired proofs return 400. Malformed bodies must be rejected before release. Recovery initiation always returns 202 for canonical E.164 to avoid account enumeration.

Activation requires the isolated serving profile, nexa.package2.accounts.enabled, nexa.package2.accounts.ttl-seconds (1–300), an injected private AccountVerificationProvider, and reviewed security matchers for anonymous recovery and authenticated self-service. Preserve source and principal rate limits. No SMS provider ships here. Recovery uses a random 256-bit opaque bearer delivered out of band, not a short code. Notification delivery, external rate-limit acceptance, frontend and transport approval remain pending.

V502 depends on the existing auth schema and V401/V402. Reset locks the enabled account, consumes a live challenge bound to credential and phone, rotates bcrypt credentials and revokes every session family. Phone changes bind the challenge to the original session and target phone. The same UUID remains. Existing login rechecks phone under account lock. PostgreSQL uniqueness rejects colliding phone updates. Session retirement also prevents refresh. No new WebSocket event. WSS eviction needs separate runtime acceptance.

Deletion records only a confirmed, reauthenticated intent with a single idempotent operation per account. No execution worker exists. No history purge or account disablement. Owner, retention, relationship retirement and QR invalidation gates outstanding.

## Provider integration
Production and default profiles remain disabled. In the isolated candidate set NEXA_PACKAGE2_ACCOUNTS_ENABLED=true only with an approved AccountVerificationProvider bean, NEXA_PACKAGE2_ACCOUNTS_TTL_SECONDS supplied by policy, candidate migrations and reviewed security matchers. The provider must submit to a private delivery channel using credentials supplied externally and must never log the phone number or secret. A missing provider fails startup when enabled. Never wire the test mailbox into the JAR.

Anonymous recovery acknowledgement does not wait for database or provider work. The isolated dispatcher is in-memory and bounded to 64 pending tasks per JVM. Saturation yields 503 regardless of account. Restart can lose queued work. Production requires approved durable delivery, admission controls, abuse monitoring and a separate end-to-end timing review. The PostgreSQL test mailbox captures one random proof in test memory, with no public retrieval route.
