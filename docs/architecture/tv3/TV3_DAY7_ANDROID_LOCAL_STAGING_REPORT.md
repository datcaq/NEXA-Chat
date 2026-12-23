# TV3 Day 7 Android A/B staging on Windows

## Source and status

| Input | SHA |
| --- | --- |
| Local staging branch | `integration/tv3-day7-android-local-staging` |
| Handoff base | `79fe838c8e159343e9a6e878c4f1296741103c7c` |
| Accepted backend executable | `99456395b5a502b816294b1d9eeacb0303b9e62b` |
| Accepted realtime report | `859a6aa9cce7c0991d754c1d6608b67466ce0201` |
| Day 8 hardening | `b0d395bdb9c8c30210a7ab7465611a3b1fc903dc` |
| Executable JAR SHA-256 | `a147894d5f3265450926c3ba5f2e7fde1c3a7194a78e0140fdeded2c30326929` |

The release evidence records the exact published staging commit in `git-heads.txt`. See the [host handoff](TV3_DAY7_HOST_HANDOFF.md) for the approved Auth/JWKS and cursor configuration and the original acceptance record. The existing backend and Android source remain at their accepted versions.

| Readiness | Evidence |
| --- | --- |
| LOCAL | Docker loopback HTTPS/WSS and application authorization verified with PostgreSQL 16.16. |
| LAN | Laptop Wi-Fi IP was `192.168.1.17` on 2026-12-06. Windows classified Wi-Fi as Public. The Private-profile firewall rule and device reachability remain pending. |
| TUNNEL | Quick Tunnel anonymous smoke passed before and after connector restart. A named tunnel requires the approved Cloudflare hostname, route and token. |
| PUBLIC STAGING | Pending verified named endpoint and authorized test exposure. |
| ANDROID A/B | Pending two physical devices and a TV2 APK configured for the verified origin. ADB listed zero devices. |

## Runtime and operator commands

Compose pins Spring Boot's Java 21 runtime, PostgreSQL 16.16, Caddy and cloudflared. The staging database `nexa_day7_android_disposable` uses a named persistent volume. Only Caddy ports are mapped onto the laptop. PostgreSQL stays on the internal Docker network. The opt-in tunnel connects out through Cloudflare. The private Caddy ports 8081 and 8082 remain on the Docker network.

Use PowerShell 7, Docker Desktop, Java 21 with `JAVA_HOME`, OpenSSL and Python 3.13 or later with `bcrypt` and `websocket-client`. Use the JAR with the exact digest above. Choose a new evidence directory for each probe. The probe provisions isolated accounts and removes its containers, volumes, keys and credentials afterward.

```powershell
pwsh -NoProfile -File backend/staging/verify-loopback.ps1 `
  -Artifact backend/target/backend-0.1.0.jar `
  -EvidencePath ./day7-local-evidence `
  -Python $python
```

Loopback uses `https://nexa-stage.test:18443` and `wss://nexa-stage.test:18443/realtime`. The probe trusts the temporary CA and verifies the hostname. For service logs, use Compose with the same project and runtime environment. For a persistent manual Android session use a private release directory as in the host handoff, including the CA-signed Caddy leaf/key, matching JVM trust store, app.env, database password, JAR and the public JWKS. The runner has the exact temporary CA, SAN and key generation commands. Keep the CA signing key separate from the Caddy certificate/key directory. Configure the Docker project as follows.

```powershell
$env:NEXA_STAGE_HOST = 'nexa-stage.test'
$env:NEXA_BIND_ADDRESS = '127.0.0.1'
$env:NEXA_HTTP_BIND_ADDRESS = '127.0.0.1'
$env:NEXA_HTTP_PORT = '18080'
$env:NEXA_HTTPS_PORT = '18443'
$env:NEXA_CADDY_TLS = 'tls /run/tls/cert.pem /run/tls/key.pem'
# Set NEXA_STAGE_DIR to the private release directory first.
$stage = @('compose','-p','nexa-day7-android-local','-f','backend/staging/compose.yaml')
docker @stage up -d --wait
docker @stage logs --tail 120 app proxy db
docker @stage restart app proxy
docker @stage stop
```

After a regular stop, start with the same project to retain the disposable volume. After the Android session, remove only the confirmed dedicated project with `docker @stage down --volumes`. For a named profile, include `--profile named-tunnel` in `$stage` for start, restart, logs and shutdown.

### Mode A · Trusted LAN

Use a Wi-Fi network approved for the two test devices and set its Windows profile to Private only with the network owner's approval. Bind HTTPS only to the Wi-Fi IP and keep port 18080 on loopback. The stage cert needs an IP SAN for the current Wi-Fi IP plus `DNS:nexa-stage.test` for JVM JWKS. Install only the disposable public CA certificate on authorized devices and use the existing TV1 debug trust configuration. Use the exact LAN IP from that run.

```powershell
# On a trusted Private Wi-Fi, from an elevated PowerShell session.
$lanIp = '192.168.1.17' # Replace with the Wi-Fi IPv4 address verified for this run.
New-NetFirewallRule -Name NEXA-Day7-Android-HTTPS -DisplayName 'NEXA Day 7 HTTPS' `
  -Direction Inbound -Action Allow -Profile Private -Protocol TCP -LocalPort 18443 `
  -LocalAddress $lanIp -RemoteAddress LocalSubnet
pwsh -NoProfile -File backend/staging/verify-loopback.ps1 `
  -Artifact backend/target/backend-0.1.0.jar -EvidencePath ./day7-lan-evidence `
  -Python $python -LanAddress $lanIp
```

