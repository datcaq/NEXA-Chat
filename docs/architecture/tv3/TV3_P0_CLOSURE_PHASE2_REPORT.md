# P0 closure Phase 2

Baseline `306a56c109c1b18b1fc8289a4cd39bc203184f2d` matched the fetched integration tip. The tested historical backend commit `8c17f2eec987232074d50b47177c6c6c7dfec9ef` is an ancestor. TV1 GROUP host `3dda558c325b223ae8274ec56f9f2c831ab62d15` includes the TV2 GROUP client `ecd4f414ecc6e100fad34e6af35945f28ab19054`. The integration merge `6a5c4e7059aa7b012f98660c973f936af7656765` imports those owner sources with an identical backend tree to the resolver test commit.

## GROUP resolver and WSS

`GET /api/v1/groups/{group}/membership-authority` uses the same candidate profile and flags as GROUP history. It authenticates the caller and captures the active membership under the existing conversation and session fences, with a no-store response. Fields are `conversationId`, `accountId`, `membershipPeriodId`, decimal-string `eligibilityEpoch`, decimal-string `visibilityRevision` and nullable decimal-string `firstVisibleSequence`. The period changes on rejoin. A null cutoff means history authority has not been established. The response is a snapshot. Each subsequent operation verifies authority again. Retired and unrelated callers receive concealed 404. The HTTP/TLS WSS rejoin regression covers both cases and verifies the new cutoff after acceptance.

Android commit `43e79f5` adds the v2 serializer to the canonical TV2 codec. It takes a period, connection generation and subscription ID and preserves the existing operation UUID and body. Direct JUnit execution of the codec suite passed all 7 tests. The host still uses the existing fail-closed resolver placeholder. Real app transport registration, default selection of v2, foreground/reconnect resolution and retirement events remain integration work. Mandatory v2 enforcement awaits explicit owner approval. [Wire contract](TV3_FINAL_P0_API_CONTRACT.md)

| Workstream | Phase 2 result | Remaining release condition |
| --- | --- | --- |
| GROUP resolver | Backend candidate endpoint tested | Connect authenticated endpoint and history/subscription transport to actual Android resolver |
| WSS period v2 | Backend admission and Android serializer implemented | Wire serializer into live connection and subscription lifecycle, then record owner approval |
| Revocation | Existing dispatch checks and idle sweep | Versioned retirement, Android observation, measured timing and cache/cursor invalidation |
| Media settlement | Existing DIRECT transfer | Atomic linked message, ordered replay and authorized shared projection |
| Profile and avatar | Existing profile read and local Android draft | Versioned mutation, durable upload and server/Android verification |
| Block and privacy | Existing internal authority and discovery | Authenticated public mutations and settings integration |
| Shared HTTPS/WSS | Disposable backend verification | Shared trusted origin and A/B devices with independent sessions |

ADB listed no attached devices. Initial Gradle run lacked an SDK configuration. With the installed SDK supplied explicitly, offline lint resolution failed for three uncached AndroidX desktop dependencies. Online dependency resolution recovered. Debug lint then reported 60 errors and 44 warnings. The errors comprise 58 missing translations, one network security configuration finding and one API-level mismatch. Gradle produced an unsigned release APK while continuing past the separate debug lint task. Signed release and device acceptance remain unverified.

## Verified artifacts

- Backend source 82a5aaa02a01fa5f6241a373557994e870dd0ba8; JAR SHA-256 a822eb6a6e75de02c0844a381d5ec7040a020ac79a37f376fa8a6ef871e0bafa. PostgreSQL 16.16. DIRECT loopback HTTPS/WSS smoke and Compose cleanup exited 0.
- Android source 43e79f573c1a0be1d71a4d93afa5756348e7d603; 492 unit tests passed with no failures, errors or skips. Debug APK SHA-256 d9ca07166e6963aee7e76cc945f09c70b1907b42b349fda860c428110ec84ed2.
- Unsigned release APK app-release-unsigned.apk SHA-256 4b7ace942727a43aaca42e1ae5b7cb6b7196b627868cc6ad29438162ea8911c6. Combined lint/release Gradle exit 1.
- Backend logs and Surefire XML are under test-artifacts/tv3-p0-closure-phase2-01/. DIRECT staging evidence is under test-artifacts/tv3-p0-closure-phase2-mounted/. Android XML, APK and lint/release log are under test-artifacts/tv3-p0-closure-phase2-android/.
- [Backend source manifest](TV3_CLOSURE_PHASE2_SOURCE.sha256) · [Backend evidence manifest](TV3_CLOSURE_PHASE2_EVIDENCE.sha256) · [Android evidence manifest](TV3_CLOSURE_PHASE2_ANDROID.sha256).

- GroupWss — 17 PASS, 0 FAIL, 0 ERROR, 0 SKIPPED, exit 0.
- Verify — 325 PASS, 0 FAIL, 0 ERROR, 0 SKIPPED, exit 0.
