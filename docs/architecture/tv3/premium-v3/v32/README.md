# TV3 Premium V3.1/V3.2 • executable addendum

Partial. This supersedes the earlier internal-only checkpoint. The Inbox and capability GET routes are available exclusively on an opted-in disposable combined host. Production stays off. The only new SQL is an unversioned disposable test overlay. No Android binding, PR #41 change, staging deployment, Flyway modification or shared migration. R05 remains rejected and R08 remains default deny.

## Source and reproduction

|Pin|Value|
|---|---|
|Branch|codex/tv3-premium-v3-inbox-read-receipts|
|Base|4981b91231dcbddcea0e7ca3839832504a184b14|
|Tested source|ec11d5d0e124d9104b8ce329d0c6d23a1beddfb9|
|Tested tree|d370a58d54c36ec6dcfa1c482e135448a352fc72|
|Backend subtree|06655acdb6e8080ed6a747e075e31c27d80aad6e|

Resolve the publication with `git log -1 --format=%H -- docs/architecture/tv3/premium-v3/v32/README.md`. The publication changes documentation and evidence only. Verify that publication:backend matches the tested subtree. [Exact SQL checksums](SQL.sha256) cover all 19 SQL inputs, including fixtures. [Lineage](../TV3_V3_MIGRATION_PLAN.md) separates default V1, test-local V2 and candidate V3–V6.

From a clean tested checkout on Windows with PowerShell, JDK 21, Maven 3.9.16 offline cache, Docker and both postgres:16.16-alpine and postgres:16-alpine verified as PostgreSQL 16.16, run the following once per unused run name. The runner isolates disposable credentials and TLS. Test properties in GroupWssCandidatePostgresTest provision the candidate flags and a random per-context signing key.

```powershell
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead ec11d5d0e124d9104b8ce329d0c6d23a1beddfb9 -Suite GroupWss -Maven (Get-Command mvn.cmd).Source -Jdk $env:JAVA_HOME -EvidenceRoot $env:TEMP -RunName premium-focus
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead ec11d5d0e124d9104b8ce329d0c6d23a1beddfb9 -Suite Verify -Maven (Get-Command mvn.cmd).Source -Jdk $env:JAVA_HOME -EvidenceRoot $env:TEMP -RunName premium-review
```

Then from the publication checkout with Python 3.10+ and jsonschema installed run the following.

```powershell
python docs/architecture/tv3/premium-v3/v32/verify_evidence.py "$env:TEMP/premium-focus" "$env:TEMP/premium-review"
python docs/architecture/tv3/premium-v3/v32/check_contracts.py
```

## Acceptance

|Area|Verdict and evidence|Remaining gate|
|---|---|---|
|Inbox executable API|Disposable HTTP candidate. Existing JWT, server discovery, C5 and membership fences, authorized rows, mixed pages and dedicated HMAC key. No user-supplied authorization scopes.|TV2 targeted C2 confirmation and parser integration. No hosted client E2E.|
|Read cursor persistence|Internal PostgreSQL state, concurrent duplicate advancement and fresh service recovery. No public route.|TV2 confirm [C1](../TV3_V3_C1_READ_THRESHOLD_CONTRACT.md) evidence and initialization with TV1. TV3 verify supported migration and end-to-end restart with a restored session.|
|Unread count|Internal SQL visible-only COUNT. Public null and no UNREAD filter.|TV3 initialization approval, projection binding and plan review.|
|Delivery receipt|Internal authenticated recipient evidence, distinct from persistence ACK. No public route.|TV3 device proof, restart and TV2 transport.|
|Read receipt|Internal recipient READ stored atomically with progress. No Seen disclosure.|TV3 disclosure and restart, TV2 exact binding.|
|Realtime synchronization|Existing socket regression only. New frames remain off.|TV2 [W1/C2](../TV3_V3_WSS_EVENTS.md) confirmation, TV3 post-commit dispatch, cross-instance and restart tests.|
|Old client compatibility|Backend regression and default-off registration evidence only.|Exact Android binaries and live devices unverified.|
|Android integration|TV1 reported 625/625 JVM. No TV3 device run.|TV2 binding and TV1 presentation verification.|

### Coverage boundaries

