# Isolated PostgreSQL 16.16

V1 through candidate overlays remain unchanged. Dedicated location classpath:v4-candidate and history v4_candidate_history, baseline 0, script V20261219_401__account_preferences.sql. Fresh Compose applies the SQL transactionally after Auth and serving overlays. The populated GroupWss fixture migrates with Flyway, validates, repeats with zero applications and compares conversation IDs. Use one bootstrap method per database. Do not run Flyway over the raw Compose tables.

v4_revision serializes each actor and kind. Presence in v4_preference denotes selection for exactly one lineage. v4_operation binds an actor and operation UUID across kinds. v4_password_attempts stores counters only. No historical preferences inferred. Duplicate key tests and forced overflow rollback are recorded in evidence/bounds5.log.txt. Session retirement uses the existing authoritative session row and retains hashed tombstones.

Before integration compare both branches’ registries and migration checksums. Keep V4 history separate from Premium lab and unified histories. Do not renumber applied scripts. Freeze writers, back up the candidate, migrate after account creation, verify and only then enable discovery. Disable flags before rollback and retain data. No shared database was upgraded. Review ledger retention and dormant lineage cleanup before production.

## Integration review

No V20261219_401 collision in the inspected origin/codex/tv3-premium-* refs. Baseline has V20261219_1 cancellation and V20261219_2 canonical ordering. Independent locations already reuse V1, V3, V4, V5 and V6. Combining these into one Flyway history would conflict. Recheck unpublished parallel work before integration. V1 remains unchanged.
