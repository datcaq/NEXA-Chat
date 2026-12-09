# TV3 evidence integrity recovery v1

This package records the recovery and verification of the evidence for backend commit `d2ed57b8f5e73259093378c9e0621576d2f1cfc9`. It does not change backend or Android sources, historical manifests, test results or historical hashes. The historical package remains at `../tv3-full-p0-final-11/`.

## Findings

- The nine manifest-listed files absent from the published Git tree are nine `.log` files. Each remains in the local historical package and the external original run artifact directory. Their bytes independently match the preserved historical manifest; copies are in `recovered/`. They are marked `RECOVERED`, not reconstructed. The other files under `recovered/` are exact-byte preservation copies of original artifacts used for the historical-to-corrected mapping; they were not missing from the local artifact package.
- The historical evidence manifest lists 46 XML report paths. All 46 local historical artifacts match their expected hashes. Git blobs differ for 32; all 32 Git blob hashes match the SHA-256 of those exact blobs after LF normalization. The local originals contain CRLF bytes (often mixed with LF), and repository `core.autocrlf=true` explains the publication-byte changes. Fourteen files are LF-only and match raw expected hashes. See the complete matrix with totals, sizes, and raw/LF/CRLF hashes in `xml-hash-discrepancy-matrix.csv`.
- The request referenced 21 XML discrepancies; the preserved full-run manifest yields 32 Git-blob mismatches across 46 XMLs. This package reports the complete manifest-derived set and does not omit the additional 11 mismatches. The available artifacts do not identify which 21-file subset TV2's gate counted, so the package does not guess that subset; the CSV includes every historical manifest XML and the cause of each one.
- A fresh reproduction of the exact tested commit ran all eight recorded suites using Java 21, Maven 3.9.16 and a uniquely named, loopback-only disposable PostgreSQL 16.16 container. Every suite passed, including full `verify` (309/309). It did not use a shared database. Original and reproduced logs/XML are preserved separately.
- The target commit is an ancestor of the review baseline, which is an ancestor of the handoff HEAD. The backend tree object is identical at all three commits; the Android/backend path diff from tested commit to handoff HEAD is empty.

## Contents

- `missing-files-inventory.csv` — paths, historical hashes, locations, recovery source and disposition.
- `xml-hash-discrepancy-matrix.csv` — every manifest-listed XML, Git blob and local raw hashes, LF/CRLF normalized hashes, byte sizes, XML totals and cause.
- `execution-provenance.md` and `commit-provenance.json` — source and runtime provenance.
- `reproducibility-report.md` and `reproduction/` — exact rerun commands, logs, totals, XML and runtime evidence.
- `source-identity-matrix.csv` and `SOURCE.sha256` — all 131 backend source/resource/build inputs recorded for the tested commit.
- `historical-to-corrected-mapping.csv` — original path/hash to its verified copy in this versioned package.
- `additional-original-artifacts.csv` and `original-run-additional/` — original-run artifacts in the external run directory's manifest that were not part of the 87-entry published package manifest.
- `historical-manifests/` — byte-preserved original manifests read from their historical commits and the original external run.
- `preservation-before.json` — hashes captured before this package was populated.

`EVIDENCE.sha256` covers the files in this package except itself. `SOURCE.sha256` covers backend files in the exact Git archive of the tested commit; paths are relative to that archive. `.gitattributes` disables text conversion within this package so its recorded bytes remain stable across Windows checkouts.

This evidence recovery does not state TV2 acceptance or P0 completion.
