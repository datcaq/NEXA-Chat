# Independent reproducibility report

## Result

The exact tested executable commit `d2ed57b8f5e73259093378c9e0621576d2f1cfc9` was independently checked out and tested. The runner verified Java 21, Maven 3.9.16 and PostgreSQL 16.16, and completed all eight suites with exit code 0 and zero failures, errors or skipped tests. Full Maven `verify` passed 309/309. This reproduces the tested source and named verification scope. It does not validate production deployment or TV2 acceptance.

## Exact invocation and isolation

The run was launched from PowerShell with:

```powershell
& 'D:\01_PROJECTS\Nexa-Chat\test-artifacts\tv3-evidence-recovery-20261209-v1\runner.ps1' `
  -Checkout 'D:\01_PROJECTS\Nexa-Chat\test-artifacts\tv3-evidence-recovery-20261209-v1\exact-checkout' `
  -ExpectedHead 'd2ed57b8f5e73259093378c9e0621576d2f1cfc9' `
  -EvidenceRoot 'D:\01_PROJECTS\Nexa-Chat\test-artifacts\tv3-evidence-recovery-20261209-v1' `
  -RunName 'independent-reproduction-01'
```

The runner checked out the tested commit detached, archived its committed `backend/` tree, verified PostgreSQL `16.16`, and created container `nexa-tv3-full-p0-a49e39c74c92` with a unique scope label and loopback-only ephemeral port. The container was removed by the runner after the tests. No shared database was contacted.

Each focused suite used Maven 3.9.16 with Java 21, `-o -B -Dmaven.repo.local=C:\Users\Phuc\.m2\repository -f backend/pom.xml clean -Dtest=<recorded selector> test`. The full suite used the same flags and `clean verify`. The exact argument lists are in `reproduction/*.command`; raw captured console output and process result are `reproduction/execution-console.log` and `reproduction/execution.exit`.

## Observed test results

| Suite | Tests | Pass | Fail | Errors | Skipped | Exit | Result |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| Media | 16 | 16 | 0 | 0 | 0 | 0 | PASS |
| Groups | 35 | 35 | 0 | 0 | 0 | 0 | PASS |
| REST | 34 | 34 | 0 | 0 | 0 | 0 | PASS |
| Contacts | 31 | 31 | 0 | 0 | 0 | 0 | PASS |
| WSS | 22 | 22 | 0 | 0 | 0 | 0 | PASS |
| Original regressions | 4 | 4 | 0 | 0 | 0 | 0 | PASS |
| Combined | 46 | 46 | 0 | 0 | 0 | 0 | PASS |
| Full Maven Verify | 309 | 309 | 0 | 0 | 0 | 0 | PASS |

Suite counts overlap; they are not additive. XML reports are preserved in the suite-specific subdirectories under `reproduction/` and the consolidated totals are in `reproduction/test-totals.csv`.

## Provenance and hashes

The detached checkout commit and the archive source are both the exact target commit. `SOURCE.sha256` covers the 131 committed backend input files. `EVIDENCE.sha256` inside the new run covers its generated outputs, excluding itself; the copy under `reproduction/` is verified against that manifest. The runner records container image identity and server version in `postgresql-image.txt`, JVM/Maven/server versions in `runtime-versions.txt`, and per-suite timestamps, exit codes and XML totals.

The run is complete and repeatable in the current environment. Its archive checksum is `6e1e0f6e91ed062971f1fe69260076e0cae0b3fbee482888dd65c2e4c23c6f4b`; its source manifest contains 131 entries and its run evidence manifest contains 90 entries. Historical environmental facts not present in the original artifact remain marked unavailable in `execution-provenance.md`.
