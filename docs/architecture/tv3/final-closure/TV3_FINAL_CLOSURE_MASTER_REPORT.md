# NEXA-Chat · TV3 final P0 acceptance

**PARTIAL.** Backend evidence is available for independent review. An approved reachable private network, physical clients and owner acceptance are still missing. No P0 or production release approval.

## Pin the correct revision

Repository datcaq/NEXA-Chat. Publication branch integration/tv3-final-p0-acceptance. At intake the local and remote integration/tv3-backend-final-closure matched aab0f128162fba98c501f12069c22b17ac8a32b5. Three pre-existing untracked Day 7 notes were left outside the commits. No Android, migration or production implementation changes.

|Purpose|Revision|
|---|---|
|Approved executable|1ee61f3664b5e3b455eeeeab22171dc565b28b05|
|User API and published handoff|884ac9b00bff99b6b944dd4fd6dbaffca8e32b63 and 0ceb674fc8f1bff599b396492c966349858baf9f|
|GROUP authority and H06 observer|f9233050a83f43d72bfa310e431da6d5b3cb25ae|
|MEDIA settlement|45a03142d66691790846951926db1c6cdd49b0b0|
|DIRECT durable revocation|b06edcb0a831a1facfddd5d235ffb1d27a47e976|
|Final test source|c5a6de7d3f801fa80485de47f71ed4326bec4f04|
|Test source parent|84942505111582cef164ca57072f590530e32769|
|Test source Git tree|ae8adfaa85e0f2f4e07439b6e700c6f3d9d66776|
|TV1 hardening|47e44f9772de306573f82918c616ce7b1226d0f6|
|TV2 BLOCK-01|8b2a9b3e7e60122d6a253d8577185b92379b6500|
|TV2 GROUP and MEDIA|73194967791c88e806dd19995a579d824605000f|
|PR 41 Draft|b794aa08dfe36c992af70963897b2f3e02cbea21|

TV1 and TV2 candidates matched their fetched branch tips and fork from the TV3 line at 3dda558c325b223ae8274ec56f9f2c831ab62d15. They were inspected without importing their code. The approved executable is an ancestor of the baseline. All successor backend changes are under src/test. The main source subtree is fa6c855561f799aef545c0ebb754347232c9261f. Verify the evidence commit with `git log -1 --format="%H %P %T" -- docs/architecture/tv3/final-closure` and compare with `git ls-remote origin refs/heads/integration/tv3-final-p0-acceptance`.

## New evidence

- Two actual JVMs share a PostgreSQL 16.16 disposable database. The remote HTTPS writer retires a membership. A TLS WebSocket observer validates the exact subscription and period, foreground denial and reconnect behavior. The new voluntary leave case pauses LIVE before dispatch, commits LEFT and proves that the protected frame is discarded.
- [G14](TV3_GROUP_FIRST_DELIVERY_CONTRACT.md), [H06](TV3_H06_REVOCATION_CONTRACT.md) and [MEDIA](TV3_MEDIA_FINAL_CONTRACT.md) specify the TV2 candidate boundary. [TV1 review](TV3_USER_API_FINAL_SECURITY_REVIEW.md) covers identity, privacy, profile, avatar and block. No new Android wire fields. R08 remains default deny.
- [Test matrix](TV3_FINAL_TEST_MATRIX.md), [source hashes](TV3_SOURCE_MANIFEST.sha256) and [evidence hashes](TV3_EVIDENCE_MANIFEST.sha256) separate focused tests from full verification. The staging JAR remains the archived approved binary. No substitution from the new test build.
- [Runtime](TV3_STAGING_RUNTIME_HANDOFF.md), [runbook](TV3_DEPLOYMENT_RUNBOOK.md) and [blockers](TV3_BLOCKER_REGISTER.md) distinguish internal HTTPS/WSS and actual device acceptance.
