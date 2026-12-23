# TV3 Phase 2 owner decisions

The starting branch tip and fetched tip matched at `babf27ba408a0daba7e4c980e00b460f481cbcbe`. The diff from tested source `9ae28071cbb088499feadaf8e68ea09dbb067d91` adds only `TV3_BACKEND_ACCEPTANCE_SLICES.md` and `TV3_BACKEND_ACCEPTANCE_{SOURCE,EVIDENCE,MOUNT}.sha256`. The local archive verified 141 source entries and 53 evidence entries. Its JAR hash is `c9851a3d9983f9655f5ea685f63d59f1a16f8f10bf87d10d87f58cebf446aabd`, built from `9ae2807`. PR #41 remained draft at `b794aa08dfe36c992af70963897b2f3e02cbea21`; review submissions and threads were empty. [Prior handoff](TV3_BACKEND_ACCEPTANCE_SLICES.md)

## TV1 handoff

AUTH-03 in Master Spec v2.0 calls for versioned profile edits for name, avatar, bio and app language. Technical document 02 separates public profile fields from phone data. TV1's profile branch at `64022eebcfba03baee452c855f3c6cd906849e1f` has a session-scoped local draft and avatar preview. Existing authenticated `GET /api/v1/users/me` returns own `id,displayName,bio,avatarUrl,profileComplete,version`; the Auth candidate persists `profile_version`. Exact existing GET naming is defined by `AuthRestController.Profile`. The following are proposals for owner decision, with no new routes registered.

| Item | Proposal for TV1 review | Status and next action |
| --- | --- | --- |
| Profile | `PATCH /api/v1/users/me`, example `{"version":7,"displayName":"An","bio":"Hello","appLanguage":"vi"}`. Permit only agreed editable fields and require at least one edit. Derive account and session from Auth. Update using account ID and expected version in one transaction, increment once, and return the refreshed own profile. Use 409 `PROFILE_VERSION_CONFLICT` on a stale version and 400 `INVALID_REQUEST` for invalid values or unknown fields. | PENDING OWNER APPROVAL. Confirm field limits, null semantics, language storage, version carrier and updated profile DTO. No PATCH concurrency integration run. |
| Avatar | Candidate `POST /api/v1/users/me/avatar` with one image, declared PNG/JPEG, proposed 2 MiB maximum and decoded dimension cap to confirm. Validate type and decoding, stage with generated IDs, and attach only to the authenticated own profile under its version check. Example response `{"avatarUrl":"/api/v1/users/me/avatar","version":8}`. Read scope and public avatar projection require an explicit policy. Remove unlinked staging blobs on failure and queue old blob cleanup after successful replacement. | PENDING OWNER APPROVAL. Confirm media type, size, dimensions, transport, durable storage, owner/public URL and cleanup requirements. No server avatar test run. |
| Block | Candidate `PUT /api/v1/users/me/blocks/{peer}`, `DELETE` on the same route, and own outgoing status `GET` returning `{"blocked":true}`. Mutation has no actor body or self-block. Reuse pair/account fences and the existing directional writer. Either direction denies applicable DIRECT operations and GROUP invitations. Unblocking one's own direction cannot remove the peer's block or restore a retired grant. | PENDING OWNER APPROVAL. Confirm routes, 204 behavior, concealed peer errors, whether Auth sessions remain valid and group-history treatment. Existing writer/Search policy has PostgreSQL coverage. No public mutation test run. |
| Privacy | Candidate `GET/PATCH /api/v1/users/me/privacy` with `{"discoverable":false}`, using the authenticated own account only. Candidate existing lookup treats missing settings as false. Existing PeopleDirectory search applies discoverability and invitation authority in PostgreSQL. | PENDING OWNER APPROVAL. Confirm defaults, whether existing contacts stay visible, concurrency/version and refresh behavior. No public mutation test run. |

Proposed mutation error bodies follow `{code,message,requestId}` with no-store. Shared decisions must settle the validation and compatibility details before a public route ships.

## TV2 handoff

TV2 GROUP host `ecd4f414ecc6e100fad34e6af35945f28ab19054` still has a fail-closed production resolver placeholder. TV1's host integration `3dda558c325b223ae8274ec56f9f2c831ab62d15` does not supply the missing resolver contract.

- **Resolver — PENDING OWNER APPROVAL.** Canonical group ID is conversation UUID. Existing authenticated current-period route returns `{periodId}`. The server's canonical membership generation is the period UUID. PostgreSQL also stores visibility revision and inclusive history cutoff. Cursor binds actor, session, group, period, eligibility, revision and snapshot. Resolve the current account and establish a new subscription on foreground/reconnect; treat concealed 404 as loss of authority and discard the old cursor and subscription. TV2 must confirm the required read projection before backend exposes revision or cutoff.
- **WSS SEND — PENDING OWNER APPROVAL.** Current WSS TEXT payload has `clientMessageId` and `body`. Committed retries bind to the stored sender period. Propose adding `membershipPeriodId` to the negotiated GROUP SEND envelope, then check it against server current period under the writer lock before allocation. A client UUID is a precondition and conveys no access. Existing REST equivalent is `{"membershipPeriodId":"<uuid>","clientMessageId":"<uuid>","messageType":"TEXT","body":"hello"}`. Exercise an old unpersisted operation through REST and retain a separate WSS gate until TV2 accepts the envelope and rollout.
- **Revocation — PENDING OWNER APPROVAL.** The default server idle sweep delay is 15 seconds between sweeps, plus scan duration. Enqueue and dispatch revalidate independently. HTTP re-subscription returns concealed 404 when authority is gone. The server scan does not guarantee an Android observation deadline. TV2 needs to specify the maximum stale window and choose bounded refresh or a versioned retirement event. Temporary authority failure should prevent dispatch, invalidate the affected binding and require fresh authorization before recovery.
- **Attachment lifecycle — PENDING OWNER APPROVAL.** Frozen DIRECT Media R1 upload/download is executable. Upload returns an expiring attachment UUID, with no linked message. Proposed SEND examples for review are `{"clientMessageId":"<uuid>","body":"caption","attachmentIds":["<uuid>"]}` and the same shape with an empty body for attachment-only, pending owner rules and period binding. Pin exact fingerprint bytes, ordered ID rules, count/type rules, ownership and expiry checks, atomic sequence/message/linkage, tombstone replay and expiry cleanup. Success ACK must follow commit and disclose only authorized linked metadata. HISTORY and LIVE must use the same authorized projection. Current GROUP REST TEXT rejects attachment fields before persistence. [Media R1](TV3_MEDIA_CONTRACT_R1_FINAL.md)

