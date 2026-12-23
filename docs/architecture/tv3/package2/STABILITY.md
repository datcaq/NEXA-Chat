# Package 2 stability • PARTIAL diagnostic only

Do not activate. Three independent clean builds failed. A failed clock check blocks certification even if a subsequent probe succeeds. No public capabilities, shared deployment or production changes. The earlier release stays intact.

Tested harness a4e430db1483d89e4a4fb81d06fafb009221fb86 on c57db76c571eede42874eff479d76b10677492a5. Unchanged executable source ee2c7e39707a6a5af81aa8de0c1831f2391e0d97. The ZIP repackages the pinned JAR required by TV2. No claim of a successful new Maven package. All 439 compiled resources/classes in each clean run matched BOOT-INF/classes exactly. The release tag identifies the publication commit. Use the adjacent stability-evidence.json for exit codes, original and current Surefire identities, individual hashes and probe attempts. Earlier reports bundled in the ZIP are historical.

## Security clock gate

Do not use this Docker Desktop environment for time-sensitive acceptance. On Windows with Docker Linux 6.6.87.2, JVM wall milliseconds increased across 240 samples. In 12000 separate host/guest observations, Windows wall and monotonic clocks and guest monotonic time never reversed. Linux realtime reversed 260 times, worst -7.109568118 s. The four vmclock columns are host wall, host monotonic, guest wall, guest monotonic, in ns. HostClock columns are JVM wall ms and nanoTime ns. PostgreSQL 16.16 on a private container also reversed across independent SQL calls with no app, including after restart. Preflight observed 3 reversals, postflight 2, both exit 1. No forced suspend, global clock adjustment or WSL restart. The lower-level host/VM cause remains unproven.

The original DIRECT incident was 5.708625 s. In clean2 xid 1650 (UTC), creation 05:41:23.860860, transaction start 05:41:23.976846, settlement LOCK 05:41:18.198313, diagnostic statement 05:41:18.200225. Owner, room, grant, generation matched. Upload was visible, unlinked, unexpired. The independent Linux sample fell from about +74 ms to -5660 ms relative to creation as Windows advanced from +49 ms to +141 ms. This is a real reversal even within the same transaction. SQL transaction and statement times anchor at different instants. Neither gives a safe cross-transaction ordering guarantee. clean3 LOCK saw the same upload 5.674835 and 5.606660 s ahead of observation. It denied access before the injected 503 path. Raw JDBC timestamp strings in evidence use UTC+07, decisionUtc uses UTC.

Keep future_creation and strict expiration. A backwards jump can also make a prior deadline appear pending. Never compensate by extending TTL, shifting stored times or trusting JVM elapsed time across nodes. The check is an isolated certification gate, not continuous runtime clock correction. Move to a verified stable VM or repair the host clock source in a maintenance window. Run clock_preflight.py with a fresh destination before and after testing, require zero issues and repeat all three clean verifies there. Reject activation until verified. No migration added, V517 upgrade not applicable.

## Regression

JDK 21, Maven 3.9.16 offline, independent disposable PostgreSQL 16.16 per run. Run backend/scripts/run-tv3-final-p0.ps1 at the tested harness with suite Verify and separate evidence directories. Underlying goal is mvn.cmd -o -B -f backend/pom.xml clean verify. The focused suite is Stability. All 417 original names preserved. Two new methods add three executions through test inheritance. Both temporal tests passed, including the inherited run.

| Run | Passed | Failures | Error / skipped | Exit |
|---|---:|---:|---|---:|
| Focused | 28/29 | 1 | 0 / 0 | 1 |
| clean1 | 419/420 | 1 | 0 / 0 | 1 |
| clean2 | 419/420 | 1 | 0 / 0 | 1 |
| clean3 | 418/420 | 2 | 0 / 0 | 1 |

Previous 416/417 runs separately failed recoveryRace (neither won, unresolved), revocationWaitingDuringPersistencePreventsResponseAndKeepsCommittedRow (waiter SQL observation, now correlate activity and lock in one poll, original assertion retained), and multiNodeBlockRetiresRemoteSubscription (above). All three new runs passed the first two. Focused encryptedIntakeSurvivesRestartAndCompetingWorkers:272 did not throw for a wrong key. clean1 atomicGroupUploads:1773 accepted after expires_at=now(). clean2 multiNodeBlockRetiresRemoteSubscription:2160 returned 404 instead of 201. clean3 durablePrivateDispatch:243 returned false for the valid key and settlementRollbackAndConcurrentReuse:2115 returned 404 instead of 503. Dispatch intake and retries depend on received and available_at bounds. No exact transaction clock samples for the account or GROUP failures. Keep those unresolved, including the risk of late settlement. Previous unrelated QR 404, GROUP timeout and older unattributed MEDIA failures remain ROOT_CAUSE_UNRESOLVED.

