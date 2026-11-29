# TV3 Final Decision Record — CONTRACT-01F

29/11/2026 ICT · TV3 · **COMPLETE as scoped record, affected-owner sign-off pending**. Sources [TV1 #23](https://github.com/datcaq/NEXA-Chat/tree/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1), [TV2 #24](https://github.com/datcaq/NEXA-Chat/tree/c2cec3a981dfc2aedfb18faa57ff08ab7727a4d0/docs/architecture/tv2/day1), [TV3 owner record #17](https://github.com/datcaq/NEXA-Chat/blob/89dbc824c76618d278398a96dd4777dcf8ee3f3b/docs/architecture/tv3/TV3_OWNER_DECISION_RECORD_01E3.md), Groups source `2e804c033631049683cffd1d7500bb7406658bfa`. Acceptance is an exact, scoped disposition for all 30 rows with historical status and implementation gate. Production runtime NOT RUN.

## D01 scoped position for Phúc

TV3 compatibility disposition **ACCEPT** for HTTP REST base `/api/v1` in Groups/backend gateway. [Groups controller L13](https://github.com/datcaq/NEXA-Chat/blob/2e804c033631049683cffd1d7500bb7406658bfa/backend/src/main/java/com/nexa/chat/backend/groups/GroupController.java#L13) uses it. Raw SHA-256 `afd3990d6289f6ecc3aca612746d48118bd031c3d7fe3498ef673276582d4c34`. [TV1 candidate L3](https://github.com/datcaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/auth-user-friend-v1.md#L3) SHA-256 `081af712afaa146f6d1578a8d200447f47365253c967c1ec68b2ae1b969e5ec7`. [TV2 Wire L7–L12](https://github.com/datcaq/NEXA-Chat/blob/c2cec3a981dfc2aedfb18faa57ff08ab7727a4d0/docs/architecture/tv2/day1/MESSAGING_CONTRACT_V1_WIRE_MATRIX.md#L7-L12) SHA-256 `6d2063e4ef59cb61e17acc6dcaf6c70371d3fe75f4b7582fbe0d5a05a8fd9790`.

**APPROVED BY TV2** for this prefix only. Evidence is [TV2 GitHub COMMENTED review on #23](https://github.com/datcaq/NEXA-Chat/pull/23#pullrequestreview-6103454387), after the candidate packet. TV1 document identifies review direction. Phúc's final signed confirmation of this exact scope and TV1 equivalent confirmation remain to be recorded. Shared status CONFLICT. Acceptance requires same composed base on backend/client, approved routing fixtures and no implicit `/v1` fallback or unsupported alias. Scope excludes endpoint/method/DTO/errors, WSS, schema and activation. TV3 responsibility is Groups/backend gateway compatibility, TV1 and TV2 own their respective REST surfaces.

## Prior confirmations

TV1 handoff and TV2 scoped contract record human-reported A–G policy agreement and D05/D06/D26 policy alignment. Original A–G wording and full signature evidence are unavailable in reviewed artifacts, so their exact mapping is not reconstructed. Final Async record TV2 agreement is reported with TV3 concurrence still unverified. Direct TV3 policy selections D08/D09/D10/D25 and TX DEFER come from #17. Policy alignment, scoped approval, exact wire, implementation authorization and runtime evidence each have their own gate. G0/G1 BLOCKED.

## D01–D30

| Decision | TV3 position | Evidence | Historical status | Implementation gate |
| --- | --- | --- | --- | --- |
| D01 REST prefix | Compatibility ACCEPT `/api/v1` within Groups/backend scope | T1-01, T2-01, TV2 prefix-only sign-off | CONFLICT | G0. TV1/TV3 human confirmation, exact routing fixtures |
| D02 DTO naming/nullability | OPEN compatibility, current Groups DTO remains domain-local | 24 Wire §Model | CONFLICT | G0/G1 approved shared DTO/golden fixtures |
| D03 Errors/concealment | ACCEPT WITH CONDITIONS core envelope/404 boundary | T1-07, 24 F01 | OPEN | G0 exact details, nullability, privacy/error mapping |
| D04 CredentialProvider/JWT | ACCEPT WITH CONDITIONS verified principal/current authority | T1-03, 24 Scoped A | OPEN | G0/G4 decoder/sid/credential mapping |
| D05 Friendship, consent, block | Reported policy agreement. Keep GROUP authority separate | 23 README, 24 Scoped B, 17 | OPEN | G0 exact binding/block/consent decisions |
| D06 DIRECT history | Reported policy agreement current ACL and separate consent | T1-02, 24 Scoped B | OPEN | G0 detailed retained access/cursor |
| D07 Host/resources | NEEDS EVIDENCE, existing local Group scope | T1-04, 23 Session | OPEN | G4 exact Host port and physical lifecycle |
| D08 Schema/registry ownership | TV3 administrative charter selected. Full ADR OPEN | 17 D08, 24 C6 | OPEN | G0/G1 joint charter, custodian and lineage |
| D09 Join/rejoin/history | TV3 policy selected, C1 aligned | 17 D09, T2-04 | OPEN | G1 exact wire/cutover, committed allocator and TX |
| D10 GROUP receipts | TV3 privacy-first scope selected, C2/C3 OPEN | 17 D10, T2-05 | OPEN | G1/G2 exact projection, persistence, P0 phase |
| D11 WS admission/renewal | Partial alignment. Exact protocol OPEN | 24 F01/Scoped G | OPEN | G2/G4 authenticator, ready/reconnect/revoke |
| D12 Durable replay | ACCEPT WITH CONDITIONS on commit before publication | 24 Scoped C–E | OPEN | G0/G2 durable facts, final release and coverage |
| D13 Sequence/watermark | Committed J constraints selected. Allocator OPEN | T2-04, 24 Scoped E | OPEN | G0/G1 allocator/rollback/overflow and same boundary |
| D14 Frozen equality/dedup | Stable original identity + current disclosure boundary | 24 Scoped C–D, T2-03 | CONFLICT | G0/G3 retention and exact original binding |
| D15 Opaque paging/snapshot | Technical C1 S/H separation. Groups page preserved | 24 Scoped E, 17 review | OPEN | G0/G2 token taxonomy and exact wire |
| D16 Delivery and typing | Review impact only, receipt evidence requires period | 24 Scoped G, 17 D10 | OPEN | G1/G2 durable device and typing protocol |
| D17 READ ID/sequence | OPEN, no UUID-to-sequence inference | 24 register, V1 | CONFLICT | G0/G1 exact cursor mapping and C2 |
| D18 Media/ACL | Current owning message and period. Activation DEFER | 24 Wire, Groups contract | CONFLICT | G3 storage and final disclosure evidence |
| D19 Reply/edit/recall | No bypass of history/version/visibility. Feature DEFER | 24 Wire, 24 register | CONFLICT | G5 exact mutation/redaction semantics |
| D20 Retry/backoff | Known rollback separate from unknown commit | T2-03/T2-06, 24 Scoped C–D | OPEN | G0/G4 authorized same-operation recovery |
| D21 Room/outbox recovery | No P1/account state reuse. Durable protocol OPEN | 24 Scoped E/H | OPEN | G2/G6 checkpoint/recovery evidence |
| D22 Limits/types | Review route compatibility. Preserve existing Groups bounds | 24 Wire, Groups controller | OPEN | G0 route-specific units/caps |
| D23 Historical provenance | Recover or accept named limitations | 17 provenance, 24 register | OPEN | G7 record exact affected-owner evidence |
| D24 Translation | PROPOSED P1, execution DEFER | P1 scope, 24 register | OPEN | G5 ACL/version/provider/privacy |
| D25 Invitation resource/lifecycle | TV3 selected separate resource, OWNER, new invite/period, 409 | 17 D25, T2-06 | CONFLICT | G1 C4 eligibility, atomic facts and recovery |
| D26 DIRECT canonical pair | Reported stable identity policy agreement. Physical OPEN | 24 F02/Scoped B, T1-02 | OPEN | G0 exact pair/authority binding and TX |
| D27 Event envelope/order | Events and control coverage separate. Exact union OPEN | 24 Scoped E/G | CONFLICT | G2 approved event wire and revocation evidence |
| D28 Version/tombstone | No stale projection to restore revoked authority | 24 Scoped C–D, P1 scope | OPEN | G0/G5 exact merge/redaction |
| D29 Same-epoch suspension | Current account fence aligned. Production NEEDS EVIDENCE | 23 Session, T1-04 | OPEN | G4 Host integration and actual settlement |
| D30 Draft/P0 scope | Full P0 retained. Aggregate and P1 DEFER | 24 C3, 17 D10 | CONFLICT | G6 explicit phase and full acceptance |

Historical total **21 OPEN / 9 CONFLICT / 0 APPROVED**. T1/T2 findings refer to [TV1 scoped review](TV3_REVIEW_TV1_PR23.md) and [TV2 scoped review](TV3_REVIEW_TV2_PR24.md). 24 sections refer to the pinned scoped packet. Proposed exact wire and shared approvals remain OPEN where noted. Production acceptance NOT RUN.

TV1 records each human signer/date, selected text, exact revision/hash, affected scope, exclusions and dependency closure in the consolidated record. Apply only to decisions and slices explicitly authorized. [Day 1 handoff](TV3_DAY1_FINAL_HANDOFF.md).
