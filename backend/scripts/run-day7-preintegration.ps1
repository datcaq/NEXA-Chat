[CmdletBinding()]
param(
  [ValidateSet('Demo','Rest','Contacts','Host','Cursor','Http','Wss','Groups','Original','Verify')]
  [string[]] $Suite = @('Demo','Groups','Http','Original','Verify'),
  [string] $Checkout = (Get-Location).Path,
  [string] $Maven = 'mvn.cmd',
  [string] $EvidencePath = (Join-Path ([IO.Path]::GetTempPath()) ('nexa-day7-preintegration-' + [guid]::NewGuid().ToString('N'))),
  [Parameter(Mandatory)] [string] $ExpectedHead,
  [switch] $CandidateWorktree,
  [switch] $Offline
)
$ErrorActionPreference = 'Stop'
$baseline = $ExpectedHead
$image = 'postgres:16-alpine'
$authDb = 'nexa_auth_combined_disposable'
$container = 'nexa-day7-preintegration-' + [guid]::NewGuid().ToString('N').Substring(0,12)
$containerStarted = $false
$envKeys = @('POSTGRES_DB','POSTGRES_PASSWORD','NEXA_DISPOSABLE_AUTH_TEST_URL',
  'NEXA_DISPOSABLE_AUTH_TEST_USER','NEXA_DISPOSABLE_AUTH_TEST_PASSWORD',
  'NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE','NEXA_DISPOSABLE_TLS_PASSWORD','JAVA_TOOL_OPTIONS','NEXA_D404_HTTP_URL','TEMP','TMP')
