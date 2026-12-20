# Package 2 account candidate

All public routes OFF. The isolated launcher offers an explicit account probe. No accepted capability key or Android wire was found on TV1 Final. The proposal in vectors.json uses application/json, POST under /api/v1, only the fields shown are required and non-null. Responses have no body. Invalid or expired proofs return 400. Malformed bodies must be rejected before release. Canonical E.164 submissions acknowledge durable admission with 202 without looking up account existence. Saturation or store outage may return 503.

Activation requires the isolated serving profile, nexa.package2.accounts.enabled, nexa.package2.accounts.ttl-seconds (1–300), an injected private AccountVerificationProvider, and reviewed security matchers for anonymous recovery and authenticated self-service. Preserve source and principal rate limits. No SMS provider ships here. Recovery uses a random 256-bit opaque bearer delivered out of band, not a short code. Notification delivery, external rate-limit acceptance, frontend and transport approval remain pending.

V502 depends on the existing auth schema and V401/V402. Reset locks the enabled account, consumes a live challenge bound to credential and phone, rotates bcrypt credentials and revokes every session family. Phone changes bind the challenge to the original session and target phone. The same UUID remains. Existing login rechecks phone under account lock. PostgreSQL uniqueness rejects colliding phone updates. Session retirement also prevents refresh. No new WebSocket event. WSS eviction needs separate runtime acceptance.

## Approved deletion policy, isolated implementation

POST /users/me/deletion-requests invokes beginGrace. Migration 508 guards ownership and terminal account reactivation. Current OWNER must transfer or disband first. A successful request disables ordinary use, retires pending requests and invitations, QR and proofs, and revokes sessions. Cancellation requires the same operation, actor and current password under a persistent attempt budget. It halts finalization without enabling the account or restoring previous authority. Fresh credential and policy re-enrollment and cancellation transport remain pending. A private bounded worker marks due rows FINALIZED after 720 hours. No scheduling or destructive erasure is enabled.

Inventory before erasure includes Auth phone, password digest, refresh records, profile name and avatar, identity QR, verification proofs, direct grants and consent, group invites and periods, media ownership, call metadata and preferences. Require field-specific retention and historical display review before anonymization. Preserve shared message IDs, sequence, immutable reply bindings and authorization-gated media. Account challenge proofs currently use random 256-bit single-use tokens. SMS OTP exchange, attempt limits for short codes, external provider delivery and public provider acceptance remain blocked. Provider failures invalidate the dispatched proof before retry.

## Provider integration
Production and default profiles remain disabled. In the isolated candidate set NEXA_PACKAGE2_ACCOUNTS_ENABLED=true only with an approved AccountVerificationProvider bean, NEXA_PACKAGE2_ACCOUNTS_TTL_SECONDS supplied by policy, candidate migrations and reviewed security matchers. The provider must submit to a private delivery channel using credentials supplied externally and must never log the phone number or secret. A missing provider fails startup when enabled. PrivateDispatch stores encrypted proofs in PostgreSQL. Only the external lab probe reads the disposable mailbox. No real SMS delivery is configured.

## Recovery admission and provider readiness

In the opt-in isolated stack, POST recovery returns 202 after a committed encrypted intake write, without resolving whether a number exists. Invalid syntax returns 400. Overload returns 503 for known and unknown numbers. The current key must be available to every replica and survive restart. V516 uses a keyed target tag, AES-GCM with a domain-separated context, a maximum of 64 slots and duplicate coalescing. The pending intake lifetime is 180 seconds. Workers discard expired jobs. A consumed job clears ciphertext immediately and retains its tag for up to 10 seconds from arrival. Jobs use SKIP LOCKED and commit proof creation, private dispatch and intake completion together. The in-memory branch supports unit-test providers only.

PrivateDispatch.dispatchOne accepts an AccountVerificationProvider. The approved adapter must accept a bounded, idempotent private enqueue, enforce timeouts, use an externally mounted credential and avoid logging addresses and proofs. Dispatch errors retry after 10 seconds up to five attempts within proof validity. An external provider may have accepted delivery before transaction failure, so downstream deduplication is required. No production provider, numeric OTP, public proof lookup or SMS acceptance. The synthetic mailbox remains local. Public enablement also needs ingress abuse controls and a timing review.

## Retention inventory and dry run

| Data | Current behavior | Review before erasure |
|---|---|---|
| Account user_id, phone_e164, password_hash | Disabled on grace entry | Identity retention and reassignment |
| Sessions id, revoked_at and account eligibility | Revoke and fence immediately | Audit retention |
| Intake tag, sealed, received | Short-lived, processed only against current enabled accounts | Key rotation and backup expiry |
| Proof digest, binding, sealed dispatch | Invalidate on grace, expire on challenge deadline | Failed-delivery retention |
| QR issuer, retired_at and invitations, message requests | Retire pending authority | Audit references |
| Grace actor, operation, started_at, due_at, state | 720 hours then FINALIZED, no erasure | Legal hold, irreversible removal |
| Messages, sender IDs, sequence, media links | Preserve authorized history, opt-in finalized marker | Shared-content and attachment retention |

On an isolated backup clone only, open a read-only transaction. Aggregate counts by grace state and field presence. Check OWNER guards, retired sessions, pending invitations, requests and proof counts. Compare message identity, sequence and media linkage digests before and after the dry run. Roll back. Report aggregate counts only. TV1 must approve retention, anonymization, backup expiry and re-enrollment rules before a destructive worker can be considered. Cancellation with current password and operation before deadline never restores authority or a session.
