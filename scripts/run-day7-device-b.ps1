param(
    [Parameter(Mandatory)][string]$Serial,
    [ValidateSet("Install", "Switch", "RevocationRelay", "Demo", "Remote")][string]$Mode = "Install",
    [string]$Origin,
    [switch]$DisposableUserCa
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$adb = Join-Path $sdk 'platform-tools/adb.exe'
$uri = $null
if ($Origin) {
    $uri = [uri]$Origin
    if ($uri.Scheme -eq 'https' -and $uri.Host -and -not $uri.UserInfo -and
        -not $uri.Query -and -not $uri.Fragment -and $Origin -notmatch '/$') {
        if ($uri.AbsolutePath -ne '/') { throw 'Use only the approved HTTPS origin' }
    } elseif ($Origin -notmatch '^http://127[.]0[.]0[.]1:[0-9]+$' -or $DisposableUserCa) {
        throw 'Use an HTTPS origin without a trailing slash, or the existing disposable loopback relay'
    }
} elseif ($Mode -ne 'Install' -or $DisposableUserCa) {
    throw 'A disposable origin is required for fixture mode'
}
if ($Mode -eq 'RevocationRelay' -and $uri.Scheme -ne 'http') {
    throw 'RevocationRelay requires the disposable loopback relay that revokes before users/me'
}

function Invoke-CheckedAdb {
    param([Parameter(ValueFromRemainingArguments)][string[]]$Arguments)
    & $adb -s $Serial @Arguments
    if ($LASTEXITCODE) { throw "ADB failed for $Serial" }
}

$ready = Invoke-CheckedAdb shell getprop sys.boot_completed
if ("$ready".Trim() -ne '1') { throw 'Selected device has not finished booting' }

$runner = @()
if ($Mode -ne 'Install') {
    $test = switch ($Mode) {
        'Switch' { 'com.nexa.chat.ForegroundAuthE2eTest#accountSwitchAndRecreationUseServerVerifiedScopes' }
        'RevocationRelay' { 'com.nexa.chat.ForegroundAuthE2eTest#revokedBearerFromRealServerCannotOpenHome' }
        'Demo' { 'com.nexa.chat.ForegroundAuthE2eTest#contactsDemoSearchAndInviteAreScopedToVerifiedHome' }
        'Remote' { 'com.nexa.chat.feature.contacts.ContactsDeviceHttpTest#verifiedAccountsExchangeInvitationAndLogoutRetiresOldScope' }
    }
    $fields = switch ($Mode) {
        'Remote' { 'contactsFixtureA'; 'contactsFixtureB'; 'contactsFixturePassword' }
        'RevocationRelay' { 'authPhoneA'; 'authPasswordA' }
        default { 'authPhoneA'; 'authPasswordA'; 'authPhoneB'; 'authPasswordB' }
    }
    $runner = @('-e', 'class', $test)
    foreach ($field in $fields) {
        $value = [Environment]::GetEnvironmentVariable("NEXA_FIXTURE_$field")
        if ([string]::IsNullOrWhiteSpace($value)) { throw "Missing NEXA_FIXTURE_$field" }
        $encoded = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($value))
        $runner += @('-e', "${field}Base64", $encoded)
    }
    if ($uri.Scheme -eq 'https') { $runner += @('-e', 'nexaDisposableHttpsFixture', 'true') }
    if ($Mode -eq 'RevocationRelay') { $runner += @('-e', 'authRevocationRelay', 'true') }
}

Push-Location $root
try {
    $gradle = @('--offline', '-PnexaDeviceB=true', ":app:assembleDebug", ":app:assembleDebugAndroidTest")
    if ($Origin) { $gradle += "-PnexaAuthBaseUrl=$Origin" }
    if ($DisposableUserCa) { $gradle += '-PnexaDisposableUserCa=true' }
    if ($Mode -eq 'Demo') { $gradle += '-PnexaContactsDemo=true' }
    elseif ($Origin) { $gradle += '-PnexaContactsRemote=true' }
    & .\gradlew.bat @gradle
    if ($LASTEXITCODE) { throw 'Device B APK build failed' }
    Invoke-CheckedAdb install -r 'app/build/outputs/apk/debug/app-debug.apk'
    Invoke-CheckedAdb install -r 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'
    Invoke-CheckedAdb shell pm path com.nexa.chat.deviceb
    if ($Mode -eq 'Install') { return }
    $result = Invoke-CheckedAdb shell am instrument -w -r @runner 'com.nexa.chat.deviceb.test/androidx.test.runner.AndroidJUnitRunner'
    $result
    if (($result -join "`n") -match 'INSTRUMENTATION_STATUS_CODE: -[34]' -or
        ($result -join "`n") -notmatch 'OK \(1 test\)') {
        throw 'Fixture did not record one passing test'
    }
} finally {
    Pop-Location
}
