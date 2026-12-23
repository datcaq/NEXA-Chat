# Premium V3.2 isolated runtime

Tested source `bd4caa221503ee6d81e4fca4e23dd9c83a31465e` on codex/tv3-premium-v32-final-closure, base 6dea44333f93f0e369a07597a6d6017e6d308133. Tested tree e01c28f497bbdadf5f1696abbb10356a11071ba2. The handoff commit changes evidence and launcher files only. Run `git rev-parse HEAD HEAD^{tree} HEAD:backend` on the pinned publication. Backend subtree 84b1668904838f30daf9f3890c251e141d4641b7.

Tested JAR SHA-256 `f693e15595ec83aa5cbd97b765a5d45ad997b771b08aca1a7166735e1e42099e`. Matching hashes in app, replica and legacy. Java 21, Maven 3.9.16, PostgreSQL 16.16. [26 focused cases included in 365 clean verify passes](test-totals.csv), exit 0, no failures, errors or skips. [Runtime results](runtime/results.txt) include a separate Android shell probe. No APK installation, peer device or Combined Acceptance claim.

## Client endpoints

The lab listens on Windows 127.0.0.1 only. Android Emulator on the same PC uses 10.0.2.2. No LAN ingress, tunnel or shared host. The original host and the public CA are temporary. Other laptops can reproduce locally, with their own CA. For remote access use an approved private VPN and reissue for the selected DNS name before connecting.

|HTTPS port|Use|inbox.v1|read-cursor.v1|read-receipt.v1|
|---|---|---|---|---|
|29443|TV1 APK and TV2 399dc958e5f70c8f2f70436d0a408b0d3eb3dbf1|true|false|false|
|29444 and 29445|Progress-aware clients and two separate JVMs|true|true|false|

Use https://10.0.2.2:29443 and wss://10.0.2.2:29443/realtime on the emulator. Android PremiumInboxWire.java at line 115 rejects non-null unreadCount or readThrough. Keep that client on 29443. All instances share the same isolated data. The emulator probe used a process-local trust store, verified the IP SAN, authenticated, parsed capabilities and a nonempty Inbox, verified the WSS upgrade response and logged out. Host HTTPS exercised legacy socket persistence and REST progress, not negotiated V3.

- GET /api/v1/capabilities and GET /api/v1/inbox on all three instances. Absolute TTL 300 seconds. ALL/GROUP with authorized preview and visibleUpdatedAt. UNREAD only when progress is advertised.
- PUT /api/v1/conversations/{conversationId}/read-cursor and PUT /api/v1/groups/{conversationId}/read-cursor on 29444/29445. [C1](../TV3_V3_C1_READ_THRESHOLD_CONTRACT.md) requires a valid observed prefix. Unknown until observed, no automatic marking. [OpenAPI](../TV3_V3_OPENAPI.yaml) and [C2](../TV3_V3_C2_CAPABILITY_CONTRACT.md).
- TV1 approved recipient acknowledgment, committed Seen, DIRECT-only disclosure and opt-in nexa.premium.v1. TV2 transport confirmation still needed for wire ACK, peer disclosure mapping and bilateral negotiation. No public receipt route, sender HISTORY projection or V3 frame dispatch. DB invalidation rows and REST revalidation across JVMs do not prove socket delivery. Android 500 ms remains proposed. R08 default deny, R05 production rejected. No production flags enabled.

## Host certificate and database

Local CA SHA-256 43BD6406B76A90748DBCD8AB1DB1E3CEBA4A051B1AA39D2B31CD591ECFDD6F03 valid 2026-12-18 05:58:36 to 2026-12-25 05:58:36 UTC. Leaf 984DB8D76E814164487D64058E1C90F1162B96913ED2B61E8AB15338922A9181 valid one second later at each boundary. SAN nexa-stage.test, localhost, 127.0.0.1, 10.0.2.2. Verify public ca.pem fingerprint through a trusted channel. Never distribute private keys or reuse this CA for production.

Project nexa-day7-premium-f3cb6c1dc8af. DB nexa_day7_android_disposable on the project's internal db service, no published DB port. Named pgdata volume. Candidate bootstrap from backend/staging/compose.yaml and compose.closure.yaml using init-db.sh in sorted mount order. No shared Flyway history. The probe took an in-memory pg_dump of this isolated target after the first message, restored restore_5c2484992d, verified DDL rollback there and applied V20261218_1__recipient_progress.sql transactionally on both. [SQL checksums](SQL.sha256). No migration of existing shared staging. Migration validated via isolated Flyway in focused tests. Standalone bootstrap uses SQL directly. Recovered pre-restart bearer and count after restarting the DB and three JVMs. Two-node duplicate advancement, GROUP removal and rejoin, C isolation and cross-JVM session revocation verified.

## Reproduction

Start in the published repository root on Windows with PowerShell 7, JAVA_HOME set to JDK 21, OpenSSL on PATH, Python 3.14 with PyYAML, bcrypt, websocket-client and jsonschema, Docker Compose v2 and the pinned images. Use the exact JAR from the collaborator draft. Supply an unused path on private NTFS outside Git. The startup script generates a dedicated CA, TLS leaf, RSA signer, JWK, trust store, DB password and separate random cursor keys. No external secrets are required. See [configuration](runtime/stack.py) and [generated environment](runtime/start.ps1). No tunnel profile. Activate the lab only on a trusted development machine.

```powershell
$v='docs/architecture/tv3/premium-v3/v32'
$private=Join-Path $env:LOCALAPPDATA ('NexaPremium-'+[guid]::NewGuid().ToString('N'))
& "$v/runtime/start.ps1" -Artifact $env:NEXA_TESTED_JAR -Directory $private
python "$v/runtime/probe.py" $private
docker compose -f "$private/compose.yaml" ps
```

Run the probe once before handing out credentials. It initializes three accounts on an empty lab, seeds messages and contacts, migrates the isolated schema and restarts services. Until that finishes the read nodes are not ready. Treat accounts.json as private, share only individual credentials separately. To stop use `docker compose -f "$private/compose.yaml" stop`. Resume with `docker compose -f "$private/compose.yaml" up -d --wait`. Preserve the directory and named volumes. For disposal only, confirm the generated project name and approval to destroy its data before using down --volumes on this exact compose file, then securely dispose of the private directory.

To reproduce regressions use an offline Maven cache and the tested checkout for the runner. Run the Python verifier in the publication checkout. Raw logs and XML remain local. storage.txt and projection.txt describe previous isolated probes.

```powershell
$head='bd4caa221503ee6d81e4fca4e23dd9c83a31465e'
foreach($suite in 'GroupWss','Verify'){
  ./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead $head -Suite $suite -Maven (Get-Command mvn.cmd).Source -Jdk $env:JAVA_HOME -EvidenceRoot $env:TEMP -RunName "runtime-$suite"
}
python "$v/verify_evidence.py" "$env:TEMP/runtime-GroupWss" "$env:TEMP/runtime-Verify"
python "$v/check_contracts.py"
```
