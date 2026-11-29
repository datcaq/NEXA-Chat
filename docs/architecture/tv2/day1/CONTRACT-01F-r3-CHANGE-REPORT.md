# CONTRACT-01F-r3 Change Report

**A — READY FOR CONTROLLED PUBLICATION AND SCOPED OWNER REVIEW**
**Revision CONTRACT-01F-r3 · Verified affected-owner exact-wire approvals: 0**

The review packet is ready for controlled release after human publication authorization. Policy and technical alignment are scoped review findings. Implementation and deployment gates retain their recorded status.

## Preflight and evidence provenance

| Source | Exact scope and result |
| --- | --- |
| r1 and r2 | Verified r1 five-of-five and r2 six-of-six Markdown hashes. Both manifests were included in the before/after byte-integrity checks. r1 manifest SHA256 `633baa5c5ca8cb2b76f47b955bc0a2d565c38ce7a1269235e20d075134182bfc`; r2 manifest SHA256 `edd87d0b66bbb193e83c3cda5aa6a467ca31f520ffc156681488465fb122e583`. |
| Messaging | `feature/messaging@73447e8e786090582abf3c4bd9a86b5c388f92fe`. Verified current Git HEAD and repository integrity. Existing Messaging evidence carries forward from r1/r2. |
| Architecture PR #19 | `8c9375f57ae31d0cde59e7d86cf90b4da3cd7fa0`, exact local Git commit verified. The r1 inspection of eight architecture files and r2 source references carry forward. |
| TV1 Day 1 PR #23 | `22289efd7600af365fdcf9db599149c4446b4393`. The external reviewer supplied the revision-to-path/blob association. Codex directly read the three supplied copies after independently matching their raw Git blob IDs with `git hash-object --no-filters`. GitHub access was unnecessary for this byte check. |
| PR #9 §5 and PR metadata | Subsequent external reviewer evidence supplied by the user. Original Final Review wording remains unavailable. No new direct live Codex GitHub metadata check was run in r3. |

## F01 — Cross-owner reconciliation

