# TV3 backend closure

**PARTIAL. Ready for owner review on disposable infrastructure.** Branch integration/tv3-backend-final-closure. Base 0ceb674fc8f1bff599b396492c966349858baf9f. Executable source 1ee61f3664b5e3b455eeeeab22171dc565b28b05. Documentation commits do not change the backend tree. No production activation, shared migration, Android changes or main merge.

Java 21, Maven 3.9.16, PostgreSQL 16.16. [Matrix](TV3_FINAL_P0_TEST_MATRIX.md) reports 354 passed, 0 failed, 0 errors, 0 skipped, exit 0. Original tested JAR SHA-256 `7bd031d11fcb18cee2ba1d474c00f04e60f133c1f36dff056b5fe5fca3453db9`. This identifies the archived binary, not a promise of bit-identical rebuilds.

## Reproduce

Use a clean checkout at the executable revision with Docker Desktop, PowerShell 7, JDK 21, Python, Maven and an offline dependency cache. Both postgres:16-alpine and postgres:16.16-alpine must resolve to PostgreSQL 16.16. Use a new evidence directory. The runner provisions temporary TLS, credentials, isolated databases and Testcontainers. It runs mvn.cmd -o -B -f backend/pom.xml clean verify for Verify.

```powershell
$env:JAVA_HOME='C:/Program Files/Java/jdk-21'
$mv=(Get-Command mvn.cmd).Source
$root=Join-Path $env:TEMP 'nexa-review'
New-Item -ItemType Directory -Force -Path $root | Out-Null
./backend/scripts/run-tv3-final-p0.ps1 -Checkout (Get-Location).Path -ExpectedHead 1ee61f3664b5e3b455eeeeab22171dc565b28b05 -Suite UserApi,GroupWss,Settlement,MultiNode,Verify -Maven $mv -EvidenceRoot $root -RunName ('review-'+[guid]::NewGuid().ToString('N'))
```

Raw run D:/01_PROJECTS/Nexa-Chat/test-artifacts/tv3-user-closure-final03. Validate [source](backend-final-closure/TV3_FINAL_P0_SOURCE.sha256) against the extracted backend archive and [evidence](backend-final-closure/TV3_FINAL_P0_EVIDENCE.sha256) against the run root. Check candidate-jar.sha256 separately under that root. Original JAR at tested-source/backend/target/backend-0.1.0.jar. Logs, XML and binaries remain local. Independent runs generate new timestamps and fixture IDs.

## Owner decisions and runtime boundaries

- TV1 review [profile and avatar](TV3_PROFILE_PATCH_FINAL_HANDOFF.md) against the Android client. Confirm optimistic conflict handling and private avatar retrieval.
- TV2 verify [block](TV3_BLOCK_UNBLOCK_FINAL_HANDOFF.md), [privacy](TV3_PRIVACY_FINAL_HANDOFF.md), [GROUP authority](TV3_GROUP_AUTHORITY_FINAL_CONTRACT.md) and [WSS retirement](TV3_GROUP_WSS_REVOCATION_FINAL_CONTRACT.md). PR 41 remains Draft. GROUP v2 and retirement observation need Android acceptance.
- TV2 decide [MEDIA](TV3_MEDIA_ATTACHMENT_SETTLEMENT_FINAL.md) request shape, attachment-only semantics, ordered fingerprint and ACK/HISTORY/LIVE projection. Only DIRECT REST input is implemented for MEDIA. Android and WSS attachment input are not accepted.
- TV3 and host owner resolve [staging](TV3_SHARED_STAGING_DEPLOYMENT_REPORT.md). No combined device claim.

V1 unchanged. V3/V4 candidate history upgrades to V5/V6 and validates with zero pending on repeat. V5 and V6 remain separate opt-in locations. Do not install on shared databases. The V6 trigger increments a conversation epoch in the block transaction. With nexa.messaging.direct-epochs.enabled, registration captures the epoch under the existing fence. Polling every second compares each live binding against PostgreSQL. Enqueue and delivery independently check the epoch under current admission. Deletion of a block cannot rewind it. A stale poll cannot invalidate a replacement subscription ID. Temporary read failures fail closed. Local precommit invalidation remains conservative. Polling cost scales with live bindings and has not been load-tested.

## Published implementation history

### 727a0eb7a1b1405c39b3ef0c54214501fffb473f

