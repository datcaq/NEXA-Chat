# Messaging Contract V1 — Wire Matrix

**Revision CONTRACT-01F-r3 · Verified EXACT WIRE APPROVED: 0.** Các tên, enum, literal, type, nullability và status bên dưới kế thừa những đề xuất tại F §2–§10, §14 và §17.1 (nguồn F tại [Scoped Contract](MESSAGING_CONTRACT_V1_SCOPED.md)). Khi quyết định hoặc mapping chưa đủ bằng chứng, bảng giữ OPEN. Bất kỳ field kế thừa nào cũng cần affected-owner review cùng schema chứa field đó. Những endpoint hoặc types ngoài initial DIRECT/TEXT chỉ cung cấp compatibility hoặc scope cho review sau.

## REST và credential

| Candidate surface | Request / response | Decision / gate / owner review | Classification |
| --- | --- | --- | --- |
| Base `/api/v1` | Alternative `/v1`. Chọn một base thống nhất REST và gateway | D01 G0 TV1/TV2/TV3 | PROPOSED |
| Authenticated admission | Bearer theo TV1 credential flow, backend xác lập UUID principal. `sessionEpoch` scope local. TV1 chốt issuer/audience/revoke và bounded 401 replay | D03 D04 D29 G0/G4 TV1/TV2, TV3 nếu mở rộng | TECHNICAL ALIGNMENT boundary / OPEN exact |
| GET /conversations | Optional `cursor`, `snapshotToken`, `limit`; 200 ConversationListPage. Account snapshot ổn định theo activity desc + UUID, current ACL từng item. Không dùng offset | D02 D12 D15 D22 G0 TV1/TV2/TV3 | PROPOSED, BLOCKED adapter tới khi DTO summary/receipt mapping duyệt |
| POST /conversations/direct | CreateDirectRequest → 201 new / 200 existing ConversationDTO. Server canonical pair, current relationship consent/block. Retry reauth | D03 D05 D06 D08 D26 G0 TV1/TV2/TV3 | PROPOSED, BLOCKED schema/admission |
| POST /conversations/{conversationId}/messages | `X-Membership-Period` candidate + SendMessageRequest → 201 new / 200 matching fully disclosable committed SendResult. Header provisional cho DIRECT. No client actor or server timestamp | D02 D03 D05 D08 D12–D14 D18 D20 D22 D28 G0 TV1/TV2/TV3 | PROPOSED, BLOCKED DIRECT binding/commit |
| GET /conversations/{conversationId}/messages | Optional `cursor`, `snapshotToken`, `direction` older/forward default older, `limit`; 200 MessagePage. F §7 token combinations, newest page first, items ascending. Forward requires compatible snapshot capability | D02 D06 D09 D15 D22 D28 G0/G1 TV1/TV2/TV3 | PROPOSED, BLOCKED DIRECT period/cursor mapping |
| POST /conversations/{conversationId}/read | ReadCursorRequest → 200 ReceiptDTO. Target 0 no-op; valid visible confirmed prefix, atomic max, implies delivered. ID-only hoặc dual ID+sequence tồn tại; recommend sequence + authority guard, exact DIRECT fields OPEN | D09 D10 D16 D17 G0/G1 TV1/TV2/TV3 | PROPOSED, BLOCKED C2/DIRECT mapping |
| WSS /realtime và REST subscription registry | Native bearer, connection.ready, `X-Realtime-Connection` association. F §4: POST /realtime/subscriptions, POST /realtime/account-subscriptions, GET /realtime/snapshots/{snapshotToken}/messages và /receipts. Subscription creation 201, snapshot GET 200 | D04 D11 D12 D15 D21 D27 D29 G2/G4 TV1/TV2/TV3 | PROPOSED, BLOCKED G2/G4 |
| Delivery / typing ingress | F §4: POST /conversations/{conversationId}/delivered → 200, /typing → 204. WS command là delivery alternative. Delivery needs durable evidence, typing connection-bound genuine input | D10 D16 D17 D27 G1/G2 TV1/TV2/TV3 | PROPOSED, DEFER activation |
| Message Request / GroupInvitation | Separate authority resources. No new exact endpoint, enum or fields in 01F. Preserve separate lifecycle and acceptance effect, C4 atomicity/409/recovery OPEN | D05 D09 D25 D26 TV1/TV3 domain with TV2 | POLICY AGREED / OPEN exact |
| Media, attachment, edit/revoke, translation | F §4/§13 proposals retained by reference. Endpoints and exact fields require scoped G3/G5 reviews | D18 D19 D24 D28 TV1/TV2/TV3 | DEFER activation |

Transport uses TLS and no cross-origin credential redirect. Guard UUID/path + request shape before protected disclosures.

### F02 — DIRECT authority binding remains OPEN

| Affected item | Alternatives retained for affected-owner review | Invariant and dependency |
| --- | --- | --- |
| `X-Membership-Period` (F §5.2) vs DIRECT-specific authority binding | Adopt F’s period binding for DIRECT after proving applicable semantics, or specify a DIRECT-specific authority binding with equivalent guarantees. Its shape, identifier and transport placement remain OPEN. | Capture the original binding with the frozen operation. Recheck current authority and response disclosure. No rebinding/rekeying of retired sends. D03/D05/D06/D09/D14/D26, G0/G1. |
| `ConversationDTO.myMembership` | Retain the F period-bearing projection under an approved DIRECT interpretation, or review a distinct DIRECT representation/shape. | Preserve exact presence/nullability in the candidate schema until a revised schema is signed. No placeholder period or inherited GROUP policy. D02/D09/D26. |
| `ConversationSummaryDTO.myReceipt` and READ | Retain the F period-scoped shape if authorized and meaningful for DIRECT, or explicitly scope a DIRECT-only summary/READ mapping with reviewed compatibility. | No synthetic receipt, unread confidence or former-period inference. C2 and DIRECT READ approval remain separate. D02/D10/D17. |
| History scope revisions | Keep the F period/role/authority/history guard set after owners approve DIRECT semantics, or specify equivalent DIRECT-specific scope guards. | Revalidate at every page/subscription/projection boundary. Distinct S/H/R/A domains and concealed outcomes remain. D06/D09/D15/D28. |
| Opaque cursor adapter | Use an explicitly reviewed TV2-local scope-bound mapping to the existing local `Long` cursor only if faithful, or review a scoped port/model extension for opaque capability transport and invalidation. | No numeric wire cursor, token decoding or cross-snapshot/account reuse. Stop adapter work if the current port loses required semantics. D02/D15/D20, G0. |

