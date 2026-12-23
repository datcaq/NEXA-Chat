# GROUP backend handoff

Status: **PARTIAL.** PostgreSQL GROUP TEXT and the existing WSS host have an executable disposable extension. OWNER lifecycle, official migration/legacy history bootstrap, attachment messages and TV1/TV2 wire acceptance remain **BLOCKED**. TV3 does not claim Android A/B acceptance.

The existing owner invitation/PeopleDirectory/accept/reject endpoints remain the integration path. The current policy still returns 409 for an already processed accept/reject; no unapproved idempotent 200 or invitation expiry is introduced. Existing opt-in membership capture provides fresh periods after explicit re-invitation/acceptance. The new message code consumes that current authority and never substitutes DIRECT grants for GROUP membership.

| File | Purpose |
| --- | --- |
| `backend/src/main/java/com/nexa/chat/backend/groups/GroupCandidateOperations.java` | Current-session/member/period/account-eligibility-epoch SEND, committed sequence, exact replay, authenticated cursor, history, subscription and delivery admission. Each operation has an explicitly configured bounded PostgreSQL lock timeout. |
| `backend/src/main/java/com/nexa/chat/backend/groups/GroupCandidateConfiguration.java` | Disposable profile and explicit opt-in wiring; no default cursor/body policy. |
| `backend/src/test/resources/db/groups-candidate/group-text.sql` | Forward disposable schema after `membership-periods.sql`; existing shared conversation identity, GROUP stream, sender/period/account FK, unique operation/sequence and immutable message rows. |
| `backend/src/main/java/com/nexa/chat/backend/messaging/DirectWebSocketGateway.java` | Existing transport extension for opt-in GROUP subscription, ACK and independently authorized LIVE. |
| `GroupCandidateOperationsPostgresTest` | Real Auth/JWT/PostgreSQL evidence: concurrency/replay, conflict, history/period/cursor/account-epoch isolation, C isolation, revocation, bounded lock timeout, NUL rejection, authority/storage failure and legacy fail-closed migration. |
| `GroupWssCandidatePostgresTest` | Real TLS WSS evidence: ACK/LIVE, replay, reconnect, outsider isolation, subscription/send lock order, retirement at enqueue/dispatch, sender logout after commit, bounded queue overflow. |

Apply disposable schemas in this order: unchanged Flyway V1 and existing DIRECT test foundation; existing Auth and RelationshipAuthority candidates; `membership-periods.sql`; then `group-text.sql`. These are not allocated production Flyway migrations. Never apply them to shared or production data. Existing periods have no fabricated first-visible sequence and fail closed until an owner-approved bootstrap migration exists.

Required test-host activation is the `direct-disposable-test` profile plus `nexa.groups.membership-period-candidate.enabled=true` and `nexa.messaging.group-candidate.enabled=true`. Explicitly supply `nexa.messaging.group-candidate.cursor-key` (Base64 AES-256 key), `cursor-ttl-seconds`, `max-body-bytes`, and `lock-timeout-ms` (capped at 8000 ms). The test suite generates ephemeral keys and chooses fixture limits; those values do not approve production policy. WSS additionally requires the existing DIRECT WSS/REST/Auth/Relationship candidate switches and `nexa.messaging.group-wss-candidate.enabled=true`. All new GROUP behavior stays off by default.

For a disposable smoke procedure, create a fresh owner/member group after the candidate schemas are installed and authenticate both accounts through the existing Auth host. Open each existing TLS `/realtime` connection with its current bearer and retain `connection.ready.connectionGeneration`. Subscribe the member with the same bearer and generation using the existing `/realtime/subscriptions` API. Send the proposed `group.message.send` TEXT frame. Correlate the ACK and LIVE `messageId` and decimal `serverSequence` with the queries below. Retry the same operation UUID/body: expect the same ACK identity and no additional LIVE/sequence. Retire the membership only using a trusted fixture under the conversation lock, then prove no new subscription, history or queued dispatch survives the old period.

```sql
SELECT id, conversation_id, sender_id, sender_period_id, client_message_id,
       server_sequence, created_at
FROM group_candidate_text_messages
WHERE conversation_id = '<group-uuid>'
ORDER BY server_sequence;

SELECT conversation_id, last_sequence
FROM group_candidate_streams
WHERE conversation_id = '<group-uuid>';

SELECT id, conversation_id, user_id, revision, visibility_revision,
       first_visible_sequence, started_at, ended_at, end_reason
FROM group_candidate_membership_periods
WHERE conversation_id = '<group-uuid>' AND user_id = '<account-uuid>'
ORDER BY revision;
```

| Action | Authorized actor | Current transition | History boundary | WSS effect |
| --- | --- | --- | --- | --- |
| Invite | Current OWNER, current RelationshipAuthority eligibility | Separate PENDING invitation | None before acceptance | No subscription admission |
| Accept/reject | Verified eligible invitee | Accept MEMBER/ACTIVE; reject no membership | New period captures next committed sequence | New subscription required |
| MEMBER leaves | Policy not closed for endpoint | Trusted fixture can retire ACTIVE to LEFT | Current period ends | Old enqueue/dispatch denied |
| OWNER removes MEMBER | Policy not closed for endpoint | Trusted fixture can retire ACTIVE to REMOVED | Current period ends | Old enqueue/dispatch denied |
| OWNER leaves/removes OWNER/transfer/disband | BLOCKED; no new endpoint | No implicit transition/succession | No invented retention boundary | No invented transport action |
| Rejoin | Existing explicit invitation + acceptance candidate | Fresh period UUID/revision; stable membership row | Starts at fresh sequence frontier | Old cursor/subscription/key cannot regain rights |
| Concurrent retirement/send | Trusted mutations follow shared conversation lock | Lock order chooses commit order | Retired sender never commits afterward | Reauthorization drops stale delivery |
| Concurrent accept/remove | Public removal endpoint not implemented | Candidate schema and existing invitation path only | Must review authorized mutation before acceptance | No claim of full lifecycle acceptance |

TV1 next action: close MEMBER leave/removal, OWNER lifecycle and existing-history bootstrap policy. TV2 next action: review the executable subscription/event/REST response proposal against combined Android transport and approve media attachment representation. Exact report status and test counts must follow the captured new candidate evidence; historical 278-pass evidence is not this candidate's result.