Parent 0ceb674fc8f1bff599b396492c966349858baf9f. Tree 4e9d69b33370257b07854e8d517aa2dafd59ab7e.

- `docs/architecture/tv3/TV3_PROFILE_PATCH_FINAL_HANDOFF.md`

### 4f3670cccc00b0784c60bba83c243d3a95da9d2a

Parent 727a0eb7a1b1405c39b3ef0c54214501fffb473f. Tree 4c110a91a1373774438b1ede5463d902871439be.

- `docs/architecture/tv3/TV3_BLOCK_UNBLOCK_FINAL_HANDOFF.md`
- `docs/architecture/tv3/TV3_PRIVACY_FINAL_HANDOFF.md`

### f9233050a83f43d72bfa310e431da6d5b3cb25ae

Parent 4f3670cccc00b0784c60bba83c243d3a95da9d2a. Tree 02f9dcbcbede23af6cc23af1cdf6d83643ea9117.

- `backend/src/main/java/com/nexa/chat/backend/groups/GroupCandidateOperations.java`
- `backend/src/main/java/com/nexa/chat/backend/groups/GroupHistoryCandidateController.java`
- `backend/src/main/java/com/nexa/chat/backend/messaging/DirectWebSocketGateway.java`
- `backend/src/test/java/com/nexa/chat/backend/messaging/GroupWssCandidatePostgresTest.java`
- `docs/architecture/tv3/TV3_GROUP_AUTHORITY_FINAL_CONTRACT.md`
- `docs/architecture/tv3/TV3_GROUP_WSS_REVOCATION_FINAL_CONTRACT.md`

### 45a03142d66691790846951926db1c6cdd49b0b0

Parent f9233050a83f43d72bfa310e431da6d5b3cb25ae. Tree 750747e9f70afe879413e0a741cf6e3665d19b7f.

- `backend/scripts/run-tv3-final-p0.ps1`
- `backend/src/main/java/com/nexa/chat/backend/messaging/DirectMessageStore.java`
- `backend/src/main/java/com/nexa/chat/backend/messaging/DirectMessagingController.java`
- `backend/src/main/java/com/nexa/chat/backend/messaging/DirectMessagingService.java`
- `backend/src/main/java/com/nexa/chat/backend/messaging/DirectRealtimeRecipientAdmission.java`
- `backend/src/main/java/com/nexa/chat/backend/messaging/DirectRestContracts.java`
- `backend/src/main/java/com/nexa/chat/backend/messaging/DirectRestOperations.java`
- `backend/src/main/java/com/nexa/chat/backend/messaging/DirectWebSocketGateway.java`
- `backend/src/main/java/com/nexa/chat/backend/messaging/MediaSettlement.java`
- `backend/src/main/java/com/nexa/chat/backend/messaging/PersistentDirectRestPolicy.java`
- `backend/src/main/java/com/nexa/chat/backend/privacy/AtomicOriginalDisclosure.java`
- `backend/src/main/java/com/nexa/chat/backend/privacy/PostgresDirectAdmission.java`
- `backend/src/main/resources/media-settlement-candidate/V5__direct_media_projection.sql`
- `backend/src/test/java/com/nexa/chat/backend/messaging/CombinedPersistentBackendPostgresTest.java`
- `docs/architecture/tv3/TV3_MEDIA_ATTACHMENT_SETTLEMENT_FINAL.md`

### b06edcb0a831a1facfddd5d235ffb1d27a47e976

Parent 45a03142d66691790846951926db1c6cdd49b0b0. Tree bdf22670d8e2514258028749ac6bad822dd9c40f.

- `backend/scripts/run-tv3-final-p0.ps1`
- `backend/src/main/java/com/nexa/chat/backend/messaging/DirectWebSocketGateway.java`
- `backend/src/main/resources/revocation-candidate/V6__direct_epoch.sql`
- `backend/src/test/java/com/nexa/chat/backend/messaging/CombinedPersistentBackendPostgresTest.java`

### 1ee61f3664b5e3b455eeeeab22171dc565b28b05

Parent b06edcb0a831a1facfddd5d235ffb1d27a47e976. Tree 214771bc6635d56c1065b39af89560c17f69891a.

- `backend/src/test/java/com/nexa/chat/backend/messaging/CombinedPersistentBackendPostgresTest.java`
- `backend/src/test/java/com/nexa/chat/backend/messaging/DirectAttachmentFingerprintProposalTest.java`
- `backend/staging/compose.closure.yaml`
