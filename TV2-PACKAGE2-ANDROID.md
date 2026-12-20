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

RequestTransport is fixture-only. It follows the disabled proposal for pages, details, mutations, revision and conflict handling. The six-field DTO has no authoritative creation or decision time. The timing provider is test-only. The server must supply timing, stable page snapshots, authoritative transitions and post-accept consent before any activation. No request creates friendship, grants or media access. Package2Ports defines account, group and QR contracts. Unsupported operations have no routes. Existing session revocation remains with SessionManagement. No Android public verification for these new capabilities.
