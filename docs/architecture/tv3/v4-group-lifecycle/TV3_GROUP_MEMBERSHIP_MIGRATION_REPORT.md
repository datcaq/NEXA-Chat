# Database

No new migration. Use the unchanged bootstrap scripts mounted by stack.py. The original V1 identity and member FKs, stable member ID, single open period, terminal reason, fresh revision and deferred owner constraints remain. Rejoin creates a new visibility scope. Do not compare a visibility number without the period. V4 archive/work keys include the authority UUID. No blanket backfill.

Fresh serving uses ordered init-db.sh, raw progress plus V401 and V402. Lab adds the opt-in Premium Flyway history. Populated clone checks use separate premium_lab_history and v4_candidate_history, both orders, intentional collision, rollback, recovery, repeat verification and V401 to V402 with existing preferences. No repair. Bootstrapped databases are not adopted into new Flyway histories. lifecycle_races.py verified retired authority on restart and an ended period in a restored clone. The lab restored attachments, voice and history digests.
