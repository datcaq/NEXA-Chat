[CmdletBinding()]
param(
  [Parameter(Mandatory)] [string] $Artifact,
  [Parameter(Mandatory)] [string] $EvidencePath,
  [Parameter(Mandatory)] [string] $Python,
  [ValidateSet('day7','tv3-full-p0')] [string] $Release = 'day7',
  [int] $HttpsPort = 18443,
  [int] $HttpPort = 18080,
  [string] $LanAddress,
  [switch] $QuickTunnel
)
$ErrorActionPreference = 'Stop'
$source = '99456395b5a502b816294b1d9eeacb0303b9e62b'
$expected = 'a147894d5f3265450926c3ba5f2e7fde1c3a7194a78e0140fDEDED2C30326929'
if ($Release -eq 'tv3-full-p0') {
  $source = 'd2ed57b8f5e73259093378c9e0621576d2f1cfc9'
  $expected = '6215547a234d4b434cfe1f9dc66b26d9e9c0c0c22a1734b96307e4d975ab6061'
}
$artifactPath = (Resolve-Path -LiteralPath $Artifact).Path
if ((Get-FileHash -Algorithm SHA256 -LiteralPath $artifactPath).Hash -ne $expected) {
  throw "Expected the exact previously verified executable JAR for commit $source."
}
$evidence = [IO.Path]::GetFullPath($EvidencePath)
if (Test-Path -LiteralPath $evidence) { throw 'Use a new evidence directory.' }
$parent = Split-Path $evidence -Parent
$runId = [guid]::NewGuid().ToString('N').Substring(0, 10)
$runtime = Join-Path $parent "nexa-day7-local-runtime-$runId"
$project = "nexa-day7-local-$runId"
$compose = @('compose', '-p', $project, '-f', (Join-Path $PSScriptRoot 'compose.yaml'))
if ($LanAddress -and ($LanAddress -notmatch '^(10\.|172\.(1[6-9]|2[0-9]|3[01])\.|192\.168\.)' -or
    $LanAddress -notin [System.Net.Dns]::GetHostAddresses([System.Net.Dns]::GetHostName()).IPAddressToString)) {
  throw 'LAN mode requires a private IPv4 address assigned to this laptop.'
}
if ($QuickTunnel -and $LanAddress) { throw 'Run LAN and temporary public smoke separately.' }
if ($LanAddress) {
  $adapter = Get-NetIPAddress -AddressFamily IPv4 -IPAddress $LanAddress
  $profile = Get-NetConnectionProfile -InterfaceIndex $adapter.InterfaceIndex
  if ($profile.NetworkCategory -ne 'Private') { throw 'LAN mode requires an approved Private Windows network.' }
  $rule = Get-NetFirewallRule -Name 'NEXA-Day7-Android-HTTPS' -ErrorAction SilentlyContinue
  if (-not $rule -or $rule.Enabled -ne 'True' -or $rule.Direction -ne 'Inbound' -or
      $rule.Action -ne 'Allow' -or $rule.Profile -ne 'Private' -or
      ($rule | Get-NetFirewallPortFilter).LocalPort -ne "$HttpsPort" -or
      ($rule | Get-NetFirewallAddressFilter).LocalAddress -ne $LanAddress -or
      ($rule | Get-NetFirewallAddressFilter).RemoteAddress -ne 'LocalSubnet') {
    throw 'LAN mode requires the scoped Windows Firewall rule in the Day 7 runbook.'
  }
}
$names = @('NEXA_STAGE_DIR','NEXA_STAGE_HOST','NEXA_BIND_ADDRESS','NEXA_HTTP_PORT','NEXA_HTTPS_PORT','NEXA_CADDY_TLS',
           'NEXA_STAGE_WSS_ENABLED','NEXA_CADDY_SITE','NEXA_CADDY_TUNNEL_IMPORT','NEXA_HTTP_BIND_ADDRESS')
$previous = @{}
foreach ($name in $names) { $previous[$name] = [Environment]::GetEnvironmentVariable($name,'Process') }
$ownsRuntime = $false
$started = $false

function Check-Native([string] $step) {
  if ($LASTEXITCODE -ne 0) { throw "$step failed with exit $LASTEXITCODE." }
}

