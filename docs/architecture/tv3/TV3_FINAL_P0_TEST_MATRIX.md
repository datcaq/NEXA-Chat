# Backend test matrix

Source `1ee61f3664b5e3b455eeeeab22171dc565b28b05`. Java 21, Maven 3.9.16 and disposable PostgreSQL 16.16. Maven clean verify exit 0. Counts include inherited tests in distinct contexts. Focused runs overlap Verify.

|Suite|Pass|Fail|Error|Skipped|
|---|---:|---:|---:|---:|
|AccessTokensTest|5|0|0|0|
|AccountPasswordCheckTest|5|0|0|0|
|AuthRestContractTest|8|0|0|0|
|AuthRestUnavailableTest|1|0|0|0|
|PasswordVerificationTest|5|0|0|0|
|PostgresAuthCandidateTest|13|0|0|0|
|SessionLifecycleTest|6|0|0|0|
|GroupPostgresTest|20|0|0|0|
|GroupResourceJwtTest|10|0|0|0|
|GroupServiceTest|12|0|0|0|
|LocalMediaStagingTest|8|0|0|0|
|CombinedPersistentBackendPostgresTest|42|0|0|0|
|ContactsHttpPostgresTest|44|0|0|0|
|Day7FullE2ePostgresTest|19|0|0|0|
|Day8FeatureFlagTest|2|0|0|0|
|DirectAttachmentFingerprintProposalTest|1|0|0|0|
|DirectMediaMaintenancePostgresTest|8|0|0|0|
|DirectMessagingControllerTest|8|0|0|0|
|DirectPostgresTest|21|0|0|0|
|DirectRealtimeHostConfigurationTest|3|0|0|0|
|DirectResponseAdmissionPostgresTest|9|0|0|0|
|DirectRestCursorTest|5|0|0|0|
|DirectRestOperationsPostgresTest|18|0|0|0|
|DirectRestRegistrationTest|2|0|0|0|
|GroupCandidateOperationsPostgresTest|12|0|0|0|
|GroupWssCandidatePostgresTest|18|0|0|0|
|P0CandidateFeatureFlagTest|4|0|0|0|
|PersistentDirectRestOperationsPostgresTest|7|0|0|0|
|PostgresRelationshipCandidateTest|31|0|0|0|
|RelationshipAuthorityPostgresTest|1|0|0|0|
|RelationshipAuthorityTest|2|0|0|0|
|RelationshipPrivacyTest|4|0|0|0|
|Total|354|0|0|0|

## Focused evidence

All rows have exit 0 and zero failures, errors and skips. Runs under D:/01_PROJECTS/Nexa-Chat/test-artifacts/ use prefix tv3-user-. Each directory retains suite.command, suite.exit, suite.log, suite-xml, test-totals.csv, runtime-versions.txt and checksums. Match suite names with exact capitalization. Staged runs record the parent as Head. Source bytes were checked separately against git archive.

|Run suffix|Suite|Pass|Matching source|
|---|---|---:|---|
|final01|UserApi|13|884ac9b|
|closure-g01|GroupWss|18|f923305|
|closure-m05|Settlement|3|45a0314|
|closure-n01|MultiNode|1|b06edcb|
|closure-final01|Verify|354|b06edcb|
|closure-n02|MultiNode and Settlement|1 + 3|tree 91435c25130348eea73366f4f3d1f95b9f5ffb22, differs from final backend only by the overlay|
|closure-final03|Verify|354|1ee61f3664b5e3b455eeeeab22171dc565b28b05|

Early runs closure-m01 through m04 exposed post-commit denial and missing metadata. The storage read in AtomicOriginalDisclosure now restores MEDIA. closure-final02 exited before Maven when Docker was unavailable. No failed attempt counted as passing.

MultiNode launches a second JVM with the same disposable database and issuer. It verifies committed MEDIA history and replay from a newly started process, changed digest conflict, remote block twice then unblock, one durable epoch, exact observed subscription retirement and capacity for another conversation. The parent continues running. There is no rolling-cluster or machine-failure acceptance. See Verify.log lines containing Remote block writer. Settlement covers ordered projection, ownership, conflict, expiry, forced linkage failure, concurrent claims and published hash vectors. Media cleanup and tombstone tests operate independently. Device A/B and shared TLS tests remain blocked.
