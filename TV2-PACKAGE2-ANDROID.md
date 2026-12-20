# Package 2 Android handoff

Parent 6767724cca850ef8b13fe637f0f88810e8994d20. TV1 6856ef63152d68c8bbcfcedfa0391a82e8eb8d0d already contains the parent. Keep this work on development branches. It adds no release WebRTC dependency, public call codec, socket, activity, Room migration or feature switch.

## Measured results

- Full JVM 870 passed, zero failed, zero skipped. Debug app and test APK assembly and release Java compilation passed. Existing io.github.webrtc-sdk:android:150.7871.10, compile/target SDK 37, min SDK 26, Java 11. No new library.
- Focused connected instrumentation 23 passed, zero failed or ignored. CallingDeviceTest, CallPanelTest, RequestPanelDeviceTest, DirectCloseTest, MessagingLifecycleTest and ReadViewportTest.
- Separate opt-in Android instrumentation, one test with two independent peer pairs in succession on one API 37 emulator. Both participants logged in against the isolated candidate, opened the same DIRECT room and matched their own grant to Inbox. Admission into a real backend call is unavailable. Offer, answer, ICE and terminal signals were routed locally through the typed dispatcher. No second WebSocket.
- In the normal hangup run the remote audio sinks detected 161 and 168 buffers with the expected peer frequency. Remote video sinks decoded 5 and 5 frames with the expected peer luma. In the generation-change run the counts were 162 and 169 audio buffers and 5 and 7 frames. Both sides reached native CONNECTED, exchanged trickle ICE and closed. Backgrounding muted both. Local signaling renewal rejected an old-generation hangup and required native connection verification. Replacing the current admission with null retired both peers. This did not simulate a physical network outage or server-driven retirement.
- TEST ONLY synthetic PCM 500/1000 Hz and I420 video. The AVD ran with -no-audio. The input module muted microphone data before the callback overwrote it. Output muted. Temporary debug RECORD_AUDIO permission was explicitly authorized and revoked. No camera permission, hardware capture or physical audio routing acceptance.
- TV3 e/ice_probe.py on an isolated Docker network with aioice 0.10.1 and coturn 4.6.3 passed host and relay-only TURN TLS data, 128 bytes per direction. Expired credentials produced no candidates. This does not establish Android relay, cross-NAT or TURN media acceptance.

## Reproduction

