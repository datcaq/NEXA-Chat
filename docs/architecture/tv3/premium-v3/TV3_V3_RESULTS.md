# Premium V3 • PARTIAL

Historical evidence. See [current executable results](v32/README.md) for the owner addendum and latest acceptance.

Backend candidate a8dedcd932b85e8983debe9057bad21802d90f7e, tree 035e182c897f3a0d64aea427ea6fc484955b8a27. Publication adds only this documentation directory. Resolve publication with git rev-parse HEAD after checkout and compare HEAD:backend with the candidate. No staging deployment. R05 production rejected. R08 default deny.

|Feature|Contract|Implementation|PostgreSQL|HTTP/WSS|Owner review|Verdict|
|---|---|---|---|---|---|---|
|Inbox visibility, hidden latest and mixed pages (1–3)|Proposed I1/I2|Internal batch and HMAC continuation|Tested|Existing login, OPEN and SEND exercised. No inbox endpoint|Pending TV1/2/3|Partial|
|Avatar (4)|Existing self only|Unchanged|Existing regression|No peer API|I3 pending|Peer blocked|
|Unread, cursor and receipts (5–9)|Proposed|No new state|No migration|Not run|R1/R2 pending|Blocked|
|Reply (10–11)|R1 null only|No extension|Not run|No V3 wire|Q1 pending|Blocked|
|Reactions (12–14)|Proposed|No ledger|Not run|Not run|E1 pending|Blocked|
|Events and reconnect (15–16)|Existing DIRECT and GROUP|No V3 events|Existing regression|Existing WSS only|W1 pending|Partial|
|Revocation, block, leave and multi-instance (17–20)|Existing|Unchanged|Regression passed|Existing tests|V3 pending|Baseline only|
|Media (21–23,30)|DIRECT existing|Unchanged|Regression passed|Existing tests|M1 pending|GROUP blocked|
|Location and audio (24–25)|Proposed|Disabled|Not run|Not run|L1/V1 pending|Blocked|
|Auth, DIRECT, GROUP, G14/H06 (26–29)|Existing|Unchanged|Regression passed|Existing tests|No new approval|Baseline only|
|Translation|Disabled|Provider boundary and no-echo unit test|N/A|No outbound call|T1 pending|Disabled|

## Scope and evidence

The projection is an internal primitive only. It requires pre-admitted, complete scopes from a future host. It cannot serve a client. No public controller, durable read or mutation implementation, shared migration, live Android test or production acceptance. See [security](TV3_V3_SECURITY_CONTRACT.md), [owner decisions](TV3_V3_CONTRACT_DECISIONS.md), [TV1](TV3_V3_TV1_HANDOFF.md) and [TV2](TV3_V3_TV2_HANDOFF.md).

Local root D:/01_PROJECTS/Nexa-Chat/test-artifacts. Java 21, Maven 3.9.16, PostgreSQL 16.16. No repository Maven wrapper. Backend JAR v3-final-01/tested-source/backend/target/backend-0.1.0.jar SHA-256 181c888e66dcf17ae9cf40a144baaa7d15001f0fe14423f8af10052df68f1dce.

- v3-projection-01 at 3d38bfb retained 20 passed, 1 failed, exit 1. New test incorrectly assumed cross-clock creation order. It now checks the first visible DIRECT timestamp against SQL and independently compares the mixed ordering. Hidden text still excluded.
- v3-projection-02 at e0231e1 GroupWss 21 passed, exit 0.
- v3-final-01 GroupWss 21 passed and clean verify 360 passed, both exit 0, zero failures/errors/skips. Focused cases are included. 33 Verify XML files. H06 GROUP 1566 ms from request and 570 ms after 204. DIRECT observations 707 and 217 ms. No latency SLA inferred.
- v3-tv1-jvm from TV1 Git archive, gradlew.bat :app:testDebugUnitTest --offline --max-workers=2, exit 0, 68 XML files, 622 passed, zero failures/errors/skips. No device run.
- SOURCE.sha256 lists the tested backend inventory. EVIDENCE.sha256 references local run files, including sanitized correlation evidence, logs, XML and nested JAR digest. Rebuilds may differ in archive timestamps. Independently hash the supplied binary before any deployment.

## Reproduce in a clean checkout of the tested source

Use PowerShell 7 with Docker, cached Maven dependencies, both PostgreSQL tags resolving to 16.16, JDK 21 and mvn.cmd on PATH. Use a new evidence directory. Save the verification script and two JSON-format spec files from this documentation revision before switching to the tested commit.

```powershell
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead a8dedcd932b85e8983debe9057bad21802d90f7e -Suite GroupWss,Verify -Maven (Get-Command mvn.cmd).Source -EvidenceRoot $env:TEMP -RunName v3-review
python ./docs/architecture/tv3/premium-v3/verify_evidence.py "$env:TEMP/v3-review"
```

Run the second command from this documentation revision, with Python and jsonschema installed. Inspect GroupWss.log, Verify.log, postgresql-startup.log, safe-correlation-evidence.txt and test-totals.csv locally.
