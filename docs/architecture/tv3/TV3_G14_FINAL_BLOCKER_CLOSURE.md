# G14 successor handoff

The continuation adds a joined rejoin regression and records [F03 generation evidence](TV3_G14_F03_MEMBERSHIP_GENERATION_CLOSURE.md), [F04 retirement evidence](TV3_G14_F04_SUBSCRIPTION_RETIREMENT_CLOSURE.md), [executable provenance](TV3_G14_FINAL_SOURCE_EXECUTABLE_PROVENANCE.md), [owner review requests](TV3_G14_TV1_TV2_ACCEPTANCE_REQUEST.md) and [remaining blockers](TV3_G14_FINAL_REMAINING_BLOCKERS.md).

Baseline `8f79bdde22edae2364b02fda15633f1788c56a24`. TV2 review pin `0385459fe8748cd46bf69e4dda9c9d1c1af97b21`. PR #41 head `b794aa08dfe36c992af70963897b2f3e02cbea21`. The local NEXA project `DOCS/TV2-G14-TO-TV3-FEEDBACK.md` was inspected at SHA-256 `3d2f7ada3e4d89cf5951cf76275da88446f3136d537a60766ce2a674ca3864f8`. It describes F01–F08 and references `STALE-CURSOR-REGRESSION-PLAN.md`. The companion plan was unavailable in the fetched source tree, reachable history, attachments and local handoff artifacts. The matrix uses the nine derived scenarios in the execution brief.

TV1 review requested for legacy history denial, period isolation, new-period cutoff and revocation. TV2 review requested for F01–F08, error mapping, Android pagination, ACK/LIVE and proposed observation protocol. Public activation and physical Android A/B remain blocked on owner and device acceptance.

| Finding | Verdict | Scope |
| --- | --- | --- |
| F01 | READY FOR REVIEW | Actor, session, conversation, period and eligibility epoch remain separate identities. |
| F02 | READY FOR REVIEW | Disposable HTTP history returns existing R1 message names and a nullable cursor. |
| F03 | READY FOR REVIEW | Real HTTP invitation rejoin with a distinct period rejects the old cursor and queued LIVE. |
| F04 | PARTIAL | Existing subscription HTTP denial is verified. Android cleanup and push observability still need TV2 review. |
| F05 | READY FOR REVIEW | History retains a fixed snapshot and rejects stale scope. |
| F06 | READY FOR REVIEW | NULL history remains denied while current SEND, subscription and LIVE can proceed. |
| F07 | READY FOR REVIEW | TLS WSS exercises fresh LIVE and suppresses late old-message fanout. |
| F08 | READY FOR REVIEW | History unavailable, concealed denial, stale cursor and temporary DB failure have distinct codes. |

[Compatibility contract](TV3_G14_COMPATIBILITY_CONTRACT.md) · [PostgreSQL matrix](TV3_G14_POSTGRESQL_TEST_MATRIX.md) · [HTTP/WSS evidence](TV3_G14_HTTP_WSS_ACCEPTANCE_REPORT.md) · [Migration and rollback](TV3_G14_MIGRATION_AND_ROLLBACK.md).

## Verified executable and evidence

- Exact tested source 39031e24cc6a8fa9ead2062c09e053938305ab52 with parent 7d00ec077d2354f1dec073228cec908f37d8a90a.
- Executable JAR SHA-256 8039b1f2cd597a32c46c273f79dbc6b309ddbe822712a6e8e4201a3720db8155.
- Java 21, Maven 3.9.16 and disposable PostgreSQL 16.16.
- Logs, commands, JAR and Surefire XML are under test-artifacts/tv3-g14-separation-04/. Source manifest paths resolve against its tested-source folder.
- Exact-JAR DIRECT HTTPS/WSS loopback and cleanup exit 0. Evidence is under test-artifacts/tv3-g14-mounted-smoke-05/. GROUP HTTP/TLS WSS coverage uses the PostgreSQL integration test host.
- Earlier Verify runs remain in the evidence root. Run 03 had one DIRECT lock-wait assertion failure (320 PASS, exit 1). Run 02 had one error (319 PASS, exit 1). The first mounted run omitted SQL bootstrap files from the private archive. Its failure log is preserved.

- Groups — 36 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- GroupWss — 13 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
- Verify — 321 PASS / 0 FAIL / 0 ERROR / 0 SKIPPED, exit 0.