$previous = @{}
foreach ($name in $envKeys) { $previous[$name] = [Environment]::GetEnvironmentVariable($name,'Process') }
$worktree = (Resolve-Path -LiteralPath $Checkout).Path
$evidence = [IO.Path]::GetFullPath($EvidencePath)
if ($evidence.StartsWith(($worktree.TrimEnd('\','/') + [IO.Path]::DirectorySeparatorChar),
        [StringComparison]::OrdinalIgnoreCase) -or $evidence -eq $worktree) {
  throw 'Use an evidence directory outside the source checkout.'
}
if (Test-Path -LiteralPath $evidence) { throw 'Choose a new evidence directory for this run.' }
$fixture = Join-Path $evidence '.temporary-runtime'
$key = Join-Path $fixture 'localhost.p12'
$cert = Join-Path $fixture 'localhost.cer'
$trust = Join-Path $fixture 'trust.jks'
$fixtureCreated = $false
$selector = @{
  Http = 'CombinedPersistentBackendPostgresTest'
  Wss = 'CombinedPersistentBackendPostgresTest#wss*'
  Groups = 'GroupPostgresTest'
  Demo = 'CombinedPersistentBackendPostgresTest#preintegration*'
  Rest = 'Day7FullE2ePostgresTest'
  Contacts = 'ContactsHttpPostgresTest'
  Host = 'DirectRealtimeHostConfigurationTest'
  Cursor = 'DirectRestCursorTest'
  Original = 'PostgresRelationshipCandidateTest#tv1A*'
  Verify = ''
}
function Run-MavenSuite([string] $Name) {
  $arguments = @('-B')
  if ($Offline) { $arguments += '-o' }
  $arguments += @('-f','backend/pom.xml','clean')
  if ($selector[$Name]) { $arguments += @("-Dtest=$($selector[$Name])",'test') } else { $arguments += 'verify' }
  $log = Join-Path $evidence "$Name.log"
  ('mvn.cmd ' + ($arguments -join ' ')) | Set-Content "$evidence/$Name.command"
  & $Maven @arguments *> $log
  $exitCode = $LASTEXITCODE
  "exit=$exitCode" | Set-Content "$evidence/$Name.exit"
  $reports = Join-Path $evidence "$Name-xml"
  New-Item -ItemType Directory -Path $reports | Out-Null
  Get-ChildItem 'backend/target/surefire-reports/TEST-*.xml' -ErrorAction SilentlyContinue | Copy-Item -Destination $reports
  Select-String -Path $log -Pattern 'Tests run:|BUILD (SUCCESS|FAILURE)' | Select-Object -Last 2 | ForEach-Object { $_.Line }
  if ($exitCode -ne 0) { throw "$Name exited $exitCode. See $log" }
  if (-not (Select-String -Path $log -Pattern "^\[INFO\] Tests run: [1-9][0-9]*, Failures: 0, Errors: 0, Skipped: 0$")) {
    throw "Unexpected $Name aggregate. See $log"
  }
}
Push-Location -LiteralPath $worktree
try {
  $gitRoot = $worktree.Replace('\','/')
  $head = git -c "safe.directory=$gitRoot" rev-parse HEAD
  if ($LASTEXITCODE -ne 0 -or $head -ne $baseline) { throw 'Checkout the exact Day 7 pre-integration HEAD before running.' }
  $tracked = git -c "safe.directory=$gitRoot" status --porcelain --untracked-files=no
  if ($LASTEXITCODE -ne 0 -or ($tracked -and -not $CandidateWorktree)) { throw 'Tracked source changes must be absent.' }
  if (-not $env:JAVA_HOME) { throw 'Set JAVA_HOME to JDK 21.' }
  $keytool = Join-Path $env:JAVA_HOME 'bin/keytool.exe'
  if (-not (Test-Path -LiteralPath $keytool)) { throw 'JDK keytool.exe is required.' }
  if (-not (Get-Command $Maven -ErrorAction SilentlyContinue)) { throw 'Pass -Maven the absolute path to mvn.cmd or add Maven to PATH.' }
  $version = docker run --rm --entrypoint postgres $image --version
  if ($LASTEXITCODE -ne 0 -or $version -notmatch '\(PostgreSQL\) 16\.16(\s|$)') {
    throw 'The postgres:16-alpine image used by the test classes must run PostgreSQL 16.16. See the review document.'
  }
  New-Item -ItemType Directory -Path $evidence | Out-Null
  New-Item -ItemType Directory -Path $fixture | Out-Null
  $fixtureCreated = $true
  $env:TEMP = $fixture
  $env:TMP = $fixture
  $env:NEXA_DISPOSABLE_TLS_PASSWORD = [guid]::NewGuid().ToString('N')
  $env:POSTGRES_PASSWORD = [guid]::NewGuid().ToString('N')
  $env:POSTGRES_DB = $authDb
  & $keytool -genkeypair -keyalg RSA -keysize 2048 -validity 2 -alias local -dname 'CN=localhost' -ext 'SAN=ip:127.0.0.1,dns:localhost' -storetype PKCS12 -keystore $key '-storepass:env' NEXA_DISPOSABLE_TLS_PASSWORD
  if ($LASTEXITCODE) { throw 'TLS key generation failed.' }
  & $keytool -exportcert -alias local -keystore $key '-storepass:env' NEXA_DISPOSABLE_TLS_PASSWORD -file $cert
  if ($LASTEXITCODE) { throw 'TLS certificate export failed.' }
  & $keytool -importcert -noprompt -alias local -file $cert -keystore $trust -storetype JKS '-storepass:env' NEXA_DISPOSABLE_TLS_PASSWORD
  if ($LASTEXITCODE) { throw 'TLS truststore import failed.' }
  docker run -d --name $container --publish '127.0.0.1::5432' -e POSTGRES_DB -e POSTGRES_PASSWORD $image | Out-Null
  if ($LASTEXITCODE) { throw 'Could not start the disposable Auth database.' }
  $containerStarted = $true
  $mapping = docker port $container 5432
  if ($LASTEXITCODE -ne 0 -or $mapping -notmatch '^127\.0\.0\.1:(\d+)$') { throw 'Expected a loopback-only PostgreSQL port.' }
  $port = $Matches[1]
  $ready = $false
  for ($attempt = 0; $attempt -lt 40; $attempt++) {
    docker exec $container pg_isready -h 127.0.0.1 -U postgres -d $authDb | Out-Null
    if ($LASTEXITCODE -eq 0) { $ready = $true; break }
    Start-Sleep -Seconds 1
  }
  if (-not $ready) { throw 'Disposable PostgreSQL readiness timeout.' }
  $pg = docker exec $container psql -U postgres -d $authDb -Atqc 'show server_version'
  if ($LASTEXITCODE -ne 0 -or $pg -notmatch '^16\.16(?:\b|$)') { throw 'Unexpected PostgreSQL server version.' }
  $env:NEXA_DISPOSABLE_AUTH_TEST_URL = "jdbc:postgresql://127.0.0.1:$port/$authDb"
  $env:NEXA_DISPOSABLE_AUTH_TEST_USER = 'postgres'
  $env:NEXA_DISPOSABLE_AUTH_TEST_PASSWORD = $env:POSTGRES_PASSWORD
  $env:NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE = $key
  $env:JAVA_TOOL_OPTIONS = "-Djavax.net.ssl.trustStore=`"$trust`" -Djavax.net.ssl.trustStoreType=JKS -Djava.io.tmpdir=`"$fixture`""
  Remove-Item Env:NEXA_D404_HTTP_URL -ErrorAction SilentlyContinue
  & $Maven -version | Set-Content "$evidence/runtime-versions.txt"
  $pg | Add-Content "$evidence/runtime-versions.txt"
  foreach ($name in $Suite) { Run-MavenSuite $name }
  Get-ChildItem $evidence -Filter '*.log' | Select-String -Pattern 'Day 7 A/B/C:|Groups C5 |Recipient C5 |Day 8 C5 |Day 8 recipient:|WSS .*witness|WSS UUID generation|Groups demo:|Groups V1 integrity:|Groups invitation race:|Groups membership race:|Combined atomic send|Combined HTTP logout|DIRECT HTTP .*xid=|TV2 .*xid=|TV2 .*blocker=|Relationship C5|DIRECT .*xid=' | ForEach-Object { $_.Line } | Set-Content "$evidence/c5-concurrency.txt"
  "Evidence: $evidence"
} finally {
  if ($containerStarted) { docker rm -f $container | Out-Null }
  foreach ($name in $envKeys) { [Environment]::SetEnvironmentVariable($name,$previous[$name],'Process') }
  Pop-Location
  if ($fixtureCreated -and (Test-Path -LiteralPath $fixture)) {
    $resolvedFixture = Get-Item -LiteralPath $fixture
    $resolvedEvidence = (Resolve-Path -LiteralPath $evidence).Path
    if ($resolvedFixture.Parent.FullName -ne $resolvedEvidence -or
        $resolvedFixture.Name -ne '.temporary-runtime' -or
        ($resolvedFixture.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
      throw 'Temporary runtime cleanup path failed verification.'
    }
    Remove-Item -LiteralPath $resolvedFixture.FullName -Recurse -Force
  }
}
