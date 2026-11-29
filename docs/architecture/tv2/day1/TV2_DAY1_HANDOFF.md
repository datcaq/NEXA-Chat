# TV2 Day 1 Handoff — CONTRACT-01F

**Revision CONTRACT-01F-r3 · 2026-11-29 · A — READY FOR CONTROLLED PUBLICATION AND SCOPED OWNER REVIEW**

Pending affected-owner review. Day 1 Exit và Day 2 activation nằm ngoài thẩm quyền của bộ tài liệu này. Verified EXACT WIRE APPROVED: **0**.

## Historical r1 preflight và source pins

| Check | Evidence / result |
| --- | --- |
| Repo / branch | `datacaq/NEXA-Chat`, `feature/messaging`, exact HEAD `73447e8e786090582abf3c4bd9a86b5c388f92fe`; local and origin tracking refs matched the requested pin. |
| Worktree / index | Porcelain with all untracked files empty. Tracked worktree and staged binary diff hash equal empty Git object `e69de29bb2d1d6434b8b29ae775ad8c2e48c5391`; index SHA256 `974d7b52a592ee1556fc279f26a34b2f9320db83c21ae71b389aef170a242177`; stage inventory hash `603a34185ec252390348e72dd09907dd837848ba`. Git optional locks disabled for state inspection. |
| Architecture pin | Exact local Git object `8c9375f57ae31d0cde59e7d86cf90b4da3cd7fa0`, both local and origin tracking `docs/tv2-checkpoint-preparation` refs matched. Eight files under `docs/architecture/tv2/` read from that object. |
| Messaging pin | M exact Git object read for domain models/outbox/ACK, local repository/fake/page/failure, Auth session and CredentialProvider, controller/execution/router, ChatNavigator, MessagingView, HomeFragment, MainActivity, DAY1_DECISIONS. Existing Home is foundation and test harness evidence covers lifecycle/UI within its given scope. |
| GitHub availability | PR #9 OPEN / DRAFT / UNMERGED per task input. Prior IMP-01 publication `pub05-remote-verification.txt` recorded published SHA matching M. PR #19 URL and documentation pin from task input; prior P3 publication report §§8–10 confirms published branch/raw files and records its own earlier failed PR creation attempt. Live PR #9/#19 and review metadata unavailable here (connector 404, web fetch unavailable). The historical P3 result does not determine current PR #19 status. |
| Environment | No source, shared interface, migration, PR, branch or index changes. No tests or environment/database/device operations in this task. Output external only. |

See [Scoped Contract](MESSAGING_CONTRACT_V1_SCOPED.md) for the eight-file inventory and source roles, [Wire Matrix](MESSAGING_CONTRACT_V1_WIRE_MATRIX.md) for candidate fields/routes/effects, [Decision Register](MESSAGING_CONTRACT_V1_DECISION_REGISTER.md) for historical and current status, and [Acceptance Matrix](MESSAGING_CONTRACT_V1_ACCEPTANCE_MATRIX.md) for gates and evidence.

## Historical r2 preflight

Five r1 artifact hashes matched their original manifest before r2 preparation. Messaging and architecture pins reproduced locally. At r2 preflight, TV1 PR #23 at `22289efd7600af365fdcf9db599149c4446b4393` was unavailable through exact-object and immutable GitHub reads. Live HEAD, draft, open and merged status for PR #9/#19/#23 were **NOT VERIFIED by Codex at r2**.

## Subsequent r3 verification

All six r2 Markdown hashes matched their manifest. The three TV1 Day 1 documents were read from supplied copies, with exact raw Git blob IDs verified. The path-to-blob mapping at the pinned PR #23 revision came from the external reviewer. The reviewer also reported subsequent metadata for PR #9/#19/#23, each **OPEN / DRAFT / UNMERGED** at its expected pin, and verified the published PR #9 §5 DEFER labels. See the [Change Report](CONTRACT-01F-r3-CHANGE-REPORT.md) for exact pins, nine-boundary reconciliation and evidence attribution. Earlier Codex access failures remain historical.

