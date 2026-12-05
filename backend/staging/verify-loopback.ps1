[CmdletBinding()]
param(
  [Parameter(Mandatory)] [string] $Artifact,
  [Parameter(Mandatory)] [string] $EvidencePath,
  [Parameter(Mandatory)] [string] $Python,
  [int] $HttpsPort = 18443,
  [int] $HttpPort = 18080
)
$ErrorActionPreference = 'Stop'
$expected = 'a147894d5f3265450926c3ba5f2e7fde1c3a7194a78e0140fDEDED2C30326929'
$artifactPath = (Resolve-Path -LiteralPath $Artifact).Path
if ((Get-FileHash -Algorithm SHA256 -LiteralPath $artifactPath).Hash -ne $expected) {
  throw 'Expected the exact previously verified executable JAR for commit 99456395.'
}
$evidence = [IO.Path]::GetFullPath($EvidencePath)
if (Test-Path -LiteralPath $evidence) { throw 'Use a new evidence directory.' }
$parent = Split-Path $evidence -Parent
$runId = [guid]::NewGuid().ToString('N').Substring(0, 10)
$runtime = Join-Path $parent "nexa-day7-local-runtime-$runId"
$project = "nexa-day7-local-$runId"
$compose = @('compose', '-p', $project, '-f', (Join-Path $PSScriptRoot 'compose.yaml'))
$names = @('NEXA_STAGE_DIR','NEXA_STAGE_HOST','NEXA_BIND_ADDRESS','NEXA_HTTP_PORT','NEXA_HTTPS_PORT','NEXA_CADDY_TLS',
           'NEXA_STAGE_WSS_ENABLED')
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
  $env:NEXA_HTTPS_PORT = [string]$HttpsPort
  $env:NEXA_HTTP_PORT = [string]$HttpPort
  $env:NEXA_CADDY_TLS = 'tls /run/tls/cert.pem /run/tls/key.pem'
  $env:NEXA_STAGE_WSS_ENABLED = 'true'

  @('[req]','distinguished_name=req_dn','[req_dn]') | Set-Content -Encoding ascii "$runtime/tls/openssl.cnf"
  & openssl req -config "$runtime/tls/openssl.cnf" -x509 -newkey rsa:2048 -nodes -days 2 -subj '/CN=nexa-stage.test' `
     -addext 'subjectAltName=DNS:nexa-stage.test' -keyout "$runtime/tls/key.pem" `
     -out "$runtime/tls/cert.pem" *> "$evidence/tls-setup.log"
  Check-Native 'Generate disposable TLS certificate'
  & openssl x509 -in "$runtime/tls/cert.pem" -noout -issuer -dates -ext subjectAltName -fingerprint -sha256 |
    Set-Content "$evidence/tls-local.txt"
  Check-Native 'Inspect public TLS certificate'
  $publicStorePassword = [guid]::NewGuid().ToString('N')
  & "$env:JAVA_HOME/bin/keytool.exe" -importcert -noprompt -alias day7-local -storetype JKS `
    -keystore "$runtime/trust.jks" -storepass $publicStorePassword -file "$runtime/tls/cert.pem" *> $null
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
  & docker @compose ps --format json | Set-Content "$evidence/compose-health.json"
  Check-Native 'Record isolated health'
  & docker @compose images --format json | Set-Content "$evidence/images.json"
  Check-Native 'Record image identities'
  & docker @compose exec -T db psql -X -Atq -U nexa_staging -d nexa_day7_android_disposable -c 'show server_version' |
      Set-Content "$evidence/postgresql-version.txt"
  Check-Native 'Record disposable PostgreSQL version'
  if ((Get-Content "$evidence/postgresql-version.txt") -ne '16.16') { throw 'Expected PostgreSQL 16.16.' }
  & $Python (Join-Path $PSScriptRoot 'verify.py') "https://nexa-stage.test:$HttpsPort" `
    --project $project --connect 127.0.0.1 --ca "$runtime/tls/cert.pem" --check-wss-off *> "$evidence/probe.log"
  $probeExit = $LASTEXITCODE
  "exit=$probeExit" | Set-Content "$evidence/probe.exit"
  Get-Content "$evidence/probe.log"
  if ($probeExit) { throw 'Staging probe did not pass.' }
} finally {
  if ($started) {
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
