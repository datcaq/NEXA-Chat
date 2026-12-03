# TV3 — P0 POLICY-APPROVED IMPLEMENTATION REPORT

## Source pins

| Ref | Exact commit | Use |
| --- | --- | --- |
| `feature/tv3-p0-completion` before this change | `e250d4b3bbb4a0b5322f428d11abe5758ac83c68` | Direct parent and backup `refs/backup/tv3/p0-policy-approved-base` |
| `integration/day4-auth-groups-direct` | `e73d241cdc4ea02d677b6f1ae6f79962d68e61b2` | Inherited combined backend |
| TV1 authority | `78b2cfe1380c773963322fef96e6da9f14658974` | Existing policy interfaces and evaluator preserved byte-for-byte |
| TV1 regression input | `d275202e6faa7d7e9ed664956a6a50d0ca21ff0a` | Three original regression methods preserved byte-for-byte |
| TV2 DIRECT REST | `67af961c116bd5d39489756a95d0640d35c1d6fd` | Latest GitHub branch and [PR #35](https://github.com/datcaq/NEXA-Chat/pull/35) HEAD checked on 2026-12-03. Inspected for compatibility. |

TV1's implementation approval covers the A10/A13/A16 policy applied below. R08 stays default deny. The latest TV2 source was inspected and has no GitHub review recorded. Its Operations and cursor await owner wiring. PR #35 still includes a positive retired-replay test. TV2 must align that case with TV1's current default-deny policy before combined acceptance. The source [SHA-256 manifest](TV3_P0_POLICY_APPROVED.sha256) identifies the tested blobs. The report's containing commit is the exact review revision.

## A13 — Auth and relationship eligibility

The candidate trigger on `nexa_auth_candidate.accounts.enabled` advances the eligibility epoch in the same transaction as an Auth status transition. Explicit selection of the relationship enrollment state remains separate from Auth. The JDBC projection requires both Auth accounts to be enabled, both eligibility rows to exist and allow the pair, and no narrower pair denial. Authorization holds a shared lock on both eligibility rows. Auth transitions and relationship eligibility writers update those rows and exclude a concurrent authorization.

The lock order is the complete canonical pair set ordered by PostgreSQL advisory-lock key, sender client key when applicable, verified actor Auth fence, then the union of eligibility rows ordered by PostgreSQL UUID. An Auth status writer owns its Auth account row before changing its eligibility epoch and takes no pair lock. A future Auth batch writer must lock its complete account set in UUID order. Relationship-wide updates take only sorted eligibility rows. Pair enrollment finishes its Auth foreign-key checks before acquiring eligibility write locks. Policy rows for another pair can be staged while eligibility is changing and cannot grant access by themselves. Canonical OPEN and issuance evaluate authority inside the C5 transaction. After either an Auth or relationship eligibility change, a grant from older epochs cannot be reused when the account is enabled again.

## A16 — Actor history

`PostgresHistoryVisibility.read(VerifiedCaller, AccountPair, UUID conversation, long watermark)` returns the actor's `VisibleHistory` or an empty result for denial, with persistence failures propagated as unavailable. The reader checks the session and canonical conversation and intersects the actor's persisted, sorted inclusive ranges with the fixed watermark.

`PostgresHistoryVisibility.replace` rejects overlap and nonpositive ranges, merges adjacent entries for the same actor, and retains closed intervals with lifecycle revisions. The actor's disclosure row carries its own history revision. Pair-wide block/eligibility changes invalidate affected authorizations and relevant actor revisions; Auth and relationship eligibility epochs also prevent reuse across a disable/enable cycle. Changes to the other member's ACL or visible intervals and equivalent normalized interval rewrites leave the actor's revision unchanged. TV2 owns cursor encoding, key lookup, actor/conversation binding and R1 stale-revision mapping.

## A10-01 — Atomic storage and admission

`AtomicOriginalDisclosure.create(VerifiedCaller, AccountPair, UUID conversation, GrantKey, UUID clientKey, Supplier<Message>)` is a mandatory-transaction boundary for CREATED after TV2 resolves sender-wide idempotency under C5. The callback allocates the sequence and inserts the actual message. The writer independently requires a verified current session, eligible unblocked pair, Friendship/consent, matching active grant and generation, SEND_NEW, requested scope and a positive persisted policy for fresh original disclosure. It binds the disclosure to the precise server row inserted by that same PostgreSQL transaction. Any failure rolls back the insert, its disclosure and the sequence allocation. The trusted policy writer sets the policy in advance. The message API carries no visibility assertion.

`PostgresDirectAdmission.admit(VerifiedCaller, Outcome, Evidence, requestedText)` runs in a fresh transaction outside storage. `Evidence` contains both pairs and conversations, committed message UUID, sender-scoped client key, requested binding and original grant with generation. Admission checks both scopes again and matches the persisted immutable operation. CREATED and REPLAYED require the same conversation, binding and payload. CONFLICT is available only after both scopes admit and the immutable operation differs. The adapter returns ALLOWED, DENIED or UNAVAILABLE without a payload. A post-commit denial preserves the operation.

The persistent reader denies RETIRED_REPLAY and rejects original-operation disclosure even if a retired or historical row carries a positive flag. The pinned A10 regression explicitly asserts a former positive replay example. Its original method runs under a historical fixture confined to test source. Separate tests exercise the strict reader and final admission against persisted legacy flags. The fixture never participates in runtime or current-policy acceptance.

## Owner integration contract

| Operation | TV3 integration surface | TV2 responsibility |
| --- | --- | --- |
| Eligibility and grant facts | `PostgresRelationshipReader.lockAccounts(pairs)` then `read(actor, query)` through TV1's fenced evaluator. `Facts.pair()`, `Facts.grant()` and `Facts.lifecycle()` are the JDBC evidence for trusted adapters. | Verify session and lock the entire scope in the documented order. Return no client data directly from raw facts. |
| OPEN | `PostgresRelationshipWriter.issueForOpen(pair, actor, session)` | Invoke within the transaction that resolves or creates the canonical conversation. |
| CREATED | `AtomicOriginalDisclosure.create` | Supply the trusted principal and real sequence allocation and message insert in TV2's CREATED branch. |
| Final admission | `PostgresDirectAdmission.admit` | Map TV2's post-commit outcomes and exact wire responses from the TV3 verdict. Establish how TV2's package-local principal bridges to the trusted TV1/TV3 API. |
| HISTORY | `PostgresHistoryVisibility.read` | Apply the intervals with the same watermark and revision, then use the existing authenticated R1 cursor. |

The schema candidate lives in test resources and is applied after the Auth/Groups and DIRECT disposable foundations. No production bean registration, Flyway version allocation or change to V1 was needed.

## Files changed

- The JDBC and writer changes are in `PostgresRelationshipReader.java`, `PostgresRelationshipWriter.java`, `PostgresHistoryVisibility.java` and the new `PostgresDirectAdmission.java`.
- The DDL is in `schema-candidate.sql`.
- The PostgreSQL tests are in `PostgresRelationshipCandidateTest.java`.
- This report and `TV3_P0_POLICY_APPROVED.sha256` record test and source evidence.

## Executed tests

All commands used Java 21, Maven 3.9.11 and disposable PostgreSQL 16.16. The local evidence directory `test-artifacts/p0-policy-approved` contains the Maven command, exit code, log and Surefire XML for each run. Run the targeted selectors with `mvn.cmd -B -o -f backend/pom.xml -Dtest=<selector> test` and use a loopback PostgreSQL fixture with the Auth TLS test prerequisites for Auth and full verify.

| Suite | Exit | Passed | Failed | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: | ---: |
| A13 original | 0 | 1 | 0 | 0 | 0 |
| A16 original | 0 | 1 | 0 | 0 | 0 |
| A10-01 storage, final admission and R08 | 0 | 6 | 0 | 0 | 0 |
| A13 eligibility, canonical open and grant contention | 0 | 5 | 0 | 0 | 0 |
| A16 intervals, actor revisions and fixed watermark | 0 | 3 | 0 | 0 | 0 |
| DIRECT persistence | 0 | 21 | 0 | 0 | 0 |
| Auth HTTP/TLS and PostgreSQL | 0 | 13 | 0 | 0 | 0 |
| Groups HTTP and PostgreSQL | 0 | 20 | 0 | 0 | 0 |
| TV3 persistent relationship + DIRECT post-commit C5 regression | 0 | 34 | 0 | 0 | 0 |
| Full Maven verify | 0 | 156 | 0 | 0 | 2 |
| Isolated TV2 source: cursor and PostgreSQL history (TV2 fixture policy) | 0 | 4 | 0 | 0 | 0 |

Both full-verify skips are DIRECT HTTP acceptance tests. The isolated TV2 cursor run verifies actor/session and conversation binding and stale revision behavior at its pinned source. Combined admission, cursor wiring and HTTP behavior remain pending.

The initial C5 run exposed a retirement timestamp earlier than issuance and failed the PostgreSQL constraint. Grants and history intervals now clamp their ending timestamp to the opening timestamp if the database clock moves backward. The rerun includes a deterministic timestamp regression. The C5 log records waiter/blocker PostgreSQL PIDs, holder transaction IDs, and the observed ordering. Finished assertions check canonical pair presence or absence, grant generations, admitted or concealed operation, message/disclosure cardinality, no duplicate and rollback state.

## Remaining gates

- TV1 reviews this exact source revision, the Auth epoch trigger in disposable PostgreSQL, actor history semantics and default-deny replay before composition.
- TV2 confirms the exact wire/Operations revision and integrates the CREATED callback, verified principal, final admission verdicts and existing R1 cursor.
- TV3 then executes the combined HTTP matrix using the persistent adapters and actual TV2 Operations on disposable PostgreSQL. DIRECT REST/WSS production activation follows separate approval.

**P0 PARTIAL — EXTERNAL INTEGRATION**
