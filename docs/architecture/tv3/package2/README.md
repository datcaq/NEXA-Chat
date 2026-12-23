# OFFICIAL-FINAL integration candidate

Tested backend and artifact hashes are in results.json. The reference clients are TV1 2e4d265538ab5f5a0b9ff35663293f4b91e7f5f2 and TV2 5a93152695fe42536707273d670bc75e0c229dd4. Production, public Package 2 flags, external SMS and destructive erasure stay off. Earlier evidence and native_trace.py refer to prior builds. Do not reuse their APK/JAR pins.

## Verified scope

See [combined evidence](combined-evidence.json) for the 46 Surefire suites, SHA-256 digests and HTTPS/WSS probes. The baseline had 44 suites and 423 tests. The integrated build has 426 passing, zero failed, errored or skipped. Run e/check_contracts.py with jsonschema and install the Python prerequisites below before the runtime probes. The canonical source tree, JAR hash and Maven command are in results.json. Use the GitHub release for the publication commit and ZIP hash.

Both progress nodes used the same JAR as the control. The QR probe restarted the replica and confirmed exactly one membership during concurrent requests. PostgreSQL fixture tests cover expiry and issuer role loss. Runtime tests covered live block, disband, two-node confirm, rotation and revoke. QR authority today means owner only. It does not allow arbitrary self-enrollment. The independent SMS comparison does not attest to actual carrier delivery. Calling media was outside this delta. The legacy compatibility checks used HTTP clients and did not run Android instrumentation.

## Private Android compatibility check

Read [the QR exchange](e/groupqr.md), [peer resource and projection rules](e/peer.openapi.json), [the combined API](isolated.openapi.json) and [the SMS evaluation](SMS.md). No SMS provider is connected. Keep the existing authenticated socket and refetch after SUMMARY_CHANGED. Treat the avatar reference as opaque. Send X-Nexa-Peer-Avatar with value 1 on GET friends, DIRECT detail/list, Inbox and the authenticated image request. Require active friendship, a current DIRECT grant and metadata authority. Missing or null means clear the prior image. Use the replacement reference as a revision, invalidate on scope changes, and clear in-memory images on logout, denial or account change. Never persist private bitmaps. Backend revocation cannot erase a device cache.

The QR probe restarts the disposable replica. The peer denial test uses two additional friendships and removes disclosure or friendship in the private database only. These negative fixtures test reads, not a public unfriend API. Run all probes in order within the pending QR lifetime.

Open docs/architecture/tv3/package2/README.md in the ZIP for relative links. Use a fresh directory and the disposable demo commands below. Before launching set both variables in that PowerShell process.

```powershell
$env:NEXA_LOCAL_PEER_PROBE="1"
$env:NEXA_LOCAL_GROUP_QR_PROBE="1"
```

On this stack replace the four historical calling probes with the following commands. Run only on disposable accounts. Each script changes user state.

```powershell
python -u "$p/e/groupqr.py" $rt --restart --before-block
if ($LASTEXITCODE) { throw "QR failed" }
python -u "$p/e/peer_avatar.py" $rt --block
if ($LASTEXITCODE) { throw "Avatar failed" }
python -u "$p/e/groupqr.py" $rt --after-block
if ($LASTEXITCODE) { throw "Block check failed" }
python -u "$p/e/peer_denial.py" $rt
```

The files below are relative to docs/architecture/tv3/package2 in the ZIP. The registry describes local configuration separately from GET /api/v1/capabilities. Neither change adds a public discovery key. TV1 2e4d265 and the TV2 compatibility patch a752032a need parser and scanner integration. Keep opt-in off for older clients. TV1 should bind the confirmed profile to the UI. TV2 should validate the transport against the same pinned JAR, including logout, account switching and reconnect. No Android or physical media acceptance is implied.

A QR points to an existing invitation for one recipient. Treat the opaque value as sensitive. Never log it or embed credentials. Scanning may open a preview only. Require explicit confirmation before joining. Never retry a failed confirmation by creating a membership client-side. A reusable link for different invitees would require a separate owner decision.

## Combined foreground handoff

