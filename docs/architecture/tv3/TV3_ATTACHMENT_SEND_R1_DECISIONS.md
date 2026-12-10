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
