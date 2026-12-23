# GROUP Chat candidate contract and owner decisions

Status: **PARTIAL — executable disposable candidate; owner wire acceptance and lifecycle policy BLOCKED.** This document identifies the final source behavior on the completion branch. Its filename does not imply TV1/TV2 approval. Android acceptance is **NOT RUN** by TV3.

The verified source inputs are TV3 `5e66f4be6ff3c8806e22ceffe104c9fb3db49e53`, TV1 `e70d7ac95f8c89d438d8ea16a1e7a830a5fc729f` and TV2 `725476db9b3f225ebdc6347a1843d2fb52553d4f`. `docs/group-01/PHASE2A_MEMBERSHIP_POLICY.md` approves new periods on explicit rejoin, current ACTIVE membership, and history beginning at the latest period. OWNER departure, removal powers, legacy visibility bootstrap and official schema rollout remain open in that record.

| Surface | Executable behavior | Acceptance boundary |
| --- | --- | --- |
| GROUP text persistence | `GroupCandidateOperations.send(VerifiedCaller, conversationId, clientMessageId, body)` commits PostgreSQL sequence and immutable message together; first result has `created=true`, exact same-period retry has `created=false`. | Internal operation. No GROUP REST SEND response is declared accepted. |
| GROUP history | `history(caller, conversationId, limit, cursor)` returns `Page(items,nextCursor,membership)` under current session/period authority. Internal pages use descending sequence; fixed watermark excludes later commits. | REST response/order awaits TV2 wire closure. |
| Shared WSS | Existing `/realtime` host handles `group.message.send`, `group.message.ack` and `group.message.live` only under the separate disposable GROUP WSS flag. | Proposal executed in a test host; TV2 subscription/event acceptance remains required. |
| Subscription | Existing `POST /realtime/subscriptions`, body `{conversationId}`, bearer plus `X-Realtime-Connection` containing the live connection UUID. Response contains `subscriptionId` and `connectionGeneration`. | Existing transport is extended; no second transport. GROUP use still requires owner approval. |
| Leave/remove/transfer/disband | No mutation endpoint is added. Tests retire membership through a trusted transaction fixture under the shared conversation lock. | BLOCKED on policy; fixtures are not an implementation of these HTTP mutations. |
| Attachments | GROUP TEXT only. No attachment fingerprint or representation is guessed. | BLOCKED on TV2 media SEND/HISTORY/LIVE decision. |

`GroupMessage` contains canonical UUID strings `messageId`, `conversationId`, `senderUserId`; positive decimal-string `serverSequence`; UTC `createdAt`; `messageType:"TEXT"`; and the unchanged `body`. The proposed WSS request is:

```json
{"type":"group.message.send","schemaVersion":1,"conversationId":"<group-uuid>","payload":{"clientMessageId":"<operation-uuid>","body":"Hello"}}
```

ACK contains `{messageId,clientMessageId,serverSequence,persisted:true}` after storage commit and new sender admission. LIVE carries the same immutable `GroupMessage`, plus current connection generation and subscription UUID. The gateway independently authorizes each recipient at protected queue reservation and again at dispatch. A revoked sender cannot retract a committed message or deny another current recipient's delivery. An exact replay allocates no sequence and produces no second LIVE. Existing transport queue, frame, subscription and connection bounds apply.

The cursor is encrypted/authenticated with AES-256-GCM, a GROUP-specific purpose, and a fresh random nonce. It binds account, session, current account-eligibility epoch, conversation, membership period, visibility revision, first visible sequence, page limit, committed watermark and descending continuation. Current membership admission precedes decoding. Cross-account/session/group reuse, tampering, expiry, account disable/re-enable, old period and revision changes are rejected. Subscription and queue admission compare the same eligibility epoch, so re-enabling the same session does not revive old delivery authority. GROUP cursor key, TTL, maximum body bytes and lock timeout must be explicitly configured for the disposable candidate; no new production policy default is selected. A NUL character is rejected before PostgreSQL.

New groups acquire a sequence stream when their shared GROUP conversation is inserted. New membership periods capture `last_sequence + 1` under the conversation/stream lock. Existing membership periods retain a NULL sequence boundary and fail closed: the candidate never infers historical visibility from timestamps. A rejoin creates a fresh period and cannot replay a previous period's client key, history cursor or subscription evidence. The existing stable V1 membership identity remains the account/group anchor. `INVITED` remains the separate PENDING invitation state, consistent with accepted GROUP-01 policy.

| Condition | Candidate mapping |
| --- | --- |
| Expired/revoked session | 401 / existing WSS authentication policy |
| Inactive member, unrelated account, old period delivery | Concealed 404 / no protected LIVE |
| Changed immutable payload on a currently authorized key | 409 idempotency conflict |
| Invalid operation/cursor | 400; internal cursor errors are `INVALID_CURSOR` |
| Unknown legacy history boundary or failed database/authority dependency | 503; no message, sequence or protected data is returned |

No network write occurs in a GROUP database transaction. Transport reservation callbacks may reserve in-memory capacity only. Publication waits for a successful transaction return and all reservations are canceled after failure. As with existing DIRECT transport, a revocation cannot recall a frame already admitted for dispatch or bytes already sent.

| Decision request | Current behavior | Recommendation for owner review | Security / Android effect |
| --- | --- | --- | --- |
| TV1: MEMBER leave and OWNER remove MEMBER | No new route; trusted fixture retirement only. | Approve explicit MEMBER self-leave and OWNER-only removal, atomically retire current period under conversation lock. | Ends history/send/subscription admission; Android must retire scoped state. |
| TV1: OWNER departure, transfer and dissolution | Denied by absence of mutation endpoint. V1 permits one active OWNER. | Keep OWNER departure disabled until an explicit atomic transfer contract is approved. | Prevents ownerless or implicitly reassigned groups; Android needs a deliberate transfer/close flow. |
| TV1: legacy membership bootstrap | Unknown first-visible sequence is NULL and candidate messaging fails closed. | Approve a reviewed bootstrap frontier with explicit lineage; do not infer older rights from `joined_at`. | Avoids retrospective disclosure; existing groups need migration coordination. |
| TV2: GROUP REST SEND response and history ordering | Internal operations exist; no accepted response is invented. | Review the existing 201-created/200-replay draft and exact DTO plus page ordering. | Stable retry reconciliation and history display. |
| TV2: shared subscription and event framing | Candidate extends existing `/realtime/subscriptions` and shared WSS events behind extra default-off flags. | Approve the executable proposal and generation/subscription fields against Android transport. | Prevents dormant codec compatibility from being mistaken for runtime acceptance. |
| TV2: GROUP attachment payload | TEXT only. | Provide the immutable media fingerprint and approved SEND/HISTORY/LIVE attachment shape. | Prevents integrity/idempotency mismatch and incomplete Android parsers. |

The authoritative run counts, source HEAD, commands, logs and XML belong to `TV3_POSTGRESQL_TEST_MATRIX.md` and the completion report. Focused GROUP test classes are `GroupCandidateOperationsPostgresTest` (12 PostgreSQL/Auth tests) and `GroupWssCandidatePostgresTest` (6 TLS transport tests); those tests provide candidate evidence and do not grant owner acceptance.
