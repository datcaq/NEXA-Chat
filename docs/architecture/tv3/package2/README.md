# TV3 Package 2 isolated candidate · partial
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

Migration inventory is under backend/src/main/resources/package2. The JAR applies 501–515 through package2_history in isolated mode. Version 506 replaces the owner assertion function for disbanded groups in this database only. Do not downgrade in place. Restore the original pre-upgrade backup into a fresh database if needed. upgrade.py compares populated tables before and after switching binaries and verifies a private dump clone. Its failure probe exercises transactional DDL, not a simulated failed Flyway deployment.

## Approved C1 acknowledgment

On an isolated Package 2 node a newly committed GROUP TEXT operation returns HTTP 201 with messageId, clientMessageId, serverSequence (decimal string) and persisted=true. Bind the ACK only to that operation. Disband invalidates the room even if the sender just received an ACK. Reconnect must resolve current membership. Do not reveal retained history, cached payload or attachments from a retired period. Existing session revocation and replay checks remain mandatory. No change to the WSS protocol or to legacy nodes.

The controlled probe holds SHARE locks on the message or closure table on this disposable database only. A third session checks pg_blocking_pids and observes committed message count, stream watermark and closure count before either barrier is released. The old unmodified race.py remains a separate test. Run fresh cross_node.py before creating unrelated conversations. On a populated database use c/unread.py to verify both local changes and the prior global baseline, including null for any unknown contributing conversation.

## Package 2 handoff

Policy is approved. Final APK remains frozen. Use the authenticated isolated probes only. Run the request fixture once on a new pair, before the QR block fixture. No SMS or public call transport is registered. No new WSS event is accepted. Preserve the serving schema and existing /realtime protocol.

| ID | Implementation and scope | Remaining dependency |
|---|---|---|
| A1 | SEND, GET, LIST, ACCEPT and REJECT on isolated HTTP | TV2 Android transport and discovery |
| A2 | Reverse conflict, cooldown, initiator-only OPEN, separate unread | Android reconnect |
| B1 | Test mailbox, bounded dispatch, anti-replay and session retirement | SMS OTP provider, encrypted durable dispatch and recovery transport |
| B2 | Reauthentication, phone uniqueness and proof retirement | SMS delivery and APK |
| B3 | Pending grace, owner guard, internal cancel and terminal batch | Re-enrollment, cancellation endpoint, erasure and history projection |
| C1 | Four-field fresh ACK, disband and ledger termination trigger | Active signaling and media disconnection |
| C2 | Current OWNER can cancel former OWNER invitations | Android refetch |
| D1 | Session-bound QR, rotation, expiry, explicit revoke, discoverability | Camera and gallery integration |
| E1/E2 | Opt-in DIRECT relay, local WebRTC and SFU experiments | Device media enforcement and GROUP SFU |
| E3 | 30-second ringing, 90-day terminal batch, disband retirement | Android reconnect and participant media |
| E4 | TLS TURN and local SFU experiments | Android relay and infrastructure |

Migration inventory: 501 requests, 502 account challenges, 503 group closure, 504 QR, 505 calls, 506 closed owner invariant, 507 request consent origin, 508 account grace, 509 QR issuing session, 510 call retirement, 511 isolated signaling, 512 admission order for new calls. Migration 509 retires earlier unbound QR tokens. Use disposable local data only. See b/README.md and e/ICE.md before integration.

## TV2 transport check

From this checkout with Git object 1801c7275cc5e1192aa6e96ec5c47e9ae3fd8833, JDK 21 JAVA_HOME and GSON_JAR pointing at Gson 2.10.1, run `python "$p/a/tv2.py" $rt` after a/requests.py and before revoke. This compiles unchanged MessagingContract, PremiumInboxState and RequestTransport outside the checkout. A test exchange routes list/detail requests across two HTTPS nodes. It checks invalidation and subsequent refresh. Timing and mutations are deliberately unavailable in that bridge. Android expects exactly six request fields and a two-field page. Use X-Request-Created-At and X-Request-Expires-At from detail GET. REJECTED also returns X-Request-Rejected-At and X-Request-Resend-At. Parse UTC Instants. Refresh after reconnect and discard on scope changes or denial. Never treat a local clock as authorization. No installed TV2 HTTP timing bridge yet. Do not infer times from receipt of the page.

CallAdmission and RealtimeCalling.Contract require local scope, negotiated protocol and connection generation. The opt-in relay and lease issuer are isolated probes. See e/README.md. No public calling capability. Android lease requires epoch milliseconds and at most 90000 ms. Host media checks do not establish signaling acceptance.

## Evidence scope

probes.tsv records the 1e5ff296 upgrade suite, including its initial QR failure. See the 08725f33 release for previous hashes. results.json, suites.tsv and EVIDENCE.sha256 cover the new source. The intermediate b224f36c full run timed out waiting for GROUP 503. One standalone run skipped 12 GROUP cases without the runner. Use the full XML totals. The first focused run returned ENDED instead of MISSED when ordering recent calls. The test now fixes chronological fixture times and checks both ID and state. The exact cause of the original clock/order discrepancy is unconfirmed. Portable rerun checks are in portable.json in Git, outside the ZIP.

## Previous evidence

For the 6a39379a isolated artifact, see portable.json in Git for hashes and test outcomes. The first post-rotation verification returned 404. A second run of unchanged d/identity.py succeeded. The cause remains unresolved. GROUP lock timeout is also historically unresolved. No timeout assertion changed. For populated 510 to 512 use upgrade510.py before and after changing only the mounted artifact on a private copy. The script requires a disposable lab seeded with c/closure.py. Do not use against shared environments.

## Unified lab 42e37893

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