Since 743b6161 the backend uses the existing authenticated Premium socket. Android compatibility reference a752032a1de94739a507aebd84edd71958130de4 on TV1 5ca030ea. No Android edits are included. No public feature switch was added. Apply the private launcher profile only. Migration 518 adds transient session presence and permits a null peer subscription until authenticated binding. Do not point earlier binaries at this lab. Existing migrations are unmodified.

1. Keep one TLS-validated, authenticated /realtime connection with nexa.premium.v1 across navigation. Store the generation in connection.ready. A matching registered call channel still receives normal call.signal only. Without one, a live eligible recipient receives call.incoming before subscription. This requires a current grant on both sides, not an automatic grant, a second socket, or device polling. With multiple foreground sessions and no matching channel the most recently connected eligible session is selected. This is single-session routing in the private candidate, not multi-device ringing.
2. Validate e/signaling.schema.json, generation, recipient authority and expiresAt (the server ringing deadline in UTC). Route by callId, deduplicate eventId, and handle CANCEL without resurrecting an expired prompt. Discard state on session retirement. An unbound invitation can be reconciled by the same session on a fresh connection with the same eventId and a new generation while ringing. No offline delivery guarantee.
3. Before accepting or rejecting, obtain current DIRECT metadata, subscribe via POST /realtime/subscriptions with X-Realtime-Connection on that socket, then call.sync and wait for call.ready. Use call.history to confirm the same call is still RINGING under the same authority. The original event is not reissued as a duplicate invitation on this socket. TV2 must handle the pre-binding event separately from CandidateCalls.route. Never create a synthetic subscription ID. Existing signaling and TURN rules continue after binding.
4. GROUP ledger cleanup runs before acquiring occupied slots and in background reconciliation, including calls without SFU leases. A retired initiator ends the call. Other retired participants leave individually. A live participant continues to block competing calls. Existing external SFU cleanup remains independent.
5. Legacy clients must omit X-Nexa-Peer-Avatar. Never use the self avatar URL for a peer. Follow the opt-in instructions above.

### Evidence scope

The following historical instructions apply only on a separate fresh stack without the new flags. Do not rerun them on the QR lab. On a disposable stack run e/group_retirement.py first and e/incoming.py next. Use e/avatar_legacy.py for self-image and profile isolation. Run e/incoming_edges.py last because it creates an additional B/C relationship and blocks A/B. Never use these probes for shared staging. The API and socket URLs below are loopback demo values. An Android .invalid release configuration cannot use them until the Android owners set a dedicated acceptance build and trust only the generated CA.

## Disposable demo

Use the prerequisites below. In PowerShell 7 from the extracted ZIP run

```powershell
$rt = Join-Path $env:TEMP ("official-"+[guid]::NewGuid().ToString("N"))
$p = "docs/architecture/tv3/package2"
foreach($f in 'CALL','ACCOUNT','SFU','TURN','RECONNECT'){ Set-Item "env:NEXA_LOCAL_${f}_PROBE" 1 }
./launch.ps1 -Package2 -Directory $rt
python -u "$p/e/group_retirement.py" $rt
python -u "$p/e/incoming.py" $rt
python -u "$p/e/avatar_legacy.py" $rt
python -u "$p/e/incoming_edges.py" $rt
./launch.ps1 -Stop -Directory $rt
```

Use a separate fresh directory for e/relay.py with --vectors. It logs out a participant. Never publish the runtime directory, generated passwords, CA keys or leases. The probes create isolated accounts and calls and are unsuitable for shared staging.

Hosts use https://127.0.0.1:36444 and :36445 with wss://127.0.0.1:36444/realtime or :36445/realtime. Port 36443 is the legacy control. Use the launcher CA ca.pem only on dedicated test clients. For same-host AVDs enable NEXA_LOCAL_AVD_PROBE=1 before launch and follow e/AVD.md. Verify SAN and CA for 10.0.2.2, use the lease endpoints turns:10.0.2.2:5349 over TCP and stun:10.0.2.2:3478, and use wss://nexa-stage.test:446 for the LiveKit AVD adapter with loopback media TCP 37881 and UDP 37882. No public host, shared DNS, trust-all manager or release signing. TV2 must replace the .invalid build configuration in its own acceptance build.

