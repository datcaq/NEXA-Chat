# Regression matrix · c5a6de7d3f801fa80485de47f71ed4326bec4f04

PostgreSQL 16.16 disposable, Java 21 and Maven 3.9.16. All times UTC. Counts from Surefire XML checked against CSV and command exit files. The focused cases are also in Verify. Do not add them. JAR from this test run SHA-256 `a4e3a0ed66d8c6fe06fdb2c82b0d2ff8b1c88d2437934e97c2c70bdf764a7669`. This is a separate artifact. The deployed jar remains pinned to 1ee61f3.

|Run and suite|Start|End|PASS|FAIL|ERROR|SKIPPED|Exit|
|---|---|---|---:|---:|---:|---:|---:|
|06 Combined|2026-12-15T06:27:00.9242986Z|2026-12-15T06:30:44.5889664Z|110|0|0|0|0|
|07 Rest|2026-12-15T06:31:53.7713843Z|2026-12-15T06:33:13.1323273Z|34|0|0|0|0|
|07 Verify|2026-12-15T06:33:13.1548237Z|2026-12-15T06:40:38.9745744Z|356|0|0|0|0|

## Coverage

Run 06 used a private copy of the runner with the union of Media, Groups, DirectWss, GroupWss, MultiNode, UserApi and Settlement under Combined. The source archive is unchanged. Actual selectors and duplicate elimination are visible in the command and XML. Run 07 used the tracked runner with Rest then Verify in isolation. No test timeouts were extended.

- GroupWssCandidatePostgresTest 20, GroupCandidateOperationsPostgresTest 12, GroupPostgresTest 20, feature flags 4.
- CombinedPersistentBackendPostgresTest 29 including User API, DIRECT WSS, cross-JVM revocation and settlement. Day7FullE2ePostgresTest 5 including actual transfer revocation and directory opt-out.
- LocalMediaStagingTest 8, DirectMediaMaintenancePostgresTest 8, DirectAttachmentFingerprintProposalTest 1 and DirectRealtimeHostConfigurationTest 3.
- In run 06 the GROUP DELETE writer PID 11728 and observer PID 30776 measured 1249 ms request to observation, 455 ms after HTTP 204. DIRECT PUT, duplicate PUT, DELETE to observation measured 575 ms. Each sample includes processing. The 2-second GROUP interval is a scan delay, not an absolute bound. Repeated measurements below from full Verify.
- H06 DIRECT request-to-observation-ms=163
- H06 DIRECT request-to-observation-ms=968
- H06 GROUP writer=2492 observer=5832 interval-ms=2000 request-to-observation-ms=2130 after-204-ms=1162

## Runtime smoke is separate

Approved 1ee61f3 binary, internal proxy only. 2026-12-15T06:24:56Z to 06:25:53Z. Windows command from repo root with TV3_PRIVATE set to the protected project directory was `& "$HOME/Anaconda3/python.exe" -B -u "$dir/smoke.py"` with dir pointing to tv3-acceptance-01-smoke2. Exit 0, one scripted scenario passed, no skipped assertion. Python checks have no Surefire XML. The local script uses the existing backend/staging/verify.py Probe and an internal byte transport via `docker exec -i nexa-tv3-closure-df54be8322-proxy-1 nc 127.0.0.1 443`. TLS and hostname checks remain in Python. No physical client. See [runtime](TV3_STAGING_RUNTIME_HANDOFF.md).

## Reproduction

Use a clean checkout of the test revision. From the repository root with Java 21, Maven 3.9.16 on PATH, offline dependencies, Docker Desktop and both postgres:16-alpine and postgres:16.16-alpine resolving to 16.16, run the following. The tracked runner supplies per-run disposable TLS, isolated databases and test environment variables. Separate suite names below reproduce the same selector families without a local selector override. Compare individual case names, not the sum of overlapping invocations.

```powershell
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead c5a6de7d3f801fa80485de47f71ed4326bec4f04 -Suite GroupWss,Groups,Media,Settlement,UserApi,DirectWss,MultiNode,Rest,Verify -Maven (Get-Command mvn.cmd).Source
```

Exact Maven arguments from archived working directories

Combined

```text
mvn.cmd -o -B -f backend/pom.xml clean -Dtest=DirectAttachmentFingerprintProposalTest,LocalMediaStagingTest,DirectMediaMaintenancePostgresTest,Day7FullE2ePostgresTest#directMedia*+media*,GroupPostgresTest,GroupCandidateOperationsPostgresTest,P0CandidateFeatureFlagTest,CombinedPersistentBackendPostgresTest#wss*,DirectRealtimeHostConfigurationTest,GroupWssCandidatePostgresTest,CombinedPersistentBackendPostgresTest#multiNode*,CombinedPersistentBackendPostgresTest#user*,Day7FullE2ePostgresTest#user*+mediaActualHttp*,CombinedPersistentBackendPostgresTest#settlement*,DirectAttachmentFingerprintProposalTest test
```

Rest

```text
mvn.cmd -o -B -f backend/pom.xml clean -Dtest=DirectRestPostgresTest,DirectRestOperationsPostgresTest,PersistentDirectRestOperationsPostgresTest,DirectResponseAdmissionPostgresTest test
```

Verify

```text
mvn.cmd -o -B -f backend/pom.xml clean verify
```

## Evidence retention

Private root D:/01_PROJECTS/Nexa-Chat/test-artifacts. Use tv3-acceptance-06 and tv3-acceptance-07. Each suite has .command, .log, .exit, .result.json and -xml beside test-totals.csv and runtime-versions.txt. Source manifest paths are relative to the extracted Git backend archive. Evidence manifest paths are relative to the private root. The original staged JAR is independently identified in the runtime report. Previous failures retained separately as described in the [blocker register](TV3_BLOCKER_REGISTER.md).
