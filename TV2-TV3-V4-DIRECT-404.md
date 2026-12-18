# DIRECT 404 · Android fixture handoff

Android parents `87fdd699fc2d2777d89781c5f2d24a67840d0c62` and `e8ea221508d19c2955f842d1abfabd7e23e833fb`. TV3 reference `532055fdb9c9b89713ea37e159f414f9b24f6fab`.

## TV3 follow-up at 1f3bd8e4a0fcf47115b42818bbca781478c6fbea

TV3 reproduced concealed OPEN 404 in both directions on a newly accepted pair. Friendship alone does not create directional disclosure rows. The relationship authority checks eligibility, openPermit and metadataVisible before issuing a grant. Preserve the denial until the server verifies those permissions. No client-side grant creation or fallback. The original handset trace is still unavailable. See [TV3 evidence](https://github.com/datcaq/NEXA-Chat/blob/1f3bd8e4a0fcf47115b42818bbca781478c6fbea/docs/architecture/tv3/v4-p1-readiness/TV3_P0_DIRECT_ADMISSION_ROOT_CAUSE.md).

## Reproduction and limits

Run `gradlew.bat :app:testDebugUnitTest --tests "*DirectAdmissionHttpTest"`. MockWebServer supplies synthetic responses. This verifies client behavior. These client fixtures alone cannot determine the cause of a live denial.

| Step | Request | Fixture response |
|---|---|---|
| 1 | POST /api/v1/contacts/friend-requests/{invitation}/accept | 200 with matching invitation and ACCEPTED |
| 2 | GET /api/v1/contacts/friend-requests/incoming | 200 with empty list |
| 3 | GET /api/v1/contacts/friends | 200 with peer B, distinct from recipient A |
| 4 | POST /api/v1/conversations/direct | 404 with NOT_FOUND |

The request body contains only peerUserId from the refreshed friend list. The fourth request is the last. A separate fixture checks both a bare 404 and a NOT_FOUND body. Neither authorizes another identity, history read, socket subscription or send. The fixtures use synthetic IDs without credentials. Session and epoch fencing are checked separately.

A different regression returned HTTP 200 for the wrong peer. The previous admission parser accepted it. Android now rejects the inconsistent response before opening realtime. This finding does not explain the reported live 404.

## What TV3 can correlate

Use a server-side request correlation ID and route template on an authorized disposable environment. Compare account, session epoch, server session, peer pair and active grant internally. Share only match/mismatch flags, session-current boolean, service profile, route registration, status and sanitized error classification. Exclude tokens, raw identifiers, message bodies and SDP.

* Verify registration of DirectMessagingController under nexa.messaging.direct-rest.enabled. A missing route and a concealed denial can both produce HTTP 404.
* DirectRestOperations.open checks grant issuance, current session, metadata with matching active grant and the conversation row. A missing row or failed final disclosure can map to NOT_FOUND. Only the server can disambiguate it. Do not probe alternative IDs.
* On successful admission, verify type DIRECT, peer B, conversation C and authority G. An Inbox launch additionally checks the expected C and G. Recheck friendship, blocking and grant validity at final admission.
* Android opens the existing /realtime socket, subscribes via POST /realtime/subscriptions for C and the authenticated connection generation, then loads GET /api/v1/conversations/{C}/messages?limit=100 before READY. TEXT SEND uses message.send with C and G on that socket. If a later HTTP 404 occurs, identify the failing route separately. No later step was reached in the step-4 failure fixture.
