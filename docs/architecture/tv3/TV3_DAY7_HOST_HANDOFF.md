# TV3 Day 7 staging host handoff

The isolated staging stack is ready for deployment to an approved host. External acceptance is blocked pending an authorized staging host, a stable DNS name, ingress access and two Android devices on an external network.

| Repository input | Exact source |
| --- | --- |
| Executable source on `integration/tv3-day9-websocket-outbox-readiness` | `99456395b5a502b816294b1d9eeacb0303b9e62b` |
| Official report and handoff branch base | `859a6aa9cce7c0991d754c1d6608b67466ce0201` |
| Previous TV3 Day 8 | `b0d395bdb9c8c30210a7ab7465611a3b1fc903dc` |
| TV2 WebSocket | `e322c2b4dbb770cd83c9650b3d9ed00a16f352e2` |
| Verified executable JAR SHA-256 | `a147894d5f3265450926c3ba5f2e7fde1c3a7194a78e0140fdeded2c30326929` |
| Runtime | Java 21, Spring Boot 3.5.16, PostgreSQL 16.16, Caddy 2.10.2 |

Sources include the [official report](TV3_DAY7_OFFICIAL_REALTIME_FINAL_REPORT.md), [WebSocket Wire R1](../../TV2-D7-WEBSOCKET-WIRE-R1.md) and [machine-readable handoff](TV3_DAY7_HOST_HANDOFF.json). Use the handoff commit and verified remote ref in `git-heads.txt` for infrastructure provenance. The approved backend JAR stays byte-for-byte fixed.

## H01–H06 acceptance

The official report labels H01 source, H02 backend, H03 connectivity, H04 accounts, H05 support and H06 fixtures. The table maps those deliverables to the expanded host provisioning requirements.

| Requirement | Inherited evidence | Implementation and verification | External state and owner |
| --- | --- | --- | --- |
| H01 shared HTTPS/WSS host | Exact combined source and loopback TLS harness | Digest-pinned Compose, Caddy proxy, same-origin REST/JWKS and `/realtime`, bounded resources and restart recovery | Blocked on approved host and DNS. Infrastructure owner grants access. TV3 deploys. |
| H02 TLS and Android trust | Explicit trust for disposable harness certificates | HTTPS and WSS use TLS with SNI and hostname validation in the loopback probe. Public CA issuance and renewal depend on the final hostname. | Public issuer, SAN, expiry, renewal and Android trust pending. TV3 verifies after provisioning. |
| H03 external accessibility | Prior loopback access only | Compose binds explicit IP and ports. PostgreSQL stays on the private Docker network. | External DNS, firewall, HTTPS/WSS and connectivity pending. Network owner and TV3 verify. |
| H04 A/B/C fixtures | Approved isolated fixture SQL and persistent Contacts | Independent JWT sessions, A/B friendship and DIRECT, C history/subscription 404 verified on Docker PostgreSQL | TV3 provisions fresh accounts on shared staging and delivers credentials privately. TV1/TV2 verify with their devices. |
| H05 persistence correlation | Accepted C5, revocation and WSS regression evidence | Verified PostgreSQL visibility at ACK, LIVE, no replay duplicates, exact sequences after reconnect and restart, REST history and logout. The read-only query emits correlation identifiers without message bodies. | Android-to-PostgreSQL correlation and shared-host checks pending. TV3 correlates with TV1/TV2. |
| H06 host and Android handoff | TV1 Device B runbook and TV2 Wire R1 | Versioned configuration, operator instructions and machine-readable status | Endpoint-configured build, Device B and owner acceptance pending. TV2 owns APK, TV1 owns Device B. |

## Deploy to the approved staging host

