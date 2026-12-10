# TV3 parallel P0 dependency matrix

The starting branch is `integration/tv3-final-p0-completion` at `7f740c5b86f1c2868c522c1a058fe0dff2ed4e07`. The prior focused test source is `9a5d82ad7b87c500c1f4702d7253a28eb6462590`. The remote still reports TV1 `e70d7ac95f8c89d438d8ea16a1e7a830a5fc729f`, TV2 `725476db9b3f225ebdc6347a1843d2fb52553d4f` and PR #41 `b794aa08dfe36c992af70963897b2f3e02cbea21`. The PR discussion inspection returned no new approval.

| Workstream | State | Acceptance dependency |
| --- | --- | --- |
| Media transfer, authorization, expiry and cleanup | COMPLETE for disposable backend scope | Published tests cover streaming, retry, current download authorization, in-flight revocation, expiry, tombstones and cleanup. TV2 still owns client acceptance. |
| Attachment linkage and sequence | PARTIAL | Fixture evidence covers expired upload rollback, competing claims and duplicate IDs. The fixture uses the existing schema and makes no SEND wire claim. |
| Attachment-only SEND, exact operation replay and metadata projection | BLOCKED | TV2 must approve message type, body/limit rules, canonical fingerprint, retry response and ACK/HISTORY/LIVE fields. |
| GROUP PostgreSQL and shared WSS | COMPLETE for disposable backend scope | Candidate tests cover period creation, explicit rejoin, history fencing, admission, ACK, LIVE, replay, reconnect and recipient retirement. Owner acceptance of shared subscription error handling remains pending. |
| GROUP REST | BLOCKED | TV2 must approve SEND result, HISTORY pagination and subscription/REST error agreement. |
| GROUP lifecycle and legacy history | BLOCKED | TV1 must approve leave/remove, transfer, last OWNER, invitation outcome in accept/remove races and initial history boundaries. The current invitation and membership-period tests remain the independent evidence. |
| PeopleDirectory and DIRECT | COMPLETE for disposable backend scope | Exact actor and session authority, eligibility/block filtering and independent recipient admission are exercised by the combined regression. |
| Physical Android A/B | NOT RUN | A stable HTTPS/WSS origin needs trusted TLS and device reachability before test credentials can be handed off privately. The previously verified loopback run remains reproducible. |

[Exact decision requests and runtime identities](TV3_VERIFIED_RUNTIME_HANDOFF.md) · [Existing 87-item tracker](TV3_MASTER_P0_EXECUTION_TRACKER.md).

## Reproduction

Use Java 21, Maven 3.9.16 and Docker with PostgreSQL 16.16 available. Run from the desired TV3 checkout and choose a fresh evidence directory outside it. The runner archives the requested Git commit, creates a loopback-only disposable database, and records commands, Maven exits, Surefire counts, sanitized logs and SHA-256 manifests.

```powershell
$head = (git rev-parse HEAD).Trim()
& ./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead $head `
  -Suite @('Media','Groups','DirectWss','GroupWss','Contacts','Auth','Original','Combined','Verify') `
  -Maven $maven -Jdk $jdk21 -EvidenceRoot $evidenceRoot
```

The suite names in the recorded run are listed with their exact tested SHA. Focused counts overlap the full regression.

## Verified execution

| Suite | PASS | FAIL | ERROR | SKIPPED | Exit | Exact source |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| Media | 19 | 0 | 0 | 0 | 0 | 75a608390e4dffb11c82eebf20ade330b0a44a7d |
| Groups | 36 | 0 | 0 | 0 | 0 | 75a608390e4dffb11c82eebf20ade330b0a44a7d |
| Wss | 23 | 0 | 0 | 0 | 0 | 75a608390e4dffb11c82eebf20ade330b0a44a7d |
| Contacts | 31 | 0 | 0 | 0 | 0 | 75a608390e4dffb11c82eebf20ade330b0a44a7d |
| Original | 4 | 0 | 0 | 0 | 0 | 75a608390e4dffb11c82eebf20ade330b0a44a7d |
| Combined | 46 | 0 | 0 | 0 | 0 | 75a608390e4dffb11c82eebf20ade330b0a44a7d |
| Verify | 315 | 0 | 0 | 0 | 0 | 75a608390e4dffb11c82eebf20ade330b0a44a7d |
| Auth | 27 | 0 | 0 | 0 | 0 | 6c35c0a5979248bf317905cecf7093ca9fca9f9a |

The full verify JAR has SHA-256 2c9f936b3d4ad729e775add82ba95db60c18fb1f00639758c98c6ec47dc89811. Its exact source is the regression commit above. The Auth run verifies the successor runner commit. The backend application code is identical between those two commits.

Media duplicate-ID rollback and concealed GROUP subscription with preserved capacity are covered by the new tests. Attachment SEND and the TV1 lifecycle routes remain gated by owner approval.

Local evidence directories are test-artifacts/tv3-parallel-p0-01 and test-artifacts/tv3-parallel-p0-auth-01. They contain exact command files, logs, Surefire XML and the verified manifests. [Main source](TV3_PARALLEL_P0_SOURCE.sha256) · [Main evidence](TV3_PARALLEL_P0_EVIDENCE.sha256) · [Auth source](TV3_PARALLEL_P0_AUTH_SOURCE.sha256) · [Auth evidence](TV3_PARALLEL_P0_AUTH_EVIDENCE.sha256).
