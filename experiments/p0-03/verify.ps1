param(
    [Parameter(Mandatory)][string]$Serial,
    [string]$Sdk = $env:ANDROID_HOME,
    [switch]$Measure
)

$ErrorActionPreference = 'Stop'
if (!$Sdk) { throw 'Pass the Android SDK with -Sdk or ANDROID_HOME.' }
$adb = Join-Path $Sdk 'platform-tools/adb.exe'
$signer = Join-Path $Sdk 'build-tools/36.0.0/apksigner.bat'
$build = Join-Path $PSScriptRoot 'build'
$keys = Join-Path $build 'lab-keys'
$signed = Join-Path $build 'signed'
$hostApp = 'org.andhub.feasibility.interop'
$client = "$hostApp.client"
$unknown = "$client.unknown"
$owner = "$hostApp/$hostApp.OwnerActivity"
$clientClass = "$client.ClientActivity"

function Invoke-Lab([string[]]$Arguments) {
    $result = @(& $adb -s $Serial @Arguments 2>&1 | ForEach-Object { "$_" })
    if ($LASTEXITCODE -ne 0) {
        throw "ADB $($Arguments[0]) failed: $($result -join ' ')"
    }
    $result
}

function Check-Apk([string]$Path) {
    $report = @(& $signer verify --print-certs $Path 2>$null)
    if ($LASTEXITCODE -ne 0) { throw "APK signature verification failed: $Path" }
    $line = $report | Where-Object { $_ -match 'certificate SHA-256 digest:' }
    if (@($line).Count -ne 1) { throw 'Expected exactly one lab signer' }
    ($line -split ':', 2)[1].Trim()
}

function Sign-Client([string]$Variant, [string]$Key, [string]$Name) {
    $source = Join-Path $build "client/outputs/apk/$Variant/debug/client-$Variant-debug.apk"
    $destination = Join-Path $signed "$Name.apk"
    & $signer sign --ks (Join-Path $keys "$Key.p12") --ks-pass pass:android --ks-key-alias lab --out $destination $source 2>$null
    if ($LASTEXITCODE -ne 0) { throw "Could not sign $Name" }
    $destination
}

function Remove-LabApp([string]$AppId) {
    $installed = Invoke-Lab @('shell', 'pm', 'list', 'packages', '--user', '0', $AppId)
    if ($installed -contains "package:$AppId") { Invoke-Lab @('uninstall', $AppId) | Out-Null }
}

function Mark-Stage([string]$Stage) {
    Invoke-Lab @('shell', 'log', '-t', 'AndHubInterop', "$script:run-$Stage") | Out-Null
}

function Wait-Stage([string]$Stage, [string]$Pattern) {
    for ($i = 0; $i -lt 24; $i++) {
        $lines = Invoke-Lab @('logcat', '-d', '-s', 'AndHubInterop:I', 'AndHubClient:I', 'flutter:I', '*:S')
        $after = $false
        foreach ($line in $lines) {
            if ($line.Contains("$script:run-$Stage")) { $after = $true; continue }
            if ($after -and $line -match $Pattern) { return $Matches[0] }
        }
        Start-Sleep -Milliseconds 500
    }
    throw "Missing $Stage evidence: $Pattern"
}

function Start-Client([string]$AppId) {
    Invoke-Lab @('shell', 'am', 'start', '-W', '-n', "$AppId/$clientClass") | Out-Null
}

function Report-Pss([string]$Stage) {
    $line = Invoke-Lab @('shell', 'dumpsys', 'meminfo', $hostApp) |
        Where-Object { $_ -match 'TOTAL PSS:\s*\d+' } | Select-Object -First 1
    if ($line -notmatch 'TOTAL PSS:\s*(\d+)') { throw "No PSS reading for $Stage." }
    "P003_PSS stage=$Stage kb=$($Matches[1])"
}

function Measure-OwnerStartup {
    $timings = for ($sample = 0; $sample -lt 30; $sample++) {
        Invoke-Lab @('shell', 'am', 'force-stop', $hostApp) | Out-Null
        $line = Invoke-Lab @('shell', 'am', 'start', '-W', '-n', $owner) |
            Where-Object { $_ -match '^TotalTime:\s+\d+' } | Select-Object -First 1
        if ($line -notmatch '^TotalTime:\s+(\d+)') { throw 'Android omitted a startup timing.' }
        [int]$Matches[1]
    }
    $ordered = @($timings | Sort-Object -Bottom 30)
    "P003_COLD_OWNER n=$($ordered.Count) p50_ms=$($ordered[14]) p95_ms=$($ordered[28])"
}

