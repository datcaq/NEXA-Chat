# TV3 Premium V3.2 executable candidate

**Partial.** This release supersedes 27a51f2 for TV3. TV2 accepted isolated REST Inbox per the owner update. No shared staging or production deployment. R08 stays default deny and R05 remains rejected.

## Source and reproduction

|Pin|Value|
|---|---|
|Branch|codex/tv3-premium-v32-final-closure|
|Base|27a51f2e00994e2b43d483d2650e3071c24d0071|
|Tested source|74d994730f7ca274106824d572c52d9980338a9c|
|Tested tree|0b9916da38b27ef6dc74b8d57dad65b30d513a36|
|Backend subtree|01b9dd69fe170a51c0e440c4c1ec48281e8222e0|

Resolve the publication with `git log -1 --format=%H -- docs/architecture/tv3/premium-v3/v32/README.md`. The publication changes documentation and evidence only. Verify that publication:backend matches the tested subtree. [Exact SQL checksums](SQL.sha256) cover all SQL inputs, including fixtures. [Lineage](../TV3_V3_MIGRATION_PLAN.md) separates default V1, test-local V2 and candidate V3–V6.

From a clean tested checkout on Windows with PowerShell, JDK 21, Maven 3.9.16 offline cache, Docker and both postgres:16.16-alpine and postgres:16-alpine verified as PostgreSQL 16.16, run the following once per unused run name. The runner isolates disposable credentials and TLS. Test properties in GroupWssCandidatePostgresTest provision the candidate flags and a random per-context signing key.

```powershell
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead 74d994730f7ca274106824d572c52d9980338a9c -Suite GroupWss,Contacts -Maven (Get-Command mvn.cmd).Source -Jdk $env:JAVA_HOME -EvidenceRoot $env:TEMP -RunName premium-focus
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead 74d994730f7ca274106824d572c52d9980338a9c -Suite Verify -Maven (Get-Command mvn.cmd).Source -Jdk $env:JAVA_HOME -EvidenceRoot $env:TEMP -RunName premium-review
```

Then from the publication checkout with Python 3.10+ and jsonschema installed run the following.

```powershell
python docs/architecture/tv3/premium-v3/v32/verify_evidence.py "$env:TEMP/premium-focus" "$env:TEMP/premium-review"
python docs/architecture/tv3/premium-v3/v32/check_contracts.py
python docs/architecture/tv3/premium-v3/v32/restart_probe.py
```

## Verification

[Totals](test-totals.csv) show 26 GroupWss and 44 Contacts cases included in 365 Maven Verify passes. Both exits 0, no failures, errors or skips. JAR SHA-256 `f8038f134f8179c838753331a7e661e6cad5f417d433a697b94f28391bb80eef`. The JAR checksum identifies the tested bytes. Independent builds may differ. [Full evidence manifest](EVIDENCE.sha256) and [focused manifest](FOCUSED.sha256) identify local logs and XML without publishing sensitive runtime output.

## Executable scope

The Spring Boot JAR offers authenticated GET /api/v1/capabilities and GET /api/v1/inbox on the disposable combined host only. Enable profile direct-disposable-test and nexa.premium.discovery.enabled and nexa.premium.inbox.enabled. Supply nexa.premium.inbox.cursor-key as a dedicated Base64-encoded 32-byte random value shared by the intended replicas. Use the existing JWT and session authority. The following nexa.*.enabled prerequisites must also be true on that isolated host.

- auth.postgres-candidate and privacy.postgres-candidate
- groups.postgres-directory-candidate and groups.membership-period-candidate
- messaging.group-candidate, messaging.group-history-candidate and messaging.direct-rest

The harness supplies additional isolated host configuration. The JAR alone does not bootstrap the combined candidate schema. Leave nexa.premium.read-cursor.enabled and nexa.premium.read-receipt.enabled off. Discovery advertises inbox.v1 only when configured. Both progress capabilities remain false. The [OpenAPI](../TV3_V3_OPENAPI.yaml) and [vectors](../TV3_V3_VECTORS.json) cover ALL/GROUP, required nullable title and avatarRef, authorized previews and timestamps. Map lastVisibleMessage.id to Preview.messageId. Null unread is unknown. Use equality for snapshots, discard pagination on invalidation, refetch on reconnect and never reuse rows across account or authority changes. Cursor lifetime is 300 seconds absolute. See [C2](../TV3_V3_C2_CAPABILITY_CONTRACT.md) for errors.

## Verified boundaries

- GroupWssCandidatePostgresTest uses real authenticated HTTP against disposable PostgreSQL. Its test-only controller requires nexa.test.progress.enabled and is excluded from the JAR. [C1](../TV3_V3_C1_READ_THRESHOLD_CONTRACT.md) PUT /api/v1/conversations/{conversation}/read-cursor and PUT /api/v1/groups/{conversation}/read-cursor validate persisted visible observations. TV2 accepted the fields. Prefix initialization is experimental. The proposed Android 500 ms threshold has no server role.
- GET /__test/progress/inbox projects visible unread counts and supports UNREAD in that harness. PUT /__test/progress/{conversation}/{lineage}/{visibility}/delivery/{message} and GET /__test/progress/{conversation}/{lineage}/{visibility}/history/{message} cover the recipient's own durable evidence. No sender-facing Seen/Delivered or public HISTORY enrichment. Persistence ACK never implies delivery.
- Progress writes persist READ_ADVANCED and SUMMARY_CHANGED together with the cursor. Dispatch rechecks scope before the internal sink. SUMMARY_CHANGED only invalidates. No negotiated V3 frames or guaranteed contiguous socket sequence. [Existing WSS](../TV3_V3_WSS_EVENTS.md) stays unchanged. Offline contract checks do not prove live transport.
- The isolated Flyway location premium-candidate installs V20261218_1__recipient_progress.sql into premium_candidate_history once, then reapplication executes zero migrations. [Storage probe](storage.txt) compares pre-existing message rows before and after DDL and verifies sequence, revision, delivered, read and unread after PostgreSQL restart. Synthetic storage rows only. Concurrent sessions and a fresh service instance share state. Existing H06 cross-process revocation tests do not prove a V3 socket rollout.

## Remaining gates

TV1/TV2 must settle initial read state and recipient acknowledgment, device and disclosure rules. TV2/TV3 must agree bilateral WSS negotiation. TV3 must validate the target migration lineage, restored sessions and multi-instance event delivery before activation. Android reference 3bdb48b1d5c93d0ebc340e482322c59dede57a59 is owner-reported. No TV3 Android parser, physical-device or combined acceptance claim.
