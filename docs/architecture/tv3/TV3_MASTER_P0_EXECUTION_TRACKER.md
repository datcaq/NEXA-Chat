# TV3 Master P0 execution tracker

TV3 baseline B is `d2ed57b8f5e73259093378c9e0621576d2f1cfc9` with independent evidence at `8716c483555ec92592e85b4435a8a49e3d3d4962`. Staging smoke L is `5ffd295f3b03c485911ff05a704a5cc4ca54012d`. Verified owner pins are TV1 `e70d7ac95f8c89d438d8ea16a1e7a830a5fc729f`, TV2 `725476db9b3f225ebdc6347a1843d2fb52553d4f` and PR #41 `b794aa08dfe36c992af70963897b2f3e02cbea21`.

DONE applies to the stated disposable scope. The requested ID ranges map to the acceptance conditions below. B and L identify the tested source and evidence commit.

Continuation audit verified all 87 IDs against the latest checkpoint. Full Verify 310 and Media 16 refer to tested source `b763f04a2d8e75d9f209db0252a06115f9f953ef`. The published checkpoint `4a798149855d45269648de271c66aea04697377b` added reports and manifests only. Its TV1, TV2 and PR #41 owner pins still match the remote. The Attachment SEND feasibility tests preserve the M04–M08 runtime approval gate.

