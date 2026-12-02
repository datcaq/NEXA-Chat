# P0 relationship schema and C5 compatibility

The branch starts at combined HEAD `e73d241cdc4ea02d677b6f1ae6f79962d68e61b2`. The TV1 port and evaluator are imported from `78b2cfe1380c773963322fef96e6da9f14658974`. The TV2 REST source remains `04036f36055f3175e8acd6375f4402896917d574`. The local R1 wire matrix is an approval candidate.

| Existing boundary | Candidate implementation | Owner decision |
| --- | --- | --- |
| TV1 `FencedRelationshipAuthority.Reader.read(UUID, Query)` | `PostgresRelationshipReader` reads actor-relative snapshot facts in the caller's writable transaction. Missing positive facts deny. SQL failure is propagated to the TV1 evaluator, which returns UNAVAILABLE. | TV1 reviews persistent policy mapping before wiring. |
| Identity and discoverability | Reuse `nexa_auth_candidate.accounts.enabled` and read `user_discovery_settings`. Pair-level eligibility overrides only narrow access. Missing settings deny discovery. | TV1 owns account/discovery transition policy. An account-wide writer must stabilize all affected pairs against concurrent pair creation before activation. |
| Friendship and directional interaction | `friend_requests`, `friendships`, `direct_consents`, `user_blocks` reference one canonical pair. Acceptance checks the pending recipient under the fence. Retirement preserves grants only where an independent basis survives. | TV1 owns the business policy applied by callers. Request creation, Contacts/Friend REST and discovery updates await their wire/policy approvals. |
| OPEN and SEND_NEW | OPEN evaluates the existing TV1 ACL without a grant. `issueForOpen` issues or reuses a caller-scoped grant for an already-created canonical DIRECT row. The future TV2 owner-composed open can call it inside the same transaction. | TV2 owns transactional created/replayed outcomes and the exact DTO. |
| Durable grant identity and history | Unique active grant per pair/direction, monotonically increasing generation, SQL guards for lifecycle and append-only history. Block retires both grants in the same transaction. Unblock does not reactivate them. | TV3 owns candidate schema and writer fence. No production version is allocated. |
| Disclosure and replay | Actor-relative metadata/history/requested-scope flags, separate metadata/history revisions and exact original-operation facts. The Reader matches persisted message UUID, sender, conversation and original grant before returning original permission. | TV1 approves real policy writers for these facts. History intervals, final conflict admission, sealed cursors and 401/503 wire mapping remain gated. |
| Session and transaction | Pair locks first, TV2 client key second where needed, then Auth session/account row fence. The writer uses the same DataSource and transaction manager. | The existing Auth/logout and TV2 DIRECT implementation stay intact. |

## Candidate application and lock protocol

Apply `backend/src/test/resources/db/relationship-candidate/schema-candidate.sql` in one transaction on a fresh disposable PostgreSQL database **after** V1, the DIRECT V2 test candidate and the Auth candidate. The file is outside Flyway migration paths and outside the runtime JAR. There are no new Spring beans or HTTP controllers.

Every pair write takes `pg_advisory_xact_lock(0x4e584441, hashtext(low || ':' || high))` before inserting or changing relationship rows. When a writer touches multiple pairs, it sorts the actual signed PostgreSQL lock keys and de-duplicates collisions. C5 exits at commit or rollback. A caller joining an outer transaction must acquire all affected pair locks before taking Auth or storage locks. Grant lifecycle and revision changes use the same transaction as the relationship mutation. Readers must enter via the already-fenced transaction.

Pair-specific eligibility is supported. The candidate does not update global Auth account eligibility or publish account-wide discovery writers. TV1/TV3 must agree on the cross-pair synchronization for those changes. The future TV2 runtime must apply current history intervals and final disclosure policy and wire the approved authority before enabling DIRECT REST.