## Native repeatability

TV2 ae7243bcb9e9893be30d02e7093a5ecf577a5d39 unchanged. Two separate loopback stacks and the pinned app/test APK on emulator 5582. Each run had successful network and identity preparation. The viewer decodes a synthetic publisher, not two physical devices.

| Probe | av1 | av2 |
|---|---|---|
| finalRemove | PASS | PASS |
| finalGroupLogout | FAIL before decode | PASS cutoff |
| finalRelay | PASS | FAIL lease after proxy cut |

av1 logout observed zero audio/video, no completed DTLS or cutoff marker. No proof of an SFU capacity error in that attempt. av1 relay passed both TV2 assertRelay checks (selected local and remote relay candidates on each peer), decoded remoteTone=176 and remoteFrames=5 per peer in forced phase, trusted SAN and two renewals. av2 had two renewals before interruption but CandidateCalls.java:29 rejected a non-200 lease at LocalMediaPair.java:232. No forced relay credit. Socket generation, channel, session, call scope and DB lease throttle are rechecked. A database jump could affect throttle, but no recorded HTTP status or decision proves which check denied. Keep existing quota. Two host TURN runs passed allocation limits, expiry and terminal denial. Both host bridges decoded relay-only audio/video in epochs 1 and 2. SFU outage 1 failed SDK connect HTTP 404 before READY. Outage 2 passed retry after both JVM restarts. Three peers passed removal with no new frames for the retired peer while another remained active. SDK errors after failed startup are not successful teardown evidence.

## TV2 handoff

Download the diagnostic ZIP and manifest. Verify SHA-256 before extracting outside Git. Use a clean isolated Windows lab, local Docker, JDK 21, Python with PyYAML and the supplied CA trust path. From extraction root run the clock gate first. Stop acceptance on any issue. For diagnostics only, choose a new private runtime directory, never an existing database.

~~~powershell
python docs/architecture/tv3/package2/clock_preflight.py .\clock-before.json
if ($LASTEXITCODE) { throw 'Unstable lab clock' }
$rt = Join-Path $env:TEMP ("nexa-" + [guid]::NewGuid())
foreach ($flag in 'CALL','ACCOUNT','SFU','TURN','RECONNECT') { Set-Item "env:NEXA_LOCAL_${flag}_PROBE" 1 }
./launch.ps1 -Package2 -Directory $rt
# Follow docs/architecture/tv3/package2/e/AVD.md in a separate disposable run for emulator ports.
./launch.ps1 -Stop -Directory $rt
python docs/architecture/tv3/package2/clock_preflight.py .\clock-after.json
if ($LASTEXITCODE) { throw 'Unstable lab clock' }
~~~

Keep local fixture credentials private. Use only /realtime for NEXA. Verify the pinned APK hashes, independent clients, real mic/camera, NAT traversal, authority retirement, missed calls and refetch on this exact runtime. No Combined Acceptance. No real SMS, erasure, re-enrollment or retention decision.

## Isolated matrix • all public OFF

| ID | Evidence and remaining gate |
|---|---|
| A1 | REST passed. Pinned a6f5d6d4 adapter failed Mutation.java:43 on valid revision submit. Second row stayed PENDING. TTL observation not captured. Retest integrated refetch. |
| A2 | Two-node UTC timing, reverse conflict and cooldown suite passed. Adapter issue above remains. |
| B1 | RESET proof, expiry, replay passed. Dispatch unstable, real provider deferred. |
| B2 | PHONE proof, wrong session, old login and revocation passed. Provider deferred. |
| B3 | 720h grace, reauthentication and cancellation passed. Erasure OFF. |
| C1 | Controlled send, close, revoke and media passed. GROUP expiry unresolved. |
| C2 | Cancellation replay, retired member and accept denial passed. Device pending. |
| D1 | QR session probe passed. Historical reliability and camera/gallery pending. |
| E1 | Two host recoveries after ICE, restart and deadline checked. Native relay intermittent. |
| E2 | Removal 2/2, logout 1/2. Three Linux peers passed. |
| E3 | 114 original vectors, fresh negotiation and authenticated boundary twice on both nodes. 59999999 us once, 60000000 and 60000001 excluded. Integrated missed-call UI pending. |
| E4 | Native forced TURN 1/2, SFU outage 1/2. Physical and internet tests pending. |

Premium exercised TEXT, LOCATION, VOICE and MEDIA for DIRECT and GROUP in both node directions, including reply and reactions. The portable run also exercised restart, rollback at LOCK/LINK, same-operation retry, pg_dump/restore of 28 tables and clone DDL rollback. Database restore does not prove independent external media blob recovery.