For the attachment decision, compare the [byte-level fingerprint vectors](p0-blocker-closure/ATTACHMENT_FINGERPRINT_VECTORS.md) alongside Media R1. The immutable SEND operation ID and the upload `Idempotency-Key` identify distinct actions. A duplicate upload may return the same pending attachment and still leaves the SEND unsettled.

## Joint acceptance

**BLOCKED** for shared device staging until TV1/TV2 have a mutually reachable trusted HTTPS/WSS origin, certificate chain and matching SAN, and independent test devices. ADB was unavailable from PATH and the checked SDK roots on this execution host, so device availability could not be verified here. Use the disposable Compose and A/B/C Auth fixtures in `backend/staging`. Exchange device credentials through a private channel. Verify source/JAR hash, runtime version, CA chain and hostname before connecting. Record run identifier, sanitized request IDs, UTC timestamps, commit/replay witnesses and PostgreSQL sequences. Keep the Compose/JAR run and cleanup evidence. [Existing disposable LAN procedure](TV3_DAY7_LAN_STAGING_REPORT.md)

| Device check | Expected result |
| --- | --- |
| A and B log in independently; C remains unrelated | Different Auth sessions, own profile and concealed cross-account access |
| DIRECT, friend relationship and GROUP invitation | Authorized ACK/LIVE, successful invite and accept, denied C |
| Leave/remove then rejoin and reconnect | Old history, cursor, subscription and pending SEND denied under old authority; new-period message works |
| Attachment upload, send and replay after wire approval | Upload remains unsettled until commit; consistent ACK/HISTORY/LIVE and no duplicate sequence/link |
| Block, privacy change and logout | Search/invite or DIRECT denied as policy requires; revoked token and stale binding rejected |

Combined Android A/B remains **NOT VERIFIED**. GROUP cutoff, REST TEXT and PeopleDirectory remain **READY FOR OWNER REVIEW**. Profile, Avatar, public Block and Privacy mutations, and combined attachment settlement remain **PENDING OWNER APPROVAL**.

## Acceptance tracker

| Item | Status |
| --- | --- |
| Published baseline source/JAR provenance | COMPLETE |
| G14 owner review | READY FOR OWNER REVIEW |
| GROUP REST SEND owner review | READY FOR OWNER REVIEW |
| PeopleDirectory owner review | READY FOR OWNER REVIEW |
| GROUP resolver approval | PENDING OWNER APPROVAL |
| WSS period contract approval | PENDING OWNER APPROVAL |
| Revocation observation approval | PENDING OWNER APPROVAL |
| GROUP WSS end-to-end Android integration | BLOCKED |
| DIRECT Media R1 upload and download | COMPLETE |
| GROUP media upload/download | PENDING OWNER APPROVAL |
| Attachment SEND settlement | PENDING OWNER APPROVAL |
| ACK/HISTORY/LIVE attachment projection | PENDING OWNER APPROVAL |
| Profile PATCH | PENDING OWNER APPROVAL |
| Avatar | PENDING OWNER APPROVAL |
| Block/Unblock public API | PENDING OWNER APPROVAL |
| Privacy/Discoverability public API | PENDING OWNER APPROVAL |
| Auth fixtures for disposable loopback | COMPLETE |
| Trusted staging reachable by both owner devices | BLOCKED |
| TV1 review package | READY FOR OWNER REVIEW |
| TV2 review package | READY FOR OWNER REVIEW |
| Combined Android A/B | NOT VERIFIED |

Current PostgreSQL regression, Maven Verify and final JAR provenance are recorded in the executable slice evidence below.

## Verified backend slice

- GROUP REST rejects duplicate JSON keys and trailing values before sequence allocation. Actual HTTP and TLS WSS rejoin coverage proves an unpersisted REST SEND from the retired period returns concealed 404.
- Tested source b13c684de6b55a4e27e6ede57d7654363785e3d3. JAR SHA-256 16b46137f5934f6463b296d1b09c33e49278403efd94da88e110cfdafda3a813.
- Disposable PostgreSQL 16.16. Logs, commands and Surefire XML are under test-artifacts/tv3-phase2-group-01/.
- Exact-JAR DIRECT HTTPS/WSS loopback and disposable Compose cleanup both exited 0. Runtime identity and TLS evidence are under test-artifacts/tv3-phase2-mounted-01/.
- [Source manifest](TV3_PHASE2_SOURCE.sha256) · [Evidence manifest](TV3_PHASE2_EVIDENCE.sha256) · [Mount manifest](TV3_PHASE2_MOUNT.sha256).

- GroupWss — 17 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- Verify — 325 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
