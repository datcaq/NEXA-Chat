# TV3 — P0 Combined Backend Integration & Acceptance

## Source revisions

| Source | Exact revision | Status |
| --- | --- | --- |
| TV1 Relationship/Privacy | `78b2cfe1380c773963322fef96e6da9f14658974` | Verified current branch HEAD. The evaluator and interface are inherited byte-for-byte. Review of the combined candidate remains requested. |
| TV1 regression pin | `d275202e6faa7d7e9ed664956a6a50d0ca21ff0a` | Verified current published regression HEAD. All three original tests remain unchanged. |
| TV2 DIRECT R1 | `67af961c116bd5d39489756a95d0640d35c1d6fd` | [PR #35](https://github.com/datcaq/NEXA-Chat/pull/35) remains draft at this HEAD. No review approval or affirmative owner reply to the existing integration request was found. |
| TV3 P0 completion | `d580412ee6a4b4962017c28a5af73cfc53ec45b7` | Direct parent of `integration/tv3-p0-combined-acceptance`. Backup ref `refs/backup/tv3/p0-combined-base`. |
| Prior combined backend | `e73d241cdc4ea02d677b6f1ae6f79962d68e61b2` | Ancestor of TV3 and direct parent of the TV2 candidate. |

The [SHA-256 source manifest](TV3_P0_COMBINED_ACCEPTANCE.sha256) records the immutable candidate blobs and exact owner inputs. Find the externally reviewable integration SHA in the commit containing this report.

## Runtime composition

`PersistentRelationshipConfiguration` registers the real JDBC Reader, TV1 evaluator, Relationship writer, actor history projection, atomic CREATED storage adapter and final admission adapter behind `nexa.privacy.postgres-candidate.enabled=true`. They reuse the host's JDBC DataSource, transaction manager and Auth session fence. The verified principal factory projects the existing Spring resource-server authentication, validates canonical UUID claims and checks expiry. Adapters still acquire the current Auth session fence in their transactions.

The existing canonical pair/key and Auth/eligibility lock ordering is preserved. The acceptance context applies the existing unversioned Auth and Relationship candidate SQL on a new disposable PostgreSQL database. There is no production migration or endpoint registration in this change.

## Executed acceptance

The dedicated suite starts the actual Spring HTTP server, TLS JWKS, Auth and Groups, and PostgreSQL 16.16. With three real Auth login responses, it checks token validation and session binding, own profile, active Group membership for owner/member, and concealed denial for the outsider. The fixture directly provisions initial Group membership. This run covers Groups read ACL and login/session integration. Group invitation-directory policy remains outside this check.

The same server context uses the real verified Auth caller and TV3 beans to authorize canonical DIRECT OPEN in a database transaction, issue a grant, run the atomic writer with the existing store's sequence allocation and insert callback, read actor intervals and check final post-commit decisions. The assertions cover one message and one disclosure, actor-relative history, account eligibility denial, both block directions, outsider send/history denial and replay admission of the same stored operation. These are PostgreSQL component checks. The TV2 HTTP handlers and sender idempotency dispatch remain gated. An HTTP logout from another thread waits on the atomic send transaction. The suite records actual waiter/blocker process IDs and a holder transaction ID. After logout, the old bearer returns 401 and final admission denies while the committed message survives.

| Outcome | Verification status |
| --- | --- |
| A/B/C login, JWT and session binding, /users/me and Groups read ACL | Passed over HTTP in the shared context. |
| OPEN, send persistence, history intervals, outsider denial and eligibility/block changes | Passed in PostgreSQL through the actual host-composed adapters. Combined DIRECT HTTP paths pending. |
| HTTP 201, HTTP retry/deduplication, GET/list/history/send, 404/401/503 DIRECT wire and cursor binding | Combined DIRECT HTTP acceptance pending on TV2 Operations and the exact approved wire. |
| A10 transaction, A13 eligibility/OPEN lock orders, A16 history revision and R08 | Passed by the TV3 PostgreSQL regressions in the full Maven run. |
| Concurrent send/logout and post-commit denial | Passed with real HTTP logout and PostgreSQL contention. DIRECT send came from the host-composed writer callback. |

## Reproduction and counts

Java 21, Maven 3.9.11, PostgreSQL 16.16. The local evidence directory `test-artifacts/p0-combined-acceptance` contains the executable PowerShell reproduction, command files, exit records, Surefire XML and `c5-concurrency.txt`.

| Command or suite | Exit | Passed | Failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: | ---: |
| `mvn.cmd -B -o -f backend/pom.xml -Dtest=CombinedPersistentBackendPostgresTest test` | 0 | 2 | 0 | 0 | 0 |
| `mvn.cmd -B -o -f backend/pom.xml verify` | 0 | 158 | 0 | 0 | 2 |
| Auth HTTP/TLS PostgreSQL regression in verify | 0 | 13 | 0 | 0 | 0 |
| Groups HTTP/PostgreSQL regression in verify | 0 | 20 | 0 | 0 | 0 |
| DIRECT storage PostgreSQL in verify | 0 | 21 | 0 | 0 | 0 |
| DIRECT response admission PostgreSQL in verify | 0 | 9 | 0 | 0 | 0 |
| TV3 persistent relationship PostgreSQL in verify | 0 | 25 | 0 | 0 | 0 |

Both skips are the existing `DirectRestPostgresTest` HTTP acceptance cases. The eight provisional controller tests in Maven verify exercise the controller boundary and do not certify combined DIRECT HTTP behavior.

## Owner dependencies

- TV1 reviews this exact integration SHA and confirms the existing strict Relationship/Privacy mapping for the combined runtime.
- TV2 confirms the exact R1 wire revision and supplies the real Operations wiring for OPEN, GET, LIST, SEND and HISTORY. The current source still includes an expected success case for retired replay. The combined contract requires R08 default deny. The TV2 adapter must connect CREATED to the atomic writer, post-commit outcomes to final admission and history to the actor intervals and the existing R1 cursor. Exact 401/404/503 mapping remains a TV2 wire decision.
- TV3 runs the full A/B/C DIRECT HTTP matrix on disposable PostgreSQL after that integration. Production activation requires explicit approval.

**P0 PARTIAL — EXTERNAL DEPENDENCIES**
