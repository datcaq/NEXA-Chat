param([string]$Private,[string]$OutputDirectory)
$ErrorActionPreference="Stop"
$PSNativeCommandUseErrorActionPreference=$true
$config=Get-Content "$Private/compose.yaml" -Raw
if ($config -notmatch '(?m)^name: (nexa-day7-p0serv-[a-f0-9]{12})\r?$') {throw "Disposable project required"}
$network=$Matches[1]+"_database"
$jar=(Resolve-Path "$Private/backend.jar").Path
$secret=(Resolve-Path "$Private/db-password").Path
$classes=(New-Item -ItemType Directory $OutputDirectory).FullName
Push-Location $classes
try {
  & "$env:JAVA_HOME/bin/jar.exe" xf $jar BOOT-INF
  & "$env:JAVA_HOME/bin/javac.exe" -proc:none -cp "BOOT-INF/classes;BOOT-INF/lib/*" -d . "$PSScriptRoot/InternalCheck.java"
  docker run --rm --network $network --read-only --tmpfs /tmp -v "${classes}:/check:ro" -v "${secret}:/run/password:ro" eclipse-temurin:21-jre-jammy@sha256:a1f290685211bdddc1bae17d9de360807e6e2c21db84111d9420416786905e9c java -cp "/check:/check/BOOT-INF/classes:/check/BOOT-INF/lib/*" com.nexa.chat.backend.auth.InternalCheck
} finally { Pop-Location }
