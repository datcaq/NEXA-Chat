param([Parameter(Mandatory)][string] $Artifact,[Parameter(Mandatory)][string] $Directory,[Parameter(Mandatory)][string] $ExpectedSha256,[switch] $Package2,[switch] $Premium,[switch] $Receipts,[switch] $Serving,[switch] $WireTrial)
if ($Serving -and $WireTrial) {throw "Wire trial is lab only"}
$ErrorActionPreference='Stop'
$expected=$ExpectedSha256
if((Get-FileHash $Artifact).Hash -ne $expected){ throw 'Unexpected JAR' }
$runtime=[IO.Path]::GetFullPath($Directory)
if(Test-Path -LiteralPath $runtime){throw 'Use a fresh private directory'}
New-Item -ItemType Directory -Path $runtime | Out-Null
function Check-Native([string] $step) { if ($LASTEXITCODE -ne 0) {throw $step} }
$account=[Security.Principal.WindowsIdentity]::GetCurrent().Name
icacls $runtime /inheritance:r /grant:r "${account}:(OI)(CI)F" | Out-Null
Check-Native 'Private ACL'
$evidence=$runtime
New-Item -ItemType Directory -Path "$runtime/public/.well-known","$runtime/tls" | Out-Null
Copy-Item -LiteralPath $Artifact -Destination "$runtime/backend.jar"
$san='DNS:nexa-stage.test,DNS:localhost,IP:127.0.0.1,IP:10.0.2.2'
# TV2 native WebRTC also checks the emulator host literal as a DNS name.
# Keep the IP SAN and normal CA verification on both client paths.
if ($Package2 -and $env:NEXA_LOCAL_AVD_PROBE -eq '1' -and $env:NEXA_LOCAL_TURN_PROBE -eq '1') {
    $san += ',DNS:10.0.2.2'
}
  @('[req]','distinguished_name=req_dn','[req_dn]') | Set-Content -Encoding ascii "$runtime/tls/openssl.cnf"
  & openssl req -config "$runtime/tls/openssl.cnf" -x509 -newkey rsa:2048 -nodes -days 7 -subj '/CN=NEXA Day 7 Disposable CA' `
     -addext 'basicConstraints=critical,CA:TRUE' -addext 'keyUsage=critical,keyCertSign,cRLSign' `
     -keyout "$runtime/ca.key" -out "$runtime/ca.pem" *> "$evidence/tls-setup.log"
  Check-Native 'Generate disposable test CA'
  & openssl req -config "$runtime/tls/openssl.cnf" -newkey rsa:2048 -nodes -subj '/CN=nexa-stage.test' `
     -keyout "$runtime/tls/key.pem" -out "$runtime/leaf.csr" *>> "$evidence/tls-setup.log"
  Check-Native 'Generate disposable TLS request'
  @("subjectAltName=$san",'basicConstraints=critical,CA:FALSE','extendedKeyUsage=serverAuth') |
    Set-Content -Encoding ascii "$runtime/leaf.ext"
  & openssl x509 -req -in "$runtime/leaf.csr" -CA "$runtime/ca.pem" -CAkey "$runtime/ca.key" -CAcreateserial `
     -days 7 -extfile "$runtime/leaf.ext" -out "$runtime/tls/cert.pem" *>> "$evidence/tls-setup.log"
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


$inboxKey=[Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
"NEXA_PREMIUM_INBOX_CURSOR_KEY=$inboxKey" | Add-Content "$runtime/app.env"
$groupKey=[Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
@("NEXA_MESSAGING_GROUP_CANDIDATE_CURSOR_KEY=$groupKey",
"NEXA_MESSAGING_GROUP_CANDIDATE_CURSOR_TTL_SECONDS=600",
"NEXA_MESSAGING_GROUP_CANDIDATE_MAX_BODY_BYTES=16000",
"NEXA_MESSAGING_GROUP_CANDIDATE_IDLE_REVALIDATION_SECONDS=2",
"NEXA_MESSAGING_GROUP_CANDIDATE_LOCK_TIMEOUT_MS=3000") | Add-Content "$runtime/app.env"
if($Serving -and $Package2 -and $Premium){python "$PSScriptRoot/stack.py" $runtime --serving --receipts --premium --package2}elseif($Serving -and $Premium){python "$PSScriptRoot/stack.py" $runtime --serving --receipts --premium}elseif($Serving -and $Receipts){python "$PSScriptRoot/stack.py" $runtime --serving --receipts}elseif($Serving){python "$PSScriptRoot/stack.py" $runtime --serving}elseif($WireTrial){python "$PSScriptRoot/stack.py" $runtime --wire-trial}else{python "$PSScriptRoot/stack.py" $runtime}
Check-Native 'Compose generation'
docker compose -f "$runtime/compose.yaml" up -d --wait --wait-timeout 240
Check-Native 'Private stack startup'
foreach($name in 'app','replica','legacy'){
  $hash=docker compose -f "$runtime/compose.yaml" exec -T $name sha256sum /run/stage/backend.jar
  if(($hash -split ' ')[0] -ne $expected){throw 'Mounted artifact mismatch'}
  Write-Output "$name $hash"
}