Use authenticated GET /api/v1/capabilities on both progress nodes. registry.json separates exact discovery from isolated opt-ins. No inference from premium-wss.v1. The two OpenAPI files cover QR, Message Requests, GROUP closure, TURN, account fixtures and isolated SFU. No account recovery via live SMS. The demo adapter checks profile-specific configuration before tests.

## Names and invalidation

With current metadata permission and active grant, DIRECT open, detail, list and Inbox use the peer's current trimmed account name. Without a usable name the Inbox title stays null and DIRECT retains its neutral fallback. The peer owner URL /api/v1/users/me/avatar must never be used. TV1 PremiumInboxWire rejects non-null avatarRef. Only a compatible parser may opt in on the isolated profile. On SUMMARY_CHANGED discard the cached row and old pagination and refetch with the current session. Do not infer a title or a read revision change from an empty payload. Refetch after reconnect. A retired scope cannot restore a row.

## Calling contract

DIRECT uses bilateral nexa.premium.v1, current subscription and connection generation. See e/signaling.schema.json, e/call-vectors.json and e/official-vectors.json. A conflicting INVITE returns call.busy to its sender with callId, operationId and connectionGeneration. No BUSY history row or decline operation. A failed attempt does not reserve a call. A retried refusal is evaluated again. Concurrent invitations in one room admit one winner. Occupancy is enforced per participating account across sessions and rooms. A ringing recipient is not a joined participant. ACCEPT still needs admission. PostgreSQL serializes room changes and fixes the first terminal outcome. Explicit CANCEL yields CANCELLED, a 30-second database deadline yields MISSED on reconciliation, REJECT yields REJECTED, accepted HANGUP yields ENDED. Revocation denies stale bindings. A retired route can become FAILED. Never map a transport disconnect or local timer to a remote CANCEL. Reconcile using call.history under current grant and revision.

GROUP uses the same /api/v1/groups/{room}/calls resource and period/revision headers. After INVITE the initiator receives callId. Eligible current group members can GET the current RINGING or ACCEPTED call, including late join. Recheck after reconnect and after JOIN. In the isolated SFU profile, authenticated Premium GROUP subscriptions receive a metadata-only SUMMARY_CHANGED on visible call identity or revision changes. No new signal kind. TV2 must refetch this GET on subscription, reconnect and invalidation even when the read revision is unchanged. Deduplicate by eventId, fence session and membership period and reject stale responses. Empty payloads do not imply an invitation. Only a current RINGING result can drive an incoming prompt, excluding the initiator. Clear the prompt on terminal 404, logout or retirement. No offline notifications or delivery guarantee for transient states between polls. JOIN is acceptance. No GROUP REJECT or missed-call feed is defined. Dismissing UI does not terminate another participant. Before JOIN there is no SFU admission. Reissue admission only under the same live membership, participant and session. A departed participant cannot use the old binding to rejoin. A participant busy elsewhere receives HTTP 409 on JOIN, leaving the call unchanged. Multiple eligible participants can join. LEAVE keeps the call open for others. Only the initiator can CANCEL while ringing or HANGUP after acceptance. Duplicate operations reuse the existing ledger and reconcile current state. Disband and membership/session retirement fence access. Server history for GROUP participants must not be treated as a public feed for nonparticipants.

See slot-push-evidence.json for the preceding run. official-evidence.json describes the previous build only. On a fresh lab run e/revoked_slot.py, e/group_push.py, e/relay.py then e/group_busy.py with the runtime directory. The last two probes must run consecutively on the same database. A valid disconnect retains the reconnect reservation. Session retirement ends the stale DIRECT call and V510 releases both participant slots. Genuine occupied calls still reject conflicting attempts. No Android combined, physical device or public ingress acceptance is implied.

---


## Earlier Package 2 engineering lab · ee2c7e39

For TV2 AVD media use e/AVD.md and for the test-only FIFO use b/PROOF-HANDOFF.md. Both require separate disposable fixtures.

Only on a disposable host. Keep all generated volumes and keys private. Public Package 2 discovery remains OFF. No external SMS, data erasure, LAN exposure or production changes.
Use PowerShell 7, Docker Compose v2, OpenSSL, Python 3.12 with bcrypt, PyYAML, cryptography, websocket-client, Pillow and jsonschema. Use an empty run path and free loopback ports 36443–36445, UDP 3478 and TCP 5349. Docker needs the isolated networks in runtime/stack.py.
From the extracted root:

```powershell
$rt = Join-Path $env:TEMP ("p2-"+[guid]::NewGuid().ToString("N"))
$p = "docs/architecture/tv3/package2"
$r = "docs/architecture/tv3/final-runtime/runtime"
$env:NEXA_LOCAL_CALL_PROBE="1"
$env:NEXA_LOCAL_ACCOUNT_PROBE="1"
$env:NEXA_LOCAL_SFU_PROBE="1"
$env:NEXA_LOCAL_TURN_PROBE="1"
$env:NEXA_LOCAL_RECONNECT_PROBE="1"
./launch.ps1 -Package2 -Directory $rt
$deps = "$rt-sdk"
New-Item -Type Directory -Path "$deps/rtc","$deps/sfu"
docker run --rm -v "$deps/rtc:/deps" python:3.12-slim python -m pip install --target /deps aiortc==1.14.0 aioice==0.10.1
docker run --rm -v "$deps/sfu:/deps" python:3.12-slim python -m pip install --target /deps livekit==1.0.20
python "$r/cross_node.py" $rt
python "$p/e/recovery.py" $rt --restart
python "$p/e/turn.py" $rt "$deps/rtc"
python "$p/e/bridge.py" $rt "$deps/rtc"
python "$p/e/fresh.py" $rt
python "$p/e/clock.py" $rt
python "$p/e/relay.py" $rt --vectors
python "$p/e/automatic.py" $rt "$deps/sfu" --video
python "$p/e/automatic.py" $rt "$deps/sfu" --logout
python "$p/e/outage.py" $rt "$deps/sfu" ((Get-Content "$rt/compose.yaml" -First 1) -replace '^name: ','')
python "$p/e/automatic.py" $rt "$deps/sfu" --three --video
python "$p/b/lifecycle.py" $rt
./launch.ps1 -Stop -Directory $rt
```

Run once per fresh instance. Three-party test opts C into discovery and creates a real friendship. Outage restarts the isolated SFU and both replicas. Stop JVM writers before comparing live database digests to a dump. Use upgrade515.py before/after for a populated 515 instance. 516 adds encrypted intake and 517 adds call binding state. For the optional Java transport compilation only, a/mutation.py also needs TV2 commit a6f5d6d4, JDK 21 and GSON_JAR pointing to Gson 2.10.1.
See e/turn.md and isolated.openapi.json. For TV2 the existing 114 vectors are unchanged. Only with both clients opting in, add freshNegotiationV1=true to call.sync on both original and replacement sockets. See e/fresh.schema.json. Both peers must disconnect, register new generations in the same authorized sessions within 60s and verify ACCEPTED via history. Dispose both old peer connections. Caller must send a fresh offer with a new operation ID after both bindings are current. Do not replay cached ICE or SDP. No new socket, event or ACTIVE claim. Without bilateral support retain existing safe termination. Backend replay tests use an administrator-only short-lived age fixture on this isolated profile, never a request parameter.

## Earlier isolated profiles and regression reference
Use a separate machine or VM with free loopback ports 36443–36445. Never stop or replace the TV1/TV2 stack. Docker Compose, PowerShell 7, Python 3.11+ with bcrypt, PyYAML, websocket-client and Pillow are required. Keep the new private run directory outside the ZIP. It contains local keys and disposable credentials. Do not upload it. TLS probes trust only the generated CA.

From the extracted root in PowerShell, with Python assertions enabled

```powershell
$ErrorActionPreference="Stop"
$PSNativeCommandUseErrorActionPreference=$true
$rt=Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
$p="docs/architecture/tv3/package2"
./launch.ps1 -Package2 -Directory $rt
python "$p/d/session.py" $rt
python "$p/d/identity.py" $rt
python "$p/c/closure.py" $rt
python "$p/c/race.py" $rt
foreach ($mode in "send","close","revoke","media","accept","transfer") {
    python "$p/c/controlled.py" $rt $mode
}
python "$p/c/media_retire.py" $rt
python "$p/c/unread.py" $rt
python "$p/off.py" $rt
python "$p/a/requests.py" $rt
python "$p/a/timing.py" $rt
python "$p/c/former.py" $rt
python "$p/d/revoke.py" $rt
./launch.ps1 -Stop -Directory $rt
```

