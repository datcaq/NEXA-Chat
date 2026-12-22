# Issue #44 · Android Calling for V4

Integration parent ec1f52c1b2d9d8acd4d29df6be0011ad4348ca4d includes TV1's busy/missed labels, Package 2 and picker changes. Apply the single TV2 child commit to that tree. Keep production off and use a disposable acceptance environment. TV1 owns final UI, application signing and combined acceptance.

## Build and discovery

* WebRTC 150.7871.10 and LiveKit Android 2.32.0 are app dependencies. JitPack is restricted to the transitive audioswitch module. The optional tv2LiveKitTest flag adds native test sources only.
* Default variants keep calling off. For isolated Debug use -PnexaStageCalling=true -PnexaContactsRemote=true. Provide -PnexaAuthBaseUrl with a trusted HTTPS origin without a trailing slash, credentials or path. For GROUP also provide -PnexaCallingSfu with the exact trusted WSS origin returned by admission. Do not ship the test CA, DNS override, lab init script or instrumentation APK.
* The authorized local compile check uses :app:assembleRelease -PnexaOfficialCalling=true -PnexaAuthBaseUrl=https://api.integration.invalid -PnexaCallingSfu=wss://sfu.integration.invalid. Both names are intentionally unreachable. No production activation, signing or deployment. This opt-in does not enable separate staging features such as GROUP messaging or attachment upload. TV1 must select an approved combined configuration and verify the host supplies a GROUP reader.
* Manifest requires INTERNET, RECORD_AUDIO, CAMERA and MODIFY_AUDIO_SETTINGS. The camera and microphone hardware declarations are optional. CallPanel requests mic for voice and mic plus camera for video. Denial keeps capture off. A replacement UI must validate the same action, resumed host, current admission and grant before dispatch. GROUP publication requires explicit grants before enabling tracks.

## DIRECT

MainActivity opens DirectChatDialog with DirectChatViewModel. Keep one model per authenticated conversation. The model already implements this wiring and owns the signaling callbacks. Do not create a parallel socket.

```java
ConversationCalls runtime = CallProvider.create(peer);
CallController controller = new CallController(current, permits, runtime, auth);
if (runtime != null) runtime.attach(activity.getApplicationContext(), controller);
CallPanel.Port port = controller.bind(activity, title);
```

The factory is com.nexa.chat.feature.calling.CallProvider.create(UUID), with private constructor. Null means disabled. Use the existing view model predicates. current checks the active owner. permits additionally checks presentation, DIRECT authority, participant and server session. Discovery requires premium-wss.v1 and current inbox lineage plus visibility. The echoed nexa.premium.v1 socket must be subscribed. One call.sync per binding gets call.ready. Legacy messaging stays available without calling. timeline.live triggers authorized history reads. A 1008 close retires the scope.

The host forwards connected, frame and disconnected through ConversationCalls. A validated INVITE invokes controller.incoming. The port exposes observe, state, statusLabel, video, muted, speaker, cameraOn, available and allowed. Dispatch VOICE, VIDEO, ACCEPT, DECLINE, CANCEL, END, MUTE, SPEAKER, CAMERA or FLIP through CallPanel. Use tiles() for the labeled local and remote views and releaseTiles() before replacement. Detach the port at view destruction and close the model on owner retirement. CallLifecycleCoordinator handles pause, destroy and foreground authentication. Incoming calls require an open subscribed room. No background push or global incoming UI is implied.

After transport loss a connected call shows RECONNECTING. A new generation and subscription must match the previous account, session, conversation, visibility and authority. A fresh ACCEPTED history permits a candidate-free recovery offer. The four-second signal delay reduces contention with OPEN backoff and conveys no authority. Callee requires authenticated OFFER and caller requires ANSWER before requesting relay credentials. Only then does caller set local SDP. Monotonic lease deadlines survive generation changes. No host fallback or 404 replay. Recovered capture stays muted until explicit action. If the other peer arrives after the offer, the server can reject it. TV3 should expose paired readiness for long asymmetric outages.

TV3 d72 accepts INVITE, ACCEPT, REJECT, CANCEL, HANGUP, OFFER, ANSWER and ICE. No distinct BUSY signal is sent. Concurrent admission cannot replace an active call. TV1 labels BUSY when the domain supplies it. Local ringing expires after 30 s, a remote CANCEL may arrive before that deadline.

## GROUP

Use com.nexa.chat.feature.calling.GroupCalling.bind(context, reader, auth, template, mode) on Main with the current ReadCursorClient, ForegroundAuthSession, clean OkHttp template and GroupSfuHttp.Mode.VOICE or VIDEO. Null means unavailable. This checks the GROUP reader, premium capability, server SID and configured origin. The authoritative gate is TV3's mutation and admission response. No group-media flag is interpreted as authorization to call.

```kotlin
val session = GroupCalling.bind(context, reader, auth, template, mode) ?: return
// Invitee, after an authenticated invitation and user acceptance
val room = session.accept(callId)
session.microphone(true)
if (mode == GroupSfuHttp.Mode.VIDEO) session.camera(true)
```

For the initiator, invite() returns the call ID. Use enter() after confirmed JOIN. TV1 needs an authenticated invitation and acceptance event source from TV3. The tested isolated contract passes the call ID between clients explicitly. Never infer acceptance from elapsed time. POST /api/v1/groups/{group}/calls uses membership period, visibility revision and operation ID. POST /api/v1/groups/{group}/calls/{call}/admission returns a short-lived one-use lease with a pinned WSS endpoint. 401/404 retire the binding.

Observe Room.events, remoteParticipants and track publications, attach SDK video tracks to lifecycle-owned renderers and remove renderers on departure. Use microphone, camera, flip. LiveKit manages transport reconnect. Explicit enter() replaces the old room using a new admission under the same valid binding. Re-enable tracks after consent. end() uses LEAVE, CANCEL or HANGUP. Always close() on removal, logout, reader replacement or lifecycle teardown. Do not retain a Room, SDK token, track or admission across an account change.

TV1 must wire the GROUP controls and incoming events. TV3 must confirm their authorized delivery and the SFU endpoint on the combined runtime. TV2 must repeat on physical devices for microphone audibility, speaker routing, camera switching and foreground recovery. See the separate validation matrix for measured scope.
