# TV1 PeopleDirectory integration

**ACCEPTED for the opt-in backend contract.** Reviewed TV1 `e70d7ac95f8c89d438d8ea16a1e7a830a5fc729f`. [Android implementation](https://github.com/datcaq/NEXA-Chat/blob/e70d7ac95f8c89d438d8ea16a1e7a830a5fc729f/app/src/main/java/com/nexa/chat/feature/contacts/GroupPeopleDirectory.java).

| Operation | Compatibility |
| --- | --- |
| Exact search | `POST /api/v1/groups/people/search?page=0`, body `{"phoneE164":"+12025550152"}`. TV1 normalizes with libphonenumber before dispatch. Concealed 404 projects as an empty result. |
| Eligible friends | `GET /api/v1/groups/people/friends?page=0`. The response `{items,hasNext,page}` has ordered pages with `{id,displayName,eligible}`. TV1 filters malformed IDs and hides the current actor. |
| Invite existing group | `POST /api/v1/groups/{id}/invitations`. TV3 rechecks current OWNER, relationship eligibility and duplicate pending invitations. The picker returns candidate UUIDs. |
| Auth lifecycle | TV1 binds Retrofit and callback delivery to the current account and epoch and cancels requests on close. TV3 checks the authenticated server session and preserves typed failure. |

The backend tests cover owner invitation, non-owner and outsider denial, nonfriend and both block directions, an unavailable authority, and a retired session. Device execution and the isolated flag rollout remain separate acceptance steps. [Existing API handoff](TV3_PEOPLE_DIRECTORY_HANDOFF.md).