For the optional isolated DIRECT relay see e/README.md before launch. Only the two progress nodes enable message requests, group closure and session-bound QR. Port 36443 remains the control. No new Package 2 capability or socket event is advertised. The original serving OpenAPI and event schema are under docs/architecture/tv3/final-runtime. See docs/architecture/tv3/package2 for the isolated OpenAPI supplement, vectors and registry. These routes are for isolated integration only. Capabilities remain unadvertised until client transport and discovery keys are aligned.

TV1 should keep features hidden until discovery and policy approval. TV2 should retain the existing socket parser and coordinate request semantics and call transport before binding. No automatic consent or friendship. Test-only QR TTL is 300 seconds. The QR probe expires current disposable codes. Run only against this launcher.

Migration inventory is under backend/src/main/resources/package2. The JAR applies 501–517 through package2_history in isolated mode. Version 506 replaces the owner assertion function for disbanded groups in this database only. Do not downgrade in place. Restore the original pre-upgrade backup into a fresh database if needed. upgrade.py compares populated tables before and after switching binaries and verifies a private dump clone. Its failure probe exercises transactional DDL, not a simulated failed Flyway deployment.

## Approved C1 acknowledgment

On an isolated Package 2 node a newly committed GROUP TEXT operation returns HTTP 201 with messageId, clientMessageId, serverSequence (decimal string) and persisted=true. Bind the ACK only to that operation. Disband invalidates the room even if the sender just received an ACK. Reconnect must resolve current membership. Do not reveal retained history, cached payload or attachments from a retired period. Existing session revocation and replay checks remain mandatory. No change to the WSS protocol or to legacy nodes.

The controlled probe holds SHARE locks on the message or closure table on this disposable database only. A third session checks pg_blocking_pids and observes committed message count, stream watermark and closure count before either barrier is released. The old unmodified race.py remains a separate test. Run fresh cross_node.py before creating unrelated conversations. On a populated database use c/unread.py to verify both local changes and the prior global baseline, including null for any unknown contributing conversation.

## Package 2 handoff

Policy is approved. Final APK remains frozen. Use the authenticated isolated probes only. Run the request fixture once on a new pair, before the QR block fixture. No SMS or public call transport is registered. No new WSS event is accepted. Preserve the serving schema and existing /realtime protocol.

| ID | Implementation and scope | Remaining dependency |
|---|---|---|
| A1 | Isolated request SEND GET LIST ACCEPT REJECT | APK parity |
| A2 | Reverse conflict, cooldown, initiator-only OPEN, separate unread | Android reconnect |
| B1 | Durable encrypted local recovery intake and private dispatch | SMS provider and TV2 private FIFO reader |
| B2 | Reauthentication, phone uniqueness and proof retirement | SMS delivery and APK |
| B3 | Owner guard, 720h grace, authenticated cancellation and limited historical projection | Retention, re-enrollment and erasure approval |
| C1 | Fresh ACK, disband, terminated room, revoked admission | Android track retirement |
| C2 | Current OWNER can cancel former OWNER invitations | Android refetch |
| D1 | Session-bound QR, rotation, expiry, explicit revoke, discoverability | Camera and gallery integration |
| E1/E2 | DIRECT relay and local WebRTC plus isolated GROUP SFU | Android media, network and infrastructure |
| E3 | 30-second ringing, 90-day terminal batch, disband retirement | Android reconnect and participant media |
| E4 | TLS TURN and local SFU experiments | Android relay and infrastructure |

Migration inventory: 501 requests, 502 account challenges, 503 group closure, 504 QR, 505 calls, 506 closed owner invariant, 507 request consent origin, 508 account grace, 509 QR issuing session, 510 call retirement, 511 isolated signaling, 512 admission order for new calls, 513 private dispatch, 514 disconnect, 515 SFU admission, 516 recovery intake, 517 fresh call binding, 518 foreground calls, 519 addressed QR. Migration 509 retires earlier unbound QR tokens. Use disposable local data only. See b/README.md and e/ICE.md before integration.

## TV2 transport check