## Inherited implementation baseline

| Item | Status and attribution |
| --- | --- |
| IMP-06, IMP-02A, IMP-02B | COMPLETED per task input. Preserve local/UI/lifecycle behavior of M. |
| IMP-01 | COMPLETED AND PUBLISHED per task input and historical IMP-01 publication record at M. Earlier gate runs at their reviewed source snapshot, publication verifies the shipped bytes. |
| JVM 183/183, Instrumentation 19/19 | Historical PASS (IMP-01 FIX-01 final-verification.json, Gate A and Gate D suites). Instrumentation includes 1 example, 2 Home, 8 lifecycle, 3 presentation and 5 smoke. No repeat. |
| Visual 9/9 | Historical verified in Gate E and follow-up, with E02-R1 and E08-R1 replacing transitional captures. Retain original E08 capture limitation in its historical scope. |
| Source integrity 10/10 | Historical MATCH from final-review source hashes and IMP-01 `pub04-committed-blobs.csv` / `pub05-remote-verification.txt`. |
| Final Review | Verdict B accepted per task input. The reviewer externally verified the six published DEFER labels in PR #9 description §5 at the pinned Messaging HEAD. [R01–R06](CONTRACT-01F-r3-CHANGE-REPORT.md#f04--pr-9-defer-register) remain DEFER. Original Final Review wording is unavailable and is separate from the published register. |
| Host foundation | Historical TV2-R13-01 CLOSED for CORE-04A FIX1 at `5f8c081c6fadeb135fea8adcc9f22f493c13dce7` per TV2 PR #13 E03 Final Closure. Verify applicability to the production integration revision and close G4 by its own evidence. |
| Production integration | NOT RUN. No REST/WS runtime, backend atomicity, real multi-device integration, schema/lineage or Host production acceptance inferred from fake-backed local tests. |

## Day 2 proposed assignment — TV2 Android DIRECT/TEXT REST adapters

**BLOCKED / conditional.** Candidate order is DTO codec and error mapping, then repository create/list/history/TEXT send behind a TV1-supplied scope and transport. READ as a separate follow-on only after its own approval. Names/file locations below are proposal targets under `app/src/`, with no production files created for CONTRACT-01F.

