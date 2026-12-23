# Shared HTTPS and WSS staging

**BLOCKED on 2026-12-15.** No candidate deployment. The existing nexa-day7-android-local proxy still binds 127.0.0.1 and 192.168.1.17 on TCP 18443. Its mounted backend.jar SHA-256 is a147894d5f3265450926c3ba5f2e7fde1c3a7194a78e0140fdeded2c30326929. No verified mapping from that binary to a source commit. The leaf SAN contains nexa-stage.test and 192.168.1.17. It expired 2026-12-08T16:24:09Z. SslStream rejected the chain with RemoteCertificateChainErrors. ADB reported zero authorized devices. No credentials sent or TLS override used.

## Disposable deployment procedure

Use source 1ee61f3664b5e3b455eeeeab22171dc565b28b05. The optional [overlay](../../../backend/staging/compose.closure.yaml) depends on the base Compose file. It selects the disposable profile. Use only with approved candidate scope, a new project and fresh empty volume. The existing LAN stack must remain separate. The overlay configuration resolved and all 14 ordered SQL files bootstrapped an isolated PostgreSQL 16.16 container with networking disabled. The initial shell script run failed with CRLF. The successful run used the tracked LF bytes. No end-to-end Compose application run is claimed.

TV3 and the host owner must provision a trusted hostname, valid chain with matching SAN, approved bind address and vacant ports. Set NEXA_STAGE_HOST, NEXA_BIND_ADDRESS, NEXA_HTTP_PORT, NEXA_HTTPS_PORT and NEXA_STAGE_DIR outside Git. Follow the [host procedure](TV3_DAY7_LAN_STAGING_REPORT.md) for Caddy, app.env, signing files, db-password, protected TLS files and disposable accounts. Use independent high-entropy Base64 cursor keys for DIRECT REST and GROUP, including NEXA_MESSAGING_GROUP_CANDIDATE_CURSOR_KEY. Keep secrets out of CLI arguments. Place the verified JAR in that private release directory.

Run only after authorization from the repository root in PowerShell with the approved environment loaded.

```powershell
$project = 'nexa-closure-' + [guid]::NewGuid().ToString('N')
$opts = @('-p',$project,'-f','backend/staging/compose.yaml','-f','backend/staging/compose.closure.yaml')
docker compose @opts config --quiet
if ($LASTEXITCODE) { throw 'Invalid configuration' }
docker compose @opts up -d --wait db app proxy
if ($LASTEXITCODE) { throw 'Startup failed' }
docker compose @opts exec -T app sha256sum /run/stage/backend.jar
curl.exe --silent --show-error --output NUL --write-out '%{http_code}' "https://${env:NEXA_STAGE_HOST}:${env:NEXA_HTTPS_PORT}/api/v1/users/me"
```

Compare the mounted hash with the [closure report](TV3_FINAL_P0_BACKEND_CLOSURE_REPORT.md). Require 401 before login. Verify HTTPS login and WSS from both devices, correlate request IDs, ACK message ID and server sequence against PostgreSQL, then repeat history after restart. Check account C isolation. All shared-host checks remain NOT RUN for this candidate.

To stop the new project use `docker compose @opts down` without volume removal. Preserve the database and logs for investigation. Recover using a separate clean project from a verified snapshot and corresponding JAR. Never downgrade a live schema or rerun bootstrap against populated storage.
