# TV3 Premium V3.1/V3.2 • executable addendum

Partial. This supersedes the earlier internal-only checkpoint. The Inbox and capability GET routes are available exclusively on an opted-in disposable combined host. Production stays off. No Android binding, PR #41 change, staging deployment, Flyway modification or shared migration. R05 remains rejected and R08 remains default deny.

## Source and reproduction

|Pin|Value|
|---|---|
|Branch|codex/tv3-premium-v3-inbox-read-receipts|
|Base|4981b91231dcbddcea0e7ca3839832504a184b14|
|Tested source|ad8c10724d95659e3f74bbba936f0b8dd12e09fc|
|Tested tree|dee362d0aa9bd7eb12ab0e919d5db7cec5eb6457|
|Backend subtree|06a8cfc245ada67b4c682cbf2ee49922a1e22dfd|

Resolve the publication with `git log -1 --format=%H -- docs/architecture/tv3/premium-v3/v32/README.md`. The publication changes documentation and evidence only. Verify that publication:backend matches the tested subtree. [Exact SQL checksums](SQL.sha256) cover all 18 SQL inputs, including fixtures. [Lineage](../TV3_V3_MIGRATION_PLAN.md) separates default V1, test-local V2 and candidate V3–V6.

From a clean tested checkout on Windows with PowerShell, JDK 21, Maven 3.9.16 offline cache, Docker and both postgres:16.16-alpine and postgres:16-alpine verified as PostgreSQL 16.16, run the following once per unused run name. The runner isolates disposable credentials and TLS. Test properties in GroupWssCandidatePostgresTest provision the candidate flags and a random per-context signing key.

```powershell
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead ad8c10724d95659e3f74bbba936f0b8dd12e09fc -Suite GroupWss,Verify -Maven (Get-Command mvn.cmd).Source -Jdk $env:JAVA_HOME -EvidenceRoot $env:TEMP -RunName premium-review
```

Then from the publication checkout with Python 3.10+ and jsonschema installed run the following.

```powershell
python docs/architecture/tv3/premium-v3/v32/verify_evidence.py "$env:TEMP/premium-review"
python docs/architecture/tv3/premium-v3/v32/check_contracts.py
```

## Acceptance

|Area|Verdict and evidence|Remaining gate|
|---|---|---|
|Inbox executable API|Disposable HTTP candidate. Existing JWT, server discovery, C5 and membership fences, authorized rows, mixed pages and dedicated HMAC key. No user-supplied authorization scopes.|TV2 confirms C2 before Android binding. No hosted client E2E.|
|Read cursor persistence|Internal observed prefix calculation only. No route or durable state.|TV2 confirm [C1](../TV3_V3_C1_READ_THRESHOLD_CONTRACT.md) evidence and initialization with TV1. TV3 verify migration lineage, referential constraints, rollback, concurrent updates and restart.|
|Unread count|Unsupported. Null and no UNREAD filter.|TV3 durable initialization, authorized COUNT and plan review.|
|Delivery receipt|Unsupported. Existing persisted ACK only.|TV3 durable device proof and dedup, TV2 receipt transport.|
|Read receipt|Unsupported. No Seen disclosure.|TV3 durable read and receipt state, TV2 exact binding.|
|Realtime synchronization|Existing socket regression only. New frames remain off.|TV2 [W1/C2](../TV3_V3_WSS_EVENTS.md) confirmation, TV3 post-commit dispatch, cross-instance and restart tests.|
|Old client compatibility|Backend regression and default-off registration evidence only.|Exact Android binaries and live devices unverified.|
|Android integration|TV1 reported 625/625 JVM. No TV3 device run.|TV2 binding and TV1 presentation verification.|

### Coverage boundaries

GroupWssCandidatePostgresTest exercises independent login and current sessions, HTTP discovery, ALL/GROUP, mixed continuation, concealed hidden latest, null states, isolation, tampering, invalidation, expired database session and logout. Controlled time checks the host at 299 and 300 seconds. Existing HTTP media upload and send feed a FILE preview. Leave, removal, rejoin, block and unblock use host assertions. The 1,025-room discovery test took 14.218 seconds including provisioning in the focused run. Large DIRECT grant sets, contention under mixed locks, outage injection specific to Inbox, cursor-key rotation and performance SLAs are unverified. Existing general WSS tests cannot certify new event kinds.

Offline JSON checks cover Inbox, C1/C2, twelve socket vectors and ten receipt transitions. These are executable specification checks only. No durable cursor initialization, multi-device delivery, HISTORY receipt recovery, session restoration of receipts, V3 event fanout or Android rendering was tested against a live service.

See [decisions](../TV3_V3_CONTRACT_DECISIONS.md), [C2 and errors](../TV3_V3_C2_CAPABILITY_CONTRACT.md), [OpenAPI](../TV3_V3_OPENAPI.yaml), [DTO examples](../TV3_V3_VECTORS.json), [WSS examples](../TV3_V3_WSS_VECTORS.json), [TV1](../TV3_V3_TV1_HANDOFF.md) and [TV2](../TV3_V3_TV2_HANDOFF.md).

## Verification record

Local run v32-final-01 retains GroupWss.log, Verify.log, command and exit files, XML directories, PostgreSQL startup output, sanitized correlation evidence and tested-source/backend/target/backend-0.1.0.jar. Git contains the source and evidence manifests and totals only. Raw binary and test logs stay local. Rebuilds may vary in archive timestamps.

|Suite|Pass|Fail|Error|Skipped|Exit|
|---|---:|---:|---:|---:|---:|
|GroupWss focused|25|0|0|0|0|
|Maven clean verify|364|0|0|0|0|

PostgreSQL 16.16. All 25 focused tests are included in Verify. 33 Surefire XML reports verified. No separate Failsafe reports generated. H06 DIRECT observed 234 and 611 ms. GROUP observed 2,093 ms from request and 1,196 ms after 204. These are observations on existing transports.

JAR SHA-256 `3c11ee76499bcd6f046c1f047ee3e3f0c8e5b8216f958e0bcc3c914fbb268ac1`. See [totals](test-totals.csv), [source](SOURCE.sha256), [artifact](candidate-jar.sha256) and [evidence](EVIDENCE.sha256).
