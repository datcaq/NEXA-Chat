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
python "$p/off.py" $rt
./launch.ps1 -Stop -Directory $rt
```

Only the two progress nodes enable diagnostic group closure and QR. Port 36443 remains the control. No new Package 2 capability or socket event is advertised. The original serving OpenAPI and event schema are under docs/architecture/tv3/final-runtime. See docs/architecture/tv3/package2 for the isolated OpenAPI supplement, vectors and registry. The A proposal cannot run without an owner policy. B requires a verification provider, reviewed recovery matchers and retention rules. C needs the inviter/owner decision and active call handling. D needs token policy and Android confirmation. E requires bilateral signaling and real ICE, relay and media validation. See e/ICE.md. No WebRTC acceptance.

TV1 should keep features hidden until discovery and policy approval. TV2 should retain the existing socket parser and coordinate request semantics and call transport before binding. No automatic consent or friendship. Test-only QR TTL is 300 seconds. The QR probe expires current disposable codes. Run only against this launcher.

Migration inventory is under backend/src/main/resources/package2. The JAR applies 501–506 through package2_history in isolated mode. Version 506 replaces the owner assertion function for disbanded groups in this database only. Do not downgrade in place. Restore the original pre-upgrade backup into a fresh database if needed. upgrade.py compares populated tables before and after switching binaries and verifies a private dump clone. Its failure probe exercises transactional DDL, not a simulated failed Flyway deployment.

## Unresolved runtime checks
C1 race.py failed after cancel/accept returned 204/409 CANCELLED. Disband/send returned 204/404 with one retained row. Database observation showed message xmin 2377, created 08:21:49.508268 UTC, closure xmin 2378 at 08:21:49.513524 UTC, end at 08:21:49.515320 UTC. These timestamps do not prove commit order. Investigate storage versus final disclosure under a controlled pause. Keep the assertion unchanged. Do not rely on this endpoint for release.
The first cross_node.py run expected global unread 1 on a populated upgrade database and failed. Use a fresh installation for this baseline check. See publication evidence for extracted ZIP results. EVIDENCE.sha256 indexes private runner output by relative path. Only sanitized probe summaries are distributed.
