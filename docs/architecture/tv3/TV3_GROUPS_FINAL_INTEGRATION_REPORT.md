# TV3 Groups final integration

Status **PARTIAL**. Groups metadata, membership roster, invitation flow and the PeopleDirectory backend candidate have PostgreSQL/HTTP coverage. Group messages, realtime delivery and member removal remain dependent on a shared GROUP messaging and membership contract. The integration branch is `integration/tv3-final-p0` from `4a042d46cd971e81587b8da54b7fc4f1778d2abf`. Groups code is in `2874df1cf8903c804a31a5e696188778699d3275` and `eb4000aa46b22218a9e662b086610f18d0c6ae17`. See the [final handoff](TV3_FINAL_P0_HANDOFF.md) for the verified branch tip.

## Backend contract

| Operation | Request |
| --- | --- |
| Eligible exact phone lookup | `POST /api/v1/groups/people/search?page=0` with exactly `{"phoneE164":"+12025550152"}` and a current bearer session |
| Eligible existing friends | `GET /api/v1/groups/people/friends?page=0` with a current bearer session |
| Result | `{"items":[{"id":"<uuid>","displayName":"<permitted display name>","eligible":true}],"hasNext":false,"page":0}` |

Search never takes a client-supplied actor, UUID lookup or phone prefix. The result includes only the permitted UUID, display name and eligibility. The exact phone is absent from the response. Friends pages contain up to 25 filtered records. Invalid inputs return `400 INVALID_REQUEST`. Absent or ineligible search targets return concealed `404 NOT_FOUND`. An invalid or revoked session returns `401`, and storage or authority failure returns `503 AUTHORITY_UNAVAILABLE`. Response payloads and controller errors carry `Cache-Control: no-store`.

`GroupPeopleDirectoryController` reuses Contacts search and friends and then evaluates `GROUP_INVITE` within the same transaction, retaining Contacts' pair, session and account fences. The candidate requires Auth, privacy and Contacts candidate configuration plus `nexa.groups.postgres-directory-candidate.enabled=true`, `nexa.groups.relationship-invitations-candidate.enabled=true` and `nexa.groups.people-directory-candidate.enabled=true`. All require explicit opt-in. Group creation/invitation still validates membership and existing pending invitations server-side. Acceptance takes the conversation and invitation locks, re-evaluates current relationship state and inserts membership in that transaction.

## Evidence and ownership

- Changed files are `GroupPeopleDirectoryController.java` and `Day7FullE2ePostgresTest.java`. The new case proves Contacts discovery alone cannot make an unrelated user eligible, verifies projection and friends paging, covers both block directions, and checks typed 503 and revoked-session 401. Existing acceptance verifies roster, duplicate accept, invitation retry, relationship revocation/C5 ordering and concealed outsider denial.
- Focused PostgreSQL 16.16 runs are `Rest` (11 PASS) and `Groups` (20 PASS). Both had exit 0, zero failures, errors and skips. The full Maven run and candidate commit are in the [final handoff](TV3_FINAL_P0_HANDOFF.md).
- TV1 unified Android at `72b99743a5e6e034c66415fc5aee20254f957485` installs the remote Groups repository with scoped credentials, supplies an unavailable picker adapter and passes no Group chat navigator. TV1 owns replacing that adapter with a scoped client for the contract above, keeping its lifecycle cancellation tied to the account scope.
- TV2 and TV3 need a GROUP send/history/subscribe wire that uses the shared messaging transport and checks active membership at enqueue, read and dispatch. TV3 and TV1 need the membership lifecycle contract for leave and remove to define effective revocation. The accepted DIRECT transport cannot serve as a GROUP transport without those changes.
