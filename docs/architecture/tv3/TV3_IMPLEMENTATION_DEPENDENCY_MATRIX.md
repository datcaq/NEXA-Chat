# TV3-IMP-01 — Implementation dependency matrix

29/11/2026, Asia/Saigon. Status snapshot from [baseline revalidation](TV3_IMP01_BASELINE_REVALIDATION.md). Implementation acceptance, owners and test procedures are listed in the [work package](TV3_IMPLEMENTATION_WORK_PACKAGE.md).

## Gating by task

| Task | Status | Requires | Who supplies it | Evidence that closes the dependency |
| --- | --- | --- | --- | --- |
| WP-001 Accept/Reject test | READY | Groups #6 pinned source, isolated Docker/PostgreSQL toolchain | TV3 | Existing `respond` behavior supports an independent test-only branch. New targeted execution remains NOT RUN |
| WP-002 Flyway | BLOCKED | D08/C6 governance, DB custodian, target lineage | TV3 coordinates, all affected owners and environment custodian | Exact ADR scopes, sanitized target history/checksum/config, drift and authorized upgrade/restore baseline |
| WP-003 Physical TX | BLOCKED | Shared authority and transaction/final admission | TV1/TV2/TV3 | Explicit candidate selection with bounded cross-instance ordering, crash/recovery, revocation, outbox and unknown-commit evidence. Current recorded choice DEFER |
| WP-004 Period/history | BLOCKED | WP-002/003, C1 exact wire/cutover, authorized schema | TV2 allocator/wire, TV3 policy/schema, TV1 privacy | Commit-safe J/L, S/H separation, future floor, old-period fencing, legacy mapping and affected-owner sign-off |
| WP-005 Controlled invitation | BLOCKED | WP-003/004, C4 eligibility/409/recovery/durable facts | TV1 current eligibility, TV2 event/allocator, TV3 lifecycle | Exact authority/state transitions and atomic outcome proof for new invitation/period. Existing fixture cases alone cover initial flow |
| WP-006 Per-message receipts | BLOCKED | WP-003/004, C2/C3 wire and phase acceptance | TV1 privacy, TV2 storage/device/wire, TV3 disclosure | Authorized sender/own projection, no former/peer/high-water disclosure, durable device/viewport evidence and approved P0 phase record |
| WP-007 Production adapters | BLOCKED | WP-003, shared principal/GroupDirectory, App Shell and transport | TV1 App Shell/Auth, TV2 navigation/transport, TV3 Groups | Exact integration revisions and real account-switch/revoke/final admission/termination verification |
| WP-008 Aggregation and activation | DEFERRED | WP-002–007, C3, separately authorized phase | All owners | Formal phase decision and full P0 rubric, later measured activation evidence |

## Checkpoint resolution matrix

Review #17 at `89dbc824c76618d278398a96dd4777dcf8ee3f3b` is a COMMENTED, scoped TV2 concurrence with conditions. It records seven ACCEPT and 23 ACCEPT WITH CONDITIONS at the review level. The [published TV2 evidence at #19](https://github.com/datcaq/NEXA-Chat/tree/8c9375f57ae31d0cde59e7d86cf90b4da3cd7fa0/docs/architecture/tv2) is a documentation branch. Original FIX3 stays 21 OPEN / 9 CONFLICT / 0 APPROVED.

| Condition | Current evidence | Unmet gate and impact |
| --- | --- | --- |
| C1 S/H | Technical alignment: GROUP J+1 floor against message snapshot S and actual eligible committed messages, H for event coverage. Keep period/floor even when empty | TV1/TV2/TV3 scoped shared design and TV2 exact wire/allocator proof. Gates WP-004 and dependents |
| C2 receipts | TV3 privacy-first and TV2 scoped concurrence for sender-per-message and own | Exact wire, device persistence/merge, privacy invalidation and final-view projection. Gates WP-006 |
| C3 phase/P0 | No aggregate this phase, obligations remain | Explicit team record for phase vs full P0. WP-006 acceptance and WP-008 deferral |
| C4 invitation | Separate owner-managed invitation, fresh period, no auto expiry and processed409 selected for TV3 scope | Exact current authority integrations, atomic membership/period/floor/facts and authorized unknown-commit recovery. Gates WP-005 |
| C5 physical | Candidate options documented, TX DEFER | Multi-instance protocol and failure/capacity/final admission evidence. Gates WP-003 and dependent writes |
| C6 lineage/provenance | Source V1 hash and isolated Testcontainers evidence, D08 governance direction, authored full ADR proposal | Named DB custodian and installed target history, ADR adoption and bounded historical approvals. Gates WP-002 |

WP-001 uses the existing invitation workflow, without relying on any of C1–C6 to change it. The focused verification is planned for an isolated container with pre-existing V1. Every proposed test count and exit for work packages remains N/A until execution. Historical counts/commands/exits are in the [test evidence ledger](TV3_IMP01_BASELINE_REVALIDATION.md#d-database-flyway-và-evidence-test).

Day 1 Exit remains open. No scoped checkpoint minutes closing the required dependencies were found in checked sources. CONTRACT-01F and Day 2 require their own authorization. Source work beyond WP-001 still depends on the gates above.
