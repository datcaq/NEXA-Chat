#requires -Version 7.0
param([Parameter(Mandatory)][string]$Directory,[switch]$Package2,[switch]$Premium,[switch]$Receipts,[switch]$Stop,[switch]$Lab,[switch]$WireTrial)
if($Package2){$Premium=$true}
if ($Lab -and ($Premium -or $Receipts)) {throw "Receipts profile requires serving"}
if ($WireTrial -and !$Lab) {throw "Use -Lab for wire trial"}
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$rt=[IO.Path]::GetFullPath($Directory)
if($Stop){
    if((Get-Content "$rt/compose.yaml" -Raw) -notmatch '(?m)^name: nexa-day7-p0(?:serv|lab)-[a-f0-9]{12}\r?$'){throw 'Unexpected project'}
    docker compose -f "$rt/compose.yaml" down
    return
}
Push-Location $PSScriptRoot
try {
    foreach($line in Get-Content SHA256SUMS){
        $hash,$file=$line -split '  ',2
        if((Get-FileHash -LiteralPath $file).Hash -ne $hash){throw "Checksum mismatch $file"}
    }
    $tools="docs/architecture/tv3/final-runtime/runtime"
    $expected=(Get-Content results.json -Raw|ConvertFrom-Json).sha256
    python -c "import bcrypt, yaml, websocket, PIL"
    & "$tools/start.ps1" -Package2:$Package2 -Premium:$Premium -Receipts:$Receipts -Serving:(!$Lab) -WireTrial:$WireTrial -Artifact "$PSScriptRoot/nexa-tv3-v4.jar" -Directory $rt -ExpectedSha256 $expected
    if($Lab){Write-Output "Lab started. Tests have not run. Run runtime/probe.py as documented."}
    else {python "$tools/serving_probe.py" $rt --provision}
} finally { Pop-Location }
