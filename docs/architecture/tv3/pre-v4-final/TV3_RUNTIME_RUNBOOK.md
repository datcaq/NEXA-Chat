# Local disposable runtime
Use Docker Desktop Linux containers, PowerShell 7 and Python with bcrypt, PyYAML, websocket-client and Pillow.
From the extracted archive run
```powershell
$rt = Join-Path $env:LOCALAPPDATA ("nexa-" + [guid]::NewGuid())
./launch.ps1 -Directory $rt
$tools = "docs/architecture/tv3/final-runtime/runtime"
python "$tools/cross_node.py" $rt
python "$tools/direct_reliability.py" $rt
./launch.ps1 -Directory $rt -Stop
```
Use only a new directory. The first probe restarts the disposable DB and JVMs. Keep accounts.json and all private material local.
Use HTTPS 127.0.0.1 ports 36444 and 36445 with WSS /realtime and trust only the generated ca.pem in a dedicated test client. Legacy 36443.
Use separate local stacks on separate machines. No remote reachability is implied. Stop retains private files.
