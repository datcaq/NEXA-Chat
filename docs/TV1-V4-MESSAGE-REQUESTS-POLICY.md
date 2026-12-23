# NEXA Chat V4 · Message Requests

This document records TV1’s product decision for TV2 and TV3. It specifies behavior. The serving OpenAPI, capability registry and authenticated contract vectors must define the executable protocol before clients enable dispatch.

## Request and consent

One unordered pair of accounts can have at most one active **PENDING** request, in either direction. The introduction is text only. Retrying an ambiguous operation preserves the original operation identity and content. A duplicate cannot create another request or introduction. A reverse request shows the existing incoming request for review. It never accepts it automatically.

| State | Required behavior |
| --- | --- |
| PENDING | Display only an authorized preview. Only the recipient may accept or decline. No DIRECT grant, attachment, voice message, location or call follows from this state. |
| ACCEPTED | The server establishes bilateral messaging consent. Require a current server-issued DIRECT authority before opening or sending. Acceptance does not establish friendship. |
| DECLINED | No grant. The sender must wait at least seven days from the confirmed decline and obtain fresh server permission before requesting again. |
| EXPIRED | A pending request expires after 30 days. No decisions or grants may follow an expired request. A new request requires current eligibility. |

The server arbitrates concurrent decisions, expiry and duplicate submissions. Local deadlines can only restrict an action. They cannot establish a grant or turn cooldown completion into permission. The introduction enters the canonical conversation timeline exactly once after authorized acceptance, under the server’s canonical identity and ordering rules. No local insertion or timestamp merge is permitted.

## Privacy and lifecycle

Block and privacy denial override every transition, including acceptance, reconnect and retries. Unblocking or reopening a screen never restores a retired authority. Authorization must be rechecked before showing participant details, acting on a row or reusing any data after a change of account, session or generation. A removed preview must not be replaced with raw account identifiers or a guessed name.

Only an authoritative Requests projection may produce its separate badge. Count unread incoming pending requests only. Outgoing and terminal requests do not count. Unknown or incomplete evidence hides the badge. Requests never contribute to Global Unread. Archive and Work snapshots provide no Requests authority.

## Delivery boundary

The current TV2 proposal uses internal REJECT and REJECTED symbols. They do not define public wire spellings. See [TV2’s handoff](handoffs/tv2/TV2-P2-MESSAGE-REQUESTS.md). The public runtime has no authenticated Requests resource, introductory text command, verified preview source or activation capability. The release screen therefore exposes the availability notice and a temporary local draft only. No draft or contact identifier is sent. The draft is cleared on dismissal and owner retirement.

TV3 must publish an executable OpenAPI, capability and fixtures for authorized previews, direction, expiry, resend eligibility, conflict handling, unread updates and atomic consent. TV2 must bind these to the scoped transport, including identity-preserving retries and reconnect. Activation requires authenticated two-account tests covering duplicate and reverse requests, privacy changes, deadline races, bilateral consent, exactly-once introduction, badge separation and session retirement.
