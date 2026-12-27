# Package 2 Android handoff

## Unified AVD acceptance — a941e818 (current)

This section supersedes older runtime results below. Android parent cfd9e1bd5fb094ee6fef749caa53d4e637527b82. TV3 publication a941e818e2109dc9f58903fbc597802f77f52bb1, tested source ee2c7e39707a6a5af81aa8de0c1831f2391e0d97. [Portable release](https://github.com/datcaq/NEXA-Chat/releases/tag/tv3-p2-avd-a941e818e2).

Verified SHA-256 before testing

- ZIP 284c7beb215d49f7d8e4be4d3787f4a946f9e8ba0d862e0a976d9923c6272327
- JAR 7665a78d358f85970e52aa0223a73d1f889f6126434960bf71b840113204f9cb

Local Docker and local ADB. Separate disposable Package2 stacks for Android proof, media and host proof. Generated ingress and database networks moved from .218 to .226 for local address collisions. Relay and SFU networks retained. Dedicated x86_64 API 37 -no-audio emulator, local DNS stub, generated CA, hostname checks enabled. Two principals on one AVD. No physical device, cross-NAT, carrier SMS or production acceptance. No Linux SFU probe counted. Production OFF.

### Module matrix

IDs follow TV3 package2/README.md with E1 and E2 split. SKIP means no new executable verdict on this artifact. Earlier results remain scoped to their own builds.

| ID and surface | Android implementation | Current executable evidence and limits |
| --- | --- | --- |
| A1 Requests SEND GET LIST ACCEPT REJECT | Existing transport retained | SKIP live. JVM and panel regression passed |
| A2 Reverse conflict, cooldown, initiator OPEN and separate unread | Existing policy retained | SKIP live reconnect |
| B1 Recovery intake and dispatch | Instrumentation FIFO and mutable RESET request | PASS Android reset, replay denial, changed password, UUID and retirement. Host expiry passed. Wrong account and purpose unverified |
| B2 Phone reauth, uniqueness and proof retirement | Session-bound PHONE FIFO and confirmation | PASS Android change, wrong session and replay denial, old login rejected, new login same UUID, retirement. Host QR retirement passed. Expiry and uniqueness unverified on Android |
| B3 Owner guard, grace and cancellation | Existing account adapter retained | Host PASS 720h grace and reauthenticated cancellation. SKIP Android deletion and final erasure |
| C1 Disband and revoked admission | Existing lifecycle and SFU cleanup | BLOCKED native cutoff. Cleanup disband alone cannot establish cutoff |
| C2 Owner invitation cancellation | Existing owner operations retained | SKIP new executable run |
| D1 Session QR, rotation, expiry and discoverability | Existing QR retained | Host account retirement check only. SKIP new Android QR run |
| E1 DIRECT WebRTC | Debug fresh negotiation with single-use reconciliation | PASS ACTIVE_MEDIA_RECOVERY on host ICE twice. PRE_OFFER_RECOVERY_VERIFIED on prior build only. Block, logout, timeout during active recovery and terminal resurrection remain unverified here |
| E2 GROUP SFU | GroupSfuHttp and opt-in native LiveKit instrumentation | PASS INVITE/JOIN, independent leases, C denial, LEAVE and HANGUP. FAIL decoded media gate. BLOCKED active removal, logout, leave, disband cutoff, rendering and stale SFU token tests |
| E3 Ring timeout, terminal batch and disband retirement | Existing signaling and history retained | SKIP new 30s and 90-day boundary runs. Native retirement BLOCKED |
| E4 TURN and SFU networking | Debug lease and strict TLS relay-only path | PASS lease issuance and renewal, local throttle and certificate validation. BLOCKED relay media, two-AVD routing, server rate, invalid/expired lease and block/logout cases |

### Evidence and handoff

- Run finalProof only on a trusted disposable local host with TV3 proof_runner.py android for each purpose. Private files/tv3-RESET and files/tv3-PHONE FIFOs mode 0600. Session binding for PHONE. ARMED signal contains no proof. Bounded 43-byte ASCII read requires EOF. Mutable buffers wiped and FIFO and metadata removed in finally. Both runner handshakes exited 0. Both replays returned 400. Old sessions returned 401 and WSS retired. Host proof_runner.py accept ran independently on a fresh database.
- finalFresh used native synthetic PCM and I420 in both directions. Stopped the disposable proxy after decoded media, replaced both generations across replicas, revalidated session, subscription, authority and accepted history, denied stale generation, then used call.sync freshNegotiationV1 with new SDP and ICE. First successful run detected 169/172 tone buffers and 6/5 frames before interruption, 135/142 and 5/5 after. Repeat OFFER revision 11, ANSWER 16, ICE completed/connected at 2487/2545 ms from peer setup, 148/148 tone buffers and 5/5 frames, HANGUP revision 19 and both released by 4642 ms. No intermittent after-ICE failure observed on those host ICE runs.
- Build instrumentation with -Ptv2LiveKitTest=true for finalRemove. LiveKit Android 2.32.0 uses prefixed WebRTC alongside DIRECT 150.7871.10. WSS nexa-stage.test port 446 upgraded twice, two participants and remote track subscriptions observed. ICE TCP 37881 connection errors and closures observed. No verified remote tone or expected video within 20 s despite audio callbacks. SDK teardown in finally. Root cause unresolved.
- finalRelay used a backend lease of at most 90 s from the issuing replica. CA and 10.0.2.2 IP SAN checked. OFFER 11, ANSWER 12. Native ICE 701 on both sides, CONNECTING with no selected relay pair after 20 s and zero decoded media. No host fallback counted. Allocation expiry cannot be inferred.
- Regression PASS counts, each with zero failures and skips: 84 focused JVM, 888 full JVM, 23 focused Android instrumentation. Host schema validation passed 114 legacy WSS vectors and 2 fresh vectors separately. Debug app and test APK builds and release Java compilation passed. These totals exclude the separate executable probes above.
- RECORD_AUDIO and ACCESS_LOCAL_NETWORK both confirmed revoked. AVD stopped, reverse ports removed, DNS stop marker cleared and disposable stack stopped. Keep test dependencies opt-in and candidate flags off for submission.

## Historical evidence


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

## Remaining regressions on TV3 b45d2a98

Use the same isolated b45d2a98 ZIP and JAR above, a fresh disposable database, generated CA and -Package2 with NEXA_LOCAL_CALL_PROBE=1. Subnet 10.239.228.x was used in the generated compose file. Use the TV3 discovery fixture for A and C, B discoverable, then setup for A/B. Run GroupLifecycleExecutableTest with tv2Mode and deviceb as above. The host fixture owns cleanup, not a production Activity.

* p2Network. During decoded video, on CUT_PROXY_NOW stop only the disposable compose proxy with zero grace, wait two seconds and start it again. The AVD sees real socket loss through adb reverse. Both native peers reached ENDED and released 368/440 ms after the marker. After proxy recovery, both refreshed DIRECT authority, connected with new generations and subscriptions, rejected prior ICE/SDP and found one terminal history entry. This is a network path outage, not a radio handover or a second socket.
* Replay. DirectCallWire.poll checks channel, current actor and peer, event state and route generation. It requires strict age below 60 seconds. To isolate its predicate on PostgreSQL, use a single reference instant for both sides of the comparison.

~~~sql
WITH samples(age_us) AS (VALUES (59999999),(60000000),(60000001))
SELECT age_us, statement_timestamp()-age_us*interval '1 microsecond'
       > statement_timestamp()-interval '60 seconds' FROM samples;
~~~

Observed true, false, false. No DB mutation. The live query reads clock_timestamp() and the portable candidate provides no controllable poll clock. Exact end-to-end WSS equality is unverified. CallChannel.resume is a different local recovery deadline, requires reconciliation and never replays cached events. Its existing inclusive 60 s test is preserved.

### Integration boundary

Keep IncomingCallHost in the retained owner of one authenticated generation. Supply the current generation, occupancy check and CallController::incoming. Pass only a verified dispatched incoming DirectCall created with CallLifecycleCoordinator.policyTimer(). Use foreground on resume/pause, destroy(true) for rotation, destroy(false) for final disposal and close on session or authority loss. RINGING maps to the existing INCOMING state. CONNECTED is the native active state. Local busy uses existing REJECT without creating a new BUSY wire operation. No microphone or camera is enabled by this host.

GroupCallPort.MediaBinding is a local interface only. A new admission and generation must be verified for reconnect. Retire the old binding before joining, route descriptions and ICE with its generation, remove tracks on participant retirement and close on self-removal, logout or disband. TV3 LiveKit control probes are not a deployed Android transport. No SFU endpoint, UI change or public activation.

### Executable observations

* p2Logout PASS. With 155/148 decoded tone buffers and 5/5 remote frames, A logged out during active VIDEO. Native peers ended and released at 102/218 ms from starting logout. A retired locally following the logout response, the original JWT returned 401 and its WSS closed. B used explicit denial of a scoped lease to retire locally, not a pushed retirement. A second 404 after the five-second throttle and a sync.error for fresh ICE confirmed the loss of signaling rights. Fresh A login rechecked authority and history without resurrection. The final assertion runs later than resource release.
* p2Pages PASS. On a fresh fixture C sent two authorized requests to A and B. Two independent C sessions fetched the first page on 36444 and continued the cursor on 36445. The combined page matched limit 50 exactly. A received 404 for the foreign cursor and detail. After logout the retired session received 401 and the other session retained access. C is the sender here. The earlier p2Http test uses C as outsider. This is keyset traversal with unchanged rows, not a snapshot guarantee during concurrent writes.
* p2RealQr PASS on Android. A verified a B token then waited 301 seconds without DB changes. Expired verification returned 404 both before and after new login. Rotation invalidated the old token and revocation invalidated the replacement. A/B were already friends via setup. The QR adapter performs no relationship or DIRECT mutation. Set host runner timeout above 310 seconds. The host wrapper timed out at 300 seconds, Android continued and recorded QR expiry ms=301451 and TestRunner 1 test, 0 failed, 0 ignored.
* p2Accepted PASS. A created the invitation, B accepted. Two owner cancellations returned 409 and both Inbox refetches retained the same B membership period. Wrong period and post-disband owner actions returned 404.

Tests ran on one AVD with synthetic PCM and I420. Background permission RECORD_AUDIO was not retained. The five targeted scenarios above include p2Network and exclude setup. JVM 39 focused and 881 full passed, debug and androidTest APK plus release Java compilation succeeded. The existing WebRTC engine, Premium transport and UI were not replaced.
Six Android regression classes passed 23/23 separately from the five isolated scenarios.

## Unified isolated acceptance on 289c78cc

Parent a6f5d6d4d15a68074d2ff6cc3a2ce744acca7a09. TV3 published 289c78ccdde900c345bef2855b069653881e6096, release tested 42e37893ae66b8e7b6b13e7c0fdb834fb7e3fedc. Tag tv3-p2-unified-289c78ccdd, revision r3. Verified SHA-256 ZIP 0987afd23e41685be3126e41763ba2b3f8a4cdf305232a21940e91036af32424 and staged backend.jar b4aa8207d57a443a8a20d6ce9e591d20f24977993db3c9287a3c593f3862e51b.

Fresh Package2 disposable run with NEXA_LOCAL_CALL_PROBE, NEXA_LOCAL_ACCOUNT_PROBE and NEXA_LOCAL_SFU_PROBE set to 1 only for launch. Generated compose subnet changed to 10.239.227.x to avoid an existing Docker network. Three independently authenticated principals on one AVD using the generated CA and adb reverse 36444/36445. Follow the private group-input harness above. Run setup once, then these tv2Mode scenarios. Use a fresh fixture before repeating account or block tests.

| Device mode | Observed result |
| --- | --- |
| unifiedDirect | PRE_OFFER_RECOVERY_VERIFIED. INVITE/ACCEPT, caller WSS closed, same session on replica 36445, fresh binding, stale generation denied, one ACCEPTED row, single-use gate, new synthetic OFFER ACK and peer receipt. Disconnect after OFFER led to terminal history only. |
| unifiedTimeout | PASS after real 62 s wait. FAILED history and OFFER denied. |
| unifiedGroup | PASS owner deletion precondition, INVITE and replay, JOIN, two distinct admissions, C denied, LEAVE and HANGUP retired admission. |
| unifiedLogout | PASS logout before OFFER, old JWT denied, new login reconciled terminal history. |
| unifiedAccount | PASS recovery 202 for known and unused numbers, invalid reset, bad reauth, phone request, invalid confirm, explicit deletion intent, access/refresh rejection and WSS loss, wrong-password cancellation denial, valid cancellation, replay denial, no session restoration. Read-only database check confirmed CANCELLED and exactly 720 h grace. |
| unifiedRemove | PASS admission denied after member removal and disband. |
| unifiedGroupLogout | PASS admission 401 after logout and owner denied after disband. |
| unifiedBlock | PASS peer blocked after disconnect, same-session resubscription denied on other node. Run last. |

The Android scenarios used real HTTP/WSS. No new native DIRECT media claim. The caller creates a PreOfferRecovery ticket only for a previously accepted call before local OFFER. Feed current metadata, fresh ready subscription and scoped history on the serialized owner. Discard old negotiation. Never replay old SDP/ICE. The production UI is unchanged. ACTIVE_MEDIA_RECOVERY_BLOCKED. HISTORY_RECONCILIATION_ONLY after OFFER.

Use AccountHttp only with the bare disposable client for anonymous operations and a session-bound authenticated client for self-service. Cancellation now requires operation ID, phone and password without the retired session. Supply a retirement callback. DeletedAuthors.optIn is for canonical HISTORY only. Construct the projection with a unique page ticket and authorized message ID set, discard at replacement. Malformed, foreign and stale pages were tested on JVM. No finalized deletion, live deleted profile projection, real SMS, mailbox proof redemption, proof expiry/uniqueness or post-reset/phone retirement acceptance. Approval review denied passing mailbox proof through a named pipe. No proof was retrieved.

GroupSfuHttp is debug only. Discard leases on scope change. The AVD DNS lookup for nexa-stage.test failed. The isolated proxy publishes 36443–36445 only, with wss://nexa-stage.test:446 and LiveKit media internal to Docker. No Android SDK or native library change. TV3 needs to expose a trusted device-reachable signaling host and authorized media routes. No native GROUP publication, decoding, expired-token rejection at the SFU, cutoff or renderer cleanup verified. HTTP admission denial alone does not prove media cutoff.

Regression passed 83 focused JVM, 887 full JVM, 23 Android regression tests and eight distinct isolated scenarios above excluding setup. Each reported zero failed and zero skipped. All 114 prior WSS frames validated against the Unified ZIP schema on the host. Debug and androidTest APK builds and release Java compilation passed. Production OFF.
