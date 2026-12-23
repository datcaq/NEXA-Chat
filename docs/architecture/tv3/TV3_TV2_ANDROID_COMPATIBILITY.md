# TV2 Android compatibility

Reviewed TV2 `725476db9b3f225ebdc6347a1843d2fb52553d4f`. **APPROVE WITH CONDITIONS** for isolated transfer integration. [TV2 source pin](https://github.com/datcaq/NEXA-Chat/tree/725476db9b3f225ebdc6347a1843d2fb52553d4f).

## Media

| Android operation | Route | Request | Response | Status |
| --- | --- | --- | --- | --- |
| `MediaTransferClient.upload` | POST conversation attachments | Binary source, UUID key, binding and content headers | `AttachmentMetadata` | Candidate compatible. |
| `MediaTransferClient.download` | GET conversation message attachment | Exact IDs from LINKED metadata and current scoped Auth | Length- and digest-verified binary | Candidate runs against fixture linkage. |
| Attachment commit / ACK | DIRECT message SEND | No attachment-enabled operation in pinned source | LINKED metadata integration pending | BLOCKED. |
| Attachment history or realtime | DIRECT HISTORY/LIVE | Existing DIRECT scope | No attachment-carrying client parser in the pin | BLOCKED. |

Android freezes the upload bytes and UUID for explicit same-operation retry, retires resources on account/epoch changes, and rejects inconsistent metadata. The server checks authorization independently. A successful transfer does not settle a message. [DIRECT Media R1](TV3_MEDIA_CONTRACT_R1_FINAL.md).

## GROUP

| Android operation | Route or event | DTO | Authorization | Status |
| --- | --- | --- | --- | --- |
| REST SEND | POST group messages | `{clientMessageId,body}` | Current actor membership period | Codec compatible. Runtime blocked. |
| REST HISTORY | GET group messages | `{items,nextCursor}` | Actor, period, revision, watermark | Codec compatible. Runtime blocked. |
| Realtime SEND/ACK/LIVE | Shared `/realtime` | Version 1 GROUP events | Current connection generation, session, period | Codec is dormant. Subscription, errors and dispatch approval pending. |

TV2 needs to agree exact SEND response and attachment ACK behavior, and share existing transport routing for GROUP errors and subscriptions. TV3 owns PostgreSQL message linkage, history and dispatch admission once those decisions are closed. [GROUP Chat R1](TV3_GROUP_CHAT_WIRE_R1_FINAL.md).