**Direct source verification complete for three blob-matched copies. Affected-owner review pending.** The comparison is limited to the nine required boundaries. The independent reviewer’s assessments are recorded below with exact source references corroborated from the downloaded files. The TV1 scoped decision record separately identifies the human-provided policy agreement and pending exact sign-off. [README.md L21–L29](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/README.md#L21-L29)

| PR #23 document path at `22289efd7600af365fdcf9db599149c4446b4393` | Git blob ID | Verification |
| --- | --- | --- |
| `docs/architecture/tv1/day1/README.md` | `10148076550d57c9ada1cfc568e0b61fef187904` | Exact raw copy MATCH, directly inspected |
| `docs/architecture/tv1/day1/auth-user-friend-v1.md` | `fb1477b0890321cab302699886bff8ee33ccc303` | Exact raw copy MATCH, directly inspected |
| `docs/architecture/tv1/day1/session-host-v1.md` | `2a5c5dd83a0a302ad6f192d124e146528ae0184e` | Exact raw copy MATCH, directly inspected |

| Decision | TV1 source and comparison to TV2 candidate | Assessment | Affected owners | Required resolution | Approval |
| --- | --- | --- | --- | --- | --- |
| D01 | TV1 marks `/api/v1` as the review direction. TV2 proposes `/api/v1` over `/v1` (Scoped §F, Wire REST). [auth-user-friend-v1.md L1–L3](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/auth-user-friend-v1.md#L1-L3) | ALIGNED · candidate | TV1/TV2/TV3 | Sign exact versioned routing and compatibility. Prefix approval pending. | Affected-owner review pending |
| D03 | TV1 candidate has `code`, `message`, `requestId`. TV2 adds optional `details` and `retryAfterSeconds`. Both require canonical concealed 404 for hidden cases and current authorization before disclosure (Wire Errors, F §5.2/§14). [auth-user-friend-v1.md L5–L10](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/auth-user-friend-v1.md#L5-L10) | PARTIAL ALIGNMENT | TV1 primary, TV2, TV3 where affected | Decide exact envelope fields, presence/nullability and safe optional metadata. Preserve concealed response parity and retry classification. | Affected-owner review pending |
| D04 | TV1 specifies server UUID, JWT `sub` UUID, `sid` for server session, TrustedPrincipal/current authority, Session V2, CredentialProvider and bounded eligible 401 replay. TV2 shares the boundary and preserves original operation identity (Scoped §A, Wire credential). [auth-user-friend-v1.md L5–L10](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/auth-user-friend-v1.md#L5-L10); [session-host-v1.md L19–L29](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/session-host-v1.md#L19-L29) | ALIGNED · boundary | TV1 primary, TV2, TV3 where decoder/backend affected | Approve exact JWT, issuer/audience, decoder and credential/session adapter mapping. Server-session identity and local epoch remain distinct. | Affected-owner review pending |
| D05 | Both separate friendship from chat consent. Unfriend preserves independent consent, explicit revoke is separate, block prevents new interaction, and unblock restores no revoked rights. TV1 keeps Message Request separate and excludes ordinary chat before acceptance (Scoped §B). [auth-user-friend-v1.md L12–L16](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/auth-user-friend-v1.md#L12-L16); [auth-user-friend-v1.md L40–L44](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/auth-user-friend-v1.md#L40-L44); [README.md L21–L29](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/README.md#L21-L29) | ALIGNED · policy | TV1 primary, TV2, TV3 where shared policy affected | Record exact consent transitions, writer authorization, retry and shared wire only through affected-owner approval. | Affected-owner review pending |
| D06 | TV1 explicitly applies current ACL across DIRECT history, replay and media with no automatic history deletion. TV2 shares current authorization and disclosure fences. DIRECT policy remains separate from GROUP (Scoped §§B/E, Wire Errors). [auth-user-friend-v1.md L12–L16](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/auth-user-friend-v1.md#L12-L16); [auth-user-friend-v1.md L44](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/auth-user-friend-v1.md#L44) | ALIGNED · policy | TV1 primary, TV2, TV3 where shared access affected | Approve exact history/replay/media disclosure and concealed error behavior, including after changes in relationship or consent. | Affected-owner review pending |
| D07 | TV1 owns Shell/Window and host navigation, TV2 owns Messaging internal navigation. Avoid double IME/insets padding. TV1 proposes Host aggregation of FLAG_SECURE requests, consistent with TV2 routing its needs through the Host (Scoped §H). [session-host-v1.md L31–L32](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/session-host-v1.md#L31-L32) | ALIGNED · boundary | TV1/TV2/TV3 | Approve the Host signature and arbitration, resource hooks, inset delegation and integration evidence. | Affected-owner review pending |
| D11 | TV1 requires principal/current authority, sid/expiry and revocation checks at protected WSS pre/post-ready and subscription admission, with URL credentials excluded. TV2 proposes specific native bearer/connection.ready, subscription and reconnect controls (Scoped §G, Wire WSS). [session-host-v1.md L33](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/session-host-v1.md#L33); [auth-user-friend-v1.md L8–L9](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/auth-user-friend-v1.md#L8-L9) | PARTIAL ALIGNMENT | TV1 primary, TV2, TV3 gateway when affected | Exact native bearer handshake, connection.ready, subscription registry, renewal and reconnect controls remain OPEN. | Affected-owner review pending |
| D26 | TV1 calls for a unique canonical unordered UUID pair and serialized create/send/block with current ACL. TV2 states stable DIRECT identity and concurrent create-or-get uniqueness under current authority (Scoped §B). The reviewer records invariant-level alignment. [auth-user-friend-v1.md L16](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/auth-user-friend-v1.md#L16); [auth-user-friend-v1.md L44](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/auth-user-friend-v1.md#L44); [README.md L25–L26](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/README.md#L25-L26) | ALIGNED · invariant | TV2 primary, TV1 authority, TV3 backend/schema | Sign exact DIRECT authority and create-or-get behavior. Physical strategy DEFER. | Affected-owner review pending |
| D29 | Both fence on latest snapshot and UUID/epoch, fail closed, suspend same-epoch unverifiable state, drop stale callbacks, invalidate on logout/switch and separate logical invalidation from terminal transport (Scoped §§A/H). [session-host-v1.md L19–L33](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/session-host-v1.md#L19-L33); [auth-user-friend-v1.md L9](https://github.com/datacaq/NEXA-Chat/blob/22289efd7600af365fdcf9db599149c4446b4393/docs/architecture/tv1/day1/auth-user-friend-v1.md#L9) | ALIGNED · boundary | TV1/TV2/TV3 | Exact integration, cancellation/termination evidence and production runtime remain OPEN. | Affected-owner review pending |

Seven boundaries are ALIGNED within the levels stated. D03 and D11 are PARTIAL ALIGNMENT with exact choices OPEN. No material contract conflict was established in this bounded comparison. The r2 source-access blocker is superseded by the verified copies for F01 only. Earlier Codex access failures remain historical.

## F02 — DIRECT authority binding

**OPEN; dependent G0/G1 adapter work BLOCKED.** The [Wire Matrix](MESSAGING_CONTRACT_V1_WIRE_MATRIX.md#f02--direct-authority-binding-remains-open) retains `X-Membership-Period` and a DIRECT-specific authority binding as alternatives, and records the pending implications for `myMembership`, `myReceipt`, history scope revisions and opaque cursor mapping. No shared field or binding was selected. Frozen clientMessageId and original retry binding, stable canonical identity, current authorization and concealed 404 behavior are preserved.

## F03 — Publication preparation and change inventory

| Artifact / section | Change from r2 |
| --- | --- |
| All five deliverables | Advance candidate revision, change-report links and blank sign-off references to r3. Keep historical r1/r2 references identifiable. |
| Scoped Contract / source and reconciliation | Replace the F01 access blocker with exact verified-copy provenance and the scoped finding. |
| Wire Matrix / reconciliation note | Add D01, D03 and D11 notes after the unchanged F02 options. Proposed endpoint rows, DTO fields, status/nullability, events, controls and error schemas retain their r2 definitions. |
| Decision Register / introduction | Link the corroborated nine-boundary comparison. Preserve all 30 historical rows, owners and statuses. |
| Acceptance Matrix / targeted dependency note | Record F01 corroboration, partial alignments and owner approval dependency. Preserve every gate and acceptance row. |
| Day 1 Handoff / preflight, Final Review and sign-off | Preserve r1/r2 limitations as history. Add r3 source verification and subsequent external PR facts. Trace exact published DEFER labels to PR #9 §5. Keep blank sign-offs for r3. |
| Change Report and manifest | Record F01–F05 outcomes, precise provenance, integrity and release inventory. The manifest covers all six r3 Markdown files. |

Publication copies use repo-relative paths, evidence roles and pinned references. The release inventory excludes downloaded source files, archives, test/device logs, personal information, local paths and credential material. A bounded text check covers machine-specific paths and common credential patterns.

## F04 — PR #9 DEFER register

**PR #9 description §5 externally verified at `73447e8e786090582abf3c4bd9a86b5c388f92fe`.** The labels below are the exact published labels supplied by the external reviewer. The r2 supporting references remain valid in their historical scope. Original IMP-01 Final Review wording is unavailable and distinct from the published PR description.

| ID | Exact published label | Historical corroboration retained from r2 | Disposition |
| --- | --- | --- | --- |
| R01 | IME full-bounds assertion coverage. | Pinned Messaging presentation test L116–132 and FIX-01 geometry evidence. | DEFER |
| R02 | Duplicated timeout feedback. | Gate E E05. | DEFER |
| R03 | Incomplete localization. | Gate E localization assessment. | DEFER |
| R04 | Status-bar contrast and production Window policy. | Gate E limitations and Scoped §H proposal. | DEFER |
| R05 | Loading indicator alignment. | Gate E E07. | DEFER |
| R06 | Capture helper frame-commit synchronization. | Gate E follow-up synchronization and E02-R1/E08-R1 captures. | DEFER |

## F05 — Subsequent external PR verification

The external reviewer supplied this subsequent metadata. r1/r2 Codex access limitations remain historical observations in the [Handoff](TV2_DAY1_HANDOFF.md).

| PR | Externally verified HEAD | Draft | Open/closed | Merged |
| --- | --- | --- | --- | --- |
| [#9](https://github.com/datacaq/NEXA-Chat/pull/9) | `73447e8e786090582abf3c4bd9a86b5c388f92fe` | DRAFT | OPEN | UNMERGED |
| [#19](https://github.com/datacaq/NEXA-Chat/pull/19) | `8c9375f57ae31d0cde59e7d86cf90b4da3cd7fa0` | DRAFT | OPEN | UNMERGED |
| [#23](https://github.com/datacaq/NEXA-Chat/pull/23) | `22289efd7600af365fdcf9db599149c4446b4393` | DRAFT | OPEN | UNMERGED |

## Preserved gates and integrity

- Historical D01–D30 remain **21 OPEN / 9 CONFLICT / 0 APPROVED**, with original owners. Verified exact-wire approvals remain **0**. Policy agreements, S/H/R/A and account domains, membership periods, receipt privacy and full P0 obligations are retained.
- **C1** technical alignment, exact wire pending. **C2** receipt mapping/privacy OPEN. **C3** full P0 retained. **C4** invitation atomicity and unknown-commit recovery OPEN. **C5** physical strategy DEFER, runtime OPEN/NOT RUN. **C6** database lineage UNKNOWN/OPEN. G0/G1 remain BLOCKED. Production runtime remains NOT RUN.
- Repository integrity recorded at preflight and during preparation: branch `feature/messaging`, HEAD `73447e8e786090582abf3c4bd9a86b5c388f92fe`, clean porcelain, raw Git index SHA256 `974d7b52a592ee1556fc279f26a34b2f9320db83c21ae71b389aef170a242177`, unchanged stage inventory and empty staged/unstaged diff digests. r1 and r2 document and manifest bytes are preserved. Final readback rechecks these values, the TV1 blob IDs, and the r3 hashes.
- No production code, shared interfaces, test runs, migrations, publication or repository mutations are part of this revision. Shared Day 1 Exit and Day 2 activation remain separately gated.

## Exact recommended release inventory

After human publication authorization, release these seven files as a single revision. Affected-owner sign-off records remain blank in the Handoff.

- [MESSAGING_CONTRACT_V1_SCOPED.md](MESSAGING_CONTRACT_V1_SCOPED.md)
- [MESSAGING_CONTRACT_V1_WIRE_MATRIX.md](MESSAGING_CONTRACT_V1_WIRE_MATRIX.md)
- [MESSAGING_CONTRACT_V1_DECISION_REGISTER.md](MESSAGING_CONTRACT_V1_DECISION_REGISTER.md)
- [MESSAGING_CONTRACT_V1_ACCEPTANCE_MATRIX.md](MESSAGING_CONTRACT_V1_ACCEPTANCE_MATRIX.md)
- [TV2_DAY1_HANDOFF.md](TV2_DAY1_HANDOFF.md)
- `CONTRACT-01F-r3-CHANGE-REPORT.md`
- [SHA256SUMS.txt](SHA256SUMS.txt)
