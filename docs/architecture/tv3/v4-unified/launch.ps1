#requires -Version 7.0
param([Parameter(Mandatory)][string]$Directory,[switch]$Stop)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$rt=[IO.Path]::GetFullPath($Directory)
if($Stop){
    if((Get-Content "$rt/compose.yaml" -Raw) -notmatch '(?m)^name: nexa-day7-p0serv-[a-f0-9]{12}\r?$'){throw 'Unexpected project'}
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
    & "$tools/start.ps1" -Serving -Artifact "$PSScriptRoot/nexa-tv3-v4.jar" -Directory $rt -ExpectedSha256 $expected
    python "$tools/serving_probe.py" $rt --provision
} finally { Pop-Location }
