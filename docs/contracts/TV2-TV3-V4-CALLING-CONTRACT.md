# TV2–TV3 V4 Calling contract · PROPOSED

Reference server commit `532055fdb9c9b89713ea37e159f414f9b24f6fab`. No public calling capability, codec, path, token or TURN service is assumed. Every field, event, error and policy below is **PROPOSED** pending TV3 approval. Identifiers here are logical names, not JSON or a protocol registration.

## Admission and transport

Reuse the authenticated, subscribed `/realtime` connection through one dispatcher. A separate, explicitly confirmed calling capability and bilateral protocol negotiation are both required. An existing Premium or lab echo alone grants no calling rights. Android installs no runtime codec. The debug bridge requires an explicitly supplied contract and drops its binding with the socket generation. Ordinary chat frames continue to the existing handler.

| PROPOSED field | Meaning and checks |
|---|---|
| callId | Opaque unique call identity allocated or confirmed by TV3. Never reuse after termination. |
| callerId, calleeId, participantId | Verified account identities from server context. A remote participant cannot assert another sender. Decide multi-device ringing and first-answer arbitration before activation. |
| conversationId, conversationType | Must identify the admitted DIRECT or GROUP. No cross-conversation reuse. |
| sessionId, accountId, localEpoch | Match authenticated session locally. Never disclose another participant's session or transmit localEpoch. |
| directAuthorityId or membershipPeriodId, visibilityRevision | Exactly one grant or period appropriate to the type. Derive the recipient's own scope on server. Recheck block, revocation and membership on each mutation and delivery. |
| connectionGeneration, subscriptionId, negotiationId | Bind to this subscription and offer/answer exchange. Reject candidates and callbacks from superseded generations. |
| eventId, operationId, sequence, revision | Unique server event, stable client idempotency key, ordered event position and authoritative snapshot version. TV3 must specify encoding, range, retention and conflict semantics. |
| mediaMode, trickleAllowed, expiresAt | Audio-only or video intent, negotiated ICE mode and server deadline. No implicit microphone or camera consent. |

## DIRECT state and evidence

1. INVITE after an explicit action. Deduplicate repeated invites. Incoming ringing does not start capture. ACCEPT by the authorized callee or REJECT while ringing. CANCEL by caller before acceptance. Resolve simultaneous acceptance and cancellation using server state.
2. Accepted caller commits local OFFER before sending SDP. Callee commits remote OFFER before creating and committing local ANSWER. Caller commits remote ANSWER before applying buffered ICE. One offerer per negotiation. Reject direction errors and unsolicited renegotiation.
3. ICE includes negotiation identity, sdpMid, sdpMLineIndex and candidate. Deduplicate, bound buffers and discard on retirement. With trickle disabled wait for gathering completion and send only the committed SDP. Decide end-of-candidates representation with TV3.
4. CONNECTED requires both descriptions and peer connection evidence. A signaling acknowledgment cannot establish media connectivity. HANGUP ends an accepted call. REJECT, CANCEL, expiry and hangup are terminal. No late event reopens a terminal call.
5. Explicitly enable microphone or camera only after permission. Background stops capture. Resume requires another user action. Activity recreation retains the session owner. Logout, account switch, block, changed grant or period and authority loss retire immediately without sending under the replacement identity.

## Recovery, lifetime and failures

The proposed fixture assumes ordered delivery, allows non-contiguous sequence numbers and ignores duplicates and older revisions. TV3 must confirm ordering or specify buffering and a resync barrier. On uncertain order, require a fresh authorized snapshot with participant, negotiation and terminal status before replay. Same-peer ICE recovery can return from RECONNECTING. Current client ends on socket replacement. No cross-generation SDP or ICE replay. Never infer ordering from chat timestamps, UUIDs or separate media sequences.

Use the existing authenticated session. PROPOSED call grants bind audience, account, call and session with server-issued expiry bounded by the session and revocable at any time. TURN credentials must be short-lived, scoped and renewable only after authorization. TV3 must define TTL, refresh, clock skew, relay policy, allowed ICE servers and expiry behavior. No static secrets, SDP, candidates, credentials or media in logs.

| PROPOSED error | Client action |
|---|---|
| INVALID_ARGUMENT, UNSUPPORTED | Reject without retry or fallback to legacy SEND. |
| UNAUTHENTICATED, FORBIDDEN, NOT_FOUND | Retire, release resources, suppress peer details. |
| CONFLICT, STALE_GENERATION | Stop replay, request authorized recovery if supported. |
| BUSY, REJECTED, EXPIRED | End ringing, ignore late acceptance. |
| RATE_LIMITED, UNAVAILABLE | Honor server backoff and deadline. No automatic redial. |

## GROUP and messaging boundaries

GROUP participants are an immutable, admitted set. No peer graph is selected. TV3 must define limits, mesh/SFU topology, per-participant admission, joining, leaving, rejoining, reconnect, track subscriptions and credential delivery before GROUP transport. Never expose membership outside authorized visibility.

Message Requests and Archive are separate proposed domain projections only. Requests have no preview. Accept does not grant history. Archive is reversible and leaves membership, unread and cursors untouched. A new message alone never changes archive status. TV1/TV3 must confirm automatic unarchive behavior. Unified chat timeline stays off until a canonical server sequence and lineage exist.
