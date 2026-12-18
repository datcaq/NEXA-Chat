# Premium V3 backend baseline

Verified remote pins on 2026-12-18 for datcaq/NEXA-Chat.

|Owner|Commit|Evidence|
|---|---|---|
|TV1 codex/tv1-premium-v3-messaging-experience|c522c321652fbff8f689c586b403875ef0f34ea5|tree e7bf570c4f279c34472880863388fd3155f574ba|
|TV2 codex/tv2-group-send-status|7a714553a53f3a55f04e2781dd05f95466f4a379|ancestor of TV1|
|TV3 codex/tv3-final-backend-hardening|300b831873e8e2fa1fcc731e8642a19b253f304b|historical Verify 358, local artifact SHA-256 843ea1af4bd0cbd1f2ae00be795eb778e6cdd9f4f051938e58028bfa5a0a0388|

TV1 and TV3 merge base 3dda558c325b223ae8274ec56f9f2c831ab62d15. Kept the backend line with PNG validation. No Android import. TV1-Premium-V3-Handoff.zip SHA-256 09d2a14ac6b3cb51834cfb7948d10492421a141f2df95a6935b6c71faa675990. All 21 package hashes matched. All 22 source hashes matched Git blobs. Archive-Results describes a separate precommit device run, including a failed case. The archive's APK and jvm.zip were not in the handoff.

## Existing execution paths

- DirectMessagingController → DirectRestContracts → DirectRestOperations → DirectMessagingService / DirectMessageStore. DirectResponseAdmission runs after storage. R1 DirectRestCursor seals session and page scope with expiry. DirectRestErrors retains code, message, requestId, details and retryAfterSeconds.
- GroupSendCandidateController and GroupCandidateOperations enforce current period, first visible sequence and signed history. GroupLifecycleService serializes leave, removal and transfer. DirectWebSocketGateway multiplexes subscriptions and observes retirement.
- DirectMediaController → DirectMediaR1 → LocalMediaStaging and MediaSettlement. JPEG/PNG 8 MiB, PDF 16 MiB, MP4 32 MiB. Preserve ordered IDs, checksums, expiry and authenticated downloads. No GROUP fallback.
- AuthRestService and UserApi own profile, private avatar, privacy and blocks. PostgresRelationshipReader, FencedRelationshipAuthority and PostgresHistoryVisibility provide current policy, actor-specific revisions and intervals. Preserve session checks and R08 deny.

No V3 runtime registration. See [decisions](TV3_V3_CONTRACT_DECISIONS.md).
