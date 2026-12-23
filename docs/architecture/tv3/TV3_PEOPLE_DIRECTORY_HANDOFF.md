# TV3 PeopleDirectory handoff for TV1

**COMPLETE within opt-in backend scope.** TV1 unified Android `72b99743a5e6e034c66415fc5aee20254f957485` owns the application composition root. Its picker currently returns `UNAVAILABLE`. Backend PeopleDirectory originates from Final P0 commits `2874df1cf8903c804a31a5e696188778699d3275` and `eb4000aa46b22218a9e662b086610f18d0c6ae17`.

| Picker operation | Existing backend contract |
| --- | --- |
| Search exact phone | `POST /api/v1/groups/people/search?page=0`, JSON `{"phoneE164":"+12025550152"}` |
| Eligible friends | `GET /api/v1/groups/people/friends?page=0`, 25 admitted records per page |
| Success | `{items:[{id,displayName,eligible}],hasNext,page}`. The person UUID and display name are strings. `eligible` is true for returned items. |
| Errors | `400 INVALID_REQUEST`, `401 UNAUTHENTICATED`, concealed `404 NOT_FOUND`, `503 AUTHORITY_UNAVAILABLE`. |
| Invite existing group | `POST /api/v1/groups/{id}/invitations`, JSON `{"inviteeUserIds":["<uuid>"]}`. Owner restriction and duplicate/pending checks apply. |
| Invitee actions | `GET /api/v1/group-invitations?status=PENDING&page=0`, then `POST /api/v1/group-invitations/{id}/accept` or `/reject`. |
| Roster | `GET /api/v1/groups/{id}/members?page=0`. Page items contain `userId`, `role`, `status` and `joinedAt`. Current active membership gates access. |

Reuse the account-scoped client that TV1 already supplies to `RemoteGroupRepository`. Bind the route results to `PeopleDirectory.searchPhone` and `friends`. Normalize to E.164 before dispatch, pass the current bearer through the existing client and cancel these requests on scope close. Selection passes the returned UUID into the invitation body. The backend rechecks admission at invite and accept, so a picker result never carries authorization forward. Route behavior and opt-in flags are in the [Groups integration report](TV3_GROUPS_FINAL_INTEGRATION_REPORT.md).

The PostgreSQL 16.16 acceptance case verifies that Contacts lookup alone does not make a non-friend eligible, blocks in both directions conceal results, a revoked session fails closed, unavailable authority returns 503 and an unrelated account cannot enumerate records through the picker. The existing staging executable predates the picker. TV1 can wire the client against the exact DTO now and exercise it when the candidate host is approved.
