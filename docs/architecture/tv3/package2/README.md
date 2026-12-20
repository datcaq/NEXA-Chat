# TV3 Package 2 isolated candidate · partial
Use a separate machine or VM with free loopback ports 36443–36445. Never stop or replace the TV1/TV2 stack. Docker Compose, PowerShell 7, Python 3.11+ with bcrypt, PyYAML, websocket-client and Pillow are required. Keep the new private run directory outside the ZIP. It contains local keys and disposable credentials. Do not upload it. TLS probes trust only the generated CA.

From the extracted root in PowerShell, with Python assertions enabled

```powershell
$ErrorActionPreference="Stop"
$PSNativeCommandUseErrorActionPreference=$true
$rt=Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
$p="docs/architecture/tv3/package2"
./launch.ps1 -Package2 -Directory $rt
python "$p/d/identity.py" $rt
python "$p/c/closure.py" $rt
python "$p/c/race.py" $rt
foreach ($mode in "send","close","revoke","media","accept","transfer") {
    python "$p/c/controlled.py" $rt $mode
}
python "$p/c/media_retire.py" $rt
python "$p/c/unread.py" $rt
python "$p/off.py" $rt
./launch.ps1 -Stop -Directory $rt
```

Only the two progress nodes enable diagnostic group closure and QR. Port 36443 remains the control. No new Package 2 capability or socket event is advertised. The original serving OpenAPI and event schema are under docs/architecture/tv3/final-runtime. See docs/architecture/tv3/package2 for the isolated OpenAPI supplement, vectors and registry. The A proposal cannot run without an owner policy. B requires a verification provider, reviewed recovery matchers and retention rules. C needs the inviter/owner decision and active call handling. D needs token policy and Android confirmation. E requires bilateral signaling and device media validation. See e/ICE.md. No WebRTC acceptance.

TV1 should keep features hidden until discovery and policy approval. TV2 should retain the existing socket parser and coordinate request semantics and call transport before binding. No automatic consent or friendship. Test-only QR TTL is 300 seconds. The QR probe expires current disposable codes. Run only against this launcher.

Migration inventory is under backend/src/main/resources/package2. The JAR applies 501–506 through package2_history in isolated mode. Version 506 replaces the owner assertion function for disbanded groups in this database only. Do not downgrade in place. Restore the original pre-upgrade backup into a fresh database if needed. upgrade.py compares populated tables before and after switching binaries and verifies a private dump clone. Its failure probe exercises transactional DDL, not a simulated failed Flyway deployment.

## Approved C1 acknowledgment

On an isolated Package 2 node a newly committed GROUP TEXT operation returns HTTP 201 with messageId, clientMessageId, serverSequence (decimal string) and persisted=true. Bind the ACK only to that operation. Disband invalidates the room even if the sender just received an ACK. Reconnect must resolve current membership. Do not reveal retained history, cached payload or attachments from a retired period. Existing session revocation and replay checks remain mandatory. No change to the WSS protocol or to legacy nodes.

The controlled probe holds SHARE locks on the message or closure table on this disposable database only. A third session checks pg_blocking_pids and observes committed message count, stream watermark and closure count before either barrier is released. The old unmodified race.py remains a separate test. Run fresh cross_node.py before creating unrelated conversations. On a populated database use c/unread.py to verify both local changes and the prior global baseline, including null for any unknown contributing conversation.

## Acceptance matrix for tested source 4f72c381

| ID | Backend evidence | Activation and Android |
|---|---|---|
| A1 | Implemented request lifecycle, PostgreSQL service checks | Policy and transport blocked |
| A2 | Cooldown injection, consent direction and persistent consent checks | Policy and transport blocked |
| B1 | Recovery mailbox, bounded dispatch, replay, rate limits | Provider, queue and anonymous admission blocked |
| B2 | Phone proof, collision rollback and revocation tests | Provider and device tests pending |
| B3 | Idempotent intent only | Destructive worker deferred |
| C1 | Isolated TEXT ACK verified for both orders and session loss. Negative MEDIA settlement, transfer and accept checked | No public key. Android pending. Active call handling deferred |
| C2 | Isolated OWNER cancel, stale period and accept race | Inviter policy pending |
| D1 | Rotating current-authority identity verification | Scanner and token policy pending |
| E1 | DIRECT ledger and negotiation guard | Signaling blocked |
| E2 | GROUP ledger and participant checks | Signaling and active call retirement blocked |
| E3 | Scoped internal history and lifecycle | Reconnect, missed calls and retention pending |
| E4 | Host ICE and TLS TURN relay, two local peers | Mobile audio/video and SFU deferred |

The evidence index covers logs held by the test runner. The ZIP includes the sanitized observations. In probes.tsv, cc2-send.log and cc2-close.log record the old binary, cx-* records the fixed binary. For the SEND-first case the independent transaction observed 1|1|0 while closure was blocked. After closure the snapshot was 1|1|1. The old 404 became 201. A revoked session yielded 401. With closure first the snapshot stayed 0|0|1 and the operation returned 404. These results rely on PostgreSQL visibility and lock waits, independent of clocks.

Android handoff for TV1 and TV2 — correlate HTTP 201 by clientMessageId, use the exact persisted identity once, and discard access on subscription.retired. Retry requires a live period. Preserve nullable global unread while any contributing conversation has unknown progress. No changes to socket names, capability keys, or Android sources. Keep unadvertised modules hidden. See PACKAGE2-DECISIONS.md.

An initial portable revocation probe failed its concealment assertion. Its log lacked an HTTP status and showed different PIDs for the presumed and actual disband writer. It could not establish the intended order. The revised probe requires the exact conversation SQL in the wait graph and the same disband PID at both barriers. The original race.py is unchanged. The first failed attempt is indexed as cz-revoke.log. No server change was made between the attempts.

The second packaging run caught an indirect PID at the table barrier. Require direct lock edges for both SHARE barriers and use recursive waits only for the conversation queue. The existing same-PID assertion is retained. See cx3 logs for a run with the indirect PID numerically lower than the disband PID.
