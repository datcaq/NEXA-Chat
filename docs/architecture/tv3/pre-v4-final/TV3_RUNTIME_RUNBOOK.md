# Local disposable runtime
Use Docker Desktop Linux containers, PowerShell 7 and Python with bcrypt, PyYAML, websocket-client and Pillow.
From the extracted archive run
```powershell
$rt = Join-Path $env:LOCALAPPDATA ("nexa-" + [guid]::NewGuid())
./launch.ps1 -Receipts -Directory $rt
$tools = "docs/architecture/tv3/final-runtime/runtime"
python "$tools/cross_node.py" $rt
python "$tools/public_settlement.py" $rt
if ($LASTEXITCODE) { throw "Public rollback regression failed" }
python "$tools/media_clock.py" $rt
if ($LASTEXITCODE) { throw "Clock guard failed" }
python "$tools/direct_relay.py" $rt
if ($LASTEXITCODE) { throw "Relay failed" }
python "$tools/public_receipts.py" $rt
if ($LASTEXITCODE) { throw "Receipts failed" }
python "$tools/direct_reliability.py" $rt
if ($LASTEXITCODE) { throw "Media reliability probe failed" }
python "$tools/receipt_retire.py" $rt
if ($LASTEXITCODE) { throw "Retirement failed" }
./launch.ps1 -Directory $rt -Stop
```
These destructive-to-fixture probes are for a fresh, private test run only. For Android use another fresh launcher directory and skip the Python probes. The launcher waits for health. Check docker compose -f "$rt/compose.yaml" ps. Omit -Receipts for the original registry. Use only a new directory. The first probe restarts the disposable DB and JVMs. Keep accounts.json and all private material local.
Use HTTPS 127.0.0.1 ports 36444 and 36445 with WSS /realtime and trust only the generated ca.pem in a dedicated test client. Legacy 36443.
Use separate local stacks on separate machines. No remote reachability is implied. Stop retains private files.

## Premium serving verification
Use a fresh directory and stop any previous local stack before reusing ports. Keep client trial and disposable lab flags false. This server mode uses the serving marker and the shared validated migrations, with no /api/lab route. The diagnostic write endpoints are for disposable tests only. They do not imply Android feature availability.
```powershell
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$rt=Join-Path $env:LOCALAPPDATA ("nexa-"+[guid]::NewGuid())
./launch.ps1 -Premium -Directory $rt
$tools="docs/architecture/tv3/final-runtime/runtime"
foreach ($case in "cross_node","serving_premium","reaction_disabled","public_receipts","serving_sync","serving_files","serving_restore","receipt_retire") {
    python "$tools/$case.py" $rt
}
./launch.ps1 -Stop -Directory $rt
```
The clone stays inside the disposable PostgreSQL instance until shutdown. The retirement probe changes fixture state. Use a separate fresh run for the APK. Preserve the local CA and verify SAN and validity. Never transfer private files. Do not reuse the DB for production.

## Isolated laboratory profile
Run from the ZIP root with a different private directory. The launcher starts containers only. The full probe creates the synthetic accounts, restarts the lab and exercises the clone restore.
```powershell
$lab = Join-Path $env:LOCALAPPDATA ("nexa-lab-" + [guid]::NewGuid())
./launch.ps1 -Lab -Directory $lab
python docs/architecture/tv3/final-runtime/runtime/probe.py $lab
if ($LASTEXITCODE) { throw "Probe failed" }
./launch.ps1 -Stop -Directory $lab
```
Trust only that lab's ca.pem. HTTPS loopback ports 33444 and 33445, legacy 33443. Do not connect production or serving clients to lab routes. Keep private credentials and generated TLS files outside Git.

## Explicit protocol trial
Use a fresh lab on the loopback ports above, with no other lab running.
```powershell
$trial = Join-Path $env:LOCALAPPDATA ("nexa-trial-" + [guid]::NewGuid())
./launch.ps1 -Lab -WireTrial -Directory $trial
python docs/architecture/tv3/final-runtime/runtime/probe.py $trial --wire-trial
if ($LASTEXITCODE) { throw "Trial failed" }
```
Only app and replica opt into the protocol trial. The ordinary laboratory profile remains on nexa.premium.lab.v1. Never use the trial against serving or a shared database. The trial does not advertise read-receipt.v1.

## Unsolicited delivery
After the complete wire trial probe and before stopping the same private stack, run
```powershell
python docs/architecture/tv3/final-runtime/runtime/live_push.py $trial
if ($LASTEXITCODE) { throw "Push probe failed" }
./launch.ps1 -Stop -Directory $trial
```
Use the lab flag explicitly. The sender uses existing authorized writers. The recipient subscribes on the other JVM and sends no timeline.sync. Each frame must match a persisted snapshot row. These are synthetic test inputs, not Android acceptance.

Run once in a fresh disposable stack. The rollback probe creates a synthetic upload, expires a second one, and installs a transaction failure trigger scoped to the first UUID. Its independent sequence witnesses linkage before rollback. Both objects are dropped in finally. Never point at shared data.
