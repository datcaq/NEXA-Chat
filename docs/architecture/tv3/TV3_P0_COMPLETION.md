# TV3 — P0 Completion & Combined Acceptance Report

## A. Source pins and ancestry

| Owner | Branch or revision | Exact SHA | Consumption and approval |
| --- | --- | --- | --- |
| TV3 | `feature/tv3-p0-relationship-c5` | `1ee02ce85720bab1c83755dc9b9b020b1c8717d7` | Direct parent of this implementation. Contains the disposable relationship schema and C5 candidate. |
| TV1, TV2, TV3 | `integration/day4-auth-groups-direct` | `e73d241cdc4ea02d677b6f1ae6f79962d68e61b2` | Parent of TV3's baseline. Auth, Groups, DIRECT persistence and provisionally imported REST remain as inherited. |
| TV1 | `feature/tv1-p0-relationship-authority` | `78b2cfe1380c773963322fef96e6da9f14658974` | `RelationshipAuthority.java`, `FencedRelationshipAuthority.java` and `RelationshipAuthorityPostgresTest.java` inherited unchanged. Conditional A10 policy acceptance from TV1. Persistent mapping and runtime approval pending. |
| TV1 | Pinned regression commit, child of `1ee02ce` | `d275202e6faa7d7e9ed664956a6a50d0ca21ff0a` | Three unchanged `tv1A*` methods from `PostgresRelationshipCandidateTest.java`. Added TV3 setup and tests around them. |
| TV2 | `feature/tv2-d4-08-direct-rest`, [PR #35](https://github.com/datcaq/NEXA-Chat/pull/35) | `67af961c116bd5d39489756a95d0640d35c1d6fd` | Direct child of `e73d241`. Compared `DirectRestOperations`, `DirectRestCursor`, `DirectMessageStore`, `DirectMessagingService`, `DirectResponseAdmission`, controller and errors. Draft at this exact HEAD, with no approved review returned by GitHub. Comparison only. |

GitHub refs verified on 2026-12-03. Local backup is `refs/backup/tv3/p0-completion-base` at `1ee02ce`. GitHub main was `8b730dccc171c6d55fd8ae127448ed2b6c5f23a4`. The [SHA-256 manifest](TV3_P0_COMPLETION.sha256) hashes committed source bytes and the pinned original TV1 regression file.

## B. A13 account-wide eligibility

Explicit enrollment writes the first eligibility fact. An account update locks enrolled rows in PostgreSQL UUID order. Authorization locks the same rows in shared mode, requires both facts and applies the narrower pair overrides. Grant epochs invalidate old grants across eligibility disable and re-enable. A subsequent OPEN may retire a stale row and create a new generation.

Order for DIRECT is the full canonical pair lock set in signed PostgreSQL lock-key order (namespace `0x4e584441`), sender key where applicable, Auth session/account fence, eligibility rows in UUID order, and then operation data. Multi-pair operations call `PostgresRelationshipReader.lockAccounts(pairs)` after Auth and before any pair-local evaluation. A pure eligibility update acquires only its eligibility rows. Pair overrides take the complete pair set before changing account eligibility. `setPairEligibility(false)` applies an account-wide denial and the supplied pair overrides, while `setPairEligibility(true)` lifts the pair overrides. The explicit account writer can re-enable the account.

The unchanged A13 regression stages a relationship pair with consent and disclosure while the account update is open. Such policy rows carry no canonical conversation, grant or admitted response. The PostgreSQL tests separately hold canonical OPEN and grant issuance across a concurrent account update in both transaction orders, check old grant epochs, missing evidence, sorted updates and rollback.

## C. A16 actor-specific history

`PostgresHistoryVisibility.replace(pair, actor, conversation, intervals)` locks the pair and checks canonical membership, retires the previous intervals and saves the new intervals in one transaction. Inclusive bounds are positive. Overlaps fail and adjacent entries for the same actor and policy are coalesced. The database retains retired rows. Reapplying the same normalized intervals leaves the revision unchanged.

`PostgresHistoryVisibility.read(verifiedCaller, pair, conversation, watermark)` uses the current session and HISTORY decision, then reads the actor's persisted intervals in sequence order and clips at the supplied watermark. An actor ACL change increments only that actor's history revision. Bilateral block transitions, pair restrictions and eligibility changes invalidate cursors that depend on the affected shared facts. An empty interval set exposes no message.

The unchanged A16 regression and candidate interval tests cover positive bounds, disjoint ranges, coalescing, empty ranges, fixed snapshot after another insert, actor isolation, rollback and ACL/read lock ordering. TV2 still owns the authenticated cursor and final invalidation/error mapping.

## D. A10-01 original-operation disclosure

Proposed owner integration point is `AtomicOriginalDisclosure.create(VerifiedCaller, AccountPair, conversationId, GrantKey, clientMessageId, Supplier<Message>)`. DIRECT calls it only on transactional CREATED after taking the existing pair and sender key fences and resolving the key. The callback allocates the sequence and inserts the message. The writer requires a current Auth fence, matching active grant UUID and generation, affirmative SEND_NEW and REQUESTED_SCOPE, and a separate persisted original-scope policy fact that defaults to denial. The binding matches the actual PostgreSQL row inserted by the current top-level transaction. It records the authorization revision and immutable message/grant references and returns the stored message projection. The transaction manager rolls back the message, sequence and disclosure on failure.

The original A10 regression still uses the inherited administrative policy writer for an existing operation. The new CREATED boundary requires persisted policy and never sets retired replay. The focused tests cover one matching committed record, absence/wrong binding/wrong generation and SQL failure rollback, refusing a preexisting message, concurrent duplicate and session revocation after commit. The independent post-commit check exercises TV1 ORIGINAL_OPERATION. HTTP 201, wire conflict/replay and the retired replay policy remain acceptance gates.

## E. Combined backend composition

Candidate code uses the inherited application DataSource, transaction-manager type and Auth fence. The real persistent Reader, writers and unversioned relationship SQL are exercised together in a disposable PostgreSQL process. The accepted Auth/Groups/DIRECT code paths and default-off DIRECT REST gate stay in effect. The candidate SQL is under test resources, applied after V1, DIRECT V2 test SQL and Auth candidate SQL. The owner-approved app context with persistent DIRECT operations is pending.

## F. HTTP acceptance

Auth HTTP/TLS regression and Groups HTTP/PostgreSQL regression ran on the inherited foundations. The 2 DIRECT HTTP/PostgreSQL acceptance tests require `NEXA_D404_HTTP_URL` for an owner-approved combined runtime. The account A/B/C matrix, Groups persistent invite policy and DIRECT 201/cursor/replay/conflict scenarios in that runtime are pending.

## G. C5 concurrency

`pg_blocking_pids` and backend PIDs in the Maven log witness actual PostgreSQL waits over separate connections. The log records holder transaction IDs, release order and checked outcomes for both eligibility/OPEN orders, overlapping account writers, double grant issuance, history replacement/read, duplicate disclosure, block/send and Auth session revocation. Existing DIRECT PostgreSQL regressions also record separate storage and final admission transaction IDs.

## H. Maven full regression

Java 21, Maven 3.9.11, PostgreSQL 16.16. Raw Maven logs, process exit records and Surefire XML are retained under local `test-artifacts/p0-completion`. The Auth test database was bound to loopback with a temporary TLS trust store; the independent relationship test used a newly created Testcontainers database.

| Run | Command from checkout | Result |
| --- | --- | --- |
| Baseline red on TV1 assertions | `mvn.cmd -B -o -f backend/pom.xml "-Dtest=PostgresRelationshipCandidateTest#tv1A13ScopedEligibilityDoesNotCoverConcurrentNewPair+tv1A16PairRevisionCannotServeAsActorHistoryRevision" test` | Exit 1. A13 returned ALLOWED. A16 changed B's revision from 2 to 3. |
| Independent relationship candidate | `mvn.cmd -B -o -f backend/pom.xml -Dtest=PostgresRelationshipCandidateTest test` | Exit 0. 20 passed, 0 failures, 0 errors, 0 skipped. |
| Full regression | `mvn.cmd -B -o -f backend/pom.xml verify` | Exit 0. 151 passed, 0 failures, 0 errors, 2 skipped out of 153. Auth PostgreSQL/HTTP 13, Groups PostgreSQL/HTTP 20, DIRECT PostgreSQL persistence 21, DIRECT response admission PostgreSQL 9, persistent relationship candidate 20. |

## I. Files and commit history

Changes are confined to TV3 privacy Java sources, the relationship candidate SQL, the relationship PostgreSQL test and this report/manifest. The branch is `feature/tv3-p0-completion`. V1 and owner foundations can be verified against baseline using the manifest and Git diff.

## J. Owner decisions required

- **TV1 / Quốc Đạt:** approve the persisted eligibility enrollment and update policy, including coordination for any future Auth `accounts.enabled` writer. Approve mapping for actor intervals, the source of `fresh_original_permit` and explicit R08 retired replay. Review A13/A16 and the authority's compatibility with Groups eligibility/invite policy.
- **TV2 / Tiến Đạt:** publish the approved exact successor of PR #35. Confirm the transactional CREATED callback, use the verified principal for the TV3 writer, and gather the full pair/account lock set for cross-pair operations before evaluating authority. Map persistent history visibility into `DirectRestOperations.Policy.history` and retain R1 cursor encoding/key provider. Confirm post-commit final admission and concealed conflict/replay outcomes.
- **TV3 / Hoàng Phúc:** after those decisions, compose the persistent beans with the shared DataSource and transaction manager and run the Auth/Groups/DIRECT combined PostgreSQL HTTP matrix. Keep DIRECT default-off until acceptance and explicit activation approval.

## K. Verdict

`P0 PARTIAL — EXTERNAL OWNER APPROVAL` pending persistent runtime composition and DIRECT HTTP acceptance.
