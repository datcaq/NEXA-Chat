# Premium incremental runtime · local review only

Tested 26ca581fb794c156a375c455e7fca282bb758d8e from 9501549f5f158512f76c140c838c95d2003a2ef2. Tested tree 484b207892111cffd2b617731d2482d57c20178e, backend de0a46a29c3f00b4699974b79cd9565a923adcb6. Publication adds verification scripts, schemas, private subnet selection and evidence. Resolve that commit with git log -1 --format=%H --diff-filter=A -- docs/architecture/tv3/premium-increment/README.md.

## Gates

TV2 4ca1d0c4d33844e506212fdb59082940fc025a2f. No additional public capability advertised. Omitted means OFF. See [serving](../final-runtime/serving-openapi.json) and separate [lab](../final-runtime/openapi.json) schemas.

|Slice|Verified local scope|Remaining public work|
|---|---|---|
|1 GROUP MEDIA|2294ecf stores caption presence via lab V20261220_1. Missing and empty are equivalent. Literal [Attachment] is distinct. Unknown legacy presence fails closed. Operation UUID cancellation, 1–8 ordered IDs and authorized byte retrieval.|TV2 GroupMediaTransfer.cancel uses upload operation correctly. Port.commit takes one attachment and no caption. Agree batch and download paths and quota responses before device tests.|
|2 DIRECT receipt|Explicit recipient ACK and read proof in lab. No persistence ACK inference.|DirectReceiptClient lacks public evidence DTO. TV2/TV3 must bind recipient request and sender HISTORY.|
|3 Reply|Private visible ID projection. Self-reference is concealed. Reusing the key with a different eligible earlier parent conflicts.|MessageActions models rows. Public SEND/ACK/HISTORY and redacted LIVE binding pending.|
|4 Reaction|Six emoji, revision and operation checks, change and removal, DIRECT_VISIBLE and SELF_ONLY.|ReactionRepository.Port needs wire translation, errors and public event semantics.|
|5 WSS|Private nexa.premium.lab.v1 replay after premium.sync. Monotonic revisions per kind and scope, event ID dedupe. Refetch on invalidation. No contiguous gap or push claim.|TV2 PremiumEvents says transports do not offer nexa.premium.v1. Bilateral handshake, retirement and dispatch pending.|
|6 Timeline|Private canonical sequence, authorized typed details, consent and WAV playback. Keep historical conversion closed on ambiguous data.|Mixed public HISTORY/LIVE and Android codecs still pending.|
|7 Readiness|059cb9a serializes DIRECT byte budgeting. 26ca581 protects metrics and retires restored refresh credentials.|Member avatar disclosure needs scoped resources and policy. Never publish private users/me URLs as group avatar links.|

## Evidence

Java 21, Maven 3.9.16 offline clean verify, PostgreSQL 16.16. 373 passed, zero failed, errors or skipped, exit 0. No backend changes after verify. The executable SHA-256 is recorded in jar.sha256. Docker image sha256:5c66e3ab065c2288c0140d613e6e083aafbf3c38eddcfd390dcdab0def04d170. Mounted bytes on three JVMs per stack matched the artifact. Raw logs and XML remain outside Git under test-artifacts. See results.txt and private-evidence.sha256 for retained attempts.

Probes resumed at interruption points, not a single uninterrupted pass. The initial lab assertion counted nine migrations. The corrected probe checked SQL versions 1–6, 20261218.2, 20261219.1, 20261219.2, 20261220.1 in order. Docker OCI exec failed on legacy health checks. Only that lab node was recreated. The next run verified restart and reached a self-referencing reply previously expected to conflict. The corrected case verifies 404 and independently verifies 409 with two eligible targets. A temporary resume helper first lacked row(), then resumed successfully with that helper restored. Serving readiness initially returned early and the rate probe retried before Retry-After elapsed. Bounded recovery and the full advertised delay were included on retry. Initial failures are retained.

Serving 36443–36445 (project nexa-day7-p0serv-ae1d7d7e88e6) returned 204 → 503 → 204 during DB interruption and 204 again after restart. Two nodes enforced 201/429 for competing writes, 200 for the winning replay and no extra upload row. Both denied absent or wrong operator credentials and admitted valid metrics requests locally. DIRECT bilateral consent, WSS ACK/LIVE, block, avatar, clone rollback and refresh retirement passed. Lab 33443–33445 (nexa-day7-p0lab-743420e024ce) is isolated. Only synthetic vectors were exported. Pinned TV2 JVM parsed both Inbox responses and capabilities. Invalidations READ_ADVANCED and SUMMARY_CHANGED accepted by parser, duplicate suppressed, DELIVERY_CONFIRMED ignored while disabled. No APK acceptance.

## Reproduction

Use published checkout, PowerShell 7, Java 21, OpenSSL, Docker Desktop and Python with bcrypt, PyYAML, Pillow and websocket-client. Parser verification needs the TV2 Git object and Gradle cached jars in check_tv2_vectors.py. On the clean tested source run backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead (git rev-parse HEAD) -Suite Verify -Jdk $env:JAVA_HOME -Maven (Get-Command mvn.cmd).Source -EvidenceRoot $env:TEMP -RunName ("increment-"+[guid]::NewGuid()). For runtime checks use the exact release JAR and published scripts. Check each exit. Disposable data only.

```powershell
$r='docs/architecture/tv3/final-runtime/runtime'
$jar="$HOME/Downloads/nexa-tv3-26ca581.jar"
$sha=((Get-Content docs/architecture/tv3/premium-increment/jar.sha256 -First 1) -split ' ')[0]
$serv=Join-Path $env:LOCALAPPDATA ("IncServ-"+[guid]::NewGuid())
$lab=Join-Path $env:LOCALAPPDATA ("IncLab-"+[guid]::NewGuid())
& "$r/start.ps1" -Serving -Artifact $jar -Directory $serv -ExpectedSha256 $sha
python -u "$r/serving_probe.py" $serv
python -u "$r/friend_policy.py" $serv
python -u "$r/avatar_envelopes.py" $serv
python -u "$r/upgrade.py" $serv
& "$r/start.ps1" -Artifact $jar -Directory $lab -ExpectedSha256 $sha
python -u "$r/probe.py" $lab
python -u "$r/budget_race.py" $lab
python "$r/check_tv2_vectors.py" $serv $lab
docker compose -f "$lab/compose.yaml" down
docker compose -f "$serv/compose.yaml" down
```

Serving sets NEXA_MEDIA_DIRECT_CANDIDATE_OWNER_BUDGET=12000000. Includes pending and linked unpurged bytes. Zero disables this opt-in limit. Use identical settings on all replicas. It does not bound temporary disk usage. Only loopback GET /internal/metrics with the generated bearer is admitted. The review template requires SECRET_ROOT/tv3_metrics as 64 lowercase hex characters from a secure generator. Never export the secret. TV1 can use a separate fresh serving stack with serving_probe.py --provision instead of the test scenarios. Trust the generated ca.pem on a debug emulator and use HTTPS and WSS on 10.0.2.2:36444. Production OFF and VPS deferred.
