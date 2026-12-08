# TV3 full P0 completion candidate

**PARTIAL — owner decisions and independent acceptance remain required.** No P0 completion or Android acceptance is claimed.

Remote pins verified with Git on 2026-12-08:

| Owner | Remote branch | Exact HEAD |
| --- | --- | --- |
| TV3 base | `integration/tv3-final-p0-completion` | `5e66f4be6ff3c8806e22ceffe104c9fb3db49e53` |
| TV1 | `codex/tv1-groups-people-p0` | `e70d7ac95f8c89d438d8ea16a1e7a830a5fc729f` |
| TV2 | `feature/tv2-fast-track-p0` | `725476db9b3f225ebdc6347a1843d2fb52553d4f` |

The dedicated branch is `integration/tv3-full-p0-completion`, based on the verified TV3 base. The original checkout was `docs/tv3-day1-finalization` at `0bbb72a89138ae1439d0a9be7c9c76927ddea023`, with no tracked modifications. Its untracked reports and build artifacts were inventoried before switching. Tests use an archived backend in a separate evidence directory to preserve those build artifacts. No main merge, history rewrite, owner Android change, Auth lifecycle change, or V1 change is authorized by this work.

## Source audit and implementation matrix

| Feature | State at verified base | Missing work | Owner decision | Acceptance |
| --- | --- | --- | --- | --- |
| DIRECT media transfer | Authenticated streamed staging; content/digest limits; transactional PostgreSQL chunks and metadata; exact retry; chunk admission | Maintenance and broader HTTP failure/revocation evidence | Production storage/retention rollout | Real HTTP plus PostgreSQL |
| Attachment messaging | DIRECT accepts TEXT and rejects nonempty attachment IDs; TV2 has transfer metadata only | SEND fingerprint, transactional link, history and LIVE DTOs | TV2 immutable fingerprint/reference/DTO approval | BLOCKED; fixture linkage is not SEND evidence |
| Media retention | Disposable upload expiry is 24h; no cleanup worker | Explicit policy, bounded cleanup, reconciliation, retry and tombstones | Approved staging/unlinked durations and production policy | Cleanup implementation can run under synthetic test policy; activation BLOCKED |
| Invitations and PeopleDirectory | Executable OWNER invitation, friend/block/session checks, accept/reject and duplicate protection | Owner acceptance and Android/device validation | TV1 independent acceptance | HTTP/PostgreSQL PASS in final matrix |
| Membership periods | Stable V1 member identity, distinct rejoin period, one active period | Message boundary and revision fencing | Fresh rejoin/latest-period direction approved in `PHASE2A_MEMBERSHIP_POLICY.md`; legacy history bootstrap open | PostgreSQL isolation/concurrency |
| Leave/remove/OWNER lifecycle | No new mutation routes | Approved transition contract and endpoints | TV1 OWNER departure, remove/transfer/dissolution policy | BLOCKED; fixture retirement is not an approved mutation API |
| GROUP text | No persistent SEND/HISTORY runtime at base | REST response and legacy bootstrap review | TV2 route/DTO approval | Candidate PostgreSQL operation PASS; no REST route acceptance implied |
| GROUP realtime | Existing DIRECT `/realtime` transport only; TV2 GROUP codec dormant | Owner wire acceptance | TV2 shared subscription/error framing acceptance | TLS WSS/PostgreSQL candidate PASS; Android acceptance open |
| DIRECT/Auth/Contacts | Existing accepted paths and default DENY | Regression against new exact source | Existing accepted policy preserved | Full Maven verify plus original four TV1 tests |
| Production migrations | V1 plus disposable candidate scripts | Forward rollout allocation/review and prerequisites | Schema rollout approval | Migration review; production NOT RUN |

## Owner decision requests

These requests were prepared from the pinned source, not from assumed approvals. Independent implementation continues with all candidate flags off by default.

