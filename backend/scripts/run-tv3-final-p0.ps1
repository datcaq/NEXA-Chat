<#
.SYNOPSIS
Runs the TV3 Final P0 suites against an archived, exact backend commit using disposable PostgreSQL 16.16.
.EXAMPLE
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead (git rev-parse HEAD) -Suite Media,Groups,Wss
.EXAMPLE
./backend/scripts/run-tv3-final-p0.ps1 -ExpectedHead (git rev-parse HEAD) -Suite Verify -Maven C:/Tools/apache-maven-3.9.16/bin/mvn.cmd
#>
[CmdletBinding()]
param(
  [string] $Checkout = (Join-Path $PSScriptRoot '../..'),
  [Parameter(Mandatory)] [ValidatePattern('^[0-9a-f]{40}$')] [string] $ExpectedHead,
  [ValidateSet('Media','Groups','Rest','Contacts','Wss','DirectWss','GroupWss','Auth','Original','Combined','UserProfile','UserBlock','UserPrivacy','UserRace','UserHttp','UserWss','UserApi','Settlement','MultiNode','Stability','Verify')]
  [string[]] $Suite = @('Media','Groups','Rest','Contacts','DirectWss','GroupWss','Auth','Original','Combined','Verify'),
  [string] $Maven = 'mvn.cmd',
  [string] $MavenRepository,
  [string] $Jdk = $env:JAVA_HOME,
  [string] $EvidenceRoot = [IO.Path]::GetTempPath(),
  [string] $RunName = ('nexa-tv3-p0-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + [guid]::NewGuid().ToString('N').Substring(0,8)),
  [switch] $Online
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$source = (Resolve-Path -LiteralPath $Checkout).Path
$root = [IO.Path]::GetFullPath($EvidenceRoot)
$run = [IO.Path]::GetFullPath((Join-Path $root $RunName))
if ($RunName -notmatch '^[a-zA-Z0-9][a-zA-Z0-9._-]*$' -or
    (Split-Path -Parent $run).TrimEnd('\','/') -ne $root.TrimEnd('\','/') -or
    (Test-Path -LiteralPath $run)) {
  throw 'Choose a new simple run directory name directly inside EvidenceRoot.'
}
if ($run.StartsWith(($source.TrimEnd('\','/') + [IO.Path]::DirectorySeparatorChar), [StringComparison]::OrdinalIgnoreCase)) {
  throw 'Evidence must remain outside the original source checkout.'
}
$head = (& git -C $source rev-parse HEAD).Trim()
if ($LASTEXITCODE -ne 0 -or $head -ne $ExpectedHead) { throw 'ExpectedHead must match the exact source HEAD.' }
if (@($Suite | Select-Object -Unique).Count -ne $Suite.Count) { throw 'Specify each suite only once.' }
if (-not $Jdk) { throw 'Set JAVA_HOME or pass -Jdk for the JDK 21 installation.' }
$Jdk = (Resolve-Path -LiteralPath $Jdk).Path
$Maven = (Get-Command -Name $Maven -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
if ($MavenRepository) { $MavenRepository = (Resolve-Path -LiteralPath $MavenRepository).Path }
New-Item -ItemType Directory -Path $run | Out-Null
Copy-Item -LiteralPath $PSCommandPath -Destination (Join-Path $run 'runner.ps1')
@("source=$source", "head=$head", "branch=$(& git -C $source branch --show-current)",
  "startedUtc=$([DateTime]::UtcNow.ToString('o'))", 'sourceMode=git-archive-exact-committed-head') |
  Set-Content -LiteralPath (Join-Path $run 'source-head.txt')

$snapshot = Join-Path $run 'tested-source'
New-Item -ItemType Directory -Path $snapshot | Out-Null
$archive = Join-Path $run 'tested-backend.zip'
& git -C $source archive --format=zip --output=$archive $head -- backend
if ($LASTEXITCODE) { throw 'Could not archive the exact committed backend.' }
Expand-Archive -LiteralPath $archive -DestinationPath $snapshot
Get-ChildItem -LiteralPath (Join-Path $snapshot 'backend') -File -Recurse |
  Sort-Object FullName | ForEach-Object {
    $relative = $_.FullName.Substring($snapshot.Length + 1).Replace('\','/')
    '{0}  {1}' -f (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant(),$relative
  } | Set-Content -LiteralPath (Join-Path $run 'SOURCE.sha256')
$archiveHash = (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant()
"$archiveHash  tested-backend.zip" | Set-Content -LiteralPath (Join-Path $run 'archive.sha256')
$fixture = Join-Path $run '.temporary-runtime'
$container = 'nexa-tv3-full-p0-' + [guid]::NewGuid().ToString('N').Substring(0,12)
$image = 'postgres:16.16-alpine'
$authDb = 'nexa_auth_combined_disposable'
$containerStarted = $false
$fixtureCreated = $false
$envNames = @('JAVA_HOME','PATH','POSTGRES_DB','POSTGRES_PASSWORD','NEXA_DISPOSABLE_AUTH_TEST_URL',
  'NEXA_DISPOSABLE_AUTH_TEST_USER','NEXA_DISPOSABLE_AUTH_TEST_PASSWORD','NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE',
  'NEXA_DISPOSABLE_TLS_PASSWORD','JAVA_TOOL_OPTIONS','NEXA_D404_HTTP_URL','TEMP','TMP')
$priorEnv = @{}
foreach ($name in $envNames) { $priorEnv[$name] = [Environment]::GetEnvironmentVariable($name,'Process') }
$selectors = @{
  Media = 'DirectAttachmentFingerprintProposalTest,LocalMediaStagingTest,DirectMediaMaintenancePostgresTest,Day7FullE2ePostgresTest#directMedia*+media*'
  Groups = 'GroupPostgresTest,GroupCandidateOperationsPostgresTest,P0CandidateFeatureFlagTest'
  Rest = 'DirectRestPostgresTest,DirectRestOperationsPostgresTest,PersistentDirectRestOperationsPostgresTest,DirectResponseAdmissionPostgresTest'
  Contacts = 'ContactsHttpPostgresTest'
  Wss = 'CombinedPersistentBackendPostgresTest#wss*,GroupWssCandidatePostgresTest'
  DirectWss = 'CombinedPersistentBackendPostgresTest#wss*,DirectRealtimeHostConfigurationTest'
  GroupWss = 'GroupWssCandidatePostgresTest'
  Auth = 'PostgresAuthCandidateTest,AuthRestContractTest,SessionLifecycleTest'
  Original = 'PostgresRelationshipCandidateTest#tv1A*'
  Combined = 'Day7FullE2ePostgresTest,CombinedPersistentBackendPostgresTest'
  MultiNode = 'CombinedPersistentBackendPostgresTest#multiNode*'
  Settlement = 'CombinedPersistentBackendPostgresTest#settlement*,DirectAttachmentFingerprintProposalTest'
  UserApi = 'CombinedPersistentBackendPostgresTest#user*,Day7FullE2ePostgresTest#user*+mediaActualHttp*'
  UserProfile = 'CombinedPersistentBackendPostgresTest#userProfile*'
  UserBlock = 'CombinedPersistentBackendPostgresTest#userBlock*'
  UserPrivacy = 'CombinedPersistentBackendPostgresTest#userPrivacy*'
  UserRace = 'CombinedPersistentBackendPostgresTest#userRace*'
  UserHttp = 'CombinedPersistentBackendPostgresTest#userHttp*,Day7FullE2ePostgresTest#user*+mediaActualHttp*'
  UserWss = 'CombinedPersistentBackendPostgresTest#userWss*'
  Stability = 'AccountChallengesPostgresTest,DirectResponseAdmissionPostgresTest,CombinedPersistentBackendPostgresTest#settlement*+multiNode*'
  Verify = ''
}
$results = [Collections.Generic.List[object]]::new()
$sensitiveValues = [Collections.Generic.List[string]]::new()
function Sanitize-Evidence([string] $Path) {
  $content = [IO.File]::ReadAllText($Path)
  foreach ($secret in $sensitiveValues) { if ($secret) { $content = $content.Replace($secret,'[REDACTED_RUNTIME_SECRET]') } }
  $content = [regex]::Replace($content, '(?i)Bearer\s+[A-Za-z0-9._~+/-]{16,}', 'Bearer [REDACTED]')
  [IO.File]::WriteAllText($Path,$content,[Text.UTF8Encoding]::new($false))
}
function Run-Suite([string] $Name) {
  $arguments = @('-B')
  if ($MavenRepository) { $arguments += "-Dmaven.repo.local=$MavenRepository" }
  $arguments += @('-f','backend/pom.xml','clean')
  if (-not $Online) { $arguments = @('-o') + $arguments }
  if ($selectors[$Name]) { $arguments += @("-Dtest=$($selectors[$Name])",'test') } else { $arguments += 'verify' }
  $log = Join-Path $run "$Name.log"
  @("head=$head", "workingDirectory=$snapshot", "executable=$Maven", 'arguments=' + ($arguments -join ' ')) |
    Set-Content -LiteralPath (Join-Path $run "$Name.command")
  $started = [DateTime]::UtcNow
  & $Maven @arguments *> $log
  $code = $LASTEXITCODE
  "exit=$code" | Set-Content -LiteralPath (Join-Path $run "$Name.exit")
  Sanitize-Evidence $log
  $xmlDirectory = Join-Path $run "$Name-xml"
  New-Item -ItemType Directory -Path $xmlDirectory | Out-Null
  $xmlFiles = @(Get-ChildItem -Path 'backend/target/surefire-reports/TEST-*.xml' -ErrorAction SilentlyContinue)
  $tests = 0; $failures = 0; $errors = 0; $skipped = 0
  foreach ($file in $xmlFiles) {
    $target = Join-Path $xmlDirectory $file.Name
    Copy-Item -LiteralPath $file.FullName -Destination $target
    Sanitize-Evidence $target
    [xml]$report = Get-Content -LiteralPath $target -Raw
    $tests += [int]$report.testsuite.tests
    $failures += [int]$report.testsuite.failures
    $errors += [int]$report.testsuite.errors
    $skipped += [int]$report.testsuite.skipped
  }
  $passed = $tests - $failures - $errors - $skipped
  $status = if ($code -eq 0 -and $passed -gt 0 -and $failures -eq 0 -and $errors -eq 0 -and $skipped -eq 0) { 'PASS' } else { 'FAIL' }
  if ($Name -eq 'Original' -and $tests -ne 4) { $status = 'FAIL' }
  $result = [pscustomobject]@{ Suite=$Name; Head=$head; DatabaseVersion=$script:pgVersion; Tests=$tests;
    Pass=$passed; Fail=$failures; Error=$errors; Skipped=$skipped; ExitCode=$code; Status=$status;
    StartedUtc=$started.ToString('o'); FinishedUtc=[DateTime]::UtcNow.ToString('o') }
  $results.Add($result)
  $results | Export-Csv -LiteralPath (Join-Path $run 'test-totals.csv') -NoTypeInformation
  $result | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $run "$Name.result.json")
  "suite=$Name status=$status tests=$tests pass=$passed fail=$failures error=$errors skipped=$skipped exit=$code"
}
Push-Location -LiteralPath $snapshot
try {
  $env:JAVA_HOME = $Jdk
  $env:PATH = (Join-Path $Jdk 'bin') + ';' + $env:PATH
  $keytool = Join-Path $Jdk 'bin/keytool.exe'
  if (-not (Test-Path -LiteralPath $keytool)) { throw 'JDK 21 keytool is required.' }
  $runtime = @(& $Maven -version)
  $runtimeCode = $LASTEXITCODE
  $runtime | Set-Content -LiteralPath (Join-Path $run 'runtime-versions.txt')
  if ($runtimeCode -ne 0 -or -not ($runtime -match 'Apache Maven 3\.9\.16\b') -or
      -not ($runtime -match 'Java version: 21\b')) {
    throw 'Verification requires Maven 3.9.16 and Java 21.'
  }
  $imageVersion = & docker run --rm --entrypoint postgres $image --version
  if ($LASTEXITCODE -ne 0 -or $imageVersion -notmatch '\(PostgreSQL\) 16\.16(\s|$)') { throw 'Disposable PostgreSQL must be exactly 16.16.' }
  $legacyImageVersion = & docker run --rm --entrypoint postgres postgres:16-alpine --version
  if ($LASTEXITCODE -ne 0 -or $legacyImageVersion -notmatch '\(PostgreSQL\) 16\.16(\s|$)') { throw 'Testcontainers postgres:16-alpine must also resolve to 16.16.' }
  @($imageVersion,$legacyImageVersion,(& docker image inspect $image --format '{{.Id}}')) |
    Set-Content -LiteralPath (Join-Path $run 'postgresql-image.txt')
  New-Item -ItemType Directory -Path $fixture | Out-Null
  $fixtureCreated = $true
  $env:TEMP = $fixture
  $env:TMP = $fixture
  $env:NEXA_DISPOSABLE_TLS_PASSWORD = [guid]::NewGuid().ToString('N')
  $env:POSTGRES_PASSWORD = [guid]::NewGuid().ToString('N')
  $sensitiveValues.Add($env:NEXA_DISPOSABLE_TLS_PASSWORD)
  $sensitiveValues.Add($env:POSTGRES_PASSWORD)
  $env:POSTGRES_DB = $authDb
  $key = Join-Path $fixture 'localhost.p12'
  $cert = Join-Path $fixture 'localhost.cer'
  $trust = Join-Path $fixture 'trust.jks'
  & $keytool -genkeypair -keyalg RSA -keysize 2048 -validity 2 -alias local -dname 'CN=localhost' -ext 'SAN=ip:127.0.0.1,dns:localhost' -storetype PKCS12 -keystore $key '-storepass:env' NEXA_DISPOSABLE_TLS_PASSWORD *> (Join-Path $run 'tls-setup.log')
  if ($LASTEXITCODE) { throw 'TLS key generation failed.' }
  & $keytool -exportcert -alias local -keystore $key '-storepass:env' NEXA_DISPOSABLE_TLS_PASSWORD -file $cert *>> (Join-Path $run 'tls-setup.log')
  if ($LASTEXITCODE) { throw 'TLS certificate export failed.' }
  & $keytool -importcert -noprompt -alias local -file $cert -keystore $trust -storetype JKS '-storepass:env' NEXA_DISPOSABLE_TLS_PASSWORD *>> (Join-Path $run 'tls-setup.log')
  if ($LASTEXITCODE) { throw 'TLS truststore import failed.' }
  & docker run -d --name $container --label nexa.scope=tv3-full-p0-disposable --publish '127.0.0.1::5432' -e POSTGRES_DB -e POSTGRES_PASSWORD $image | Out-Null
  if ($LASTEXITCODE) { throw 'Could not start uniquely named disposable Auth database.' }
  $containerStarted = $true
  $mapping = & docker port $container 5432
  if ($LASTEXITCODE -ne 0 -or $mapping -notmatch '^127\.0\.0\.1:(\d+)$') { throw 'Expected a loopback-only ephemeral PostgreSQL port.' }
  $port = $Matches[1]
  $ready = $false
  for ($attempt = 0; $attempt -lt 40; $attempt++) {
    & docker exec $container pg_isready -h 127.0.0.1 -U postgres -d $authDb | Out-Null
    if ($LASTEXITCODE -eq 0) { $ready = $true; break }
    Start-Sleep -Seconds 1
  }
  if (-not $ready) { throw 'Disposable PostgreSQL readiness timeout.' }
  $script:pgVersion = (& docker exec $container psql -U postgres -d $authDb -Atqc 'show server_version').Trim()
  if ($LASTEXITCODE -ne 0 -or $script:pgVersion -notmatch '^16\.16(?:\b|$)') { throw 'Unexpected PostgreSQL server version.' }
  $env:NEXA_DISPOSABLE_AUTH_TEST_URL = "jdbc:postgresql://127.0.0.1:$port/$authDb"
  $env:NEXA_DISPOSABLE_AUTH_TEST_USER = 'postgres'
  $env:NEXA_DISPOSABLE_AUTH_TEST_PASSWORD = $env:POSTGRES_PASSWORD
  $env:NEXA_DISPOSABLE_AUTH_TLS_KEYSTORE = $key
  $env:JAVA_TOOL_OPTIONS = "-Djavax.net.ssl.trustStore=`"$trust`" -Djavax.net.ssl.trustStoreType=JKS -Djava.io.tmpdir=`"$fixture`""
  Remove-Item Env:NEXA_D404_HTTP_URL -ErrorAction SilentlyContinue
  "PostgreSQL: $script:pgVersion" | Add-Content -LiteralPath (Join-Path $run 'runtime-versions.txt')
  foreach ($name in $Suite) { Run-Suite $name }
  Get-ChildItem -LiteralPath $run -Filter '*.log' | Select-String -Pattern 'Day 7 A/B/C:|Groups C5|Groups invitation race:|Groups membership race:|Combined atomic send|Combined HTTP logout|DIRECT HTTP .*xid=|Relationship C5|DIRECT .*xid=' |
    ForEach-Object Line | Set-Content -LiteralPath (Join-Path $run 'safe-correlation-evidence.txt')
  if (@($results | Where-Object Status -ne 'PASS').Count -gt 0) { throw 'One or more suites failed; failed logs and XML remain preserved.' }
} catch {
  $_.Exception.Message | Set-Content -LiteralPath (Join-Path $run 'runner-failure.txt')
  throw
} finally {
  $cleanupError = $null
  if ($containerStarted) {
    & docker logs $container *> (Join-Path $run 'postgresql-startup.log')
    Sanitize-Evidence (Join-Path $run 'postgresql-startup.log')
    $scope = & docker inspect $container --format '{{index .Config.Labels "nexa.scope"}}'
    if ($LASTEXITCODE -eq 0 -and $scope -eq 'tv3-full-p0-disposable') {
      & docker rm -f $container | Out-Null
      if ($LASTEXITCODE -ne 0) { $cleanupError = 'Disposable PostgreSQL container cleanup failed.' }
    } else {
      $cleanupError = 'Refusing to remove an unverified container.'
    }
    if ($cleanupError) {
      $cleanupError | Set-Content -LiteralPath (Join-Path $run 'cleanup-failure.txt')
    }
  }
  foreach ($name in $envNames) { [Environment]::SetEnvironmentVariable($name,$priorEnv[$name],'Process') }
  Pop-Location
  $candidateJar = Join-Path $snapshot 'backend/target/backend-0.1.0.jar'
  if (Test-Path -LiteralPath $candidateJar) {
    '{0}  tested-source/backend/target/backend-0.1.0.jar' -f (Get-FileHash -LiteralPath $candidateJar -Algorithm SHA256).Hash.ToLowerInvariant() |
      Set-Content -LiteralPath (Join-Path $run 'candidate-jar.sha256')
  }
  if ($fixtureCreated -and (Test-Path -LiteralPath $fixture)) {
    $resolvedFixture = Get-Item -LiteralPath $fixture
    if ($resolvedFixture.Parent.FullName -ne $run -or $resolvedFixture.Name -ne '.temporary-runtime' -or
        ($resolvedFixture.Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw 'Temporary fixture cleanup path failed verification.' }
    Remove-Item -LiteralPath $resolvedFixture.FullName -Recurse -Force
  }
  "finishedUtc=$([DateTime]::UtcNow.ToString('o'))" | Add-Content -LiteralPath (Join-Path $run 'source-head.txt')
  Get-ChildItem -LiteralPath $run -File -Recurse | Where-Object {
    -not $_.FullName.StartsWith(($snapshot + [IO.Path]::DirectorySeparatorChar), [StringComparison]::OrdinalIgnoreCase) -and $_.Name -ne 'EVIDENCE.sha256'
  } | Sort-Object FullName | ForEach-Object {
    $relative = $_.FullName.Substring($run.Length + 1).Replace('\','/')
    '{0}  {1}' -f (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant(),$relative
  } | Set-Content -LiteralPath (Join-Path $run 'EVIDENCE.sha256')
  "Evidence: $run"
  if ($cleanupError) { throw $cleanupError }
}
