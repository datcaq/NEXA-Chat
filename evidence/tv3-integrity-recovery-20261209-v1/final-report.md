# TV3 evidence integrity recovery — final report

Branch: `integration/tv3-evidence-integrity-recovery`  
Tested executable: `d2ed57b8f5e73259093378c9e0621576d2f1cfc9`  
Review baseline: `6929a82b62b8bde91c9437ba1219269eda3a3d85`  
Handoff HEAD: `4eb9ecb46137a26fb3ea9112813b470460fcb815`

## 1. Nine files absent from the historical Git tree

All nine are Maven `.log` files. They were absent from Git history because `.gitignore` line 10 ignores `*.log`; each was present in both the existing local historical package and the external original run artifact directory. Each local and external raw-byte SHA-256 matches the unchanged historical `EVIDENCE.sha256` entry. Exact paths, expected hashes, recovery locations and statuses are in `missing-files-inventory.csv`; verified byte copies are in `recovered/`.

Status: **9 RECOVERED, 0 EXPLAINED ABSENT, 0 UNRESOLVED**.

## 2. Surefire XML hash discrepancies

The historical full-run evidence manifest names 46 XML paths. All 46 original local report files match their expected historical raw-byte SHA-256. In the published Git tree, 32 report blobs have different SHA-256 values; the other 14 match expected raw bytes. For all 32 mismatches, the Git blob is exactly the local artifact after CRLF and CR line endings are normalized to LF. The global Git configuration had `core.autocrlf=true`; the local originals contain mixed LF/CRLF line endings. This proves line-ending normalization as the cause without altering historical reports. The LF and CRLF trial hashes are reported explicitly for every one of the 46 files.

Every XML parses, and its size, tests, failures, errors, skipped count and timestamp are in `xml-hash-discrepancy-matrix.csv`. The manifest-derived discrepancy count is 32 rather than the 21 cited in the gate request. The available evidence does not say which 21-file subset the gate counted, so this package reports all 46 and leaves no report out of the forensic matrix. No individual discrepancy is unexplained.

## 3. Exact executable reproduction

The exact target commit was checked out detached in an isolated directory and run using the preserved runner. Runtime was Java 21, Maven 3.9.16 and PostgreSQL 16.16. PostgreSQL ran in unique disposable container `nexa-tv3-full-p0-a49e39c74c92`, exposed on a loopback ephemeral port; the runner removed it. No shared database was used.

All recorded runs exited 0: Media 16/16, Groups 35/35, REST 34/34, Contacts 31/31, WSS 22/22, Original regressions 4/4, Combined 46/46, and full Maven Verify 309/309. Failures, errors and skips were zero. Suite totals overlap. The exact commands, exit markers, output logs, Surefire reports, timestamps, runtime values and container identity are in `reproduction/`.

## 4. Execution provenance

The tested commit is an ancestor of the review baseline, which is an ancestor of handoff HEAD. The backend tree object is identical at all three commits, and `git diff` across the tested commit and handoff HEAD for both `backend` and `app` is empty. The original `SOURCE.sha256` lists 131 files; all 131 hashes match the exact tested Git archive. The fresh run independently generated a 131-entry source manifest and passed the same eight suites. Raw and normalized Git blob hashes are recorded separately, so checkout newline conversion is not conflated with source identity.

The original run records its commands, runtime versions, PostgreSQL image/server identity, timestamps, exit codes and Surefire XML. Machine state and environment values not captured in those records are explicitly unavailable; no historical fact is inferred for them.

## 5. Versioned package and manifests

Package: `evidence/tv3-integrity-recovery-20261209-v1/`.

The package includes this report, missing file inventory and verified copies, all 46 XML hash calculations, source identity matrix, commit/runtime provenance, independent run outputs, copies of historical manifests, additional verified original-run artifacts, and historical-to-corrected path/hash mapping. The corrected `SOURCE.sha256` covers the exact tested commit's 131 backend source/resource/build files. The new package `EVIDENCE.sha256` covers every package artifact except itself; the reproduction directory has its own `EVIDENCE.sha256`, excluding itself.

The original root and package `SOURCE.sha256`/`EVIDENCE.sha256`, historical test outputs, Git branches and commits were not modified. `preservation-before.json` captures pre-package SHA-256 values for the existing tracked files and historical package files; post-package validation found zero changes. The nine recovered logs and the XML preservation copies are byte-for-byte from verified sources; only the nine logs were absent from the published Git tree.

## 6. Publication

Publication uses only the existing recovery branch. The final chat handoff records the commit SHA and fetched remote HEAD after verification; embedding the containing commit SHA here would create a self-reference. The original checkout has 17 pre-existing untracked reports, preserved in place; only the tracked working tree can be reported clean.

## Verdict

- **EVIDENCE IDENTITY: PASS** — all original manifest entries resolve to exact-hash local/source bytes; nine Git-omitted logs are recovered and packaged. New package manifests validate.
- **EXECUTION PROVENANCE: VERIFIED** — exact commit ancestry/tree identity, 131-file source identity, historical runtime/command records, and fresh provenance are checked.
- **REPRODUCIBILITY: PASS** — all eight suites were rerun successfully against exact tested HEAD using disposable PostgreSQL 16.16.
- **MISSING FILES: RECOVERED** — 9/9 verified.
- **XML DISCREPANCIES: RESOLVED** — all 32 Git byte mismatches among 46 historical manifest XML reports are explained by proven line-ending normalization; no XML mismatch is unexplained. The cited gate subset of 21 was not independently identified from supplied evidence.

This report does not claim TV2 acceptance or P0 completion.
