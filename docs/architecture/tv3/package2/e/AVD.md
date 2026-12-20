# TV2 isolated AVD media

Use an independent test machine with Windows PowerShell 7, Docker Desktop Linux containers, Python and the Android SDK. Only the disposable lab supports this mode. Use a fresh directory and the engineering prerequisites in README.md. Do not modify shared DNS or the hosts file. Use a dedicated x86_64 read-only Android Emulator. The test DNS stub answers only nexa-stage.test and returns NXDOMAIN for other names. Stop it after the test. If loopback UDP 53 is unavailable, stop here. Never stop the system DNS service. Default lab and production do not use these listeners.

TV2 cfd9e1bd pins wss://nexa-stage.test:446. Keep that hostname, SNI and CA validation. The DNS stub maps it to the emulator host alias 10.0.2.2. Only GET signaling is forwarded from loopback TCP 446. The internal control listener is separate. The isolated SFU interface also uses 10.0.2.2 on its own Docker network to advertise the same ICE address as the emulator host alias. A single ICE TCP listener 37881 is forwarded 1:1 on loopback. This topology requires a free Docker subnet 10.0.2.0/29. No port publishes PostgreSQL or LiveKit administration. Do not use the Avd mode for LAN, physical devices or public networks.

From the extracted root, use one shell. Put adb, emulator and Go 1.26.5 on PATH. Only use an unoccupied emulator port.

```powershell
$p = "docs/architecture/tv3/package2"
$rt = Join-Path $env:TEMP ("private-"+[guid]::NewGuid().ToString("N"))
$env:NEXA_LOCAL_CALL_PROBE="1"
$env:NEXA_LOCAL_ACCOUNT_PROBE="1"
$env:NEXA_LOCAL_SFU_PROBE="1"
$env:NEXA_LOCAL_TURN_PROBE="1"
$env:NEXA_LOCAL_AVD_PROBE="1"
./launch.ps1 -Package2 -Directory $rt
$dns = Start-Process python -ArgumentList "$p/e/avd_dns.py","$rt/dns.running" -WindowStyle Hidden -PassThru
Start-Sleep -Seconds 1
if ($dns.HasExited -or !(Test-Path "$rt/dns.running")) { throw "DNS unavailable" }
Start-Process emulator -ArgumentList "-avd","Medium_Phone_API_37.0","-read-only","-no-snapshot","-no-window","-no-audio","-port","5582","-dns-server","127.0.0.1" -WindowStyle Hidden
adb -s emulator-5582 wait-for-device
adb -s emulator-5582 shell getprop sys.boot_completed
# Wait until output is 1 before proceeding.
adb -s emulator-5582 shell ping -c 1 nexa-stage.test
$env:GOOS="linux"
$env:GOARCH="amd64"
$env:CGO_ENABLED="0"
python "$p/e/avdpeer/build.py" "$rt/avdpeer"
adb -s emulator-5582 shell mkdir -m 700 /data/local/tmp/nexa-p2
adb -s emulator-5582 push "$rt/avdpeer" /data/local/tmp/nexa-p2/avdpeer
adb -s emulator-5582 shell chmod 700 /data/local/tmp/nexa-p2/avdpeer
python "$p/e/avd.py" $rt emulator-5582 "$rt/avdpeer" --video
python "$p/e/avd.py" $rt emulator-5582 "$rt/avdpeer" --video --logout
```

The probe builder adds TCP4 to the default UDP4 Pion network list in a temporary hash-checked SDK copy. Only ICE TCP is forwarded. Allow TCP candidates in the Android client. UDP-only negotiation failed in this environment. The native probe is a standalone Linux amd64 process inside the AVD. Its two peers receive scoped tokens via stdin and use the per-run CA. It checks synthetic RTP reception, cutoff and room shutdown. TV2 must still bind GroupSfuHttp to a native Android LiveKit client using the trusted run CA for both signaling and validation. Do not disable TLS checks. Retire the client locally on authority loss. Verify actual APK rendering, microphone, camera, reconnect and track cleanup separately. See ../b/PROOF-HANDOFF.md before consuming fixture C. The host acceptance probe and TV2 proof harness each require a separate fresh C account.

Cleanup only this dedicated instance and its generated run directory.

```powershell
adb -s emulator-5582 emu kill
Remove-Item -LiteralPath "$rt/dns.running" -ErrorAction SilentlyContinue
./launch.ps1 -Stop -Directory $rt
```
