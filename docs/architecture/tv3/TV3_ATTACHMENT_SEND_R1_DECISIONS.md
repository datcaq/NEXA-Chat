# Attachment SEND R1 decisions for TV2

**WAITING FOR OWNER APPROVAL.** Both TV2 source pins still reject nonempty attachment lists in `DirectTextMapper`. The following proposal is for wire review.

Proposed request payload is `{"type":"MEDIA","clientMessageId":"00000000-0000-4000-8000-000000000004","body":"","attachmentIds":["00000000-0000-4000-8000-000000000005","00000000-0000-4000-8000-000000000006"],"replyToMessageId":null}`. MEDIA would accept 1–4 unique ordered IDs and either empty or valid text. TEXT keeps its existing rules. TV2 must confirm type, count and whether existing clients can carry MEDIA alongside TEXT.

The server checks each upload's actor, conversation, current DIRECT grant UUID and generation, expiry, and unlinked status under the message transaction. An exact committed replay returns the original identity without reallocating sequence, linking twice or broadcasting LIVE again. Changed immutable payload conflicts only after existing requested/original disclosure checks. Proposed ACK wraps the committed message including `messageId`, `clientMessageId`, `conversationId`, `senderId`, `serverSequence`, `createdAt`, `type`, `body`, `attachments` and `persisted`. HISTORY and LIVE would carry the same ordered attachment metadata after their independent admission checks. TV2 must confirm the field names and envelope.

## Fingerprint vectors

Hash compact UTF‑8 JSON array `["nexa-direct-media-r1",actor,conversation,grant,clientMessageId,type,body,[[attachmentId,serverMeasuredSha256],...]]`. Serialize strings with JSON escaping, no whitespace outside strings and no Unicode normalization. Use the existing grant-generation and scope checks independently. For these vectors actor, conversation, grant and operation use the prefix `00000000-0000-4000-8000-00000000000` with last digits 1, 2, 3 and 4 respectively. Attachment A ends in 5, B in 6. A's digest is 64 lowercase `a` characters and B's is 64 lowercase `b` characters.

| Body | Attachment order | SHA-256 |
| --- | --- | --- |
| Empty | A, B | `adfcdbbe10d1d322c7036c32d63fabe66517fd791fe5c8643bf56250a8d2eb83` |
| Empty | B, A | `ed13a9c397df03545744bdd454d4d122c6068a7961714c46b67aff1ee423c8f0` |
| Hello | A, B | `efd160823709f806445e9f6581d4dab0ac9db4e323a7ba7035d03b02532613b1` |

Acceptance needs concurrent reuse of the same upload, reordered retry conflict, atomic rollback after message allocation, ACK only after commit, and independently admitted HISTORY/LIVE/download. For GROUP, TV2 must also confirm REST SEND response and shared subscription errors. TV1 must approve member removal, last-owner behavior, transfer and legacy history visibility. Test the eventual lifecycle through actual mutation endpoints with SEND racing leave/remove, accept racing remove, and stale cursor/generation after rejoin.

The Java vector test verifies the three published digests. The disposable PostgreSQL feasibility fixture inserts a message and adjusts the sequence inside the linkage transaction, verifies rollback if the second upload is expired, and confirms that a later commit links two uploads while preventing their reuse for another message. The fixture exercises storage transactions. Exact same-operation retry, current DIRECT authority during SEND, the message wire and ACK/HISTORY/LIVE await TV2 approval and runtime integration.

## Membership decisions for TV1

| Decision | Proposed test after approval |
| --- | --- |
| Member leave and OWNER removal | Race each mutation with SEND using the conversation lock. If retirement commits first, assert no new message or sequence. If SEND commits first, assert fresh recipient admission still suppresses delivery after retirement. |
| Transfer and last OWNER | Once the allowed transition is specified, race transfer with departure. Assert one ACTIVE owner, no partial transfer and no unauthorized result disclosure. |
| Remove versus accept | Use the same conversation lock for both operations. Assert one effective state and no duplicate active period. TV1 must settle whether the prior invitation is consumed or cancelled in each ordering. |
| History and rejoin | Persist a fresh period after explicit re-invitation. Check that the old cursor and socket generation cannot see or deliver old content. TV1 must approve the initial history boundary for existing groups. |

The existing disposable tests already exercise rejoin, stale cursor and subscription rejection, retirement racing SEND, and revocation before enqueue or dispatch. The fixture-driven retirement cases do not settle lifecycle policy.