| Proposed file or module | Purpose / ownership | Approved dependency required | Acceptance / required tests | Explicit exclusions |
| --- | --- | --- | --- | --- |
| `main/java/com/nexa/chat/feature/messaging/repository/rest/MessagingRestDtos.java` and `MessagingRestMapper.java` | TV2 owns feature-local transport DTOs and validated mappings for DIRECT list/create/history, TEXT send/result/error | G0 D01/D02/D03/D15/D18/D22/D28 exact schema and goldens, TV1 auth/concealment, TV3 DIRECT compatibility, approved bootstrap DTO/scope and nullability | E1 golden request/response, limit/null/missing/overflow/unknown type cases, confirmed server identity/time, version/redaction guard and current/outbox split, no fabricated membership/summary metadata | Shared DTO publication, GROUP, media/edit/revoke activation, new server fields. |
| `main/java/com/nexa/chat/feature/messaging/repository/rest/RestConversationRepository.java` | TV2 owns repository adapter and operational sequencing. Reuse `ConversationRepository` only where its contract can express mapping faithfully | G0 D03–D06/D08/D12–D15/D20/D26/D28; TV1 CredentialProvider/runtime bridge and TV3 backend-approved API fixtures. Opaque-token bridge needs explicit local mapping or signed port extension. Scope-contained transport error detail must preserve safe classification | E1 fake transport parser cases using approved fixtures, no blocking main, account/epoch fence, exact request identity on retry, late and duplicate authoritative ACK, safe 404/unknown outcome, page ownership/cursor invalidation; E2/E3 backend proof required before production acceptance | No client fake fallback, mobile-created identities, raw long on wire, transparent rekey, scheduler, DB schema, WS, shared port edits or production composition changes. |
| `main/java/com/nexa/chat/feature/messaging/repository/rest/` feature-local cursor, frozen operation and failure mapping (only if needed by approved design) | TV2 owns preserving opaque token bindings, keys and safe outcome classes across port adaptation. `Message` equality includes timestamps and is not server equality | D02/D14/D15/D20/D28 exact adapter strategy and approved extension if current port cannot carry tombstone/cursor/status semantics | E1/E3 tests including expired/unknown token, direction, collisions, reauth same original request and account partition, tombstone cannot overwrite frozen snapshot, no context masquerading as local IDs | No invented defaults, loss of concealment, production Room/process-recovery, changes to existing Java interfaces or behavior without separate review. |
| `test/java/com/nexa/chat/feature/messaging/repository/rest/` and scoped golden fixtures | TV2 owns tests targeted to new adapters and approved wire snapshots | Owner-approved exact contract fixture revision, mock transport boundary and authenticated principal contract. Separate approved backend environment required for real acceptance | E1 and client cases of E3; record actual source/fixture hash, command, exit and test counts. Preserve distinction between adapter and backend proof | No re-running completed IMP UI/mock work as Day 2 scope, no live shared database or claim of production PASS. |
| DIRECT READ follow-on at the same feature-local adapter boundary | TV2 implements only approved DIRECT cursor/evidence API | D09/D10/D16/D17 G0/G1 or explicit scoped compatibility exception, TV1 concealment/TV3 affected review | E4 visible same-scope target, sequence/or ID per approved shape, exact response mapping and rejected old period, no guessed receipt | GROUP receipt aggregation or audience choice, unread inference, typing/WS. |

First code change eligibility requires scoped approval of exact G0 adapter inputs and explicit implementation authorization. Any store/write integration additionally requires the approved authority/transaction/schema boundary and lineage. TV2 may refine test cases and assess local adapter compatibility within ownership before implementation approval. Incompatible current port constraints stay BLOCKED until approved extension or exact DIRECT-only wire scoping. G1, G2, G4 and activation remain independently gated.

## Affected-owner actions and sign-off

- TV1 selects authenticated-principal/credential handoff, DIRECT consent and current ACL/final admission, error concealment/recovery, and Host/Window resource ownership.
- TV2 selects the exact initial routes/DTOs/error/retry/paging and ACK invariants jointly with affected owners, prepares golden fixtures and local adapter plan. Preserve independently scoped decisions and require evidence for production invocation.
- TV3 records shared schema compatibility and Flyway coordinator/custodian boundary, GROUP period/receipt/invitation policies, lineage evidence and required approval participants. TV1/TV2/TV3 jointly handle shared wire and cross-domain transaction admission evidence.
- Per-slice approvals below reference revision **CONTRACT-01F-r3** and exact SHA256 entry for each covered file in [SHA256SUMS.txt](SHA256SUMS.txt). Copy full hashes into the records at review time. Use one record per approved decision or clearly bounded set. Leave conditions, exclusions and unrelated scope explicit.

| Affected owner | Signer / date and timezone | Exact artifact revision | Artifact filename(s) + SHA256 (from manifest) | Decision IDs and exact selected endpoint/DTO/field/control/schema/interface | Approved scope / exclusions | Conditions and evidence URL or owner message | Signature or disposition |
| --- | --- | --- | --- | --- | --- | --- | --- |
| TV1 | | CONTRACT-01F-r3 | | | | | |
| TV2 | | CONTRACT-01F-r3 | | | | | |
| TV3 | | CONTRACT-01F-r3 | | | | | |

These blank rows provide no approval. Keep the five review files and recorded hashes immutable during review, and use a new named revision for any approved changes to the packet.
