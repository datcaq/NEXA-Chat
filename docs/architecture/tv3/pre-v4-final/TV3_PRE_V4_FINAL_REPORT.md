# PRE_V4_PARTIAL_EXPLICIT_BLOCKERS_REMAIN

Tested commit e0d21fe1fe6e5b20afdfa06c694647582fe5c8ba, backend tree ab9139f3580eae657ef8daab93676cd5da1255e9. JAR SHA-256 74c6eb74234e3a6784d934465f7d1f369f15b296e9d9af8db3eba6f3bdbb183d.
Java 21, Maven 3.9.16 clean verify, PostgreSQL 16.16. All 380 tests passed. See suites.tsv and results.json for run-level evidence. HTTP and WSS probes are separate.

An earlier run on this commit had one forced media linkage 404 instead of 503 and one Testcontainers startup error. The independent Settlement suite passed 3/3 and the clean rerun passed 380/380 with no test changes.

An additional concurrent password test on 43df638 returned 503 during session revocation. PostgreSQL reported a deadlock between account and session locks. The session fence now materializes the verified owner lock before the joined row lock. The same password test on this build required one winner, old bearer retirement and rejection of replay.

The isolated opt-in trial delivered 20 unsolicited timeline.live metadata frames between JVMs in both directions for DIRECT and GROUP. The probe checks canonical identity against persisted rows without subscriber sync. Reconnect still requires replay or refetch. Serving keeps Premium keys absent or false. No Android APK result on this build.

TV2 and TV3 must settle the public transport differences listed in TV3_PUBLIC_CONTRACT_DIFF.md before activation. TV3 still needs public typed SEND/HISTORY, embedded sender receipt reconciliation and reaction invalidations. TV1 must resolve ambiguous legacy conversion policy. Historical DIRECT media 404 remains unresolved. No shared deployment.