Use only [TV3 Package 2 C1](https://github.com/datcaq/NEXA-Chat/releases/tag/tv3-p2-c1-32082e1e86). Published 32082e1e863621f3163848876dd6b7fea0a93827 and tested 4f72c3817ca0137e028a5ea145c103a137bd3dd6 share backend tree 0fcd79619632c23cd488f817971028ef0af02f0c.

- ZIP 01ae67c99a419e899796a633c2434ef010c97a68ed75567ea4f3ddda645271fe
- JAR 36d1d3f4eb466256b53cdccc1dec5f47999440cb7053168fa0a20e5f448dd019 matched app, replica and legacy mounts.
- Use launch.ps1 -Package2 with a new run directory and serving_probe.py --provision in the ZIP root. Generated subnets were moved from 10.239.218.x to 10.239.234.x because of Docker overlap. No source or Pre-V4 runtime edits.
- Build with nexaDeviceB=true, nexaStageGroup=true, nexaStageDisposableLab=false, nexaPremiumWireTrial=false. Use adb reverse 36444 and 36445 and the existing private group-input mechanism with generated CA, release digest and designated disposable A/B login objects. Never publish the input. Recreate it before each invocation. Run GroupLifecycleExecutableTest with tv2AdbReverse=true, tv2GroupCandidate=true and tv2Mode=setup once on fresh accounts. Then use tv2Mode=p2LocalMedia on the approved emulator only, with temporary recording permission. The test checks for decoded remote samples and frames and emits aggregate counts under P2LocalMedia.

## Boundaries

RtcEngine owns one call and releases the peer, factory and EGL. Recreate it for a new call. CallChannel uses internal operations, bounded generation recovery and authority identity. Bind a public codec only through the existing authenticated RealtimeCalling boundary after TV3 approval. No signaling event name or capability is assumed. Ring 30 s, replay at most 60 s, TURN lease at most 90 s. CallHistory is an in-memory, scope-bound 90-day metadata projection. Persistent history and missed-call synchronization need a backend source. GroupCallPort is an inactive SFU abstraction.

## Incremental isolated HTTP acceptance

TV3 0ff9112b0e0739155a1cc5f7b8e3d4dcc819826d, tested 834c6630aa58d075af7c5c6caf6779341a83b6db. Release tv3-p2-final-0ff9112b0e. Verified ZIP 2e4edb04ef8d6e8b3e37509b44cfe0cb71d6b53539cddc0fd7b14772a582f211 and JAR 71478c2d3ba91816d4e1255f7ac9f3e023ee7b5f49f83eab604fa5703a04540c.

Package2Http is debug only. Supply the authenticated client bound to the current scope and isolated origin. Serialize calls on one worker. On reconnect invalidate requests and call refresh before publishing. On session retirement discard the adapter. Use the original command after ambiguous failure and reconcile via detail/list before another mutation. No automatic retry. The server controls all consent. The request count is independent of Inbox. The six-field request DTO remains unchanged. Detail response headers supply the policy timestamps. HTTPS Date is second precision and may precede creation in the same second. The local emulator clock previously caused a false immediate rejection. The server still decides every mutation.

Reproduce on a fresh Package2 stack provisioned with serving_probe.py --provision. Only the generated Docker subnet changed to avoid overlaps. Follow a/requests.py discovery fixture for A and C with B discoverable. Without A opting in the reverse operation was concealed 404. Use the existing private group-input harness with A/B/C, generated CA, release digest, adb reverse 36444 and 36445, nexaDeviceB=true, tv2GroupCandidate=true and tv2AdbReverse=true. Run GroupLifecycleExecutableTest once per tv2Mode in order.

* p2Http PASS. QR issue, cross-node verify, rotate, revoke, concealed denial. Request replay, third account denial, reverse conflict, separate badge, reject, cooldown, accept, explicit invalidation and refresh with page sizes 1 and 50.
* setup PASS. Explicit friendship for group invitations. Invitation before friendship returned 404.
* p2Groups PASS. Cancel twice, canceled acceptance 409, member and stale period disband 404, owner disband replay and both Inbox refetches.
* p2SeedExpiry PASS. Stale decision 409 and logout 401. Shift created_at and expires_at of the sole pending row back seven days on the isolated DB only as in a/requests.py.
* p2Expiry PASS. EXPIRED, local refusal, HTTP decision and resend 409, session retirement.

JVM focused 32 and full 874 passed. Six regression instrumentation classes passed 23 tests. Debug and androidTest APK builds and release Java compilation passed. Tests use a single AVD and independent authenticated clients. Cursor continuation on a different replica, actual network loss, QR expiry after 300 seconds and cancel after acceptance remain unverified on device. Group refetch is exercised by the harness. Production discovery and UI are unchanged. Calling still requires a negotiated authenticated relay and trusted TURN lease. Keep CallChannel, generation checks and TurnLease inactive on public transport.

## Isolated DIRECT calls on b45d2a98

TV3 b45d2a98d69874390d608f88c41c448a0a618e54 tested 6a39379a3a5a30b4cf283242c1157de1378a191d. Release tv3-p2-calls-b45d2a98d6. SHA-256 ZIP 3674245497ada440cde1643143cfa7c21f65c5a03e2a2516d29f4d5dcf078901, runtime JAR 693533ea380d135b8ee2a411c40df205b04392c0974a4e0efd887c972ba7c225. The ZIP schema equals the Git schema. Host Python Draft202012Validator with format checking accepted all 114 published vectors. This is schema validation, not 114 Android calls.

Use the TV3 e/README disposable launcher with NEXA_LOCAL_CALL_PROBE=1 in the disposable shell only. Docker subnet 10.239.231.x used to avoid overlap. Use a fresh provisioned A/B/C fixture, generated CA, AVD -no-audio and the private group-input harness above. Run setup, p2Negative, p2Calls, p2Voice, then p2Block last. Temporarily grant RECORD_AUDIO to the isolated deviceb APK only for media runs and revoke it afterwards. Never upload fixture secrets, candidate frames or raw SDP.

CandidateCalls is debug-only. Supply each actor's current DIRECT admission and the existing authenticated socket generation, subscription and negotiated protocol. Send sync and wait for matching ready. Forward only call frames for this binding to RealtimeCalling on the serialized owner. Close and retire when authority, session or generation changes. Use a new binding and fetch authorized history on reconnect. Never replay SDP or ICE on another generation. The adapter retains no replay queue. The harness preallocates the same call ID and participants for the pair and waits for the real recipient INVITE before accepting. No incoming UI or public discovery changes.

AVD single process, two native peers on 36444 and 36445. WSS INVITE, ACCEPT, OFFER, ANSWER, trickle ICE and HANGUP. Measured from exercise entry. Synthetic 500/1000 Hz PCM and I420, remote tone buffers and decoded frames per peer.

| Mode | ICE observed ms | PCM | Video | Both released ms |
| --- | --- | --- | --- | --- |
| VIDEO | 3286 / 3337 | 168 / 175 | 5 / 6 | 5442 |
| VOICE | 2474 / 2515 | 11 / 18 | 0 / 0 | 3642 |
| VIDEO then block | 2558 / 2602 | 165 / 162 | 6 / 5 | 4623 |

Block triggered two matching subscription.retired frames and local teardown. The negative device test verified C subscription denial, duplicate INVITE ACK, busy, MISSED after 31 s, new generation and history, stale history/ICE/SDP denial, HANGUP replay and conflicting second termination, ENDED and logout HTTP 401. Logout during active media and the exact 60 s replay boundary remain unverified. Lease issuance passed for both peers in all three media runs. Convert server epoch TTL conservatively to elapsed time using HTTPS Date. No TURN daemon, no relay or cross-NAT evidence. ICE used host candidates. Production OFF.
Regression passed 35 focused JVM, 877 full JVM, 23 instrumentation, 4 isolated executable scenarios, debug and AndroidTest APK builds and release Java compilation.