function Close-Owner {
    $snapshot = '/data/local/tmp/andhub-p003-owner-view.xml'
    try {
        $top = Invoke-Lab @('shell', 'dumpsys', 'activity', 'activities') |
            Select-String 'topResumedActivity|mResumedActivity'
        if (!($top -match 'org[.]andhub[.]feasibility[.]interop/[.]OwnerActivity')) {
            throw 'The owner lab is not foreground.'
        }
        Invoke-Lab @('shell', 'uiautomator', 'dump', $snapshot) | Out-Null
        [xml]$tree = (Invoke-Lab @('shell', 'cat', $snapshot)) -join ''
        $control = $tree.SelectNodes('//node') | Where-Object {
            $_.GetAttribute('package') -eq $hostApp -and
                ($_.GetAttribute('text') -eq 'Close owner screen' -or
                    $_.GetAttribute('content-desc') -eq 'Close owner screen')
        } | Select-Object -First 1
        if (!$control -or $control.GetAttribute('bounds') -notmatch '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') {
            throw 'The Close owner screen control was not found.'
        }
        Invoke-Lab @('shell', 'input', 'tap',
            ([int](([int]$Matches[1] + [int]$Matches[3]) / 2)).ToString(),
            ([int](([int]$Matches[2] + [int]$Matches[4]) / 2)).ToString()) | Out-Null
    } finally {
        Invoke-Lab @('shell', 'rm', '-f', $snapshot) | Out-Null
    }
}

if ($Serial -notmatch '^emulator-\d+$' -or
    (Invoke-Lab @('emu', 'avd', 'name') | Select-Object -First 1) -ne 'Pixel_4') {
    throw 'This lab requires the Pixel_4 AVD.'
}
if ((Invoke-Lab @('shell', 'getprop', 'sys.boot_completed')) -notcontains '1') {
    throw 'The Pixel 4 emulator is still booting.'
}
$script:run = "interop-$([guid]::NewGuid().ToString('N').Substring(0,8))"
[IO.Directory]::CreateDirectory($signed) | Out-Null
$hostApk = Join-Path $build 'app/outputs/flutter-apk/app-debug.apk'
$authenticApk = Sign-Client 'authentic' 'client' 'authentic'
$unknownApk = Sign-Client 'unknown' 'client' 'unknown'
$wrongApk = Sign-Client 'authentic' 'wrong' 'wrong-signer'
$sharedApk = Sign-Client 'shared' 'client' 'shared'
$authenticSigner = Check-Apk $authenticApk
if ((Check-Apk $hostApk) -eq $authenticSigner -or
    (Check-Apk $wrongApk) -eq $authenticSigner -or
    (Check-Apk $unknownApk) -ne $authenticSigner -or
    (Check-Apk $sharedApk) -ne $authenticSigner) {
    throw 'Lab signer relationships do not match the test matrix.'
}

try {
    foreach ($app in $hostApp, $client, $unknown) { Remove-LabApp $app }
    Invoke-Lab @('install', $hostApk) | Out-Null
    Invoke-Lab @('install', $authenticApk) | Out-Null
    Invoke-Lab @('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP') | Out-Null
    Invoke-Lab @('shell', 'wm', 'dismiss-keyguard') | Out-Null

    Mark-Stage 'owner'
    Invoke-Lab @('shell', 'am', 'start', '-W', '-n', $owner) | Out-Null
    Wait-Stage 'owner' 'PIGEON_PASS'
    if ($Measure) { Report-Pss 'owner-engine-attached' }
    Mark-Stage 'attached'
    Start-Client $client
    $attached = Wait-Stage 'attached' 'BINDER_OK synthetic:engine=attached:pid=\d+'
    $attached
    Invoke-Lab @('shell', 'am', 'start', '-W', '-n', $owner) | Out-Null
    Mark-Stage 'closed'
    Close-Owner
    Wait-Stage 'closed' 'ENGINE_DESTROYED'
    Mark-Stage 'headless'
    Start-Client $client
    $headless = Wait-Stage 'headless' 'BINDER_OK synthetic:engine=absent:pid=\d+'
    $headless
    if (($attached -split '=')[-1] -ne ($headless -split '=')[-1]) {
        throw 'Host changed process between attached and detached observations.'
    }

    Mark-Stage 'death'
    Invoke-Lab @('shell', 'am', 'force-stop', $hostApp) | Out-Null
    Wait-Stage 'death' 'BINDER_DIED|BINDER_DISCONNECTED'
    Mark-Stage 'reconnected'
    Start-Client $client
    $reconnected = Wait-Stage 'reconnected' 'BINDER_OK synthetic:engine=absent:pid=\d+'
    $reconnected
    if (($reconnected -split '=')[-1] -eq ($headless -split '=')[-1]) {
        throw 'Reconnection reused the original host PID.'
    }
    if ($Measure) { Report-Pss 'fresh-headless-bind' }

    Invoke-Lab @('install', $unknownApk) | Out-Null
    Mark-Stage 'unknown'
    Start-Client $unknown
    "Unknown package: $(Wait-Stage 'unknown' 'AndHubClient.*BINDER_DENIED')"

    Remove-LabApp $client
    Invoke-Lab @('install', $wrongApk) | Out-Null
    Mark-Stage 'wrong'
    Start-Client $client
    "Wrong signer: $(Wait-Stage 'wrong' 'AndHubClient.*BINDER_DENIED')"

    Remove-LabApp $client
    Invoke-Lab @('install', $sharedApk) | Out-Null
    Mark-Stage 'shared'
    Start-Client $client
    "Shared UID declaration: $(Wait-Stage 'shared' 'AndHubClient.*BINDER_DENIED')"
    if ($Measure) { Measure-OwnerStartup }
} finally {
    foreach ($app in $hostApp, $client, $unknown) { Remove-LabApp $app }
}
'P003_PASS'