1. Use an approved Docker Compose host. Set DNS A to the authorized public IPv4 address. Publish AAAA only after the IPv6 listener, Docker publish path and firewall have been verified. Allow inbound TCP 80/443 from the approved staging test networks and ACME validators as required for the selected certificate challenge. Keep TCP 8080, 2019 and 5432 private. The runtime Docker daemon and its socket stay accessible only to staging operators.
2. Use a new, access-controlled directory outside Git and a unique Compose project beginning with `nexa-day7-`. Place the verified JAR at `backend.jar`, a random database password in `db-password`, and the staging-only RSA signer and public key in `auth-private.pem` and `auth-public.pem`. Write the matching RS256 JWK to `public/.well-known/jwks.json`. Its `kid` must match Auth configuration, and its modulus and exponent must derive from the public key. The loopback script shows the exact OpenSSL and encoding steps for an RSA key with exponent 65537. Create the empty `tls/` directory for the mount. Leave `NEXA_CADDY_TLS` unset to request automatic publicly trusted TLS and keep the `caddydata` volume across app updates.
3. Create the private `app.env` with `NEXA_AUTH_ISSUER`, `NEXA_AUTH_SIGNING_KID`, `NEXA_MESSAGING_DIRECT_REST_CURSOR_KEY` (Base64 for 32 random bytes) and `NEXA_MESSAGING_DIRECT_REST_CURSOR_KEY_ID`. Use the JVM standard trust store with the public certificate. Loopback certificate overrides belong to the test runner only. Restrict the private release directory and Docker access. Run Compose with the dedicated project, never with inherited database overrides.

```sh
# Set STAGE_RELEASE, STAGE_HOST and STAGE_BIND in the operator shell first.
export NEXA_STAGE_DIR="${STAGE_RELEASE:?Select the private release directory}"
export NEXA_STAGE_HOST="${STAGE_HOST:?Select the approved DNS hostname}"
export NEXA_BIND_ADDRESS="${STAGE_BIND:?Select the approved IPv4 bind address}"
unset NEXA_HTTP_PORT NEXA_HTTPS_PORT NEXA_CADDY_TLS NEXA_STAGE_WSS_ENABLED
export STAGE_PROJECT=nexa-day7-android
compose() { docker compose -p "$STAGE_PROJECT" -f backend/staging/compose.yaml "$@"; }
compose config --quiet
compose up -d --wait --wait-timeout 130
compose ps
curl --fail --silent --show-error "https://$NEXA_STAGE_HOST/.well-known/jwks.json"
compose logs --no-color --tail 120 app proxy
compose restart app
```

Compose initializes only its own fresh volume and database `nexa_day7_android_disposable`. It applies the accepted V1, test-only DIRECT V2, Auth candidate and relationship candidate SQL files before app startup. Runtime Flyway is disabled for this disposable configuration. Start on a fresh volume to change schema inputs. Compose consumes the approved JAR without changing the application's default-off flags.

On a network outside the host, verify DNS and inspect TLS:

```sh
dig +short A "$NEXA_STAGE_HOST"
dig +short AAAA "$NEXA_STAGE_HOST"
openssl s_client -connect "$NEXA_STAGE_HOST:443" -servername "$NEXA_STAGE_HOST" \
  -verify_hostname "$NEXA_STAGE_HOST" -verify_return_error -showcerts </dev/null
openssl s_client -connect "$NEXA_STAGE_HOST:443" -servername "$NEXA_STAGE_HOST" </dev/null 2>/dev/null |
  openssl x509 -noout -issuer -dates -ext subjectAltName
```

