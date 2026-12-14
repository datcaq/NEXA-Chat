# TV3 User API candidate

Branch `integration/tv3-user-api-p0-completion` from `4ea3d58faf56a359e7048ac9f6df5e13fabd35c6`. Tested source `884ac9b00bff99b6b944dd4fd6dbaffca8e32b63`. Publication contains documentation and checksums after the tested commit. Resolve its exact SHA with `git log -1 --format=%H -- docs/architecture/tv3/TV3_P0_USER_API_REPORT.md`.

## Source and ownership

Fetched remote heads before branching. Phase 3 matched the remote. TV1 review source 7f8cd1a7ddd6712fd1b35f95dbd014d4f431a763 marks its proposal pending. TV2 GROUP reference ecd4f414ecc6e100fad34e6af35945f28ab19054 and TV1 host 3dda558c325b223ae8274ec56f9f2c831ab62d15 unchanged. No separate TV2 User API cross-owner review located. No Android changes, no main merge or PR status change. Prior untracked TV3_DAY7_AUTH_FIXTURE_PREFLIGHT, TV3_DAY7_AUTH_FIXTURE_RESULT and TV3_DAY7_TEST_ACCOUNTS_REPORT Markdown files excluded.

| Commit | Scope |
|---|---|
| 4f44cfb | Owner profile PATCH and focused runner |
| 4cdc688 | Bounded avatar processing, private storage, Auth read projection |
| adf86fd | Directional blocks, DIRECT retirement and concurrency |
| 98ecdc0 | Versioned discoverability |
| 1533059 | Migration, replacement, media and directory tests |
| 884ac9b | Hidden peers, PNG integrity and concurrent search |

TV3 implemented the backend candidate. TV1 reviews Auth projection, versions and account UX. TV2 reviews DIRECT dispatch and client behavior. [TV1 handoff](TV3_TV1_USER_API_HANDOFF.md) · [TV2 handoff](TV3_TV2_BLOCK_MEDIA_AUTHORIZATION_HANDOFF.md) · [Test matrix](TV3_P0_USER_API_TEST_MATRIX.md).

## Database and rollout

The registered production Flyway line still contains V1 only. Disposable DIRECT uses a test-local V2. User API SQL is isolated under `backend/src/main/resources/user-api-candidate`. No shared migration or official production allocation. Tests create Auth and relationship prerequisites after V1 and test V2, then use a separate user_api_candidate_history table baselined at 2 **only in disposable tests**. V3 adds the private per-account blob and metadata. V4 adds settings version and updated_at, preserving existing consent and inserting false only for missing rows. Existing accounts.profile_version, directional block uniqueness, account FKs and canonical pair indexes are reused.

Before rollout verify real schema lineage, approve versions, review eligibility and pair invariants, back up and rehearse restores, provision durable encrypted database storage and bounds for servlet multipart spooling. Keep writers disabled while applying the approved forward changes. Verify owner uniqueness, constraints, backfill, new-user behavior and migration checksums. Enable only after owner acceptance. Roll back by disabling candidate traffic and reverting the executable while retaining new rows and columns. Keep authorization enforcement for stored blocks. Correct data issues with a forward repair. Never baseline a shared database from this test setup.

## Reproduction

Use the tested checkout, PowerShell, Docker with cached PostgreSQL 16.16 alpine images (including the testcontainers 16-alpine tag), JAVA_HOME pointing to JDK 21, Maven 3.9.16 on PATH and cached dependencies. The runner archives the exact commit, provisions transient TLS and PostgreSQL fixtures, checks versions, captures sanitized evidence and tears down disposable resources. No account credential is required in source.

~~~powershell
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead 884ac9b00bff99b6b944dd4fd6dbaffca8e32b63 -Suite UserApi,Verify
~~~

Maven runs offline with `-o -B -f backend/pom.xml clean verify` for full regression. Focused selectors UserProfile, UserBlock, UserPrivacy, UserRace, UserHttp and UserWss are also available. The combined test opts into nexa.user-api.enabled, nexa.auth.postgres-candidate.enabled and nexa.privacy.postgres-candidate.enabled. Multipart requires spring.servlet.multipart.enabled=true and adequate multipart limits. Test file cap is 3MB at servlet level with 2 MiB enforced by the controller. Other flags and local test host composition are pinned in CombinedPersistentBackendPostgresTest and Day7FullE2ePostgresTest. Public routes remain opt-in.

## Evidence

Final evidence directory `D:/01_PROJECTS/Nexa-Chat/test-artifacts/tv3-user-final01`. Use UserApi.log and Verify.log, corresponding .command, .exit, .result.json and -xml folders, test-totals.csv, runtime-versions.txt and postgresql-image.txt. [Source hashes](TV3_USER_API_SOURCE.sha256) use archived Git bytes. [Evidence hashes](TV3_USER_API_EVIDENCE.sha256) are relative to the evidence directory. Raw logs, certificates, database fixtures and binaries are excluded from Git. Earlier failed tv3-user-race01/02 snapshots are retained separately. The test harness ran out of worker threads before the third waiter could execute. race03 and final regression used three workers and confirmed all three waiters. Earlier staged runs do not establish final artifact identity.

- Focused UserApi 13 passed. Verify 347 passed. Both exit 0 with zero failed, errors or skips.
- tested-source/backend/target/backend-0.1.0.jar SHA-256 `f52a46dc7efc9f580cf1945e952d7265d00eceedd65ff06a3836dfd6f66811ed`.
- Runtime configuration fingerprint `e9feb95ef70820bb26fb9f16f229122fbdcaa47001bbfd9b7ec76577b35ebb70` is SHA-256 over the concatenated bytes of runner.ps1, runtime-versions.txt, postgresql-image.txt, UserApi.command and Verify.command in order.
- Logs include SQLSTATE 57P01 during Auth connection termination tests and Flyway notices for non-versioned fixture SQL. The candidate migration test asserts two applied and zero on repeat.
- Maven tests run Spring applications from the same source used to package the JAR. A separate deployed-JAR run was not performed.

## External acceptance

PARTIAL — EXTERNAL PREREQUISITE REMAINS. Local HTTPS and WSS are disposable. Existing nexa-day7-android-local proxy on port 18443 returned a certificate expiring 2026-12-08 16:24:09 UTC for the LAN IP and nexa-stage.test. TLS validation failed with RemoteCertificateChainErrors. Existing mounted JAR digest a147894d5f3265450926c3ba5f2e7fde1c3a7194a78e0140fdeded2c30326929 differs from this candidate. No staging credential was sent. No devices attached over ADB. No deployment, public origin validation, distributed retirement proof, Android A/B acceptance, TV1/TV2 sign-off or production release claim.
