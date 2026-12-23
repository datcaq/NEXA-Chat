# G14 source-to-executable provenance

The published baseline `49bd003eb82b10a36e79d08e5bad23e37336f227` matches the fetched branch tip at the start of this continuation. Its sole commit above `39031e24cc6a8fa9ead2062c09e053938305ab52` changes nine handoff and tracker files under `docs/architecture/tv3/`. The preceding executable was built from `39031e24`. Its original hash is recorded in the preceding handoff.

The continuation test source `5a37c884d9c96076820e883458546a0112c7bbd3` adds one PostgreSQL/HTTP/TLS WSS regression method. The runner archives and hashes the exact committed backend before testing; it records the build command and executable hash in the same evidence directory. The subsequent publication commit contains review and evidence documents.

The Groups suite includes `GroupPostgresTest.isolatedFlywayHistoryContainsExactlyTheSuccessfulV1`. GROUP TLS WSS applies the disposable GROUP fixtures, including the G14 current-send SQL. These paths validate the existing SQL on isolated instances. Shared migration approval remains a separate gate.

Reproduce from the tested source with `./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead 5a37c884d9c96076820e883458546a0112c7bbd3 -Suite GroupWss,Groups,DirectWss,Original,Verify`. Use Java 21, Maven 3.9.16 and Docker with disposable PostgreSQL 16.16. The loopback runner takes the exact packaged JAR, verifies its hash inside the mounted container and wipes its own disposable Compose volumes after stopping. To repeat, use a private copy of the complete backend tree, substitute the `tv3-full-p0` release source and hash pins in the copied runner and use new evidence paths.

## Verified continuation results

- JAR SHA-256 2b9af76bcb07bf939377293242771529355977082b6d6e74c4f86e5579ddc53a.
- Logs, exact commands, PostgreSQL version, XML, and executable are in test-artifacts/tv3-g14-rejoin-01/. Evidence paths resolve from this directory and source paths from its tested-source folder.
- Exact-JAR DIRECT HTTPS/WSS and Compose cleanup exit 0. The mounted identity, TLS SAN, PostgreSQL version and probe are in test-artifacts/tv3-g14-rejoin-mounted-01/. GROUP HTTP/TLS WSS uses the disposable integration test host.
- Baseline hashes verified independently against 138 source entries, 60 evidence entries and the original candidate JAR.
- PR #41 returned no GitHub Actions runs at its exact HEAD for pull_request or push.

[Source manifest](TV3_G14_REJOIN_SOURCE_MANIFEST.sha256) · [Evidence manifest](TV3_G14_REJOIN_EVIDENCE_MANIFEST.sha256) · [Mount manifest](TV3_G14_REJOIN_MOUNT_MANIFEST.sha256)

- GroupWss — 14 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- Groups — 36 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- DirectWss — 19 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- Original — 4 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- Verify — 322 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