Verify Caddy can issue and renew through the approved challenge path and inspect its issuance logs and persistent storage. Record hostname, issuer, SAN, expiration and DNS values after deployment. From an actual Android external network, exercise login, `connection.ready`, reconnect and bidirectional delivery. Use the platform trust store and the exact hostname throughout. [Caddy automatic HTTPS](https://caddyserver.com/docs/automatic-https) · [Caddy reverse proxy](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy).

For rollback, select the last healthy private release directory with its verified JAR and matching Auth/JWKS/cursor configuration, then rerun `compose up -d --wait`. Reuse the existing disposable volume only with compatible schema. With a staging maintenance window, rotate Auth signing material together with the matching JWKS and recreate the app. Revoke the old staging sessions and verify fresh login. To rotate the DB password, update the disposable database role and its password file together before recreating the app, or reset the dedicated disposable environment. Coordinate cursor-key change with consumers because existing cursors can expire or require a fresh history page. For final teardown confirm the project name and run `compose down --volumes` only on this disposable project. Remove the private release directory, retire test credentials and remove staging DNS/ingress when the test window ends.

## TV2 Android and TV1 Device B

- TV2 debug APK and instrumentation APK SHA-256 supplied by the owner are `4f26808cab7e442ca99d4059890e8a1edab678d95071fbeb5b8d4c45aa41283c` and `9090ff7ffec8cbc57b5fc7bf0e5478fc5411825c4efd37d6d22c116283cad34a`. Once the publicly reachable origin is verified, run `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest -PnexaAuthBaseUrl=https://<approved-host>/ -PnexaContactsRemote=true -PnexaContactsDemo=false` on the approved TV2 Android source. Derive REST from that origin under `/api/v1` and WSS from the same host/port at `/realtime`. Record fresh APK hashes after rebuilding. [TV1 Android configuration source](https://github.com/datcaq/NEXA-Chat/blob/ebd80fae32aa8682ca882a46d61b739e216a519c/app/build.gradle.kts).
- TV1 uses the serial-specific Device B build, independent B login, A/B Contacts friendship and the same HTTPS origin. Confirm READY contains the B actor and a fresh generation. Subscribe with that generation, verify LIVE in both directions, reconnect and reject the stale generation. C must receive concealed 404 for A/B history and subscriptions. Use the approved separate revocation fixture or relay mode to verify a revoked session and a relationship restriction independently. [TV1 Device B instructions](https://github.com/datcaq/NEXA-Chat/blob/d8ca865344d07b6ebf8cff2d16d356866bd15799/docs/TV1-DAY7-DEVICE-B.md).
- TV3 issues random, independent test passwords via the team's approved private channel and provides only the authorized devices with their stage logins. Fixture account numbers end in 0151, 0152 and 0153. Set the three `NEXA_DAY7_HASH_*` variables privately in the staging fixture process using backend-compatible `{bcrypt}` values. Transfer hashes via standard input as in `verify.py`. Run `backend/scripts/day7-android-fixtures.sql` on the empty dedicated database with `psql -X -v ON_ERROR_STOP=1`. A searches B, A requests friendship, B accepts, and both actors open the same canonical DIRECT. Apply the fixture script using `-v history=1` before sending. Dispose of the fixtures after the agreed Android test window.

## Correlate and reproduce

Use a fresh disposable project for the automated probe. The probe provisions A/B/C, restarts the app and cannot reset a populated fixture database. For a manual Android run, capture the permitted conversation UUID, client operation UUID, message UUID, sender UUID and sequence from the authenticated client. Keep tokens, credentials and message bodies out of evidence. Compare ACK and LIVE with authenticated `GET /api/v1/conversations/<conversation-id>/messages` and the SQL below. An exact retry of the same operation keeps the same ACK and one row. A fresh reply advances the sequence once. C receives 404 and a logged-out session receives 401.

```sh
compose exec -T db psql -X -v ON_ERROR_STOP=1 -U nexa_staging \
  -d nexa_day7_android_disposable -v "conversation_id=$CONVERSATION_ID" \
  < backend/staging/verify-correlation.sql
```

Run the reproducible loopback test with PowerShell 7, Java 21 (`JAVA_HOME`), OpenSSL, Docker Compose and Python with `bcrypt` and `websocket-client`:

```powershell
pwsh -NoProfile -File backend/staging/verify-loopback.ps1 `
  -Artifact backend/target/backend-0.1.0.jar `
  -EvidencePath D:/01_PROJECTS/Nexa-Chat/test-artifacts/day7-host-handoff/verified `
  -Python C:/Users/Phuc/Anaconda3/python.exe
```

The runner binds `127.0.0.1` only and uses `https://nexa-stage.test:18443` and `wss://nexa-stage.test:18443/realtime` with a disposable explicitly trusted test certificate. It records cert metadata, image identities, container health, PostgreSQL version, focused output and exits. See `verified/probe.log`, `verified/probe.exit`, `verified/tls-local.txt`, `verified/postgresql-version.txt` and `verified/compose-cleanup.exit` in the handoff evidence directory. Verify `SOURCE.sha256` against the published Git tree and `EVIDENCE.sha256` against the captured files. Historical C5, relationship race and Maven evidence remains linked from the official report. The executable source had no changes for this deployment configuration.

| Verification | PASS | FAIL | ERROR | SKIPPED | Exit |
| --- | ---: | ---: | ---: | ---: | ---: |
| Focused loopback checkpoints | 5 | 0 | 0 | 0 | 0 |
| External network and Android | Not run | — | — | — | — |

The loopback certificate issuer is `CN=nexa-stage.test`, the SAN is `DNS:nexa-stage.test` and it expires on 2026-12-07 at 07:26:29 UTC. It is a private test certificate. The final query showed exactly two persisted rows with distinct sequences 1 and 2. Authenticated WSS returned concealed 404 after the app was recreated with WSS off. The previous run exposed a probe assertion that counted the aggregate SQL output as a message row. The final run checks that aggregate separately.
