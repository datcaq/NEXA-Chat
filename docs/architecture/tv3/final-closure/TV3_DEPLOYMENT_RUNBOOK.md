# Disposable TV3 deployment and recovery

## Before changes

Use the [verified runtime inventory](../TV3_FINAL_RUNTIME_MANIFEST.md) and [current preflight](TV3_STAGING_RUNTIME_HANDOFF.md). Check Wi-Fi address, subnet, gateway, private trust, free ports, CA validity, JAR digest and administrator-approved subnet rule. Stop if host identity or network authorization differs. Never expose PostgreSQL. Production flags remain off. No new SQL or database migration is part of this handoff.

The existing project uses the base Compose file plus closure and LAN overlays. The private release folder contains the original tested backend.jar, app.env, db-password, signing keys, JWKS, trust.jks and TLS files. It is outside Git. For a fresh deployment select a unique project and empty volume and check the guard in init-db.sh. The base script must be LF. Use the [bootstrap procedure](../TV3_SHARED_STAGING_DEPLOYMENT_REPORT.md) with the additional LAN overlay and the exact runtime variables in the inventory. The original V1 is unchanged. DIRECT V2 precedes media, V3/V4 are separate candidates, V5 adds immutable projection fields, V6 creates the retirement epoch and trigger. Verify candidate upgrade against the disposable V4 schema and require repeat migration count zero. Never apply this bootstrap to a populated database.

## Backup

Before changing the disposable project, verify labels and database identity, pause writes and use a protected encrypted host location with restricted access. Example for PowerShell 7.4+ with binary-safe native redirection, after setting BACKUP_DIR to a new private directory. Dump contents are sensitive.

```powershell
$p='nexa-tv3-closure-df54be8322'
$database='nexa_day7_android_disposable'
$db="$p-db-1"
if ((docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}' $db) -ne $p) { throw 'Wrong project' }
if ((docker exec $db psql -XAt -U nexa_staging -d $database -c 'select current_database()') -ne $database) { throw 'Wrong database' }
$file=Join-Path $env:BACKUP_DIR "$p-$([guid]::NewGuid()).dump"
docker exec $db pg_dump -U nexa_staging -Fc $database > $file
if ($LASTEXITCODE) { throw 'Dump failed' }
Get-FileHash $file
```

For recovery verify hash and pg_restore --list. Restore with pg_restore --exit-on-error --no-owner into a new empty disposable database on an isolated PostgreSQL 16.16 project without preloaded tables. Verify schema, row counts, history and ACL before changing the private route. No live backup, restore or destructive command executed during this verification.

## Reconnect and renew

Return to the approved Private 192.168.1.0/24 Wi-Fi and verify 192.168.1.17 is assigned, or obtain specific approval for a new private interface and subnet. For a new address reissue the leaf for both the actual origin SAN and internal JWKS DNS name. Renew before expiry, rotate the CA if it would expire, regenerate the private truststore and redistribute only the verified public CA. Use LAN filenames lan-cert.pem and lan-key.pem and default SNI matching the approved IP. Keep host redirects loopback-only. Validate docker compose config --quiet before recreating proxy. Recreate app only for changed trust/config and recheck mounted SHA. Scope a Private TCP rule to the approved Wi-Fi interface and subnet only.

PowerShell from the repository root for the original approved address only, after those checks

```powershell
$p='nexa-tv3-closure-df54be8322'
$env:NEXA_STAGE_DIR="$env:LOCALAPPDATA/$p/runtime"
$env:NEXA_STAGE_HOST='nexa-stage.test'
$env:NEXA_LAN_ADDRESS=$env:NEXA_BIND_ADDRESS='192.168.1.17'
$env:NEXA_HTTPS_PORT='19443'
$env:NEXA_HTTP_PORT='19080'
$env:NEXA_HTTP_BIND_ADDRESS='127.0.0.1'
if ((Get-NetConnectionProfile -InterfaceAlias Wi-Fi).NetworkCategory -ne 'Private') { throw 'Private network required' }
if (!(Get-NetIPAddress -InterfaceAlias Wi-Fi -IPAddress $env:NEXA_LAN_ADDRESS -PrefixLength 24)) { throw 'Address mismatch' }
$o=@('-p',$p,'-f','backend/staging/compose.yaml','-f','backend/staging/compose.closure.yaml','-f','backend/staging/compose.lan.yaml')
docker compose @o config --quiet
if ($LASTEXITCODE) { throw 'Invalid configuration' }
docker compose @o up -d --no-deps --force-recreate --wait proxy
if ($LASTEXITCODE) { throw 'Proxy failed' }
docker compose @o exec -T app sha256sum /run/stage/backend.jar
curl.exe --cacert "$env:NEXA_STAGE_DIR/ca.pem" -sS -o NUL -w '%{http_code}' https://192.168.1.17:19443/api/v1/users/me
```

Require 401, JWKS 200, valid login and authenticated WSS. Recheck from both phones. On failure stop only the candidate proxy, disable its exact inbound rule and preserve the database, logs and volume. Roll back using a known compatible private release and verified snapshot in a separate project. Do not downgrade tables, activate public tunnels, reuse an expired certificate or redirect to 18443.
