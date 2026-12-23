# TV3 Groups backend handoff

The existing invitation API remains the integration path. OWNER sends an invitation through `POST /api/v1/groups/{id}/invitations` with `{"inviteeUserIds":["<uuid>"]}`. The verified invitee accepts or rejects with the existing invitation endpoint. Eligibility and block policy come from the backend. An invitation alone gives no access to group resources.

TV3 added a second active-member check after taking the GROUP conversation lock before OWNER invitation authorization. The disposable membership-period schema captures periods in the same transaction as V1 membership changes. The existing membership row keeps its stable ID. Retirement closes the current period. Explicit invitation and acceptance create a new period with a new UUID and incremented revision, clear the previous read position, and retain the previous period record. The partial unique index enforces one current period.

The disposable profile and `nexa.groups.membership-period-candidate.enabled=true` are required for rejoin. Apply `backend/src/test/resources/db/groups-candidate/membership-periods.sql` with the runner's isolated schema setup. Existing ACTIVE rows gain a period identified from persisted membership dates. This capture grants no historical message visibility and reserves no Flyway version.

The acceptance fixture retires membership under the existing conversation lock, then tests the real invite/accept/rejoin path. Leave and remove have no newly registered endpoints. Their permissions, owner departure and migration rollout need review. GROUP SEND/HISTORY/LIVE use of periods remains blocked on the reviewed writer, sequence and dispatch contract. [GROUP wire](TV3_GROUP_CHAT_WIRE_R1_FINAL.md).
