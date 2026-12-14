# TV3 executable backend slices

Baseline `72bc64141f3506cbbaadcbd78b099a7270a7c36d`. Reviewed TV1 GROUP host `3dda558c325b223ae8274ec56f9f2c831ab62d15`, TV1 profile draft `64022eebcfba03baee452c855f3c6cd906849e1f`, TV2 GROUP host `ecd4f414ecc6e100fad34e6af35945f28ab19054`, and PR #41 source `b794aa08dfe36c992af70963897b2f3e02cbea21`.

The Master Spec AUTH-03 describes GET/PATCH `/users/me`, editing name/avatar/bio/language with a version, and account isolation. Technical document 02 describes the public profile fields separately from phone data. CONTACT-01 and BLOCK-01 specify server policy and user flows. The 14-day checklist records Profile/Privacy as cross-owner dependencies. The reviewed TV1 profile branch is local draft and avatar preview. The reviewed TV2 host still uses a fail-closed production resolver placeholder.

| Slice | Status | Evidence or dependency |
| --- | --- | --- |
| 1 G14 and membership authority | READY FOR OWNER REVIEW | PostgreSQL blocker chain includes cutoff, HISTORY, invitation acceptance and removal. Existing period and cutoff tests cover cursor, LIVE and rejoin. |
| 2 GROUP API | APPROVE WITH CONDITIONS | Prior disposable backend publishes SEND/HISTORY, PeopleDirectory, lifecycle and TLS WSS. TV2 must pin authority resolution, old unpersisted WSS SEND and bounded Android retirement behavior. |
| 3 MEDIA | APPROVE WITH CONDITIONS | DIRECT upload/download R1 remains independently executable. Ordered attachment settlement, attachment-only SEND and projection require TV2 wire acceptance. GROUP linkage and per-chunk period access remain blocked on that contract. |
| 4 Profile | BLOCKED | Existing GET is TV1 Auth-owned. TV1 needs to confirm PATCH version placement, allowed fields and validation, profile response and conflict format, and avatar transport/linkage. |
| 5 Block and Privacy | BLOCKED | Existing server-side search and internal relationship writers are available. TV1 needs to confirm public write routes/DTOs, default discoverability and client recovery on settings changes. |
| 6 Auth and staging | APPROVE WITH CONDITIONS | Disposable Auth and prior exact-JAR HTTPS/WSS loopback were verified. Android needs a mutually reachable trusted origin and separate private device credentials. |
| 7 Combined acceptance | NOT VERIFIED | Physical Android run and independent owner decisions remain outstanding. |

[Existing GROUP contract](TV3_G14_CORRECTION_HANDOFF.md) · [DIRECT Media R1](TV3_MEDIA_CONTRACT_R1_FINAL.md)

## Slice 1 concurrency witness

On real PostgreSQL 16.16, the fixture takes the allocator row lock after sequence 1 commits. HTTP subscription admission acquires the conversation lock and waits for the allocator. While that lock is held, authenticated HTTP history, acceptance and removal all join the PostgreSQL blocking chain. Releasing the allocator yields the audited inclusive cutoff, a successful snapshot and invitation acceptance, and persisted retirement. The pre-cutoff message stays out of both legacy and newly admitted history. Existing TLS WSS checks exercise fresh SEND, ACK, LIVE and cursor rejection.

## GROUP TEXT and PeopleDirectory review

Candidate `POST /api/v1/groups/{group}/messages` accepts exactly `membershipPeriodId`, `clientMessageId`, `messageType` set to `TEXT`, and `body`. Both UUIDs use their canonical lowercase text. A body with `attachmentIds` or other unsupported fields returns `400 INVALID_REQUEST` with no-store before allocating a sequence. This prevents a client from mistakenly settling a media message as plain text. Valid created and replay responses retain the prior contract.

PeopleDirectory candidate routes are `POST /api/v1/groups/people/search?page=0` with `{"phoneE164":"+12025550687"}` and `GET /api/v1/groups/people/friends?page=0`. Both return `{items,hasNext,page}` with each item limited to `{id,displayName,eligible}`. Search requires discoverability and invitation authority. Either block direction conceals search and removes the peer from the picker. Current session authorization applies, and phone numbers are excluded from the view.

## Decisions needed for integration

- **TV1:** Review the exact `PATCH /users/me` version carrier and 409 envelope, field limits, language representation and avatar replacement/cleanup. Confirm that TV3 can add the dedicated persistence and transport without changing TV1's Auth controller. Supply the public Block/Unblock and Privacy read/write routes, update/idempotency semantics, initial discoverability rule and session refresh expectations. The existing relationship writer and search authority should remain the implementation basis.
- **TV2:** Confirm the production resolver data for period UUID, visibility revision and delivery cutoff, the SEND envelope for an unpersisted operation after rejoin, and the idle observation bound. Approve GROUP attachment upload authority, ordered linkage and duplicate rules, attachment-only representation, ACK/HISTORY/LIVE projection and download period binding before exposing attachment SEND. Compare exact bytes against [Media R1](TV3_MEDIA_CONTRACT_R1_FINAL.md).
- **Combined staging:** Confirm a shared trusted HTTPS/WSS origin, certificate chain and SAN, and separate A/B devices plus a private credentials channel. Loopback evidence can be independently reproduced using the packaged JAR and existing disposable runner.

## Executable results

- Tested source 9ae28071cbb088499feadaf8e68ea09dbb067d91, packaged JAR SHA-256 c9851a3d9983f9655f5ea685f63d59f1a16f8f10bf87d10d87f58cebf446aabd.
- Java 21, Maven 3.9.16, PostgreSQL 16.16. Commands, logs and Surefire XML are under test-artifacts/tv3-backend-slice2-03/. Source paths resolve under its tested-source folder.
- DIRECT HTTPS/WSS with the exact mounted JAR and disposable Compose cleanup both exited 0. Log and TLS identity are under test-artifacts/tv3-backend-slice2-mounted-03/. GROUP runs on the disposable integration host.
- Run slice1-01 observed two DIRECT rate-limit test timeouts during Verify. Run slice2-02 exposed three inherited policy fixture mismatches after enabling invitation policy in the Contacts test context. Both runs retain original logs and XML. The successor uses the GROUP policy host and freezes the actual gateway rate clock for the one timed test only. Runtime clocks retain their prior default.
- [Source manifest](TV3_BACKEND_ACCEPTANCE_SOURCE.sha256) · [Evidence manifest](TV3_BACKEND_ACCEPTANCE_EVIDENCE.sha256) · [Mount manifest](TV3_BACKEND_ACCEPTANCE_MOUNT.sha256).

- GroupWss — 17 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- Verify — 325 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
