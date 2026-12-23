# Database release plan

Only V1__shared_conversations_and_group_invitations.sql is in the default Flyway location. Test-local db/direct-candidate/V2 is separate. Auth, relationship, membership-periods, group-text, G14, lifecycle and media candidate SQL run on disposable schemas. User API V3/V4, media V5 and revocation V6 have separate locations. backend/staging/init-db.sh applies mounted bootstrap SQL. File numbers do not establish shared Flyway history.

No migration allocated or applied to shared systems. For D1 collect read-only schema history per supported host, reconcile bootstrap against constraints and checksum history, confirm available versions, snapshot and restore to isolated PostgreSQL 16.16. Verify fresh install, upgrade, incumbent row digests, validate twice, FK failures, duplicate retry, lock timeout, concurrent writers, rollback and restart. Keep unknown state null. Release only after owner review. Roll back by disabling the new reader/writer and retaining additive tables. Never drop user records to revert.

This batch reader uses existing disposable objects. Repeated fixture creation is not a migration upgrade or restart test.

The isolated premium_candidate_history lineage baselines at 0 on the populated disposable host. V20261218_1__recipient_progress.sql applies only after prerequisite DIRECT grants and GROUP periods. The restart probe independently runs the SQL against 20,000 existing messages and checks an ordered row digest. No version is reserved on shared Flyway. Keep this location out of default scanning.
