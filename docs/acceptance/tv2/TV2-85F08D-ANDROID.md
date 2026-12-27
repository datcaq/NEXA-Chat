# TV2 Android acceptance for TV3 85f08db5

This commit extends 7d295b0f8b1620c60c94e7f966f8638ea21329b7, whose parent is TV1 Submission Freeze 3f336e5b7e775e9315b9dc39f4ce11fbb475a490. It supersedes the three-capability limit in TV2-C63EBD-PREMIUM.md for this candidate only. TV1 can fast-forward either baseline to the published tip. For a newer target, inspect git merge-tree --write-tree HEAD FETCH_HEAD before a controlled integration. Keep TV1's receipt hooks and the combined executable test.

## Runtime and provenance

[Portable release](https://github.com/datcaq/NEXA-Chat/releases/tag/tv3-scoped-serving-85f08db59b)

- Published 85f08db59bb24cae3a62186be7fa65e667b342d2 and tested 59cbbe6e6dc701bef44cf3f391d5533f0e40d4cd have the same backend tree ee2975f2bb626f8991788252bb4307ceed1cce25.
- ZIP tv3-serving-59cbbe6e.zip SHA-256 ee3835b50eea65ec44a645f451decdc93563b200967f2ac9237dcc1f6328ee51. All 70 entries in SHA256SUMS matched.
- JAR nexa-tv3-v4.jar SHA-256 09a4f2c5483e18742ea3b17a23f6e62fcf44ac8ca1f7a107833b1aefceb8e3eb verified from the ZIP and inside app, replica and legacy including after replica restart.
- Host used launch.ps1 -Premium with a fresh private directory. Generated compose subnets 10.239.218.x overlapped, so only those generated subnets were moved to 10.239.233.x before compose up. One PostgreSQL 16.16 database per run. Two successive stacks, never communicating across stacks. Host provisioning verified three logins. Host probes and TV3 vectors do not count toward device results.
- Android API 37 AVD, independent A/B authenticated clients and outsider C in one instrumentation process. Debug trusts only the generated disposable CA. Verified loopback IP SAN over adb reverse on ports 36443 through 36445. One /realtime socket per active client. PremiumWireTrial and StageDisposableLab both false.

## Android executable observations

| Capability | PASS evidence |
| --- | --- |
| premium-wss.v1 | 101 with exact nexa.premium.v1 offer and echo, authenticated subscription, generation and scope checks, DIRECT and GROUP resubscribe, REST reconciliation |
| read-receipt.v1 | Explicit recipient ACK, stable duplicate, sender GET and scoped HISTORY agreed before and after reconnect and replica restart. UNKNOWN, DELIVERED, SEEN, read before delivery, logout 401, block retirement and concealed 404 |
| reaction.v1 | Six emoji, change/remove, replay and 409. DIRECT_VISIBLE counts changed at equal actor revision after SUMMARY_CHANGED. GROUP SELF_ONLY, C denied, stale binding cleared |
| reply.v1 | Visible target from scoped history, exact replyToMessageId in SEND, ACK, timeline.live and HISTORY. Replay, different target 409, hidden and cross-room target 404 |
| group-media.v1 | SHA-256, MIME, size, operation cancellation, 12 pending quota then 429 STORAGE_BUDGET, 503 and 404 rollback, successful eight-file ordered retry, replay and reorder 409. Metadata then verified download of all eight. Retirement after consuming 65536 bytes discarded remaining data. Subsequent metadata and stream 404, stale period still denied after rejoin |
| voice.v1 | Synthetic silent mono PCM_S16LE 16000 Hz WAV, cancellation and rejected SEND, successful replay, protected metadata and audio, verified digest, AudioTrack playback head advanced on DIRECT and GROUP. No microphone used |
| location.v1 | One-use preview consent, invalid coordinates and false consent rejected, scoped detail, outsider and stale scope denied. No coordinates from LIVE |
| canonical-timeline.v1 | Server-assigned messageId and serverSequence, type, UTC instant and reply correlation verified across scoped POST, metadata LIVE and HISTORY. No client sequence generation, timestamp sorting or history migration |

Legacy discovery was authenticated on 36443 with all eight disabled. The final ordinary DIRECT WSS runs saw message.live in 769 / 775 ms from 36444 to 36445 and 165 / 773 ms in reverse, before / after reconnect. Concurrent writes, exact retry, stale subscription rejection and one canonical history row passed. GROUP G14 first LIVE matched after rejoin. H06 leave and remove retired in 320 and 1936 ms, unrelated subscription remained active.

## Reproduction and boundaries

Follow the private group-input and runner procedure in TV2-C63EBD-PREMIUM.md with the new digest and generated CA. Run setup with the documented A inviting B, then direct to establish at least two visible rows. Run tv2Mode=typed with tv2CrossNode=true and tv2Direct=false. Use premium for reaction and negotiation, group for G14/H06, reverse for reverse DIRECT and receipts last because it blocks the pair. Restart replica only at the receipt marker, verify health, mounts and CA before signaling resume.

The optional tv2Rollback=true scenario requires an isolated fault fixture. Adapt TV3 runtime/public_settlement.py to candidate_group_upload. A temporary BEFORE UPDATE OF message_id trigger restricted to ordinal 1 and the synthetic second PDF checksum raises SQLSTATE 23514 only on the first sequence increment. The nontransactional witness recorded 3 calls across forced 503, a missing eighth ID 404 and successful retry. Trigger, function and sequence were removed. Zero unlinked uploads remained. No production schema, Flyway, expiry or future_creation rule changed.

Initial checks exposed an origin mismatch for C, an exception ordering issue after retirement and a fault fixture firing during the wrong assertion. Corrected and reran. An extra B inviting A setup returned 404. No workaround or alternate grant was used. The approved A inviting B path passed on a fresh stack. The earlier historical DIRECT media 404 remains separate and unresolved.

ServingMessages and ServingPremium are debug-only transport bindings exercised from Android instrumentation. Only capability parsing changed in main sources. The host supplies an authorized current subscription and serializes operations. Recreate the binding after reconnect. The projection indexes a scoped history window of up to 100 rows. No ambiguous historical data is migrated. TV1 retains all visual integration and release controls. This report does not certify the Final APK UI, real microphone capture, audible output, or separate physical devices.

Focused JVM 92 passed, zero skipped or failed. Additional AVD close, lifecycle and viewport tests 11 passed, zero ignored or failed. Debug APK, instrumentation APK and release Java compilation passed. The six final device scenarios were typed with rollback, DIRECT forward, DIRECT reverse, GROUP, premium and receipts. Each used real HTTP and WSS on the same final stack.