From this checkout with Git object 1801c7275cc5e1192aa6e96ec5c47e9ae3fd8833, JDK 21 JAVA_HOME and GSON_JAR pointing at Gson 2.10.1, run `python "$p/a/tv2.py" $rt` after a/requests.py and before revoke. This compiles unchanged MessagingContract, PremiumInboxState and RequestTransport outside the checkout. A test exchange routes list/detail requests across two HTTPS nodes. It checks invalidation and subsequent refresh. Timing and mutations are deliberately unavailable in that bridge. Android expects exactly six request fields and a two-field page. Use X-Request-Created-At and X-Request-Expires-At from detail GET. REJECTED also returns X-Request-Rejected-At and X-Request-Resend-At. Parse UTC Instants. Refresh after reconnect and discard on scope changes or denial. Never treat a local clock as authorization. No installed TV2 HTTP timing bridge yet. Do not infer times from receipt of the page.

CallAdmission and RealtimeCalling.Contract require local scope, negotiated protocol and connection generation. The opt-in relay and lease issuer are isolated probes. See e/README.md. No public calling capability. Android lease requires epoch milliseconds and at most 90000 ms. Host media checks do not establish signaling acceptance.

## Evidence scope

probes.tsv records the 1e5ff296 upgrade suite, including its initial QR failure. See the 08725f33 release for previous hashes. results.json, suites.tsv and EVIDENCE.sha256 cover the new source. The intermediate b224f36c full run timed out waiting for GROUP 503. One standalone run skipped 12 GROUP cases without the runner. Use the full XML totals. The first focused run returned ENDED instead of MISSED when ordering recent calls. The test now fixes chronological fixture times and checks both ID and state. The exact cause of the original clock/order discrepancy is unconfirmed. Portable rerun checks are in portable.json in Git, outside the ZIP.

## Previous evidence

For the 6a39379a isolated artifact, see portable.json in Git for hashes and test outcomes. The first post-rotation verification returned 404. A second run of unchanged d/identity.py succeeded. The cause remains unresolved. GROUP lock timeout is also historically unresolved. No timeout assertion changed. For populated 510 to 512 use upgrade510.py before and after changing only the mounted artifact on a private copy. The script requires a disposable lab seeded with c/closure.py. Do not use against shared environments.

## Earlier unified lab 42e37893

Fresh run only. Default public discovery for calls, SFU and private challenges stays OFF.
Use the existing launcher below the extracted root, with additional Python cryptography and jsonschema dependencies.
Set NEXA_LOCAL_CALL_PROBE=1, NEXA_LOCAL_ACCOUNT_PROBE=1 and NEXA_LOCAL_SFU_PROBE=1 in a disposable shell before launch.
The SFU requires CALL. LiveKit v1.8.4 listens only inside Docker, behind the local CA proxy for control and signaling.
The private mailbox uses a per-run AES key and sends no SMS. Never distribute the run directory or provider secrets.
No destructive erasure. Migration 513 adds encrypted dispatch, 514 disconnect metadata and 515 SFU reconciliation.
The existing WSS schema and 114 example frames remain the TV2 reference. A replacement generation can reconcile
an ACCEPTED pre-offer call only within 60 seconds of a recorded disconnect, with the same session and current grants.
No prior SDP or ICE replay. Active media recovery, device TURN and cross-NAT are unverified.

From the extracted root after fixture provisioning, run e/recovery.py before e/relay.py, each with the run directory.
For e/automatic.py pass the run directory then a local Linux Python 3.12 SDK directory containing livekit==1.0.20
and dependencies. Repeat with --logout for session retirement. The probe never controls the SFU directly.
Only the backend issues room tokens and invokes RemoveParticipant and DeleteRoom.
Use b/historical.py on a separate disposable instance as it advances B's synthetic grace clock.
Run b/lifecycle.py last as it changes C's credentials. Both require isolated accounts.
Authorized canonical HISTORY may opt into X-Deleted-Author-Projection: 1 to get X-Deleted-Author-Messages
listing only finalized authors' message UUIDs on this page. No author profile data is returned by the header.
QR rotation 404, historical GROUP timeout and DIRECT media 404 remain ROOT_CAUSE_UNRESOLVED.
