# Execution provenance

## Commit chain and source identity

The tested executable source commit is `d2ed57b8f5e73259093378c9e0621576d2f1cfc9`. The review baseline is `6929a82b62b8bde91c9437ba1219269eda3a3d85`, and the handoff HEAD is `4eb9ecb46137a26fb3ea9112813b470460fcb815`. Git confirms the tested commit is an ancestor of the review baseline and the baseline is an ancestor of the handoff HEAD. The backend tree object is identical at all three commits. `git diff d2ed57b8f5e73259093378c9e0621576d2f1cfc9..4eb9ecb46137a26fb3ea9112813b470460fcb815 -- backend app` is empty.

The preserved run's `source-head.txt` identifies the exact tested commit and `sourceMode=git-archive-exact-committed-head`. Its `SOURCE.sha256` records 131 files. Each manifest entry was checked against the exact Git archive bytes; the matrix also records raw and normalized Git blob hashes at the tested commit, review baseline and handoff HEAD. This verifies source identity independently of the XML artifacts.

## Original runtime and invocation

The preserved runtime record reports Windows 11, Oracle JDK 21, Maven 3.9.16 and PostgreSQL 16.16. The recorded image is `postgres:16.16-alpine`; the runner also checks that Testcontainers' `postgres:16-alpine` resolves to server version 16.16. The original runner and exact per-suite commands are preserved at `../tv3-full-p0-final-11/runner.ps1` and the `*.command` files in that package. For example, the original full run used:

```text
-o -B -Dmaven.repo.local=C:\Users\Phuc\.m2\repository -f backend/pom.xml clean verify
```

Focused suite invocations used `clean -Dtest=<selector> test`, with selectors recorded verbatim in the respective command files. Maven used offline mode and the local Maven cache. The runner created a uniquely named Docker container, bound its PostgreSQL port to loopback on an ephemeral host port, and verified server version `16.16` before executing tests. No shared database was used.

The Maven configuration and test properties are the committed `backend/pom.xml` and test sources at the verified backend tree. The run evidence records exact command arguments, process exit codes, suite start/finish timestamps, Surefire XML and the PostgreSQL image identity. No distinct Maven profile is specified by the captured commands. Historical environment state beyond these records is not inferred.

## Independent reproduction

The independent rerun used a fresh detached checkout of the exact tested commit and the preserved runner, with a separate evidence directory. It again used Java 21, Maven 3.9.16 and a uniquely named disposable PostgreSQL 16.16 container published only on loopback. The new run's command, runtime, PostgreSQL identity, suite totals, logs, reports and Surefire XML are under `reproduction/`. The reproduction report states the observed exit codes and totals.

The archive of `backend/` from `d2ed57b8f5e73259093378c9e0621576d2f1cfc9` has SHA-256 `6e1e0f6e91ed062971f1fe69260076e0cae0b3fbee482888dd65c2e4c23c6f4b` (recorded as `archive.sha256`). The independent verification run's `SOURCE.sha256` covers 131 source/resource/build input files. Its `EVIDENCE.sha256` covers 90 generated run artifacts (including the candidate JAR checksum and Surefire XML reports), excluding the manifest itself. The versioned package root has its own separate `EVIDENCE.sha256`.

Verified: exact commit relationship, exact source tree, original command evidence, original runtime records, fresh exact-commit checkout, fresh runtime checks and the new run results. Not historically recoverable: machine state beyond preserved runtime output, exact wall-clock image registry resolution at the original run time, and any environment variables not captured by the runner's evidence. Those unknowns do not change the source identity or the independently observed rerun.

Source byte representation: 7/131 archived files equal raw Git blobs; 124/131 equal the CRLF-normalized Git blobs exactly. Git tree identity across the three commits is exact. The archived input bytes, rather than a misleading raw-Git hash equivalence, are what the original and independent run source manifests identify.
