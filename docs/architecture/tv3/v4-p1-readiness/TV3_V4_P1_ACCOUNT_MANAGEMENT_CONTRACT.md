# V4.1 account controls · proposed, inactive

Reuse Auth session fencing, hashed credentials, refresh families and User identity. Resolve actor from bearer. A fresh proof is single-purpose, short-lived, session-bound and consumed under the account lock. Do not trust a client verification boolean.

|Method under /api/v1|Request → response|Guard and atomic effects|
|---|---|---|
|GET /users/me/sessions|cursor → items[{id,current,lastSeen}],next|Own sessions only, opaque IDs, no token material|
|DELETE /users/me/sessions/{id}|empty → 204|Lock own session and revoke family and session together. Another account returns concealed 404|
|POST /auth/reauth|password,purpose → proof,expiresAt|Current session, existing password verifier, limit failures|
|POST /users/me/password|proof,newPassword → 204|Lock account, enforce password policy, replace hash, revoke all families and sessions including caller|
|POST /auth/recovery|identifier → 202|Uniform timing and response even for unknown identifier. Deliver through approved verified channel only|
|POST /auth/recovery/complete|token,newPassword → 204|Consume unused unexpired purpose-bound digest and change password in same transaction. Revoke all sessions|
|POST /users/me/phone/challenge|proof,newE164 → challengeId|Check existing identity, require independent control of new number|
|PUT /users/me/phone|challengeId,code,proof → 204|Fresh confirm proof, verify binding, unique canonical phone constraint, retire all sessions|
|POST /users/me/deletion|proof,confirmation → 202|Pending only after retention and GROUP succession approval. Freeze access, revoke credentials, sessions and grants before cleanup|

Generate 256 random bits for recovery. Store keyed digest with key version, subject, purpose, expiry and consumption time. Never log payloads, codes or proofs. Bound attempts per account, normalized identifier digest, IP and device with shared counters and resend cooldown. TV1 must set thresholds, identity assurance and delivery channel before activation. No paid provider selected.

Use 400 invalid/expired/reused proof without disclosing identity, 401 invalid session, 404 hidden target, 409 unavailable change or owner guard, 429 throttled, 503 unavailable with no-store. Serialize account mutations with existing account then session fences. Revalidate before responding. Reject owner deletion until transfer or dissolution is authorized. Separate removal of private media and profile identifiers from anonymized message references that other participants may lawfully retain. No irreversible purge until retention, backup expiry and legal hold rules exist.

Provider-free first tests on disposable Auth fixtures: list own sessions, foreign revoke, double revoke, refresh race, password rotation versus two devices and stale proof. Then test two concurrent token consumes, expiry, unknown-account equivalence, phone uniqueness race, SIM takeover and deletion under ownership or retention hold.
