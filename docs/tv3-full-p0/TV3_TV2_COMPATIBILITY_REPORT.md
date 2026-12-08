# TV3 / TV2 source compatibility and backend handoff

Status: **APPROVE WITH CONDITIONS for isolated Media transfer fields; GROUP codec/source comparison compatible; production wire/runtime acceptance BLOCKED on owner decisions.** Android combined integration acceptance is **NOT RUN by TV3**.

TV2 branch `feature/tv2-fast-track-p0` was fetched and verified at `725476db9b3f225ebdc6347a1843d2fb52553d4f`. TV1 and TV3 exact pins are listed in `TV3_FULL_P0_COMPLETION_REPORT.md`. Neither owner source was changed.

| Capability | TV2 source contract | TV3 candidate behavior | Compatibility / gate |
| --- | --- | --- | --- |
| Media upload | `MediaTransferClient.upload`; binary body, frozen UUID retry key, DIRECT binding/content headers, `AttachmentMetadata` | Existing DIRECT Auth and authority, streamed validation and SHA, PostgreSQL chunk storage and metadata, same DTO fields | **APPROVE WITH CONDITIONS** for transfer only; HTTP/PostgreSQL candidate results in matrix |
| Media download | `MediaTransferClient.download`; authenticated scoped IDs, client validates full length and checksum | Authenticated linked-message route; current actor-specific DIRECT history/linkage authorization, HEAD same admission, Range cannot bypass it | Candidate tested with fixture-only attachment linkage; production message linkage **BLOCKED** |
| DIRECT attachment SEND | Pinned `DirectTextSendCandidate` includes `attachmentIds`, but `DirectTextMapper` explicitly rejects a nonempty list. No immutable attachment fingerprint was found. | Existing DIRECT TEXT accepts only `attachmentIds: []`; candidate does not activate or claim attachment SEND | **BLOCKED** on TV2 fingerprint, immutable request semantics and owner-compatible implementation |
| DIRECT attachment HISTORY/LIVE | Pinned parser has no attachment-carrying message DTO | No linked metadata is projected into actual committed DIRECT history or WSS | **BLOCKED / NOT RUN**; never substitute a test fixture link for a message-link implementation |
| GROUP REST SEND | TV2 owner API has create/details/member/invitation routes; no GROUP message REST API in its `GroupApi` | Internal PostgreSQL GROUP text operation exists; no public REST send route | **BLOCKED** on REST response and Android route acceptance |
| GROUP REST HISTORY | `GroupChatWire.historyRequest` proposes `/api/v1/groups/{id}/messages?limit=&cursor=` and `{items,nextCursor}` | Internal actor/period/revision/watermark-bound history operation exists | **BLOCKED** until the owner route/DTO is approved and executable HTTP exposure is added |
| GROUP WSS SEND / ACK / LIVE | `GroupChatWire` parses v1 `group.message.send`, `.ack`, `.live`; parser expects `senderUserId`, string sequence, UTC `createdAt`, `messageType`, `body` | Optional extension of the existing `/realtime` transport uses those event names and matching field names; same queue/generation and commit-before-ACK | Candidate WSS code tested only with explicit disposable flags; **TV2 acceptance pending** |
| GROUP subscription | TV2 codec uses the shared transport but its runtime subscription integration is dormant | Existing `/realtime/subscriptions` endpoint is reused with the live connection generation and conversation ID | **APPROVE WITH CONDITIONS** proposal; owner must validate exact subscription/event framing |
| GROUP membership period | TV2 client scopes local state to current account; no server API establishes period | Current backend ACTIVE membership, period UUID, visibility revision, known first sequence and eligibility epoch gate candidate operations and cursor | Source-compatible authority direction; policy acceptance for legacy bootstrap/lifecycle remains open |
| GROUP exact retry / reconnect | `clientMessageId`; codec gates current connection generation and suppresses duplicate message identity | Candidate PostgreSQL commits one sequence; exact current-period replay does not rebroadcast; reconnect replaces prior socket generation | Candidate-specific evidence in Groups/WSS suites; owner must integrate with actual Android runtime |

### Backend examples for owner integration

Media upload uses `POST /api/v1/conversations/{conversationId}/attachments` with a current bearer, raw media body, `Content-Type`, `Idempotency-Key`, `X-Direct-Authority-Id`, `X-Content-SHA256` and `X-File-Name`. The response is the pinned `AttachmentMetadata`. The transfer endpoint does not settle DIRECT SEND. The exact limitations and synthetic example are in `TV3_MEDIA_CONTRACT_FINAL.md`.

The candidate GROUP WSS request is:

```json
{"type":"group.message.send","schemaVersion":1,"conversationId":"<group-uuid>","payload":{"clientMessageId":"<operation-uuid>","body":"Hello"}}
```

It returns the persisted ACK only after a fresh sender-period admission. A newly created commit is offered independently to each current subscribed recipient after fresh admission at queue reservation and dispatch. Replays do not send a second LIVE. Candidate details and owner choices are in `TV3_GROUP_CHAT_CONTRACT_FINAL.md` and `TV3_GROUP_BACKEND_HANDOFF.md`.

### TV2 decisions requested

1. Specify one immutable attachment fingerprint/reference binding message operation identity and ordered attachment IDs to attachment identity and integrity attributes. The TV2 pin currently rejects the nonempty attachment array, so the exact server field semantics remain unresolved.
2. Approve or replace GROUP REST SEND status/body, HISTORY field/order and cursor semantics.
3. Confirm the existing shared connection subscription API, `group.message.send`/ACK/LIVE event framing, error projection and reconnection sequence with TV2's concrete WSS client.
4. Confirm the candidate's server membership-period and eligibility-epoch fencing meets TV2's account/session scope requirements.

TV3 can supply an executable disposable test host, PostgreSQL statements and fresh evidence after the chosen revision. Android A/B remains independently owned by TV1 and TV2 and is not claimed here.