For the persistent manual device run, set `NEXA_BIND_ADDRESS` to `$lanIp` and `NEXA_CADDY_SITE` to `nexa-stage.test, https://<LAN-IP>`. Test HTTPS and native WSS from both devices on the approved subnet. Record TLS issuer, IP SAN, certificate expiration and external peer addresses in the private evidence. After shutdown remove the staging firewall rule and test CA from the devices.

### Mode B · Cloudflare Tunnel

For real device acceptance, the Cloudflare owner sets a stable approved hostname on a remotely managed tunnel and its service to `http://proxy:8081`. Place the token in `tunnel-token` under the private release directory with read access for the container user. Set `NEXA_CADDY_TUNNEL_IMPORT='import /etc/caddy/Caddyfile.tunnel'` and start the named profile. Keep the host ports loopback-only and enable Docker Desktop startup for laptop recovery. Verify the public leaf and chain with hostname validation, then verify REST and authenticated native WSS from another network. Restart the named connector and repeat the checks against the same hostname. [Cloudflare tunnel run parameters](https://developers.cloudflare.com/tunnel/reference/run-parameters/).

For a short Quick Tunnel smoke, append `-QuickTunnel` to the loopback command. It uses port 8082 for a fixed `/healthz` response and anonymous `/realtime` rejection. Caddy strips Authorization and Cookie there and rejects other paths. The probe stops the connector before provisioning fixtures. Execution review denied authenticated fixture traffic to an ephemeral hostname. The anonymous smoke tests constrained paths with no credentials or message payloads. A Quick Tunnel URL changes when the connector is recreated. Use the named route or approved LAN for APK configuration. [Cloudflare Quick Tunnels](https://developers.cloudflare.com/tunnel/get-started/quick-tunnels/).

## H01–H06 and Android handoff

| Requirement | Status and evidence |
| --- | --- |
| H01 executable and host | Digest-pinned laptop runtime exercised. Shared endpoint awaits approved LAN or named tunnel. |
| H02 TLS | Temporary CA and verified hostname on loopback. Official Android trust and TLS chain await the chosen endpoint. |
| H03 network | Private DB, app and management interfaces. No connected phones. |
| H04 A/B/C | Independent fixture JWTs and A/B friendship on the persistent database. C receives concealed 404 for history and subscription. |
| H05 PostgreSQL correlation | ACK appears after persistence, LIVE both directions, replay keeps two total rows with sequence 1/2, new WSS READY and stored history after PostgreSQL, application and Caddy restart. |
| H06 TV1/TV2 | Exact Android endpoint fields remain pending a usable LAN or named origin and device validation. |

TV2 should build from the approved Android source using `-PnexaAuthBaseUrl=<verified-HTTPS-origin>/ -PnexaContactsRemote=true -PnexaContactsDemo=false`. REST is `<origin>/api/v1`. Native WebSocket is `wss://<same-host-and-port>/realtime`. Verify `/.well-known/jwks.json`, anonymous `/api/v1/users/me` with 401, and then authenticated login, REST and WSS. Supply debug and instrumentation APK SHA-256 alongside the exact source SHA.

TV1 runs Device B with an independent login and obtains the disposable A/B/C credentials through the team's private channel. A searches B, sends the friend request, B accepts, and both open the same DIRECT conversation. Use the accepted fixtures and initial history interval procedure. Verify READY, send A to B and B to A, correlate LIVE and ACK against message UUID and sequence, retry the same client operation, reconnect, recover via REST, verify logout revocation and check C isolation. Record device identifiers, Android versions, APK digests, UTC timestamps and the chosen origin. Query the permitted conversation via `backend/staging/verify-correlation.sql` and record the two rows, sequence and watermark. Keep credentials and message bodies out of the report. [Device B runbook](https://github.com/datcaq/NEXA-Chat/blob/d8ca865344d07b6ebf8cff2d16d356866bd15799/docs/TV1-DAY7-DEVICE-B.md).

## Verification results

| Run | PASS | FAIL | ERROR | SKIPPED | Exit |
| --- | ---: | ---: | ---: | ---: | ---: |
| `local-final` checkpoint groups | 5 | 0 | 0 | 0 | 0 |
| `verified` Quick Tunnel plus loopback checkpoint groups | 6 | 0 | 0 | 0 | 0 |
| External Android, named endpoint and LAN peer | Not run | — | — | — | — |

The final authenticated loopback run used `https://nexa-stage.test:18445` and `wss://nexa-stage.test:18445/realtime`. The anonymous public route returned HTTPS 200 for `/healthz`, HTTP 401 for a WebSocket upgrade against `/realtime` and 404 for the REST API. Both temporary URLs were reachable with hostname verification from the laptop via Cloudflare and were closed after the probe. The public leaf issuer was Google Trust Services WE1, with SANs `trycloudflare.com` and `*.trycloudflare.com` and expiry 2027-03-03 at 23:00:34 UTC. The probe recorded the verified certificate chain SHA-256 values. The first run timed out waiting for the second URL. The successful rerun gave the route additional bounded time to become available.

The evidence directory contains startup and cleanup logs, TLS metadata, `probe.log`, PostgreSQL version and correlation rows, the exact commands, and `SOURCE.sha256` and `EVIDENCE.sha256`. Historical full Maven evidence remains available from the accepted executable report.
