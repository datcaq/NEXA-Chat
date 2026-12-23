# Storage map

|Source|Existing relationships and boundaries|
|---|---|
|public.users, conversations, conversation_members|Member FKs to user and conversation, unique conversation/user, ACTIVE and single active owner index. last_read_message_id alone cannot encode visibility or lineage.|
|nexa_auth_candidate.accounts, sessions, refresh_credentials, private_avatars|Session belongs to user. Session ID, revocation, expiry and enabled account required. Private avatars remain owner scoped.|
|nexa_relationship_candidate|account_eligibility fences both accounts. relationship_pairs links canonical accounts. user_blocks is directional. direct_disclosure_policies and direct_history_intervals are directional. direct_authority_grants binds pair, actor side, conversation, eligibility revisions, generation and lifecycle.|
|public.direct_pairs, direct_text_messages|Canonical pair references member identities. Sender FK scoped to conversation. Unique sender/client key and conversation/server sequence.|
|public.group_candidate_streams, group_candidate_membership_periods, group_candidate_text_messages|Stream references conversation. Message sender_period_id, conversation_id and sender_id reference the period identity. Visibility starts at first_visible_sequence. Null cutoff denied.|
|public.media_candidate_uploads, media_candidate_chunks|Ownership and settlement in DirectMediaR1, ordered media_items and media_fingerprint on DIRECT message. No payload copied to a new table.|

Proposed only: conversation_read_state key (actor_id, conversation_type, conversation_id, authority_lineage_id), read_through_sequence, revision, updated_at. Composite lineage validation needs distinct DIRECT grant and GROUP period FK paths. Add message lookup by scoped conversation/id before quote FKs. Reaction unique by message/actor with revision and durable operation ledger by actor/operation. Keep tombstones for idempotency. The read-state test overlay below is isolated from production.

## Disposable read-state overlay

backend/src/main/resources/premium-candidate/V20261218_1__recipient_progress.sql adds scoped progress, receipts and premium_invalidation in a dedicated Flyway location. GroupWssCandidatePostgresTest installs it after GROUP period keys and candidate DIRECT grants exist. No shared Flyway number is reserved.

- premium_actor_lineage anchors user/conversation membership, references the full GROUP period key or DIRECT grant and checks DIRECT actor side and conversation via a database trigger. Access always requires fresh server admission. Existing records cannot confer authority.
- premium_read_cursor adds visibility revision to the primary key. Missing rows mean unknown. A complete observed prefix initializes from the first visible persisted message in the test policy. Serialize on the scope row. Compare the previous sequence in the upsert and leave duplicates unchanged. Store server sequence, threshold identity, revision and timestamp.
- premium_recipient_receipt separates READ and DELIVERED with a composite uniqueness constraint. Only incoming visible messages are eligible. The candidate enforces message visibility in the fenced service, without a message FK across both storage tables. No receipt disclosure endpoint exists.
- The test adapter uses actual COUNT over visible incoming messages after the cursor. The maximum comes from the admitted latest visible row. Re-evaluate against current scope for each action. A new lineage or visibility revision has unknown state. No cursor inheritance or retroactive grant mapping.
- The two-session test reconstructs the service with a new key while retaining PostgreSQL. See v32/storage.txt for the separate PostgreSQL restart test. Production needs device proof, approved initialization, supported migration paths, plan and load tests, rollback and restart rehearsal.