All rows are OPEN; dependent adapter work is BLOCKED pending exact affected-owner approval. This matrix selects neither a shared binding nor a replacement wire field. See [Change Report](CONTRACT-01F-r3-CHANGE-REPORT.md) for reconciliation status.

**r3 reconciliation note.** D01 `/api/v1` is aligned at candidate level. D03 aligns on the three core envelope fields and canonical concealment. TV2’s additional `details` and `retryAfterSeconds`, exact presence and nullability remain OPEN. D11 aligns on WSS admission/security boundaries and no URL credentials. The bearer handshake, ready frame, subscription registry, renewal and reconnect control wire remains OPEN. This note selects no wire definition. See [F01](CONTRACT-01F-r3-CHANGE-REPORT.md#f01--cross-owner-reconciliation).

## DTO types and field classifications

All tables below use F schema names. R = required key, O = optional key, Nullable Yes = null permitted. Literal null requires the key and JSON null. UTF-8 JSON, canonical lowercase server UUIDs, UTC ISO 8601 Z, no null array elements. Decimal string 0..9223372036854775807, positiveDecimal excludes 0, no leading zeroes. positiveInt range 1..2147483647. R/D02 alternatives `id/messageId`, `text/body`, singular/list refs and `replyToId/replyToMessageId` remain available. Recommend F spelling below. R/D22 recommends 16,000 UTF-8 byte nonblank TEXT, exact bytes for frozen send, max100/default50 pages and title 1..120 code points as candidate. Request unknown fields reject 400. Compatible additive response keys may be ignored. Unsupported event/snapshot schema fences checkpoint and follows upgrade policy. Initial request requires TEXT body, `attachmentIds=[]`, `replyToMessageId=null`. Client never writes principal/sender/server metadata. Domain conversion may not inject defaults for missing required fields. All numbers and compatibility rules PROPOSED.

### ConversationMemberDTO

D02 D22 D09 D25 · G0/G1 · PROPOSED, OPEN applicability. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| id | UUID | R | No | Stable current membership identity | PROPOSED |
| conversationId | UUID | R | No | Existing conversation | PROPOSED |
| userId | UUID | R | No | Server authoritative user | PROPOSED |
| role | enum(OWNER, ADMIN, MEMBER) | R | No | DIRECT MEMBER proposal | PROPOSED |
| status | enum(ACTIVE, LEFT, REMOVED) | R | No | Invitation is separate | PROPOSED |
| joinedAt | UTC | R | No | Current period start | PROPOSED |
| leftAt | UTC | R | Yes | Null ACTIVE | PROPOSED |
| membershipPeriodId | UUID | R | No | Stable per join; never reused | PROPOSED, OPEN applicability |
| roleRevision | positiveDecimal | R | No | Role-only revision; not period identity | PROPOSED |
| authorityRevision | positiveDecimal | R | No | Current actor access generation | PROPOSED |
| historyRevision | positiveDecimal | R | No | Visible interval generation | PROPOSED, OPEN applicability |
| visibleIntervals | VisibleInterval[] | R | No | Ordered disjoint intervals; S9 latest-join default; exact bounds/exceptions OPEN D09 | PROPOSED, OPEN applicability |

### VisibleInterval

D02 D22 D09 D25 · G0/G1 · PROPOSED, OPEN applicability. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| from | positiveDecimal | R | No | Inclusive authorized message-sequence lower bound | PROPOSED |
| through | decimal | R | Yes | Inclusive upper; null is open | PROPOSED |

### ConversationDTO

D02 D22 · G0 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| id | UUID | R | No | Server identity | PROPOSED |
| type | enum(DIRECT, GROUP) | R | No | Shared identity system | PROPOSED |
| title | string | R | No | 1..120 code points candidate | PROPOSED |
| avatarUrl | https | R | Yes | Private attachment bypass forbidden | PROPOSED |
| createdAt | UTC | R | No | Server time | PROPOSED |
| updatedAt | UTC | R | No | >=createdAt | PROPOSED |
| lastServerSequence | decimal | R | No | Authorized committed message watermark | PROPOSED |
| myMembership | ConversationMemberDTO | R | No | Actor projection | PROPOSED, OPEN applicability |

### MessageDTO

D02 D22 D14 D28 · G0 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| messageId | UUID | R | No | Immutable server ID | PROPOSED |
| clientMessageId | UUID | R | No | Original logical send ID | PROPOSED |
| conversationId | UUID | R | No | Path identity | PROPOSED |
| senderId | UUID | R | No | JWT-derived actor | PROPOSED |
| type | enum(TEXT, IMAGE, FILE, VIDEO, VOICE) | R | No | VOICE disabled pending approval | PROPOSED |
| body | string | R | Yes | TEXT nonblank <=16000 UTF8 bytes unless tombstone; media caption nullable | PROPOSED |
| attachmentIds | UUID[] | R | No | Ordered distinct original refs; [] TEXT and revoked | PROPOSED |
| replyToMessageId | UUID | R | Yes | Same conversation authorized target; no excerpt | PROPOSED |
| serverSequence | positiveDecimal | R | No | Message domain; positive committed order | PROPOSED |
| version | positiveInt | R | No | Current resource version | PROPOSED |
| createdAt | UTC | R | No | Immutable original server time | PROPOSED |
| editedAt | UTC | R | Yes | >=createdAt | PROPOSED |
| revokedAt | UTC | R | Yes | >=createdAt; body null and refs empty | PROPOSED |

### SendMessageRequest

D02 D22 D14 D28 D18 · G0/G3 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| clientMessageId | UUID | R | No | Generated once at confirmed send | PROPOSED |
| type | enum(TEXT, IMAGE, FILE, VIDEO, VOICE) | R | No | Initial slice TEXT | PROPOSED |
| body | string | R | Yes | Frozen exact code points; TEXT nonblank | PROPOSED |
| attachmentIds | UUID[] | R | No | Frozen order; [] initial TEXT | PROPOSED |
| replyToMessageId | UUID | R | Yes | Null initial slice | PROPOSED |

### MessageAcknowledgement

D02 D22 D14 D28 · G0 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| messageId | UUID | R | No | Original server identity | PROPOSED |
| clientMessageId | UUID | R | No | Original request ID | PROPOSED |
| conversationId | UUID | R | No | Original path | PROPOSED |
| senderId | UUID | R | No | Authenticated origin actor | PROPOSED |
| serverSequence | positiveDecimal | R | No | Original committed message sequence | PROPOSED |
| createdAt | UTC | R | No | Original creation time | PROPOSED |
| persisted | boolean | R | No | Always true; after commit | PROPOSED |

### ReceiptDTO

D02 D22 D09 D10 D16 D17 · G0/G1/G2 · PROPOSED, OPEN applicability. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| receiptId | UUID | R | No | Stable receipt resource per user/period | PROPOSED |
| conversationId | UUID | R | No | Conversation scope | PROPOSED |
| userId | UUID | R | No | Receipt subject | PROPOSED |
| membershipPeriodId | UUID | R | No | Evidence period; never infer from current membership | PROPOSED, OPEN applicability |
| historyRevision | positiveDecimal | R | No | Eligible intervals generation | PROPOSED, OPEN applicability |
| receiptVersion | positiveInt | R | No | Increases on evidence mutation | PROPOSED |
| lastDeliveredSequence | decimal | R | No | 0 sentinel or eligible target in this period | PROPOSED, OPEN applicability |
| lastReadSequence | decimal | R | No | 0 sentinel or eligible target; read<=delivered | PROPOSED |
| evidence | enum(KNOWN, NONE, UNKNOWN) | R | No | KNOWN has authoritative row; NONE explicitly no evidence; UNKNOWN cursor0 is placeholder | PROPOSED |
| updatedAt | UTC | R | No | Evidence boundary server time | PROPOSED |

### ConversationSummaryDTO

D02 D22 · G0 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| conversation | ConversationDTO | R | No | Current authorized actor view | PROPOSED |
| summaryRevision | positiveDecimal | R | No | Per-actor conversation summary revision | PROPOSED |
| lastMessage | MessageDTO | R | Yes | Last visible current version only | PROPOSED |
| unreadCount | nonnegativeInt | R | No | Eligible incoming unread, no absence inference | PROPOSED, OPEN applicability |
| myReceipt | ReceiptDTO | R | No | Actor/current period; explicit evidence state | PROPOSED, OPEN applicability |

### ReadCursorRequest

D02 D22 D09 D10 D16 D17 · G0/G1/G2 · PROPOSED, OPEN applicability. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| membershipPeriodId | UUID | R | No | Current eligible period | PROPOSED, OPEN applicability |
| historyRevision | positiveDecimal | R | No | Current interval generation | PROPOSED, OPEN applicability |
| lastReadSequence | decimal | R | No | 0 no-op; eligible viewed prefix | PROPOSED |

### CreateDirectRequest

D02 D22 D05 D26 · G0 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| peerUserId | UUID | R | No | Existing authoritative distinct peer | PROPOSED |

### SendResult

D02 D22 D14 D28 · G0 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| acknowledgement | MessageAcknowledgement | R | No | Immutable creation evidence | PROPOSED |
| message | MessageDTO | R | No | Current authorized representation; §5.2 full-disclosure gate | PROPOSED |

### ErrorResponse

D02 D22 D03 D20 · G0 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| code | string | R | No | Canonical registry; unknown future response safe fallback | PROPOSED |
| message | string | R | No | Safe generic text | PROPOSED |
| requestId | UUID | R | No | Correlation ID | PROPOSED |
| details | object | O | Yes | Public field/code only | PROPOSED |
| retryAfterSeconds | nonnegativeInt | O | Yes | Advisory; no new automatic scheduler | PROPOSED |

### ConversationListPage

D02 D22 D15 · G0 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| items | ConversationSummaryDTO[] | R | No | Snapshot item identities/current authorized projections | PROPOSED |
| nextCursor | token | R | Yes | TRAVERSAL account list fixed range; null end | PROPOSED |
| snapshotToken | token | R | No | SNAPSHOT account capability; no direction | PROPOSED |
| snapshotAccountSequence | decimal | R | No | Account feed domain only | PROPOSED |

### MessagePage

D02 D22 D14 D28 D15 · G0 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| membershipPeriodId | UUID | R | No | Requester period bound by conversation snapshot | PROPOSED, OPEN applicability |
| roleRevision | positiveDecimal | R | No | Requester role revision bound by snapshot | PROPOSED |
| authorityRevision | positiveDecimal | R | No | Requester authority revision bound by snapshot | PROPOSED |
| historyRevision | positiveDecimal | R | No | Requester interval revision bound by snapshot | PROPOSED, OPEN applicability |
| items | MessageDTO[] | R | No | Ascending serverSequence; max approved limit | PROPOSED |
| nextCursor | token | R | Yes | TRAVERSAL direction/range-bound; null end | PROPOSED |
| snapshotToken | token | R | No | SNAPSHOT conversation capability | PROPOSED |
| snapshotServerSequence | decimal | R | No | S message domain; no account/global max | PROPOSED |
| snapshotEventBoundary | decimal | R | No | H event domain; snapshot reconciliation barrier | PROPOSED |

### MessageEvent

D02 D22 D14 D28 D12 D27 · G0/G2 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| subscriptionId | UUID | R | No | Receiving subscription identity; routing only, not immutable durable event identity | PROPOSED |
| connectionGeneration | UUID | R | No | Receiving authenticated WSS generation; must match local READY transport | PROPOSED |
| eventId | UUID | R | No | Immutable through replay | PROPOSED |
| type | enum(message.created, message.updated, message.revoked) | R | No | Immutable original mutation type | PROPOSED |
| schemaVersion | positiveInt | R | No | 1 proposed | PROPOSED |
| conversationId | UUID | R | No | Authorized identity | PROPOSED |
| eventSequence | positiveDecimal | R | No | Conversation event domain | PROPOSED |
| occurredAt | UTC | R | No | Immutable original event time | PROPOSED |
| payload | MessageEventPayload | R | No | Recipient-authorized projection; no immutable original body | PROPOSED |

### MessageEventPayload

D02 D22 D14 D28 D12 D27 · G0/G2 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| originalMutation | OriginalMutation | R | No | No original content bytes on wire | PROPOSED |
| projection | MessageProjection | R | No | Recipient-authorized mutable projection | PROPOSED |
| acknowledgement | MessageAcknowledgement | R | Yes | Present only created; null otherwise | PROPOSED |

### OriginalMutation

D02 D22 D14 D28 D12 D27 · G0/G2 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| resourceId | UUID | R | No | Immutable resource identity | PROPOSED |
| resourceVersion | positiveInt | R | No | Version when immutable mutation committed | PROPOSED |

### MessageProjection

D02 D22 D14 D28 D12 D27 · G0/G2 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| effectiveVersion | positiveInt | R | No | Current resource version >=originalMutation version | PROPOSED |
| mode | enum(CURRENT, TOMBSTONE, WITHHELD) | R | No | WITHHELD has resource null; identity disclosure allowed | PROPOSED |
| authorityRevision | positiveDecimal | R | No | Checked at delivery admission | PROPOSED |
| historyRevision | positiveDecimal | R | No | Checked at delivery admission | PROPOSED |
| resource | MessageDTO | R | Yes | Current authorized representation or null WITHHELD | PROPOSED |

### ConnectionReady

D04 D11 D22 D27 · G2/G4 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| type | enum(connection.ready) | R | No | First server application control after authentication | PROPOSED |
| schemaVersion | positiveInt | R | No | 1 proposed; unknown blocks setup | PROPOSED |
| connectionGeneration | UUID | R | No | Fresh receiving transport identity | PROPOSED |
| authenticatedUserId | UUID | R | No | TrustedPrincipal subject; matches current authenticated local account | PROPOSED |
| serverTime | UTC | R | No | Clock synchronization input, not authority or durable checkpoint | PROPOSED |

### SubscriptionClose

D11 D12 D27 · G2/G4 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| type | enum(subscription.close) | R | No | Client requests disposal | PROPOSED |
| connectionGeneration | UUID | R | No | Current receiving transport | PROPOSED |
| subscriptionId | UUID | R | No | Exact subscription to retire; never all subscriptions | PROPOSED |

### SubscriptionClosed

D11 D12 D27 · G2/G4 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| type | enum(subscription.closed) | R | No | Server confirms logical retirement | PROPOSED |
| connectionGeneration | UUID | R | No | Receiving transport | PROPOSED |
| subscriptionId | UUID | R | No | Retired route only | PROPOSED |
| reason | enum(REQUESTED, REPLACED) | R | No | Safe retirement reason; no checkpoint/rollback claim | PROPOSED |

### Coverage

D02 D22 D12 D15 D21 D27 · G2 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| fromExclusive | decimal | R | No | Previously covered boundary H or A | PROPOSED |
| throughInclusive | decimal | R | No | Fixed covered upper R | PROPOSED |
| eventIds | UUID[] | R | No | Ordered exact visible frames in this coverage; [] filtered/empty | PROPOSED |
| resumeCursor | token | R | No | CONVERSATION_RESUME or ACCOUNT_RESUME per context; bound through upper | PROPOSED |

### BootstrapRequest

D02 D22 D12 D15 D21 D27 · G2 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| conversationId | UUID | R | No | Authorized conversation | PROPOSED |
| mode | enum(BOOTSTRAP, RESUME) | R | No | Discriminant | PROPOSED |
| resumeCursor | token | R | Yes | Null bootstrap; required nonnull resume | PROPOSED |
| supportedSchemaVersions | positiveInt[] | R | No | Nonempty; currently [1] | PROPOSED |

### BootstrapResponse

D02 D22 D12 D15 D21 D27 · G2 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| membershipPeriodId | UUID | R | No | Current requester period; must equal installed baseline on RESUME | PROPOSED |
| roleRevision | positiveDecimal | R | No | Snapshot/current accepted requester role revision | PROPOSED |
| membershipBaseline | MembershipBaseline | R | Yes | Nonnull BOOTSTRAP; null RESUME; §9.1a | PROPOSED |
| subscriptionId | UUID | R | No | Connection-bound subscription | PROPOSED |
| connectionGeneration | UUID | R | No | Current server connection | PROPOSED |
| mode | enum(BOOTSTRAP, RESUME) | R | No | Echo accepted mode | PROPOSED |
| snapshotToken | token | R | Yes | Null resume; nonnull bootstrap | PROPOSED |
| snapshotServerSequence | decimal | R | Yes | S; null resume | PROPOSED |
| snapshotEventBoundary | decimal | R | Yes | H; null resume | PROPOSED |
| startEventBoundary | decimal | R | No | H bootstrap; persisted A resume | PROPOSED |
| replayHighWatermark | decimal | R | No | Fixed R>=start | PROPOSED |
| authorityRevision | positiveDecimal | R | No | Actor access generation | PROPOSED |
| historyRevision | positiveDecimal | R | No | History generation | PROPOSED |
| snapshotSchemaVersion | positiveInt | R | No | 1; unsupported ->UPGRADE_REQUIRED | PROPOSED |
| baselineResumeCursor | token | R | Yes | CONVERSATION_RESUME at H; null resume; persist only after baseline apply | PROPOSED |

### DeliveryComplete

D02 D22 D12 D15 D21 D27 · G2 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| connectionGeneration | UUID | R | No | Receiving current READY transport generation | PROPOSED |
| type | enum(deliveryComplete) | R | No | Server delivery marker; never client apply | PROPOSED |
| subscriptionId | UUID | R | No | Current subscription | PROPOSED |
| schemaVersion | positiveInt | R | No | 1 | PROPOSED |
| coverage | Coverage | R | No | Complete manifest for one bounded contiguous log range | PROPOSED |

### AppliedReport

D02 D22 D12 D15 D21 D27 · G2 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| connectionGeneration | UUID | R | No | Receiving current READY transport generation | PROPOSED |
| type | enum(applied) | R | No | Optional telemetry/backpressure report | PROPOSED |
| subscriptionId | UUID | R | No | Current subscription | PROPOSED |
| resumeCursor | token | R | No | Previously issued token durably stored as A | PROPOSED |

### ControlError

D02 D22 D12 D15 D21 D27 · G2 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| connectionGeneration | UUID | R | No | Receiving current READY transport generation | PROPOSED |
| type | enum(sync.error) | R | No | Not a domain event | PROPOSED |
| subscriptionId | UUID | R | Yes | Null if admission failed | PROPOSED |
| code | string | R | No | Canonical error registry only | PROPOSED |
| requestId | UUID | R | No | Correlation | PROPOSED |
| action | enum(RESYNC, REAUTH, UPGRADE, STOP) | R | No | Safe action derived from registry | PROPOSED |

### MembershipBaseline

D02 D09 D10 D12 D15 D21 D25 D27 · G0/G1/G2 · PROPOSED, OPEN applicability. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| snapshotToken | token | R | No | Exact conversation capability in BootstrapResponse | PROPOSED |
| conversationId | UUID | R | No | Exact requested Conversation UUID | PROPOSED |
| conversationType | enum(DIRECT, GROUP) | R | No | Shared wire structure; no implicit DIRECT history exception | PROPOSED |
| requesterUserId | UUID | R | No | Server TrustedPrincipal subject, never body-supplied authority | PROPOSED |
| snapshotServerSequence | decimal | R | No | S, equals response and initial MessagePage | PROPOSED |
| snapshotEventBoundary | decimal | R | No | H, equals response, page and ReceiptSnapshot | PROPOSED |
| member | ConversationMemberDTO | R | No | Requester at H; ACTIVE, leftAt=null, matching user/conversation/period/revisions | PROPOSED |
| complete | boolean | R | No | Always true for the requester's full authorized membership/interval baseline | PROPOSED |

### ReceiptEvent

D02 D22 D09 D10 D16 D17 · G0/G1/G2 · PROPOSED, OPEN applicability. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| subscriptionId | UUID | R | No | Receiving subscription identity; routing only, not immutable durable event identity | PROPOSED |
| connectionGeneration | UUID | R | No | Receiving authenticated WSS generation; must match local READY transport | PROPOSED |
| eventId | UUID | R | No | Immutable | PROPOSED |
| type | enum(receipt.delivered, receipt.read) | R | No | Original mutation type | PROPOSED |
| schemaVersion | positiveInt | R | No | 1 | PROPOSED |
| conversationId | UUID | R | No | Authorized | PROPOSED |
| eventSequence | positiveDecimal | R | No | Conversation event domain | PROPOSED |
| occurredAt | UTC | R | No | Original mutation time | PROPOSED |
| payload | ReceiptEventPayload | R | No | Current authorized period-specific receipt | PROPOSED |

### ReceiptEventPayload

D02 D22 D09 D10 D16 D17 · G0/G1/G2 · PROPOSED, OPEN applicability. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| originalMutation | OriginalMutation | R | No | Receipt resource ID/version at mutation | PROPOSED |
| authorityRevision | positiveDecimal | R | No | Recipient authority | PROPOSED |
| historyRevision | positiveDecimal | R | No | Recipient visibility generation | PROPOSED |
| receipt | ReceiptDTO | R | No | Current authorized subject/period projection | PROPOSED |

### TypingEvent

D02 D22 D16 D27 · G2 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| subscriptionId | UUID | R | No | Receiving subscription identity; routing only, not immutable durable event identity | PROPOSED |
| connectionGeneration | UUID | R | No | Receiving authenticated WSS generation; must match local READY transport | PROPOSED |
| eventId | UUID | R | No | Ephemeral broadcast ID | PROPOSED |
| type | enum(typing.started, typing.stopped) | R | No | No durable replay | PROPOSED |
| schemaVersion | positiveInt | R | No | 1 | PROPOSED |
| conversationId | UUID | R | No | Authorized send membership | PROPOSED |
| eventSequence | literal null | R | Yes | Required key; only JSON null; ephemeral, never durable coverage | PROPOSED |
| occurredAt | UTC | R | No | Server time | PROPOSED |
| payload | TypingPayload | R | No | Ephemeral session identity | PROPOSED |

### TypingPayload

D02 D22 D16 D27 · G2 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| userId | UUID | R | No | Server derives actor | PROPOSED |
| typingId | UUID | R | No | Server-validated session ID | PROPOSED |
| originConnectionGeneration | UUID | R | No | Originating device connection, not receiving transport generation; §10.4 | PROPOSED |
| revision | positiveDecimal | R | No | Session monotonic | PROPOSED |
| expiresAt | UTC | R | Yes | Bounded TTL; null stopped | PROPOSED |

### TypingCommand

D02 D22 D16 D27 · G2 · PROPOSED. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| typingId | UUID | R | No | Fresh logical typing session; bound to current connection | PROPOSED |
| revision | positiveDecimal | R | No | Monotonic within typingId | PROPOSED |
| action | enum(START, STOP) | R | No | STOP terminal for this ID | PROPOSED |

### DeliveredCursorRequest

D02 D22 D09 D10 D16 D17 · G0/G1/G2 · PROPOSED, OPEN applicability. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| membershipPeriodId | UUID | R | No | Current eligible period | PROPOSED |
| historyRevision | positiveDecimal | R | No | Current interval generation | PROPOSED |
| lastDeliveredSequence | decimal | R | No | Durable received eligible prefix only | PROPOSED |

### ReceiptSnapshot

D02 D22 D09 D10 D16 D17 · G0/G1/G2 · PROPOSED, OPEN applicability. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| membershipPeriodId | UUID | R | No | Requester period bound by conversation snapshot | PROPOSED |
| roleRevision | positiveDecimal | R | No | Requester role revision bound by snapshot | PROPOSED |
| authorityRevision | positiveDecimal | R | No | Requester authority revision bound by snapshot | PROPOSED |
| historyRevision | positiveDecimal | R | No | Requester interval revision bound by snapshot | PROPOSED |
| snapshotToken | token | R | No | Same conversation bootstrap token | PROPOSED |
| conversationId | UUID | R | No | Same resource | PROPOSED |
| snapshotEventBoundary | decimal | R | No | Same H | PROPOSED |
| visibilityRevision | positiveDecimal | R | No | Recipient history/receipt visibility generation | PROPOSED |
| complete | boolean | R | No | Always true for authorized roster at H | PROPOSED |
| entries | ReceiptSnapshotEntry[] | R | No | Explicit states for authorized roster, policy-filtered identities omitted | PROPOSED |
| removedPeriodIds | UUID[] | R | No | Previously visible period IDs to evict; no unauthorized identities | PROPOSED |

### ReceiptSnapshotEntry

D02 D22 D09 D10 D16 D17 · G0/G1/G2 · PROPOSED, OPEN applicability. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| userId | UUID | R | No | Authorized receipt subject | PROPOSED |
| membershipPeriodId | UUID | R | No | Authorized period | PROPOSED |
| state | enum(KNOWN, NONE, UNKNOWN, WITHHELD, REMOVED) | R | No | Explicit evidence/visibility | PROPOSED |
| receipt | ReceiptDTO | R | Yes | Non-null KNOWN/NONE/UNKNOWN; null WITHHELD/REMOVED | PROPOSED |

### AccountSubscribeRequest

D02 D22 D12 D15 D27 D29 · G2/G4 · PROPOSED, OPEN feed choice. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| mode | enum(BOOTSTRAP, RESUME) | R | No | Account scope | PROPOSED |
| resumeCursor | token | R | Yes | ACCOUNT_RESUME; null bootstrap | PROPOSED |
| supportedSchemaVersions | positiveInt[] | R | No | Nonempty | PROPOSED |

### AccountSubscribeResponse

D02 D22 D12 D15 D27 D29 · G2/G4 · PROPOSED, OPEN feed choice. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| subscriptionId | UUID | R | No | Account subscription | PROPOSED |
| connectionGeneration | UUID | R | No | Current connection | PROPOSED |
| snapshotToken | token | R | Yes | Account SNAPSHOT; null resume | PROPOSED |
| startAccountSequence | decimal | R | No | H_account bootstrap; A_account resume | PROPOSED |
| replayHighWatermark | decimal | R | No | R_account; own domain | PROPOSED |
| accountAuthorityRevision | positiveDecimal | R | No | Account access generation | PROPOSED |
| baselineResumeCursor | token | R | Yes | ACCOUNT_RESUME at H_account; null resume | PROPOSED |

### AccountEvent

D02 D22 D12 D15 D27 D29 · G2/G4 · PROPOSED, OPEN feed choice. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| subscriptionId | UUID | R | No | Receiving subscription identity; routing only, not immutable durable event identity | PROPOSED |
| connectionGeneration | UUID | R | No | Receiving authenticated WSS generation; must match local READY transport | PROPOSED |
| eventId | UUID | R | No | Immutable account event identity | PROPOSED |
| type | enum(conversation.summary.upsert, conversation.summary.invalidate, conversation.access.removed) | R | No | Account registry extension | PROPOSED |
| schemaVersion | positiveInt | R | No | 1 | PROPOSED |
| accountSequence | positiveDecimal | R | No | Account domain; not message/eventSequence | PROPOSED |
| occurredAt | UTC | R | No | Immutable event time | PROPOSED |
| conversationId | UUID | R | No | Visible or previously visible identity only | PROPOSED |
| payload | AccountPayload | R | No | Current authorized summary or invalidation | PROPOSED |

### AccountPayload

D02 D22 D12 D15 D27 D29 · G2/G4 · PROPOSED, OPEN feed choice. Các dòng dưới áp dụng cho mọi field và nested schema.

| Field | Type | Presence | Nullable | Validation and semantics | Status |
| --- | --- | --- | --- | --- | --- |
| accountAuthorityRevision | positiveDecimal | R | No | Current admission generation | PROPOSED |
| summaryRevision | positiveDecimal | R | No | Resource revision; removals fence older summaries | PROPOSED |
| summary | ConversationSummaryDTO | R | Yes | Upsert only, current authorized projection; null otherwise | PROPOSED |

## WSS registry

F §8 `type/payload` recommended over `eventType/data`; separate event sequence from message sequence. F schema version 1, registry and controls are PROPOSED. Distinct connection/subscription IDs are routing fences and not durable event identity. `message.created` includes nonnull ACK in F's proposed event shape where disclosure is granted. Exact eligibility for routing ACK fields to other audiences remains OPEN. Do not weaken ACL to fulfill a required key, and do not accept a foreign ACK into the local outbox.

| Registry type | Schema | Durability/domain | Decision and acceptance references | Classification |
| --- | --- | --- | --- | --- |
| message.created | MessageEvent, acknowledgement nonnull | Conversation event log | D12/D14/D27; AT05, IT01/IT02/IT15 | PROPOSED, BLOCKED G2 activation |
| message.updated | MessageEvent, acknowledgement null | Conversation event log, P1 activation | D19/D28; AT25, IT01/IT15 | PROPOSED, DEFER activation |
| message.revoked | MessageEvent, acknowledgement null | Conversation event log, P1 activation | D19/D28; AT25, IT01/IT15 | PROPOSED, DEFER activation |
| receipt.delivered | ReceiptEvent | Conversation event log | D10/D16/D17; AT13, IT04/IT11 | PROPOSED, OPEN C2 / DEFER activation |
| receipt.read | ReceiptEvent | Conversation event log | D10/D17; AT24, IT04/IT11 | PROPOSED, OPEN C2 / DEFER activation |
| typing.started | TypingEvent | Ephemeral eventSequence=null | D16/D27; IT07 | PROPOSED, DEFER activation |
| typing.stopped | TypingEvent | Ephemeral eventSequence=null | D16/D27; IT07 | PROPOSED, DEFER activation |
| conversation.summary.upsert | AccountEvent, summary nonnull | Account log | D12/D15/D27; IT03 | PROPOSED, OPEN feed choice |
| conversation.summary.invalidate | AccountEvent, summary null | Account log | D12/D15/D27; IT03 | PROPOSED, OPEN feed choice |
| conversation.access.removed | AccountEvent, summary null | Account log | D09/D12/D27; IT03 | PROPOSED, OPEN feed choice |
| deliveryComplete | DeliveryComplete | Control only; coverage of named subscription | D12/D21; IT02 | PROPOSED, BLOCKED G2 activation |
| applied | AppliedReport | Optional client control; no receipt side effect | D12/D21; IT02 | PROPOSED, BLOCKED G2 activation |
| sync.error | ControlError | Safe control; no checkpoint advancement | D03/D12/D27; IT02/IT12 | PROPOSED, BLOCKED G2 activation |
| connection.ready | ConnectionReady | Server connection control before subscribe, no stream checkpoint | D11/D27; IT02/AT27/IT15 | PROPOSED, BLOCKED G2 activation |
| subscription.close | SubscriptionClose | Client disposal control, no domain mutation | D11/D12/D27; IT02/IT15 | PROPOSED, BLOCKED G2 activation |
| subscription.closed | SubscriptionClosed | Server disposal/replacement acknowledgement, no checkpoint | D11/D12/D27; IT02/IT15 | PROPOSED, BLOCKED G2 activation |

Only durable events participate in replay. `deliveryComplete` evidences coverage, `applied` reports durable installation, `sync.error` does not advance checkpoints. On stale auth/connection/subscription, fence local application immediately; server stop admission and close or require bounded resync/reconnect under reviewed protocol. Option for handshake response header instead of ready frame remains OPEN; reserve bearer refresh/replay to TV1 contract. Candidate tokens expiry/retention/buffer limits require owners. Account feed has a separate namespace and scope; polling remains an alternative. Detailed bootstrap in F §9 and valid S/H/R/A mapping in C1.

## Errors, concealment and retries

F §14 candidate registry (every row PROPOSED). Candidate common retry posture is manual/controlled reconciliation on ambiguous post-dispatch failure with the same original identity, current authorization and no automatic new submission. Local ChatFailure OFFLINE/TIMEOUT eligibility is not a production retry scheduler. Auth replay is TV1-owned. UI status remains uncertain until authoritative persistence evidence.

| Code | HTTP | Applicability | Safe details | Client action | Retry eligibility | Credential refresh | Commit ambiguity semantics | Classification |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| INVALID_REQUEST | 400 | All JSON/path/query, including limit | field + public validation code | Correct request; no automatic resend | No | No | Pre-dispatch/parse; cannot cancel earlier attempt | PROPOSED |
| UNAUTHENTICATED | 401 | All protected endpoints/WSS admission | None | TV1 bounded auth replay same key/revision | Auth replay only | Yes, bounded | Earlier attempted send may be committed | PROPOSED |
| FORBIDDEN | 403 | Known visible action | None | User resolves permission | No | No | No claim about earlier commit | PROPOSED |
| INTERACTION_FORBIDDEN | 403 | DIRECT/send/typing/block policy | None | Stop action; current authority | No | No | Earlier committed key may exist | PROPOSED |
| NOT_FOUND | 404 | Concealed/missing resources, hidden committed or uncommitted retired-period retry (§5.2), wrong-owner connection | None; §5.2 canonical profile for paired retry denial | Safe missing/unavailable UI; no automatic resend/rekey or SENT inference | No | No | No existence oracle or earlier rollback claim | PROPOSED |
| INVALID_CURSOR | 400 | Pagination/subscriptions/token kinds | None | Correct token/kind; no silent reset | No | No | No effect on message outcome | PROPOSED |
| CURSOR_EXPIRED | 409 | Traversal/snapshot/resume expiry | None | Resync with current authority | Recovery only | No | Frozen outbox preserved | PROPOSED |
| RESYNC_REQUIRED | 409 | Replay/snapshot/account/schema-compatible recovery | None | Fence and bootstrap; unsupported schema upgrades | Recovery only | No | No rollback assertion | PROPOSED |
| MEMBERSHIP_CHANGED | 409 | Independently disclosable period/history/visibility preconditions; excludes §5.2 C/E hidden-versus-absent retry distinction | None | Reauthorize and resync only for disclosable preconditions; otherwise canonical concealment | Recovery only | No | Earlier authorized commit independent; no key-existence inference | PROPOSED |
| IDEMPOTENCY_CONFLICT | 409 | Send/upload committed key comparison | None | Do not mutate/rekey original automatically | No | No | Existing different committed original | PROPOSED |
| VERSION_CONFLICT | 409 | Edit/revoke CAS | Current version number only if visible | Fetch current authorized state | No blind retry | No | Previous attempt may have won | PROPOSED, DEFER feature activation |
| RECONCILIATION_REQUIRED | 409 | Approved future purged-original key policy | None | Explicit current-authorized outcome lookup/resync | No automatic retry | No | Identity permanently reserved; cannot recreate | PROPOSED, DEFER feature activation |
| PAYLOAD_TOO_LARGE | 413 | Bounded request body | Public cap if approved | Correct logical request | No | No | This rejection not rollback of earlier attempt | PROPOSED |
| FILE_TOO_LARGE | 413 | Upload size | Public cap if approved | Choose valid new content/session | No | No | Earlier completed upload/send may exist | PROPOSED, DEFER feature activation |
| UNSUPPORTED_MEDIA_TYPE | 415 | HTTP/file MIME | Public allowed-type code | Correct header/content | No | No | No earlier rollback claim | PROPOSED |
| VALIDATION_ERROR | 422 | Semantic input incl typing revisions | field + public code | Correct input; frozen conflicts require explicit new operation | No | No | This invalid attempt only | PROPOSED |
| SELF_CONVERSATION | 422 | POST direct peer equals actor | peerUserId code only | Choose different peer | No | No | No DIRECT created by this request | PROPOSED |
| INVISIBLE_TARGET | 422 | Receipt target within visible conversation | No hidden target metadata | Refresh authorized evidence | No | No | No receipt update by rejection | PROPOSED |
| READ_CURSOR_OUT_OF_RANGE | 422 | Read/delivered target | None | Reload authorized boundary | No | No | No update by rejection | PROPOSED |
| FEATURE_NOT_ENABLED | 422 | New media/reply/edit/revoke only | Public feature code | Do not silently discard fields | No | No | Committed identical send uses §5 branch | PROPOSED |
| ATTACHMENT_UNAVAILABLE | 422 | New-send ref/finalize/download when visible | Public field code only | Explicit upload/message recovery; no ref swap under key | No | No | Committed send retry still returns ACK if authorized | PROPOSED, DEFER feature activation |
| RATE_LIMITED | 429 | Gateway/write/upload/typing budgets | retryAfterSeconds advisory | Respect cooldown; scheduler separate approval | No added auto policy | No | Prior ambiguous attempt may be committed | PROPOSED |
| INTERNAL_ERROR | 500 | All execution/response/publisher failures | None | Treat send outcome unknown; reconcile same key | Controlled only | No | Commit may have succeeded | PROPOSED |
| UNAVAILABLE | 503 | Storage/retention/DB/transport dependencies | retryAfterSeconds advisory | Fail closed; controlled recovery | No added auto policy | No | Outcome may be unknown | PROPOSED |
| AUTHORITY_UNAVAILABLE | 503 | Missing TV1/TV3 current authority | None | Fail closed; wait for authority | No | No | No statement about earlier commit | PROPOSED |
| UPGRADE_REQUIRED | 409 | Unsupported event/snapshot schema | Supported version list only | Stop checkpoint, compatible snapshot or upgrade | No resync loop | No | No discard of frozen outbox | PROPOSED |

Concealed 404 profile for hidden committed vs absent/uncommitted retired attempt (F §5.2) proposes equivalent generic localized message, `details=null`, `retryAfterSeconds=null`, JSON Content-Type, no-store and no retry/hint header. RequestId may differ independently. No ACK, key/period/entity metadata, equality or commitment hint, auto-refresh/rekey/retry, or SENT/rollback inference. A 409 period/history error is only for independently disclosable preconditions. Timing/resource parity needs independent evidence. No exact approval for uniform response registry or privacy profile.

## Conceptual storage and interfaces

| Surface | Decision and proposal | Status |
| --- | --- | --- |
| Canonical DIRECT row and pair uniqueness | D05 D08 D26, one normalized pair plus committed baseline. Unique constraint/conflict reread vs app lock | PROPOSED invariant implementation, DEFER physical strategy, BLOCKED schema execution |
| Account-wide send reservation + original binding | D08 D14 D20, persist immutable equality evidence with key and map to committed ACK. Retention/privacy/purge semantics OPEN | PROPOSED / OPEN / BLOCKED |
| Message/event/discovery stores | D08 D12 D13 D15 D27, separate domains/counters, commit-safe publication, ordered locks + transactional outbox vs validated optimistic strategy/other equivalent design | PROPOSED logical invariants, DEFER physical, OPEN lineage |
| GROUP membership period + GroupInvitation | D08 D09 D25, stable membership/fresh period and independent invitation resource. C4 acceptance transaction/409/recovery OPEN | POLICY AGREED boundary / OPEN schema |
| Receipt rows and durable local A | D09 D10 D16 D17 D21, eligible period-bounded max, read implies delivered, atomic projection + A. Exact audiences, keys, pruning and Room schema OPEN | PROPOSED, BLOCKED dependent work |
| Existing local `ConversationRepository`, `ChatNavigator`, `MessagingExecution` | M, behavior baseline. TV2 local adapter must preserve admission/settlement and map local cursors/DTOs. Shared/consumer-facing changes need separate review | TECHNICAL ALIGNMENT local / OPEN integration |
| `CredentialProvider`, `SessionRepository`, `SessionSnapshot` | M auth boundary, TV1 owns actual credential/session implementation. TV2 uses current account fence | TECHNICAL ALIGNMENT local / OPEN production |
| `MessagingHostBinding`, `ConversationEntryPoint`, `AccountScope` | F §15.1 proposed `com.nexa.chat.core.integration`, TV1/TV2/TV3. Signatures, lifecycle/error/IME/secure ownership, factory and termination contract | PROPOSED / BLOCKED G4 |
| Flyway and lineage | U D08 TV3 coordinator and affected-owner approval. No version reserved. C6 database lineage UNKNOWN | POLICY AGREED charter / OPEN lineage / BLOCKED migration |