try {
  New-Item -ItemType Directory -Path $evidence | Out-Null
  New-Item -ItemType Directory -Path $runtime | Out-Null
  $ownsRuntime = $true
  New-Item -ItemType Directory -Path "$runtime/public/.well-known","$runtime/tls" | Out-Null
  Copy-Item -LiteralPath $artifactPath -Destination "$runtime/backend.jar"
  $env:NEXA_STAGE_DIR = $runtime
  $env:NEXA_STAGE_HOST = 'nexa-stage.test'
  $env:NEXA_BIND_ADDRESS = '127.0.0.1'
  $env:NEXA_HTTP_BIND_ADDRESS = '127.0.0.1'
  $env:NEXA_HTTPS_PORT = [string]$HttpsPort
  $env:NEXA_HTTP_PORT = [string]$HttpPort
  $env:NEXA_CADDY_TLS = 'tls /run/tls/cert.pem /run/tls/key.pem'
  $env:NEXA_STAGE_WSS_ENABLED = 'true'
  $env:NEXA_CADDY_SITE = 'nexa-stage.test'
  $env:NEXA_CADDY_TUNNEL_IMPORT = ''
  $san = 'DNS:nexa-stage.test'
  $probeArgs = @("https://nexa-stage.test:$HttpsPort", '--connect', '127.0.0.1')
  if ($LanAddress) {
    $env:NEXA_BIND_ADDRESS = $LanAddress
    $env:NEXA_CADDY_SITE = "nexa-stage.test, https://$LanAddress"
    $san += ",IP:$LanAddress"
    $probeArgs = @("https://${LanAddress}:$HttpsPort")
  }
  if ($QuickTunnel) {
    $env:NEXA_CADDY_TUNNEL_IMPORT = 'import /etc/caddy/Caddyfile.tunnel'
    $probeArgs += '--quick-tunnel'
  }

  @('[req]','distinguished_name=req_dn','[req_dn]') | Set-Content -Encoding ascii "$runtime/tls/openssl.cnf"
  & openssl req -config "$runtime/tls/openssl.cnf" -x509 -newkey rsa:2048 -nodes -days 2 -subj '/CN=NEXA Day 7 Disposable CA' `
     -addext 'basicConstraints=critical,CA:TRUE' -addext 'keyUsage=critical,keyCertSign,cRLSign' `
     -keyout "$runtime/ca.key" -out "$runtime/ca.pem" *> "$evidence/tls-setup.log"
  Check-Native 'Generate disposable test CA'
  & openssl req -config "$runtime/tls/openssl.cnf" -newkey rsa:2048 -nodes -subj '/CN=nexa-stage.test' `
     -keyout "$runtime/tls/key.pem" -out "$runtime/leaf.csr" *>> "$evidence/tls-setup.log"
  Check-Native 'Generate disposable TLS request'
  @("subjectAltName=$san",'basicConstraints=critical,CA:FALSE','extendedKeyUsage=serverAuth') |
    Set-Content -Encoding ascii "$runtime/leaf.ext"
  & openssl x509 -req -in "$runtime/leaf.csr" -CA "$runtime/ca.pem" -CAkey "$runtime/ca.key" -CAcreateserial `
     -days 2 -extfile "$runtime/leaf.ext" -out "$runtime/tls/cert.pem" *>> "$evidence/tls-setup.log"
  Check-Native 'Generate disposable TLS certificate'
  & openssl x509 -in "$runtime/tls/cert.pem" -noout -issuer -dates -ext subjectAltName -fingerprint -sha256 |
    Set-Content "$evidence/tls-local.txt"
  Check-Native 'Inspect public TLS certificate'
  $publicStorePassword = [guid]::NewGuid().ToString('N')
  & "$env:JAVA_HOME/bin/keytool.exe" -importcert -noprompt -alias day7-local -storetype JKS `
    -keystore "$runtime/trust.jks" -storepass $publicStorePassword -file "$runtime/ca.pem" *> $null
  Check-Native 'Pin disposable TLS certificate'
  & openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -pkeyopt rsa_keygen_pubexp:65537 `
    -out "$runtime/auth-private.pem" *> $null
  Check-Native 'Generate disposable Auth signer'
  & openssl pkey -in "$runtime/auth-private.pem" -pubout -out "$runtime/auth-public.pem" *> $null
  Check-Native 'Generate public Auth verifier'
  $modulus = (& openssl rsa -pubin -in "$runtime/auth-public.pem" -modulus -noout) -replace '^Modulus=',''
  Check-Native 'Read public modulus'
  $publicN = [Convert]::ToBase64String([Convert]::FromHexString($modulus)).TrimEnd('=').Replace('+','-').Replace('/','_')
  $jwks = @{keys=@(@{kty='RSA';alg='RS256';use='sig';kid='day7-local';n=$publicN;e='AQAB'})}
  ConvertTo-Json -InputObject $jwks -Depth 4 | Set-Content -Encoding utf8 "$runtime/public/.well-known/jwks.json"
  [IO.File]::WriteAllText("$runtime/db-password", [guid]::NewGuid().ToString('N'))
  $cursorKey = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
  @('NEXA_AUTH_ISSUER=urn:nexa:day7-local','NEXA_AUTH_SIGNING_KID=day7-local',
    "NEXA_MESSAGING_DIRECT_REST_CURSOR_KEY=$cursorKey",'NEXA_MESSAGING_DIRECT_REST_CURSOR_KEY_ID=37',
    'JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStore=/run/stage/trust.jks -Djavax.net.ssl.trustStoreType=JKS') |
    Set-Content -Encoding utf8 "$runtime/app.env"

  & docker @compose config --quiet *> "$evidence/compose-config.log"
  Check-Native 'Validate Compose input'
  $started = $true
  & docker @compose up -d --wait --wait-timeout 130 *> "$evidence/compose-start.log"
  Check-Native 'Start isolated staging services'
  $mounted = & docker @compose exec -T app sha256sum /run/stage/backend.jar
  Check-Native 'Hash the mounted executable'
  if (($mounted -split '\s+')[0] -ne $expected) { throw 'Mounted JAR hash differs from the pinned release.' }
  @("source=$source", "jar=$mounted", "project=$project") | Set-Content "$evidence/artifact-identity.txt"
  & docker @compose exec -T app java -version *> "$evidence/java-version.txt"
  Check-Native 'Record Java runtime'
  & docker @compose ps --format json | Set-Content "$evidence/compose-health.json"
  Check-Native 'Record isolated health'
  & docker @compose images --format json | Set-Content "$evidence/images.json"
  Check-Native 'Record image identities'
  & docker @compose exec -T db psql -X -Atq -U nexa_staging -d nexa_day7_android_disposable -c 'show server_version' |
      Set-Content "$evidence/postgresql-version.txt"
  Check-Native 'Record disposable PostgreSQL version'
  if ((Get-Content "$evidence/postgresql-version.txt") -ne '16.16') { throw 'Expected PostgreSQL 16.16.' }
  & $Python (Join-Path $PSScriptRoot 'verify.py') @probeArgs --project $project --ca "$runtime/ca.pem" `
    --check-wss-off *> "$evidence/probe.log"
  $probeExit = $LASTEXITCODE
  "exit=$probeExit" | Set-Content "$evidence/probe.exit"
  Get-Content "$evidence/probe.log"
  if ($probeExit) { throw 'Staging probe did not pass.' }
} finally {
  if ($started) {
    if ($QuickTunnel) { $compose += @('--profile', 'quick-tunnel') }
    & docker @compose logs --no-color --tail 120 *> "$evidence/compose-runtime.log"
    & docker @compose down --volumes *> "$evidence/compose-cleanup.log"
    "exit=$LASTEXITCODE" | Set-Content "$evidence/compose-cleanup.exit"
  }
  foreach ($name in $names) { [Environment]::SetEnvironmentVariable($name,$previous[$name],'Process') }
  if ($ownsRuntime -and (Test-Path -LiteralPath $runtime)) {
    $target = Get-Item -LiteralPath $runtime
    if ($target.Parent.FullName -ne (Resolve-Path -LiteralPath $parent).Path -or
        $target.Name -ne "nexa-day7-local-runtime-$runId" -or
        ($target.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
      throw 'Temporary runtime cleanup path did not match.'
    }
    Remove-Item -LiteralPath $target.FullName -Recurse -Force
  }
}
