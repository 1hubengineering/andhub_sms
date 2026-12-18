param(
    [Parameter(Mandatory)][string]$Serial,
    [string]$Sdk = $env:ANDROID_HOME,
    [switch]$Seed
)

$ErrorActionPreference = 'Stop'
if (!$Sdk) { throw 'Pass the Android SDK with -Sdk or ANDROID_HOME.' }
$adb = Join-Path $Sdk 'platform-tools/adb.exe'
$apk = Join-Path $PSScriptRoot 'build/outputs/apk/debug/andhub_provider_lab-debug.apk'
$app = 'org.andhub.feasibility.provider'
$activity = "$app/$app.ProviderActivity"
$run = "provider-$([guid]::NewGuid().ToString('N').Substring(0,8))"
$uiPath = '/data/local/tmp/andhub-p004-lab-view.xml'

function Invoke-Lab([string[]]$Arguments) {
    $result = @(& $adb -s $Serial @Arguments 2>&1 | ForEach-Object { "$_" })
    if ($LASTEXITCODE -ne 0) { throw "ADB $($Arguments[0]) failed: $($result -join ' ')" }
    $result
}

function Tap-LabControl([string]$Pattern, [string]$PackagePattern) {
    for ($n = 0; $n -lt 4; $n++) {
        Invoke-Lab @('shell','uiautomator','dump',$uiPath) | Out-Null
        [xml]$tree = (Invoke-Lab @('shell','cat',$uiPath)) -join ''
        $node = $tree.SelectNodes('//node') | Where-Object {
            $_.GetAttribute('package') -match $PackagePattern -and
                ($_.GetAttribute('text') -match $Pattern -or $_.GetAttribute('content-desc') -match $Pattern)
        } | Select-Object -First 1
        if ($node -and $node.GetAttribute('bounds') -match '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') {
            Invoke-Lab @('shell','input','tap',
                ([int](([int]$Matches[1]+[int]$Matches[3])/2)).ToString(),
                ([int](([int]$Matches[2]+[int]$Matches[4])/2)).ToString()) | Out-Null
            return
        }
    }
    throw "Expected emulator control unavailable: $Pattern"
}

function Invoke-Provider([string]$Stage) {
    Invoke-Lab @('shell','log','-t','AndHubProviderLab',"$run-$Stage") | Out-Null
    $launch = Invoke-Lab @('shell','am','start','-W','-n',$activity,'--ez','run','true')
    $timing = $launch | Where-Object { $_ -match '^TotalTime:' }
    if ($timing) { "Activity $Stage ${timing}" | Write-Host }
    for ($i = 0; $i -lt 24; $i++) {
        $ready = $false
        foreach ($line in (Invoke-Lab @('logcat','-d','-s','AndHubProviderLab:I','*:S'))) {
            if ($line.Contains("$run-$Stage")) { $ready = $true; continue }
            if ($ready -and $line -match 'P004_(PASS|FAIL|DENIED)\b.*') { return $Matches[0] }
        }
        Start-Sleep -Milliseconds 500
    }
    throw "Provider report missing: $Stage"
}

if ($Serial -notmatch '^emulator-\d+$' -or
    (Invoke-Lab @('emu','avd','name') | Select-Object -First 1) -ne 'Pixel_4') {
    throw 'This lab requires the Pixel_4 AVD.'
}

try {
    $installed = Invoke-Lab @('shell','pm','list','packages','--user','0',$app)
    if ($installed -contains "package:$app") { Invoke-Lab @('uninstall',$app) | Out-Null }
    Invoke-Lab @('install',$apk) | Out-Null
    Invoke-Lab @('shell','input','keyevent','KEYCODE_WAKEUP') | Out-Null
    Invoke-Lab @('shell','wm','dismiss-keyguard') | Out-Null
    $denied = Invoke-Provider 'initial'
    if ($denied -notmatch '^P004_DENIED query_skipped') { throw "Unexpected request: $denied" }
    $denied
    Tap-LabControl '^Request fixture read permission$' '^org[.]andhub[.]feasibility[.]provider$'
    Tap-LabControl '^Allow$' '^com[.](google[.])?android[.]permissioncontroller$'
    if ($Seed) {
        foreach ($suffix in 'A','B-SEARCH','C','PROTECTED','OUT-OF-SCOPE') {
            Invoke-Lab @('emu','sms','send','5550404',"ANDHUB-P004-C9D62F-$suffix") | Out-Null
            Start-Sleep -Seconds 1
        }
    }
    $result = Invoke-Provider 'granted'
    if ($result -notmatch '^P004_PASS') { throw "Granted fixture check failed: $result" }
    $result
    Invoke-Lab @('shell','pm','revoke','--user','0',$app,'android.permission.READ_SMS') | Out-Null
    $revoked = Invoke-Provider 'revoked'
    if ($revoked -notmatch '^P004_DENIED query_skipped') { throw "Unexpected revocation: $revoked" }
    $revoked
} finally {
    Invoke-Lab @('shell','rm','-f',$uiPath) | Out-Null
    if ((Invoke-Lab @('shell','pm','list','packages','--user','0',$app)) -contains "package:$app") {
        Invoke-Lab @('uninstall',$app) | Out-Null
    }
}