GroupWssCandidatePostgresTest exercises independent login and current sessions, HTTP discovery, ALL/GROUP, mixed continuation, concealed hidden latest, null states, isolation, tampering, invalidation, expired database session and logout. Controlled time checks the host at 299 and 300 seconds. Existing HTTP media upload and send feed a FILE preview. Leave, removal, rejoin, block and unblock use host assertions. The 1,025-room discovery test includes provisioning. Large DIRECT grant sets, contention under mixed locks, outage injection specific to Inbox, cursor-key rotation and performance SLAs are unverified. Existing general WSS tests cannot certify new event kinds.

Offline JSON checks cover Inbox, C1/C2, twelve socket vectors and ten receipt transitions. These are executable specification checks only. No physical multi-device delivery, HISTORY receipt recovery, session restoration of receipts, V3 event fanout or Android rendering was tested against a live service.

See [decisions](../TV3_V3_CONTRACT_DECISIONS.md), [C2 and errors](../TV3_V3_C2_CAPABILITY_CONTRACT.md), [OpenAPI](../TV3_V3_OPENAPI.yaml), [DTO examples](../TV3_V3_VECTORS.json), [WSS examples](../TV3_V3_WSS_VECTORS.json), [TV1](../TV3_V3_TV1_HANDOFF.md) and [TV2](../TV3_V3_TV2_HANDOFF.md).


## Alignment

The TV1 Android reference is [20f10302](https://github.com/datcaq/NEXA-Chat/commit/20f10302ac7498f2e6a735e9a9029730c0c51673). HEAD and tree verified. Android results remain owner-reported. See [TV2 projection tests and binding matrix](../TV3_V31_PROJECTION_ALIGNMENT.md). See [TV1 confirmation request](https://github.com/datcaq/NEXA-Chat/issues/42). The immutable row requires title, including explicit null. A neutral fallback belongs to presentation. No cached title survives invalidation. The Android 500 ms policy remains proposed and is absent from backend timing and DTOs.

The PostgreSQL adapter uses the existing group and DIRECT fences. Two separate authenticated sessions race on the same observed prefix, duplicate delivery is deduplicated, older acknowledgments cannot regress progress, own messages do not increase unread, and membership removal invalidates subsequent access. Direct tests reject a persisted hidden threshold. See the [disposable overlay](../TV3_V3_DATABASE_SCHEMA.md). Internal service persistence is independent of public capability enablement. Two logins do not prove physical multi-device delivery.

## Verification record

Local runs v32-align-focus-01 and v32-align-verify-01 retain GroupWss.log and Verify.log respectively, commands, exit files, XML, startup logs and correlation evidence. The second run includes tested-source/backend/target/backend-0.1.0.jar. Git carries manifests and test totals. See [focused evidence](FOCUSED.sha256), [full evidence](EVIDENCE.sha256), [source](SOURCE.sha256), [artifact](candidate-jar.sha256) and [totals](test-totals.csv).

### Separate storage and projection probes

[Restart probe](restart_probe.py) runs an isolated network-disabled PostgreSQL 16.16 container with the actual SQL inputs and synthetic storage rows. In a clean publication checkout use `python docs/architecture/tv3/premium-v3/v32/restart_probe.py`. The postmaster start time changed. Both readings returned threshold 19,900, revision 1, one delivery, one read and 100 unread out of 20,000 messages. The query used the conversation/sequence index. This tests storage restart and rollback in isolation, without a network API, session restoration or disclosure claim.

[TV2 probe](tv2_projection_probe.py) compiled the two immutable source blobs and ran JUnitCore independently. Six tests passed, five REST examples and two projection-only inputs mapped into constructors. See [logs](projection.txt) and [storage plan](storage.txt). The interrupted v32-align-verify-01 run produced no terminal result. Its replacement v32-align-verify-02 and the preserved v32-align-focus-01 are the evidence pair.

### Verified totals

PostgreSQL 16.16, JDK 21, Maven 3.9.16. Focused 26/26 exit 0. Final clean verify 365/365 exit 0 with 0 failures, 0 errors, 0 skipped. Focused methods are included in the full run. 33 Surefire XML files, no separate Failsafe output. Existing H06 observations in milliseconds were DIRECT 594 and 159, GROUP 2208 from request and 1301 after 204.

JAR SHA-256 `464ea689fc960661846671e18ed5a9dd9c03fcd242a988cafbc31ea45c420730`. Full publication identity and tree resolve via the documentation commit above. Prior 364-test checkpoint is historical.
