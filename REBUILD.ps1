param([string]$PrivateDir,[switch]$Offline,[string]$Maven='mvn.cmd')
$ErrorActionPreference='Stop'
Set-Location -LiteralPath $PSScriptRoot
$opts=@('-B','-f','backend/pom.xml','-DskipTests','package')
if($Offline){$opts=@('-o')+$opts}
& $Maven @opts
if($LASTEXITCODE){throw 'Maven package failed'}
$g=@('--no-daemon','--max-workers=2',':app:assembleDebug')
if($Offline){$g+='--offline'}
if($PrivateDir){
 $env:NEXA_TV3_RES=(Resolve-Path -LiteralPath (Join-Path $PrivateDir 'res')).ProviderPath
 if(!(Test-Path -LiteralPath "$env:NEXA_TV3_RES\raw\nexa_consent_ca.pem")){throw 'Missing lab CA'}
 $g+=@('-I',"$PSScriptRoot\physical.gradle")
 $g+=@(Get-Content -LiteralPath "$PSScriptRoot\physical-flags.txt"|Where-Object {$_ -match '^-Pnexa'})
}
& .\gradlew.bat @g
if($LASTEXITCODE){throw 'Gradle assemble failed'}
Get-FileHash 'backend\target\backend-0.1.0.jar','app\build\outputs\apk\debug\*.apk'|Format-List
