# User API test matrix

Source 884ac9b00bff99b6b944dd4fd6dbaffca8e32b63. Totals are suite executions. Do not add focused counts to Verify. ContactsHttpPostgresTest inherits combined tests.

| Suite | Tests | Failures | Errors | Skipped | Exit |
|---|---:|---:|---:|---:|---:|
| UserApi | 13 | 0 | 0 | 0 | 0 |
| Verify | 347 | 0 | 0 | 0 | 0 |

## Focused coverage

All rows below are part of UserApi, exit 0. Each test passed without failure, error or skip.

| Cases | Count | Witness |
|---|---:|---|
| userProfilePatch, userProfileRace | 2 | Unicode and field limits, missing version, null versus omitted, owner isolation and simultaneous same-version requests |
| userProfileAvatar | 1 | Byte cap, oversized width, corrupt CRC, wrong type, decode, owner isolation, replacement, injected CHECK failure rollback and reload using a new Spring application context |
| userBlockDirectional | 1 | Self and malformed peer, hidden stranger, own-only status, both directions, duplicate PUT/DELETE, denied OPEN/HISTORY and retry, retired grant, preserved message and GROUP role |
| userPrivacySettings, userPrivacyRace, userPrivacyOptOutSerializesWithSearch | 3 | Settings defaults, malformed input, conflict, visibility and block precedence, opt-out holding off search |
| userRaceBlockBeforeRestAndWss | 1 | Block, REST and socket SEND wait behind the same pair lock. No sequence allocation |
| userHttpLogout | 1 | Expired tokens and revoked sessions across subresources |
| userWssBlockQueuedDelivery | 1 | Two sessions, committed ACK, blocked LIVE, freed subscription capacity, denied reconnect |
| userMediaBlockWhileStaging, mediaActualHttpTransferStopsOnLogoutBlockRetirementAndAuthorityFailure | 2 | Verified JWT service upload paused during staging and actual HTTP download revocation at chunk boundary |
| userDirectoryOptOut | 1 | Hidden search and filtered friend page, no total or lost friendship |

Combined setup asserts PostgreSQL 16.16, two Flyway migrations and zero changes on second migration. Existing false backfill and true opt-in preservation checked. The Day7 harness applies the same SQL directly.

## Sanitized focused correlation


~~~text
Privacy fence holder=61 patch=63 search=64
User WSS 2026-12-14T16:45:55.838471100Z session=A1 peer=B1 conversation=AB message="fd8b198a-7d24-4494-b903-5cec262889d7" request=ef7a6d03-b371-49ab-b23a-50fd75150fef
User WSS error requestId="6550dfe9-a3fe-4e7b-a35f-ef24e86fd839"
User WSS 2026-12-14T16:45:56.010390900Z A/B conversation=AB sub="648d0e87-62ef-41fb-9b2a-da922e95b7c5" xid=816 committed=1 sync.error NOT_FOUND
Relationship C5 DIRECT pair waiters=1
Relationship C5 DIRECT pair waiters=3
~~~

## Verify XML

| Class | Passed |
|---|---:|
| AccessTokensTest | 5 |
| AccountPasswordCheckTest | 5 |
| AuthRestContractTest | 8 |
| AuthRestUnavailableTest | 1 |
| PasswordVerificationTest | 5 |
| PostgresAuthCandidateTest | 13 |
| SessionLifecycleTest | 6 |
| GroupPostgresTest | 20 |
| GroupResourceJwtTest | 10 |
| GroupServiceTest | 12 |
| LocalMediaStagingTest | 8 |
| CombinedPersistentBackendPostgresTest | 39 |
| ContactsHttpPostgresTest | 41 |
| Day7FullE2ePostgresTest | 19 |
| Day8FeatureFlagTest | 2 |
| DirectAttachmentFingerprintProposalTest | 1 |
| DirectMediaMaintenancePostgresTest | 8 |
| DirectMessagingControllerTest | 8 |
| DirectPostgresTest | 21 |
| DirectRealtimeHostConfigurationTest | 3 |
| DirectResponseAdmissionPostgresTest | 9 |
| DirectRestCursorTest | 5 |
| DirectRestOperationsPostgresTest | 18 |
| DirectRestRegistrationTest | 2 |
| GroupCandidateOperationsPostgresTest | 12 |
| GroupWssCandidatePostgresTest | 17 |
| P0CandidateFeatureFlagTest | 4 |
| PersistentDirectRestOperationsPostgresTest | 7 |
| PostgresRelationshipCandidateTest | 31 |
| RelationshipAuthorityPostgresTest | 1 |
| RelationshipAuthorityTest | 2 |
| RelationshipPrivacyTest | 4 |
