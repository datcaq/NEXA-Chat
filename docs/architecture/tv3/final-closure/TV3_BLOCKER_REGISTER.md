# Open gates and retained failures

|Gate|State|Owner and exit evidence|
|---|---|---|
|Private route|NETWORK_BLOCKED|TV3 and host owner must restore the trusted subnet or approve another private network. Confirm listener, certificate and independent LAN access. Do not open today's Public interface.|
|Android A and B|BLOCKED_EXTERNAL_PREREQUISITE|Device holders must supply two authorized physical phones. Record serial privately, model, OS, package, APK digest, origin, TLS, READY and bidirectional correlation for each.|
|User API|OWNER_REVIEW_PENDING|TV1 Quốc Đạt must approve PATCH draft recovery, avatar orientation, privacy isolation and session handling against the running binary.|
|GROUP and MEDIA|OWNER_REVIEW_PENDING|TV2 Tiến Đạt must approve G14, H06 opt-in, stale callbacks, ordered file claims, projections and replay. Verify exact Android revision and WSS TEXT input on devices.|
|Combined release|PARTIAL|All three owners must compare device transactions to SQL and record independent decisions. No production activation.|

## Diagnostic trail

The earlier project logs remain under D:/01_PROJECTS/Nexa-Chat/test-artifacts. These failures are not added to the final revision's counts. Exact invocations, times and selectors are retained in each run's .command, .exit, test-totals.csv, .log and -xml directory.

- tv3-acceptance-01, d4bac32, GroupWss. The second connection on the same session replaced the observer. No retirement event reached the obsolete connection. The test now disconnects the interrupted generation first, verifies distinct generation IDs and observes an active connection. Original event assertions and eight-second criterion remain. GroupWss passed 19 of 19 at 8494250 and the added voluntary-leave test is included at c5a6de7.
- tv3-acceptance-02, d4bac32, Rest. Two errors in DirectRestOperationsPostgresTest at 10.63 and 10.55 seconds. tv3-acceptance-05, 8494250, Combined reproduced rv03VisibleLookaheadProducesCursorAfterLastEmittedRow at 10.64 seconds. Failure AUTHORITY_UNAVAILABLE in readCommitted. At high parallel load the large-list cases crossed the ten-second transaction budget. No underlying SQL exception was exposed, so this is a timing correlation, not a proven precise root cause. The implementation takes ordered per-key locks and checks metadata across up to 1024 candidates. On c5a6de7 the same tests in isolated Rest took 4.370 and 3.952 seconds. No timeout or authorization change. TV2 and TV3 should profile list latency before promising load capacity. Functional results do not certify peak throughput.
- Docker was initially stopped. Docker Desktop restart restored internal services. Docker inspect showed empty 443 bindings and Get-NetTCPConnection returned no listener for 19443. No connection attempted to a stale address on an unrelated network. ADB devices -l had zero authorized devices.
- The first internal TLS probe logged a closing-pipe exception on the relay after data transfer. The second handled socket cleanup separately and completed with exit zero. Both runs retained. The test does not establish external connectivity.

[Runtime checks](TV3_STAGING_RUNTIME_HANDOFF.md) · [Test results](TV3_FINAL_TEST_MATRIX.md)
