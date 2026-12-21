# TV2 isolated AVD media

Use an independent test machine with Windows PowerShell 7, Docker Desktop Linux containers, Python and the Android SDK. Only the disposable lab supports this mode. Use a fresh directory and the engineering prerequisites in README.md. Do not modify shared DNS or the hosts file. Use a dedicated x86_64 read-only Android Emulator. The test DNS stub answers only nexa-stage.test and returns NXDOMAIN for other names. Stop it after the test. If loopback UDP 53 is unavailable, stop here. Never stop the system DNS service. Default lab and production do not use these listeners.

TV2 cfd9e1bd pins wss://nexa-stage.test:446. Keep that hostname, SNI and CA validation. The DNS stub maps it to the emulator host alias 10.0.2.2. Only GET signaling is forwarded from loopback TCP 446. The internal control listener is separate. The isolated SFU interface also uses 10.0.2.2 on its own Docker network to advertise the same ICE address as the emulator host alias. ICE UDP 37882 and TCP 37881 are forwarded 1:1 on loopback. This topology requires a free Docker subnet 10.0.2.0/29. No port publishes PostgreSQL or LiveKit administration. Do not use the Avd mode for LAN, physical devices or public networks.

From the extracted root, use one shell. Put adb, emulator and Go 1.26.5 on PATH. Only use an unoccupied emulator port.

```powershell
$p = "docs/architecture/tv3/package2"
$rt = Join-Path $env:TEMP ("private-"+[guid]::NewGuid().ToString("N"))
$env:NEXA_LOCAL_CALL_PROBE="1"
$env:NEXA_LOCAL_ACCOUNT_PROBE="1"
$env:NEXA_LOCAL_SFU_PROBE="1"
$env:NEXA_LOCAL_TURN_PROBE="1"
$env:NEXA_LOCAL_AVD_PROBE="1"
$env:NEXA_LOCAL_RECONNECT_PROBE="1"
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

The probe builder adds TCP4 to the default UDP4 Pion network list in a temporary hash-checked SDK copy. Allow UDP and TCP candidates. TCP-only previously worked with Pion but did not deliver Android remote media. The native probe is a standalone Linux amd64 process inside the AVD. Its two peers receive scoped tokens via stdin and use the per-run CA. It checks synthetic RTP reception, cutoff and room shutdown. TV2 must still bind GroupSfuHttp to a native Android LiveKit client using the trusted run CA for both signaling and validation. Do not disable TLS checks. Retire the client locally on authority loss. Verify actual APK rendering, microphone, camera, reconnect and track cleanup separately. See ../b/PROOF-HANDOFF.md before consuming fixture C. The host acceptance probe and TV2 proof harness each require a separate fresh C account.

## Clock gate

Run `python docs/architecture/tv3/package2/clock_preflight.py NEW_REPORT_PATH` from the extracted root before and after acceptance. Use a new path each time. This checks an isolated PostgreSQL 16.16 instance over a restart. A nonzero status blocks stable certification. Continue only private diagnostics. Do not change host or shared VM time to pass. Preserve every failure. Use an exclusive synchronized Docker host for acceptance. Do not interpret a clean short sample as a guarantee against later clock reversal.

## Native Android acceptance on TV2 ae7243bcb9e9893be30d02e7093a5ecf577a5d39

Use a fresh disposable run with the five opt-in variables above. Use an exclusive Windows AVD on 5582. No other apps or tests should use this proxy. The finalRelay harness intentionally restarts only this run's Caddy on CUT_PROXY_NOW. It verifies the JAR digest on both replicas and the installed APK digests. Build the two APKs in a separate unmodified TV2 checkout with JDK 21 and the Android SDK.

~~~powershell
# In the pinned Android checkout
./gradlew.bat -Ptv2LiveKitTest=true :app:assembleDebug :app:assembleDebugAndroidTest
$apk=(Resolve-Path app/build/outputs/apk/debug/app-debug.apk).Path
$test=(Resolve-Path app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk).Path
adb -s emulator-5582 install -g $apk
adb -s emulator-5582 install $test
# Back in the extracted ZIP root, on the same shell, before consuming any account
python "$p/e/native_trace.py" $rt prepare
python "$p/e/native_trace.py" $rt finalRemove $apk $test
python "$p/e/native_trace.py" $rt finalGroupLogout $apk $test
python "$p/e/native_trace.py" $rt finalRelay $apk $test
~~~

Run serially. Stop on failure and ensure no previous call remains active. The trace reports established loopback endpoint counts (Windows netstat counts both ends), Docker TCP sockets and coturn allocation-range UDP socket counts. A 701 on a single network is not a verdict. Inspect the forced phase after the proxy cut. TV2 asserts both selected candidates are relay, decoded tone and video on both sides. The initial direct connection alone is insufficient. TLS uses turns:10.0.2.2:5349?transport=tcp with the disposable CA, mandatory IP SAN and additional literal DNS SAN for the native hostname check. No relay ports forwarded. Only coturn's own private relay address is an allowed peer. STUN is UDP 3478. The GROUP SFU viewer must report both tone and video then cease reception on removal or logout. Its harness publishes return audio but checks only viewer decoding. Separate three-party and disband checks use the SDK lab. No physical or cross-NAT claim.

Never copy the run directory or private test inputs. On failure ensure the app-private cache input is gone. Terminate the disposable AVD and use launch.ps1 -Stop on the dedicated run only.

Cleanup only this dedicated instance and its generated run directory.

```powershell
adb -s emulator-5582 emu kill
Remove-Item -LiteralPath "$rt/dns.running" -ErrorAction SilentlyContinue
./launch.ps1 -Stop -Directory $rt
```
