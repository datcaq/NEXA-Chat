# TV3 Day 7 LAN HTTPS/WSS staging

**LAN STAGING PARTIAL.** The approved LAN listener is live. HTTPS and authenticated WSS passed from the laptop using its Wi-Fi address. Peer Wi-Fi reachability and two physical Android devices remain unverified.

| Item | Verified value |
| --- | --- |
| Integration branch | `integration/tv3-day7-lan-https-wss`. Exact published HEAD is in `git-heads.txt` in the evidence bundle. |
| Base | `40a6e51d94b9c03af94565ba2ed5877f1b724fd3` |
| Approved source, mounted JAR SHA-256 | `99456395b5a502b816294b1d9eeacb0303b9e62b`, `a147894d5f3265450926c3ba5f2e7fde1c3a7194a78e0140fdeded2c30326929` |
| Wi-Fi | `192.168.1.17/24`, subnet `192.168.1.0/24`, gateway `192.168.1.1`, Private profile after explicit authorization |
| Origin | `https://192.168.1.17:18443` and `wss://192.168.1.17:18443/realtime` |
| Compose | Project `nexa-day7-android-local`, database `nexa_day7_android_disposable`, PostgreSQL `16.16`, volume `nexa-day7-android-local_pgdata` |
| Firewall | Inbound TCP `18443`, local `192.168.1.17`, remote `192.168.1.0/24`, Wi-Fi on Private, edge traversal disabled |

The Compose override adds one Caddy-only LAN binding. Existing loopback HTTP and HTTPS remain available. Auth, Contacts and DIRECT REST share the LAN origin. Caddy forwards the authenticated requests and upgrades `/realtime`. The app and PostgreSQL container IDs and volume were preserved during the Caddy-only cutover. PostgreSQL has no host binding. Both tunnel profiles are inactive. [Compose override](../../../backend/staging/compose.lan.yaml).

The approved IP is used directly so Android needs no invented LAN DNS name. No owned hostname or DNS authority was available for public certificate validation, so the deployment uses the existing disposable private CA. The leaf SANs are `IP:192.168.1.17` and `DNS:nexa-stage.test`. The final leaf SHA-256 is `3a5683fcdddde77580393af029a309d73675bac3bc20d79928e921fe8d26eb77` and it expires on 2026-12-08 at 16:24:09 UTC. The CA SHA-256 is `f62f67cc9c4cf93654190e44dcb09cc5d6918189acd96a762dae015fd4462bd7` and it expires earlier, on 2026-12-08 at 15:33:52 UTC. The first proxy cutover rolled back after an IP client without SNI received a TLS alert. The verified cutover sets Caddy's `default_sni` to the LAN IP. Hostname and IP validation remain enforced. [Caddy global TLS options](https://caddyserver.com/docs/caddyfile/options).

## G1–G6 results

| Gate | Result |
| --- | --- |
| G1 loopback | PASS before and after cutover. Verified TLS, JWKS 200, anonymous profile and WSS rejection. |
| G2 LAN HTTPS | PASS from the laptop using the LAN IP with certificate and SAN verification. A/B/C login and own profile both returned 200. A separate Wi-Fi peer has not tested the route. |
| G3 LAN WSS | PASS from the laptop. Invalid bearer returned 401. A/B/C got distinct READY generations. A/B subscribed to the canonical DIRECT and C received concealed 404. |
| G4 A/B/C | PASS from the laptop. Existing friendship persisted, A opened DIRECT and B reopened the same conversation. PostgreSQL shows three accounts, one active friendship, two A/B DIRECT grants and no C relationship pair. Old bearers were rejected after logout. |
| G5 phones | NOT RUN. ADB listed no attached devices. Wi-Fi client isolation remains unverified. |
| G6 evidence preparation | READY. Verified two A/B history intervals at watermark 0 and no sent messages. Physical SEND, ACK, LIVE and history recovery remain pending. |

The focused host probe logged six PASS checkpoints and exit 0. The TCP bind and both SAN paths were verified separately. Existing test account credentials and Auth fixture records were reused. The authenticated OPEN created the A/B DIRECT conversation `a373cbbf-88ba-4194-a657-977fa35bb774` and two A/B authority grants. The initial conversation had zero history intervals, and the recipient admission code requires a visible interval to deliver LIVE. With watermark 0, we used the existing fenced history mode once. PostgreSQL confirmed two active intervals, zero messages and the same three accounts after the change.

## Device handoff and evidence

1. Give TV2 the exact [handoff JSON](TV3_DAY7_LAN_STAGING_HANDOFF.json) and the exported public `NEXA-Day7-Disposable-CA.cer`. Verify the CA fingerprint printed above before installing it via Android security settings on the authorized test devices. The CA signing key and Caddy leaf key stay in the private laptop runtime.
2. On TV2's approved WSS-capable Android revision, confirm the TV1 debug trust configuration is present and run `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest -PnexaAuthBaseUrl=https://192.168.1.17:18443/ -PnexaContactsRemote=true -PnexaContactsDemo=false -PnexaDisposableUserCa=true`. Include `-PnexaDeviceB=true` for the distinct Device B package. Record the APK hashes. Both devices use the same origin and normal hostname validation. [Device B build and debug trust runbook](https://github.com/datcaq/NEXA-Chat/blob/d8ca865344d07b6ebf8cff2d16d356866bd15799/docs/TV1-DAY7-DEVICE-B.md).
3. Join both physical phones to the approved Wi-Fi. Check TCP 18443, verified HTTPS and authenticated WSS on each phone. Record device IDs, Android versions, UTC timestamps, APK digests and observed READY generations. If a phone cannot reach the laptop, check the Wi-Fi client isolation setting and the phone's active network. Device A uses `+12025550151`, Device B uses `+12025550152`, and outsider C uses `+12025550153`. Use the existing protected handoff for passwords.
4. Use the existing canonical conversation and its two prepared history intervals. Test A/B SEND, committed ACK, authorized LIVE, duplicate retry, reconnect and REST history. Correlate conversation, operation, message IDs and sequences with the database query below. Record C's concealed denial and both devices' revocation behavior. Keep JWTs, passwords and message bodies out of artifacts. [Wire R1](../../TV2-D7-WEBSOCKET-WIRE-R1.md).

```powershell
$base = @('compose','-p','nexa-day7-android-local','-f','backend/staging/compose.yaml')
# Load the existing private compose.env. Use the permitted conversation ID.
$conversationId = 'a373cbbf-88ba-4194-a657-977fa35bb774'
Get-Content -Raw backend/staging/verify-correlation.sql |
  docker @base exec -T db psql -X -v ON_ERROR_STOP=1 -U nexa_staging `
    -d nexa_day7_android_disposable -v "conversation_id=$conversationId"
```

## Rollback and limits

To return to loopback, load the original private `compose.env` and run `docker @base up -d --no-deps --wait proxy` with the base file alone. Verify HTTPS on `nexa-stage.test:18443`. From an elevated PowerShell session, remove only `NEXA-Day7-Android-HTTPS` and restore the Wi-Fi profile to its original Public setting if this lab no longer needs Private. Keep the existing Compose project and volume. Before a later session, recheck the Wi-Fi IP and renew both the disposable certificate and CA before effective chain expiry. An IP change requires a matching new SAN, firewall scope and Android build configuration.

Evidence and manifests are under `test-artifacts/day7-lan-staging/`. Use `lan-host-probe.log` for Auth/WSS and PostgreSQL counts, `firewall-rule.txt` for Windows scope, `https-host-checks.txt` for the two verified TLS paths, and `SOURCE.sha256` and `EVIDENCE.sha256` for integrity.
