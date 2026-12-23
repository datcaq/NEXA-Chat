# Executable matrix

[Launch, prerequisites and cleanup](../final-runtime/TV3_FINAL_SERVING_READINESS.md). Use clean test source for Maven and the published checkout for probes. Use the same JAR for both projects. Never rerun the mutating probes on shared data. See [safe output](../final-runtime/runtime-evidence.txt), [33 suites](../final-runtime/suites.tsv), [private evidence hashes](../final-runtime/private-evidence.sha256) and [archive hashes](../final-runtime/source.sha256).

|ID|Environment and check|Actual result|Evidence under test-artifacts|
|---|---|---|---|
|M1|Java 21, Maven 3.9.16, disposable PG 16.16, clean verify|368 PASS, 0 FAIL/ERROR/SKIP, exit 0|p0-close-verify1/Verify.log, Verify-xml|
|I1|Review image isolated sha256sum and six mounted JARs|PASS|p0-image-id.txt and p0-*-start.log|
|S1|34443–5 real HTTPS, WSS v2, DIRECT file cutoff, profile, avatar, limiter, readiness, restart|PASS exit 0|p0-serv02-http.log|
|S2|Restore clone, lock timeout, repeat migration, retire sessions|PASS exit 0|p0-serv02-upgrade.log|
|S3|Insufficient media reserve|PASS exit 0|p0-serv02-reserve_probe.log|
|B1|Fresh friendship accept and repeat, missing policies and grants, 404 both ways|PASS denial exit 0, positive fresh OPEN BLOCKED|p0-serv02-friend_policy.log|
|L1|33443–5 scoped ACK, WSS lab replay, DIRECT/GROUP quote, reaction, typed order and before, consent, audio and outsider|PASS exit 0|p0-lab02-http.log|
|L2|Same run, ordered captionless retry, reorder 409, tombstone replay, FILE Inbox kind, rollback, interrupted transfer, rejoin, restore|PASS included in L1|p0-lab02-http.log|
|L3|Concurrent leases, disconnect and coordinated cleanup|PASS exit 0|p0-lab02-budget_race.log|
|X1|Fresh permitted pair through LIVE, acceptance vs block and OPEN races, APK original avatar trace|NOT RUN|Policy and original traces required|
|X2|Official Premium transport and populated canonical upgrade, GROUP avatar, physical Android A/B, VPS|NOT RUN|Independent gates|

Python probes are fail-fast programs. No JUnit counts added for overlapping scenarios. Negative response and intentional migration timeout are tested outcomes.
