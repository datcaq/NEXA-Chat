# TV3 PostgreSQL and HTTP/WSS test matrix

Status: **PASS for the exact committed disposable candidate; production and Android acceptance remain gated.**

The run used the committed HEAD `d2ed57b8f5e73259093378c9e0621576d2f1cfc9`, Java 21, Maven 3.9.16 and PostgreSQL 16.16. The runner archived the committed backend into an isolated test directory, created a uniquely named loopback-only PostgreSQL container, generated ephemeral TLS material, sanitized logs, and removed only its own container and temporary secrets. The original worktree and unrelated untracked files were preserved.

Evidence is published under [`evidence/tv3-full-p0-final-11`](https://github.com/datcaq/NEXA-Chat/tree/6929a82b62b8bde91c9437ba1219269eda3a3d85/evidence/tv3-full-p0-final-11). The directory contains commands, exit codes, result JSON, sanitized logs, Surefire XML and `EVIDENCE.sha256`; the archived build tree, private temporary TLS files and runtime secrets are excluded.

| Suite | Scope | Tests | Pass | Fail | Error | Skipped | PostgreSQL | Exit | Status |
| --- | --- | ---: | ---: | ---: | ---: | ---: | --- | ---: | --- |
| Media | staging, cleanup, upload/download, HTTP revocation and media cases | 16 | 16 | 0 | 0 | 0 | 16.16 | 0 | PASS |
| Groups | existing group, membership periods, invitation/concurrency, GROUP candidate and flags | 35 | 35 | 0 | 0 | 0 | 16.16 | 0 | PASS |
| REST | DIRECT REST and response/admission persistence | 34 | 34 | 0 | 0 | 0 | 16.16 | 0 | PASS |
| Contacts | Contacts HTTP/PostgreSQL | 31 | 31 | 0 | 0 | 0 | 16.16 | 0 | PASS |
| WSS | DIRECT WSS and GROUP shared transport candidate | 22 | 22 | 0 | 0 | 0 | 16.16 | 0 | PASS |
| Original | four TV1 relationship regressions | 4 | 4 | 0 | 0 | 0 | 16.16 | 0 | PASS |
| Combined | Day 7 and combined persistent backend | 46 | 46 | 0 | 0 | 0 | 16.16 | 0 | PASS |
| Full Maven Verify | exact committed backend | 309 | 309 | 0 | 0 | 0 | 16.16 | 0 | PASS |

Focused command selectors and the full command are recorded in the evidence `*.command` files. No test was skipped or counted as a pass without execution. Historical baseline results are not included in these counts.

The PASS result proves the disposable candidate behavior exercised by these suites. It does not approve a production Flyway allocation, retention duration, attachment message contract, GROUP REST route, OWNER lifecycle mutation, TV1/TV2 owner wire contract, or Android device acceptance.