| ID | Acceptance condition | Owner | Status | Source / evidence | Dependency | Reviewer | Date |
| --- | --- | --- | --- | --- | --- | --- | --- |
| M01 | Upload HTTP | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| M02 | Download/HEAD | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| M03 | Metadata | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| M04 | Ordered SEND fingerprint | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| M05 | Atomic linkage | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| M06 | Attachment-only | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| M07 | Persisted attachment ACK | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| M08 | Attachment HISTORY/LIVE | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| M09 | Upload replay | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| M10 | SEND replay/rollback | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| M11 | Rejected upload cleanup | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| M12 | Download revoke | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| M13 | Expiry | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| M14 | Cleanup retry | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| M15 | Actor isolation | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| G01 | Shared subscription | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| G02 | Period/generation | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| G03 | TEXT SEND | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| G04 | ACK after commit | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| G05 | Recipient LIVE | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| G06 | REST SEND response | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| G07 | REST HISTORY route | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| G08 | Invite/accept | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| G09 | Explicit rejoin | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| G10 | Member leave | TV3 | READY FOR TV1 REVIEW | 8949552f4eaa42653759bc63bbfd3e21a083b6b7 | PostgreSQL disposable evidence | TV1 | 2026-12-10 |
| G11 | Owner remove | TV3 | READY FOR TV1 REVIEW | 8949552f4eaa42653759bc63bbfd3e21a083b6b7 | PostgreSQL disposable evidence | TV1 | 2026-12-10 |
| G12 | Owner transfer | TV3 | READY FOR TV1 REVIEW | 8949552f4eaa42653759bc63bbfd3e21a083b6b7 | PostgreSQL disposable evidence | TV1 | 2026-12-10 |
| G13 | Last owner | TV3 | READY FOR TV1 REVIEW | 8949552f4eaa42653759bc63bbfd3e21a083b6b7 | PostgreSQL disposable evidence | TV1 | 2026-12-10 |
| G14 | Legacy history boundary | TV3 | PARTIAL | 909227a9330717569969697081ea33f896a2cfc4 | Audited prospective cutoff, period-bound REST SEND and GROUP idle sweep | TV1 independent review / TV2 Android wire and GROUP attachments | 2026-12-13 |
| G15 | Replay/race | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| G16 | Lifecycle races | TV3 | READY FOR TV1 REVIEW | 87ef559a23d76bd7d4cbb78897a44212748b64c5 | HTTP, WSS and PostgreSQL membership races | TV1 | 2026-12-11 |
| G17 | Stale generation/cursor | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| G18 | Recipient revoke | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| P01 | Exact E.164 | TV3 | DONE | B / exact-source evidence | — | TV1 | 2026-12-09 |
| P02 | Eligibility | TV3 | DONE | B / exact-source evidence | — | TV1 | 2026-12-09 |
| P03 | Both block directions | TV3 | DONE | B / exact-source evidence | — | TV1 | 2026-12-09 |
| P04 | Current session | TV3 | DONE | B / exact-source evidence | — | TV1 | 2026-12-09 |
| P05 | Owner invite | TV3 | DONE | B / exact-source evidence | — | TV1 | 2026-12-09 |
| P06 | Concurrent accept | TV3 | DONE | B / exact-source evidence | — | TV1 | 2026-12-09 |
| P07 | Stable membership | TV3 | DONE | B / exact-source evidence | — | TV1 | 2026-12-09 |
| P08 | Concealed denial | TV3 | DONE | B / exact-source evidence | — | TV1 | 2026-12-09 |
| S01 | V1 | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| S02 | R08 | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| S03 | Default-off | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| S04 | Same origin | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| S05 | Session/generation | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| S06 | C5 | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| S07 | Commit before ACK | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| S08 | Network writes outside DB transaction | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| S09 | Separate recipient admission | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| S10 | Account/history isolation | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| I01 | Source pins | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| I02 | PeopleDirectory DTO | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| I03 | Media transfer owner acceptance | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| I04 | Attachment SEND approval | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| I05 | Attachment projection approval | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| I06 | GROUP subscription review | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| I07 | GROUP Android LIVE | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| I08 | GROUP REST approval | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| I09 | Membership policy approval | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| I10 | Artifact handoff receipt | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| I11 | Independent TV2 review | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |
| I12 | Android combined acceptance | TV3 | NOT STARTED | — | Physical devices | TV2 | — |
| T01 | Java 21 | TV3 | DONE | L / loopback | — | TV2 | 2026-12-10 |
| T02 | PostgreSQL 16.16 | TV3 | DONE | L / loopback | — | TV2 | 2026-12-10 |
| T03 | Mounted JAR hash | TV3 | DONE | L / loopback | — | TV2 | 2026-12-10 |
| T04 | Trusted HTTPS loopback | TV3 | DONE | L / loopback | — | TV2 | 2026-12-10 |
| T05 | WSS loopback | TV3 | DONE | L / loopback | — | TV2 | 2026-12-10 |
| T06 | Health | TV3 | DONE | L / loopback | — | TV2 | 2026-12-10 |
| T07 | Restart durability | TV3 | DONE | L / loopback | — | TV2 | 2026-12-10 |
| T08 | Disposable A/B/C | TV3 | DONE | L / loopback | — | TV2 | 2026-12-10 |
| T09 | Logout and correlation | TV3 | DONE | L / loopback | — | TV2 | 2026-12-10 |
| T10 | Stable device origin | TV3 | BLOCKED | — | Reachable TLS origin and private channel | TV2 | — |
| T11 | Private account handoff | TV3 | BLOCKED | — | Reachable TLS origin and private channel | TV2 | — |
| T12 | Physical Android A/B | TV3 | NOT STARTED | — | Physical devices | TV2 | — |
| E01 | Source pins | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| E02 | JAR hash | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| E03 | Exact commands | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| E04 | Runtime identity | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| E05 | Focused logs | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| E06 | Surefire XML | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| E07 | TV1 regressions | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| E08 | Combined backend | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| E09 | Full Verify | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| E10 | Source manifest | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| E11 | Evidence manifest | TV3 | DONE | B / exact-source evidence | — | TV2 | 2026-12-09 |
| E12 | TV2 verdict | TV3 | BLOCKED | — | WAITING FOR OWNER APPROVAL | TV2 | — |

[Exact-source evidence](https://github.com/datcaq/NEXA-Chat/tree/8716c483555ec92592e85b4435a8a49e3d3d4962/evidence/tv3-integrity-recovery-20261209-v1/reproduction) · [Staging probe](TV3_FINAL_P0_ACCEPTANCE_REPORT.md).

### Verified handoff checkpoint

E02, E03, E04, E05, E06, E10 and E11 have a reproducible handoff bundle. Focused source 9a5d82ad7b87c500c1f4702d7253a28eb6462590 passed 8 tests. M05 and M10 gain storage-level evidence for competing attachment claims against distinct fixture messages. The product SEND acceptance rows remain blocked. I10, I11 and E12 await TV2 receipt and verdict.

[Runtime handoff and exact owner decisions](TV3_VERIFIED_RUNTIME_HANDOFF.md).
