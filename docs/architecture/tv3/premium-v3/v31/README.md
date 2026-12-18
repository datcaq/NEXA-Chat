# TV3 Premium V3.1 and V3.2 candidate

Historical evidence. See [current executable results](../v32/README.md) for the owner addendum and latest acceptance.

Partial. Internal Inbox runs inside the combined disposable backend. No public Inbox capability is registered. No migration, production setting, Android code or staging environment changed. R08 remains default deny and R05 production remains rejected.

## Source

- Successor branch `codex/tv3-premium-v3-inbox-read-receipts` from `4981b91231dcbddcea0e7ca3839832504a184b14`.
- Tested source `5bea3fbc659ac7e601ca588b91c2095db19713f2`, tree `3dfa12f2275da8f75cfd3e1caa8c31baa8295701`, backend subtree `0ee072e68868d16c614d793c2526c230c883a9f4`.
- Resolve the documentation commit using `git log -1 --format=%H -- docs/architecture/tv3/premium-v3/v31/README.md`. Compare its backend subtree to the tested source. This is an intermediate checkpoint only.

## Executable boundary

InboxHost accepts an authenticated Spring principal, filter, limit and optional continuation. The caller cannot specify account, session, grant, period or watermark. It discovers GROUP rows in database UUID order and DIRECT pairs by complete keyset iteration. It locks group conversations, sorted pair keys, session and accounts before projection. Existing metadata and history policy, active membership, session validity and PostgreSQL visibility predicates still apply. Current authority revisions join lineage and watermark in the signed continuation. The snapshot is recomputed on each page. This is internal validation, pending I2 review for mixed lock order, drift and key rollover.

Empty rooms use creation time. Only visible messages contribute to previews. Text is limited to 160 characters. Single attachments use stored media type without filename, bytes or excerpt. Multiple attachments retain an internal MEDIA tag with no approved public mapping. Unknown avatar, unread and read-through values stay null. Missing peer titles use the existing Direct chat fallback. There is no read-state inference.

Large-group test time includes provisioning. Admission still performs per-room checks and holds locks through projection. Measure query cost, lock contention and concurrent membership churn before enabling a public API. A successful 1,025-room test makes no throughput guarantee. No 1,025-grant DIRECT load test was run.

## Acceptance and owner decisions

|Area|Observed result|Next decision|
|---|---|---|
|Inbox 1–13|Internal PostgreSQL coverage for DIRECT, GROUP, mixed pagination, hidden latest, empty room, PDF, cursor tampering, expiry and invalidation, logout, account isolation, block/unblock, leave/removal/rejoin. HTTP exercised existing operations only. No Inbox HTTP or dedicated host session-expiry test.|TV1 and TV2 I1 approve DTO, capability and title. TV2 and TV3 I2 approve error mapping, ordering, cursor lifetime, key rotation and revision semantics.|
|Read 14–17|No durable cursor, initialization or concurrent advancement. Future/hidden acknowledgment tests not run.|TV1 and TV2 R1 decide observation and initialization. DB owners D1 approve lineage and allocation.|
|Unread 18|Unknown. No persisted count, index, query plan or UNREAD filter.|R1 and D1 as above.|
|Delivery 19–20|No recipient acknowledgment storage, multi-device dedup or restart test.|TV2 and TV3 R2 approve device proof and aggregation. D1 required.|
|Read receipt|No read disclosure. Existing ACK only proves storage.|R1, R2 and D1 including GROUP privacy.|
|Realtime 21–22|Current socket regression only. No new event dispatch, stale-event tests, replay or cross-instance V3 acceptance.|TV2 W1 approve negotiated envelope and commit/dispatch semantics.|
|Old clients 23|Backend regression scope in results. No client binary certification.|TV1 and TV2 verify exact builds separately.|
|Android|No device or UI binding in this run.|TV1 and TV2 after contract approval.|

## TV1 and TV2 review package

TV1 should retain the existing UI path and unknown-value handling. Review [UI projection](../TV3_V3_TV1_HANDOFF.md) and [ownership decisions](../TV3_V3_CONTRACT_DECISIONS.md). TV2 should keep existing ACK semantics and socket negotiation. Review [transport and errors](../TV3_V3_TV2_HANDOFF.md) and [events](../TV3_V3_WSS_EVENTS.md). [Draft OpenAPI](../TV3_V3_OPENAPI.yaml) still declares x-implemented false. [DTO and WSS samples](../TV3_V3_VECTORS.json) are synthetic proposals only. Internal Java records and exceptions are private. No owner signoff is implied.

## Reproduce

Use a clean checkout of the tested commit with JDK 21, Maven 3.9.16, warmed offline cache, Docker and both postgres:16.16-alpine and postgres:16-alpine resolving to 16.16. The runner provisions disposable TLS and databases. Choose an unused run name.

```powershell
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead 5bea3fbc659ac7e601ca588b91c2095db19713f2 -Suite GroupWss,Verify -Maven (Get-Command mvn.cmd).Source -Jdk $env:JAVA_HOME -EvidenceRoot $env:TEMP -RunName v31-review
```

From the publication checkout with Python 3.10+ and jsonschema installed, run the following command against that run.

```powershell
python docs/architecture/tv3/premium-v3/v31/verify_evidence.py "$env:TEMP/v31-review"
```

Use the original binary digest for byte identity. A rebuild can differ in archive timestamps. Local evidence directory v31-final-01 contains GroupWss.log, Verify.log, commands, exit files, XML directories, PostgreSQL startup and correlation output. Keep raw logs, binary and XML local. Git carries checksums and test totals.
