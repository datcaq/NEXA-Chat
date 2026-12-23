# TV3 / TV1 backend compatibility

Status: **APPROVE WITH CONDITIONS for source and HTTP contract compatibility; independent TV1 acceptance NOT RUN.** No TV1 Android source or Auth lifecycle code was changed.

TV1 owner branch `codex/tv1-groups-people-p0` was fetched and verified at `e70d7ac95f8c89d438d8ea16a1e7a830a5fc729f`. The backend base and implementation pin are `5e66f4be6ff3c8806e22ceffe104c9fb3db49e53` plus the candidate commits identified in the parent completion report. The Android Auth seam remains `MainActivity.currentForegroundHome()` in the pinned owner source.

| TV1 client operation | Pinned client shape | TV3 server route / behavior | Compatibility status |
| --- | --- | --- | --- |
| Find person by exact phone | `POST /api/v1/groups/people/search?page=0`, body `{"phoneE164":"+12025550152"}`; client normalizes to E.164 | Search accepts one canonical E.164 field, then applies current Contacts and GROUP_INVITE authority; concealment is 404 | Source-compatible; real HTTP test in `Day7FullE2ePostgresTest` |
| List eligible friends | `GET /api/v1/groups/people/friends?page=0`; page `{items,hasNext,page}`; row `{id,displayName,eligible}` | Projects current eligible friends after backend invitation authority; bounded page | Source-compatible; test result recorded in final matrix |
| Create group | `POST /api/v1/groups` with `Idempotency-Key`, `{name,inviteeUserIds}` | Returns 201 on create with existing GROUP DTO; OWNER/ACTIVE is created transactionally | Source-compatible; existing PostgreSQL Group suite |
| Invite current friend | `POST /api/v1/groups/{id}/invitations`, `{inviteeUserIds:[UUID]}` | Current OWNER-only check, current eligible session and server-side relationship/block authority; duplicate pending protection | Source-compatible; test result recorded in final matrix |
| Accept / reject | `POST /api/v1/group-invitations/{id}/accept` or `/reject`; no body | Invitee identity is taken from JWT; state transition is committed under the group lock. An already processed request returns existing approved 409 semantics | Source-compatible; concurrency covered by PostgreSQL suite |
| Account switch / logout | Bound Retrofit, callback and cancellation to current foreground Auth account/epoch | All candidate routes derive actor/session from a current authenticated JWT and check backend session/revocation | Semantically compatible; Android/device interaction not run by TV3 |
| Current session generation | TV1 local account/epoch prevents stale callbacks | Server eligibility revision fences disable/enable on GROUP candidate cursor/subscription evidence; server session remains authoritative | Candidate compatibility; independently recheck after owner acceptance |

### Executable owner acceptance still required

The existing source has the APIs needed for invitation and PeopleDirectory. The candidate GROUP TEXT history and WSS operations use the same authenticated account/session model, but owner approval of their route/event behavior is still pending. No leave, remove, owner transfer or dissolution endpoint is registered. Existing ACTIVE-member blocks are an open policy decision and are not inferred from DIRECT rules. Existing GROUP periods do not receive an inferred historical sequence boundary; until an approved bootstrap is implemented, access fails closed.

The handoff procedure for TV1 is:

1. Run the `Groups` and `Rest` suites from the exact candidate evidence matrix.
2. Confirm owner-only invite, blocked-account denial, revoked-session denial, concurrent duplicate protection and C concealment in the recorded HTTP/PostgreSQL cases.
3. Review the lifecycle and legacy-history decision table in `TV3_GROUP_CHAT_CONTRACT_FINAL.md` before enabling any lifecycle mutation or legacy group messaging.
4. Run TV1's independent Android privacy acceptance with its current owner branch and candidate service; TV3 backend tests do not count as Device A/B acceptance.

| Required TV1 scenario | Candidate evidence location | TV3 status |
| --- | --- | --- |
| Owner searches eligible friend and invites | `Day7FullE2ePostgresTest` owner/PeopleDirectory cases and Group PostgreSQL suite | PASS in exact-head Groups/Combined evidence |
| Non-owner invitation denied | Group PostgreSQL and HTTP suites | PASS in exact-head Groups/Combined evidence |
| Blocked invitee denied | Group PostgreSQL and HTTP suites, both block directions | PASS in exact-head Groups/Combined evidence |
| Revoked session denied | Auth/session plus invitation/PostgreSQL tests | PASS in exact-head Groups/Combined evidence |
| C cannot discover protected group data | Group ACL / PeopleDirectory HTTP tests | PASS in exact-head Groups/Combined evidence |
| Concurrent duplicate invitation | Invitation uniqueness and race PostgreSQL tests | PASS in exact-head Groups/Combined evidence |
| Android account-switch / foreground lifecycle | TV1-owned instrumentation/device workflow | NOT RUN by TV3 |

No field, route or semantic mismatch was observed in the pinned PeopleDirectory adapter and the TV3 backend source during this comparison. Owner acceptance remains separate from that source compatibility finding.