| Owner | Exact unresolved behavior | Recommendation | Security and client impact |
| --- | --- | --- | --- |
| TV1 | OWNER departure, transfer, dissolution and OWNER removal; member leave/remove authority | Retain current disabled mutations until one transaction/role policy is approved; recommend explicit transfer before OWNER leave | Avoid ownerless groups and invented Android transitions |
| TV1 | Initial message visibility of existing V1 memberships | Keep unknown boundaries denied; approve an explicit bootstrap before rollout | Prevent accidental historical disclosure; existing groups may remain unavailable to candidate messaging |
| TV2 | Attachment fingerprint, SEND attachment reference, HISTORY/LIVE metadata | Approve one canonical immutable definition binding attachment identity and integrity before extending existing DIRECT operation | Prevent conflicting retries and incompatible Android parsing; transfer alone cannot mark SENT |
| TV2 | GROUP REST SEND response, shared subscription and error frames | Review the existing R1 proposal and executable disposable shared-transport candidate | Keep generation/period isolation without claiming Android runtime integration |
| TV1/TV2 | Staging and unlinked media retention | Supply explicit approved durations and policy identifier; keep maintenance unregistered without opt-in | Avoid unauthorized deletion; linked attachments are never selected by unlinked expiry |

Short handoff: “Please review the exact candidate commits and the decision rows assigned to your owner. Media transfer does not settle a message. GROUP latest-period history is implemented only for known boundaries. Lifecycle mutations, attachment messaging, production retention and rollout remain gated. Supply the approved wire/policy revision; TV3 will rerun affected integration and combined regression before changing acceptance status.”

## Checkpoint status

| Checkpoint | Status |
| --- | --- |
| CP1 contract alignment | PARTIAL: pinned source inspected; missing owner contracts identified |
| CP2 media HTTP/PostgreSQL | PASS: exact-HEAD evidence, 16/16 focused tests |
| CP3 attachment SEND/HISTORY/LIVE | BLOCKED: immutable fingerprint/reference/DTO approval absent |
| CP4 membership lifecycle/invitations | PARTIAL: invitation and periods exist; lifecycle policy open |
| CP5 GROUP SEND/HISTORY | PASS: 35/35 GROUP suite; REST rollout remains gated |
| CP6 GROUP WSS/LIVE | PASS: 22/22 WSS suite; owner wire acceptance remains open |
| CP7 owner compatibility | APPROVE WITH CONDITIONS: pinned source comparison complete; independent Android acceptance NOT RUN |
| CP8 regression/publication | PASS: full Verify 309/309; source/evidence pushed and local/remote HEAD verified |

Historical `278 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED` belongs to the baseline and is not a result for this candidate.

## Exact-head verification evidence

The tested backend candidate HEAD is `d2ed57b8f5e73259093378c9e0621576d2f1cfc9`; publication commits `94c739fa266c5cda715aa7fa5e3d065718316860` and `0dac294` add only reports, manifests and sanitized evidence. The runner archived the tested backend into an isolated directory, used Java 21, Maven 3.9.16 and PostgreSQL 16.16, and restored the pre-existing worktree afterward. The published evidence directory is `evidence/tv3-full-p0-final-11/`.

| Suite | Tests | Pass | Fail | Error | Skipped | Status |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| Media | 16 | 16 | 0 | 0 | 0 | PASS |
| Groups | 35 | 35 | 0 | 0 | 0 | PASS |
| REST | 34 | 34 | 0 | 0 | 0 | PASS |
| Contacts | 31 | 31 | 0 | 0 | 0 | PASS |
| WSS | 22 | 22 | 0 | 0 | 0 | PASS |
| Original TV1 regressions | 4 | 4 | 0 | 0 | 0 | PASS |
| Combined | 46 | 46 | 0 | 0 | 0 | PASS |
| Full Maven Verify | 309 | 309 | 0 | 0 | 0 | PASS |

The evidence contains the exact commands, source/runtime metadata, sanitized Maven logs, Surefire XML and SHA-256 manifests. No production database or Android device test was run. The candidate remains **PARTIAL** because attachment SEND/HISTORY/LIVE, production retention/migration activation, GROUP lifecycle mutation policy, owner wire approval and Android acceptance are unresolved.
