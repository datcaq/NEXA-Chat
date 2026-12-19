# Windows local run

Use PowerShell 7, Docker Desktop Linux containers, JDK 21 JAVA_HOME, Python 3.11+ and OpenSSL 3. Verify the ZIP SHA-256 against the Draft Release. Extract to a short path, open PowerShell there. Free localhost ports 36443-36445 and Docker subnets 10.239.218.0/27 and 10.239.218.32/27 are required.

~~~powershell
python -m pip install bcrypt PyYAML websocket-client Pillow
$private = Join-Path $env:LOCALAPPDATA ("NexaGroup-"+[guid]::NewGuid().ToString('N'))
./launch.ps1 -Directory $private
docker compose -f "$private/compose.yaml" ps
python docs/architecture/tv3/final-runtime/runtime/lifecycle.py $private
~~~

Run the probe once on fresh accounts only. It creates friendships, rooms and messages. All three JAR hashes must match results.json. Internal readiness expects HTTP 204. Only trust ca.pem on disposable debug clients. The generated CA expires after seven days. Keep accounts.json and private keys on this machine. Use https://10.0.2.2:36444/api/v1 and wss://10.0.2.2:36444/realtime in the local emulator. Replica 36445. Legacy 36443 does not expose lifecycle controls. Use 127.0.0.1 from Windows. Separate laptops do not share this database.

Stop with ./launch.ps1 -Directory $private -Stop. Keep the private directory protected. Use a fresh directory to reset. No shared migrations.
