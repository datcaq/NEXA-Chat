# TV1 APK handoff

Tested source 725bf6fcabc647a23e10e038d011d26f23cd6560 · backend 88bda9396c609cfbc0f129ea76599b6bc4745603 · JAR nexa-tv3-725bf6f.jar · SHA-256 2a3f13ac69724b7bf93966e1412fbd77451e1201fd623bba6b5760a9088b3f10

Get the exact JAR asset from the TV3 consent Draft Release (repository write access required). Use the published commit containing this file. Run from the repository root on Windows PowerShell 7 with Docker Desktop, OpenSSL, Java 21, Python, bcrypt, PyYAML, Pillow and websocket-client. Use a clean isolated stack with free ports 36443–36445. Never use existing staging.

```powershell
$r='docs/architecture/tv3/final-runtime/runtime'
$rt=Join-Path $env:LOCALAPPDATA ('Consent-'+[guid]::NewGuid())
$jar="$HOME/Downloads/nexa-tv3-725bf6f.jar"
$sha='2a3f13ac69724b7bf93966e1412fbd77451e1201fd623bba6b5760a9088b3f10'
& "$r/start.ps1" -Serving -Directory $rt -Artifact $jar -ExpectedSha256 $sha
python "$r/serving_probe.py" $rt --provision
docker compose -f "$rt/compose.yaml" exec -T app sha256sum /run/stage/backend.jar
```

Launcher generates a private CA and PostgreSQL 16.16 with serving overlay. Trust only the generated public ca.pem on a debug client. Never export ca.key. Validate SAN and use https://10.0.2.2:36444 and wss://10.0.2.2:36444/realtime on the emulator on that host. Windows uses 127.0.0.1. No remote LAN exposure. Use private accounts.json under $rt locally only. A/B/C in fixture order, B discoverable. No permissions pre-seeded.

Use pinned APK, verify origin and checksum, send A→B friend request, accept on B, open both ways and exchange messages. Upload small PNG and normal PNG/JPEG via Photo Picker, reload profile, restart app service and reload avatar. Send sanitized request IDs and outcomes only. JPEG/PNG up to 2 MiB and 4096 per axis. Servlet multipart enabled, 3 MiB per file and 4 MiB total.

```powershell
docker compose -f "$rt/compose.yaml" restart app
# When finished
docker compose -f "$rt/compose.yaml" stop
```
