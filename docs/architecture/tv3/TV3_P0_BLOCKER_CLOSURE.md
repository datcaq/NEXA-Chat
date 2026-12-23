# TV3 P0 blocker closure

Starting HEAD `cc506b9674455d588eaa22134f3f79d304ea6641` on `integration/tv3-final-p0-completion`. Recovery reference `backup/tv3-p0-before-lifecycle`. PR #41 source checked at `b794aa08dfe36c992af70963897b2f3e02cbea21`. TV1 approved G10–G14 in the execution brief. Attachment SEND, attachment-only, attachment ACK/HISTORY/LIVE and GROUP REST remain pending TV2. GROUP subscription compatibility remains partial.

## GROUP lifecycle candidate

The backend uses the existing Auth principal, PostgreSQL account/session fence, and group row lock shared by invitations and GROUP messaging. The actor may read their own current period. Reading another member's period requires current OWNER authority. Authenticated, opted-in candidate routes are under `/api/v1/groups/{group}`.

| Operation | Request | Success |
| --- | --- | --- |
| Resolve current period | `GET /members/{target}/current-period` | HTTP 200 `{"periodId":"<uuid>"}` |
| Leave | `POST /membership-periods/{period}/leave` | HTTP 204, including an exact repeat while that period is the latest and LEFT |
| Remove | `DELETE /members/{target}/periods/{period}` | HTTP 204 for the current owner removing an ADMIN or MEMBER, including exact repeats while that period is the latest and REMOVED |
| Transfer | `PUT /ownership/{operation}`, JSON `{"targetUserId":"<uuid>","targetPeriodId":"<uuid>"}` | HTTP 204, including an exact receipt replay in the original actor period |

The period in mutation paths prevents stale requests from affecting a later rejoin. Transfer changes the old OWNER to MEMBER and the target to OWNER in one transaction. Replaying an operation with changed target, target period or actor period yields 409. An active non-owner attempting an owner operation gets 403. Missing group, membership or stale period is concealed as 404. Last OWNER leave and self-removal return 409. Existing invitation eligibility and acceptance stay within the canonical group-lock order. The existing WSS recipient checks use active membership and period, including when dispatching items already queued.

## Schema inventory and migration

Apply V1, the disposable DIRECT V2 foundation, Auth/relationship candidates, GROUP `membership-periods.sql`, GROUP `group-text.sql`, then GROUP `lifecycle.sql` in a transaction on the disposable host. The lifecycle file is a forward migration candidate outside production Flyway. The candidate endpoints require `direct-disposable-test`, explicit lifecycle, periods, persistent directory, Auth and privacy settings.

Before migration, require exactly one ACTIVE OWNER per GROUP. The migration aborts on invalid data. The V1 partial unique index guards the maximum one active owner, while deferred triggers reject zero owners at commit. The transfer table starts empty and references existing period identities. Neither transfer receipts nor membership cutoffs need a backfill. Re-executing a data backfill has no effect because this slice performs none. The existing GROUP migration leaves unverifiable period boundaries NULL and refuses that history. Rejoin creates a fresh boundary from committed sequence state.

After migration run the same owner-count check and verify every transfer receipt references both actor and target periods. Preserve the original owner after any failed migration or transfer. For rollback, disable the lifecycle candidate routes and use the prior candidate executable. The forward tables can remain in place without discarding history. Production schema rollout needs separate approval.

Run these read-only checks on the disposable database. The first query must produce zero rows both before and after migration. The second inventories the periods that remain fail-closed for legacy history.

```sql
SELECT c.id, count(m.id) AS active_owners
FROM conversations c
LEFT JOIN conversation_members m ON m.conversation_id = c.id
  AND m.role = 'OWNER' AND m.status = 'ACTIVE'
WHERE c.type = 'GROUP'
GROUP BY c.id
HAVING count(m.id) <> 1;

SELECT count(*) AS periods_without_verified_cutoff
FROM group_candidate_membership_periods
WHERE first_visible_sequence IS NULL;
```

The executable migration aborts before creating lifecycle objects if the first check fails. Keep historical cutoffs without a verifiable source as NULL. Rejoining through a fresh invitation obtains a new period and committed sequence boundary.

## TV2 decisions

The reviewed TV2 mapper currently rejects nonempty attachment IDs. The recommended decision package keeps uploaded bytes separate from a committed message, uses ordered IDs plus the server digest in an immutable fingerprint, and applies the existing concealed admission semantics before returning any attachment metadata. TV2 needs to confirm attachment-only and mixed body rules, ACK/HISTORY/LIVE DTOs and replay handling. [Canonical proposal and executable vectors](TV3_ATTACHMENT_SEND_R1_DECISIONS.md).

For GROUP, confirm HTTP 201 on created SEND, 200 on same-period replay and 409 on changed admitted retry. Reuse the same committed message UUID, conversation, sender, sequence and timestamp as WSS. Confirm the proposed HISTORY page order and opaque cursor semantics. Confirm retry versus close for stale generation, invalid membership and unavailable authority on the shared subscription flow. Approval requires exact DTO comparisons and tests with real HTTP, WSS, PostgreSQL and rejoin. [GROUP wire proposal](../../tv3-full-p0/TV3_GROUP_CHAT_CONTRACT_FINAL.md).

## Runtime acceptance

The historical original-mounted JAR passed HTTPS/WSS loopback with independent A/B/C fixtures and restart recovery. Device-accessible HTTPS/WSS, current TLS, private credential delivery and physical Android A/B remain pending. [Runtime configuration and fixture instructions](TV3_VERIFIED_RUNTIME_HANDOFF.md).

## Verified slice

Exact tested source 8949552f4eaa42653759bc63bbfd3e21a083b6b7. Full Verify 317 PASS, focused GROUP WSS 9 PASS, exit 0 for both. The runtime SHA-256 is c6703bf95e4951e0515cea7c6d94a62eb102104f2342447195099944b9c20558. Local evidence sits in test-artifacts/tv3-lifecycle-closure-01.

[Reproducible test matrix](p0-blocker-closure/TEST_EXECUTION_MATRIX.md) · [TV2 review package](p0-blocker-closure/EVIDENCE_HANDOFF_TV2.md).
