# Phase 3 integration result

Release remains blocked. Branch `integration/p0-final-closure-phase3` started from `72072605e175498e4e706c2a94efcbf379395b41`. Android quality commit `aa138329d2978370b19638ff475a39232016ecc0` precedes candidate socket integration `9d97a8257c8cf8cf71de992546a21de58e160454`. Both builds used this last source SHA. Backend tree unchanged from `82a5aaa02a01fa5f6241a373557994e870dd0ba8`. Resolve the report-only publication SHA via `git log -1 --format=%H -- docs/architecture/tv3/TV3_P0_PHASE3_FINAL_REPORT.md`.

| Gate | Status | Evidence and remaining scope |
|---|---|---|
| A Backend | BLOCKED_OWNER_DECISION | 325 Maven tests passed with PostgreSQL 16.16. TV2 settlement and TV1 profile, avatar, privacy and block contracts unresolved. |
| B Android | READY_FOR_OWNER_REVIEW for candidate only | 502 tests passed. Both lint tasks have zero errors with warnings. TV2 host registration and retirement pending. Release signing unavailable. |
| C Security | BLOCKED_OWNER_DECISION | Real lifecycle, delivery revocation, cross-feature block and attachment policies remain open. |
| D Integration | BLOCKED_EXTERNAL_PREREQUISITE | No shared trusted origin or physical phones. No device acceptance. |
| E Evidence | READY_FOR_OWNER_REVIEW | Local regression evidence available. TV1 and TV2 approval not established. |

[Contracts](TV3_P0_PHASE3_API_CONTRACT_INDEX.md) · [Android](TV3_PHASE3_ANDROID_QUALITY_REPORT.md) · [Security](TV3_P0_PHASE3_SECURITY_REPORT.md) · [Migrations](TV3_P0_PHASE3_MIGRATION_REPORT.md) · [Devices](TV3_P0_PHASE3_REAL_DEVICE_AB_REPORT.md) · [Test matrix](TV3_P0_PHASE3_TEST_MATRIX.md)

## Artifacts

- JAR `909110aa93e149f21f8b8ab223e9ffd5c5cc6415329590a3ffd025901268bb1b`
- Debug APK `be147c13b32a78b53a1e1048a56362cf50c1d1b0b85f700b19ca8cf02afc827d`
- Unsigned release APK `5231d3c2e1ab96e70721de1ad044986c3545e1eb87a6e88c786af2acff0f0a96`

Local evidence under D:/01_PROJECTS/Nexa-Chat/test-artifacts. Android tv3-phase3-01 contains final.log, final.exit, focus.log, XML, lint SARIF and APKs. Backend tv3-phase3-pg02 contains Verify.log, Verify.exit, Verify.command, Verify-xml, PostgreSQL startup, safe correlation and JAR. Maven and Gradle both exited 0. Interrupted pg01 excluded. No separate mounted JAR smoke in this run. [Source hashes](TV3_P0_PHASE3_SOURCE_MANIFEST.sha256) use Git archive bytes. [Evidence hashes](TV3_P0_PHASE3_EVIDENCE_MANIFEST.sha256) use paths relative to the local evidence root.

From the tested commit with Docker, PostgreSQL images, JDK 21, Maven 3.9.16 on PATH and cached dependencies, run in PowerShell.

~~~powershell
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead 9d97a8257c8cf8cf71de992546a21de58e160454 -Suite Verify
~~~
