# TV3 PostgreSQL test matrix

Windows 11, Java 21, Maven 3.9.16 and disposable PostgreSQL 16.16. From the exact published branch with Docker running, use a fresh evidence directory and set `JAVA_HOME`.

```powershell
$head = (git rev-parse HEAD).Trim()
$evidence = Join-Path ([IO.Path]::GetTempPath()) ("nexa-tv3-final-" + [guid]::NewGuid().ToString("N"))
& ./backend/scripts/run-day7-preintegration.ps1 -Suite @('Rest','Groups','Contacts','Wss','Original','Verify') `
    -ExpectedHead $head -EvidencePath $evidence -Maven 'mvn.cmd'
mvn.cmd -B -o -f backend/pom.xml '-Dtest=LocalMediaStagingTest' test
```

Use `-Offline` when the Maven cache is populated. The test host uses TCP loopback and an isolated database. The runner generates temporary credentials and TLS material. Its test schema applies V1 and test-only DIRECT V2, followed by disposable Auth, privacy, Media and GROUP period candidates where applicable. Existing tests exercise flags in isolation.

| Suite prefix | Maven command after `mvn.cmd -B -o -f backend/pom.xml clean` | Evidence |
| --- | --- | --- |
| Rest | `-Dtest=Day7FullE2ePostgresTest test` | REST, DIRECT Media, PeopleDirectory, GROUP invitation/rejoin and C5. |
| Groups | `-Dtest=GroupPostgresTest test` | Existing ACL, uniqueness, transactions and concurrent invitation acceptance. |
| Contacts | `-Dtest=ContactsHttpPostgresTest test` | Contacts HTTP and persistent policy. |
| Wss | `-Dtest=CombinedPersistentBackendPostgresTest#wss* test` | Existing DIRECT transport and session revocation. |
| Original | `-Dtest=PostgresRelationshipCandidateTest#tv1A* test` | Four original TV1 regressions. |
| Verify | `verify` | Full backend regression. Includes LocalMediaStagingTest. |
| Media | `mvn.cmd -B -o -f backend/pom.xml -Dtest=LocalMediaStagingTest test` | Local staging. No database required. |

Each prefix has a `.command`, `.exit`, `.log` and `-xml/` directory. See the completion report for reconciled totals. Evidence manifest paths are relative to the evidence directory.

| Required behavior | Evidence scope |
| --- | --- |
| DIRECT Media exact concurrent retry, digest mismatch, changed filename conflict, outside actor, durable chunk count, zero sequence change | HTTP and PostgreSQL. |
| Valid linked content, exact length and headers, actor visibility, active transfer revocation | HTTP with fixture-only committed message linkage. A latch stops the transfer after the first chunk, revokes actor visibility and releases the server. No additional byte is admitted. |
| Invalid MIME, size limit and rejection cleanup | Local staging suite. Additional all-MIME HTTP upload permutations are NOT RUN. |
| Production linkage, linked history DTO and expiry/orphan worker | BLOCKED on product contract and storage review. |
| Existing invite, reject, ACL, period record, stable membership identity and explicit rejoin | REST and PostgreSQL, with controlled retirement fixture. |
| GROUP leave/remove APIs, actor-bound history cursor, GROUP message/ACK/LIVE | BLOCKED on owner policy and wire. |

The earlier HTTP runs exposed missing disclosure in the test fixture, a Spring streaming return-type mismatch, a timestamp skew between the JVM and Docker PostgreSQL and an HTTP/1 connection that stayed open after a truncated response. The candidate uses the existing disclosure setup, a typed streaming response, database timestamps for new period transitions and explicit HTTP/1 connection closure for downloads.

The first full verify returned exit 1 with one error in the existing `ContactsHttpPostgresTest.wssRateLimitRejectsExcessSendWithoutAllocation`. The test timed out waiting for WebSocket close after the excess send. The focused Contacts and DIRECT WSS suites had passed. `Verify-first.log` and `Verify-first-xml/` preserve the original result. The full rerun uses a fresh PostgreSQL container and the same source and assertions.
