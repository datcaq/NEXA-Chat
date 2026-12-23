# G14 migration and rollback

Apply `db/groups-candidate/g14-current-send.sql` after `group-text.sql` in the disposable lineage. Verify beforehand that the membership-period and GROUP stream tables belong to that lineage. The forward migration adds one non-null marker defaulting to false for existing rows. It does not modify timestamps, cutoffs, period IDs or visibility revisions. Existing verified frontiers retain their meaning. Legacy NULL remains unverified. New SEND marks a row in the same transaction as sequence allocation and message insert.

After migration inspect existing NULL frontiers and verify that historic messages remain unmarked. The migration is exercised by the PostgreSQL test fixture, including a legacy ACTIVE owner created before the GROUP candidate migrations. The rollback is to disable the history opt-in and deploy the prior candidate if needed. Preserve the added column and audit history. Production schema activation requires its own approval.
