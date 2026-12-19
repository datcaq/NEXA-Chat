# Local candidate regression

Tested source 725bf6fcabc647a23e10e038d011d26f23cd6560 · backend 88bda9396c609cfbc0f129ea76599b6bc4745603 · JAR nexa-tv3-725bf6f.jar · SHA-256 2a3f13ac69724b7bf93966e1412fbd77451e1201fd623bba6b5760a9088b3f10

Test tree 7d786770884624b50097de4ac461cc4f541a1b59. Resolve publication with git log -1 --diff-filter=A --format=%H -- docs/architecture/tv3/p0-direct-avatar/TV3_P0_EXECUTABLE_REGRESSION_MATRIX.md. Image sha256:a3c0f3ac9cb758869dd2502aabc2170de565a056f0c462fb119f096c3ef788a4 measured offline, matching /srv/backend.jar. Three mounted /run/stage/backend.jar digests match. PostgreSQL 16.16 nexa_day7_android_disposable in nexa-day7-p0serv-4bc19cbd8c27. Local Caddy 36443 legacy, 36444 and 36445 progress. Serving revision 1 plus additive consent overlay. Read-receipt false, inbox true, read cursor true on progress nodes only. Internal readiness 204/503/204.

|Run|Outcome|Exit|
|---|---|---|
|Focused PostgreSQL relationship and multipart|36/0/0/0 included below|0|
|Java 21 Maven 3.9.16 offline clean verify|373 PASS, 0 failures, 0 errors, 0 skipped|0|
|serving_probe|A/B acceptance, bidirectional OPEN, WSS, read, restart, group, media, 2 MiB boundaries, privacy, logout, two nodes|0|
|friend_policy retry|Fresh C/B, forced rollback, concurrent OPEN and accepts, ACK/LIVE both directions, HISTORY, block, fresh lineage, accept vs block|0|
|avatar_envelopes|496 and 788747 bytes, normalized PostgreSQL checksum, rollback, malformed 400, >4 MiB 413, two-node read after restart and revoked 401|0|
|multipart_negative|disabled 503 twice, restored legacy and verified effective enabled true|0|
|avatar_envelopes --identity retry|forced foreign userId 400, previous avatar rows unchanged|0|

First rollback probe exited 1 because its test constraint validated existing A/B data. NOT VALID now enforces only new writes. The initial identity run exited 1 at login with 502 during deliberate legacy recreation. Rerun after restoration passed. Original logs preserved outside Git. Existing Maven userWssBlockQueuedDelivery and relationship lifecycle tests cover queued block delivery and unfriend respectively. No public unfriend route added. Fixture-based login, not public registration. No APK, LAN, VPS, production or live shared migration verification. No claim of public Premium activation.

Use the [TV1 setup](TV3_TV1_EXECUTABLE_HANDOFF.md) on a fresh project. For automated regression replace the provision command with the following in order, checking each exit.

```powershell
python -u "$r/serving_probe.py" $rt
python -u "$r/friend_policy.py" $rt
python -u "$r/avatar_envelopes.py" $rt
python -u "$r/multipart_negative.py" $rt
python -u "$r/avatar_envelopes.py" $rt --identity
```

Maven at tested source from clean checkout with offline dependencies and Docker Desktop

```powershell
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead (git rev-parse HEAD) -Maven (Get-Command mvn.cmd).Source -Jdk $env:JAVA_HOME -EvidenceRoot $env:TEMP -Suite Verify -RunName ("consent-"+[guid]::NewGuid())
```

See results.txt, suites.tsv, source.sha256 and private-evidence.sha256. Logs and XML under private test-artifacts/consent-verify1. All HTTP scripts run from published checkout with the tested executable.
