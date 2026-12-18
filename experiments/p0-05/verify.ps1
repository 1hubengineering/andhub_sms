param(
    [Parameter(Mandatory)][string]$Serial,
    [string]$Sdk = $env:ANDROID_HOME,
    [ValidateSet('full','wire','inspector')][string]$Mode = 'full',
    [string]$Inspector
)

$ErrorActionPreference = 'Stop'
if (!$Sdk) { throw 'Pass the Android SDK with -Sdk or ANDROID_HOME.' }
$adb = Join-Path $Sdk 'platform-tools/adb.exe'
$apk = Join-Path $PSScriptRoot 'build/transport-signed-lab.apk'
$app = 'org.andhub.feasibility.transport'
$activity = "$app/$app.TransportActivity"
$forward = 'tcp:18765'
$uiPath = '/data/local/tmp/andhub-p005-lab-view.xml'
$run = "transport-$([guid]::NewGuid().ToString('N').Substring(0,8))"

function Invoke-Lab([string[]]$Arguments) {
    $result = @(& $adb -s $Serial @Arguments 2>&1 | ForEach-Object { "$_" })
    if ($LASTEXITCODE -ne 0) { throw "ADB $($Arguments[0]) failed: $($result -join ' ')" }
    $result
}

function Read-View {
    $report = Invoke-Lab @('shell','uiautomator','dump',$uiPath)
    if (!($report -match 'dumped')) { throw 'Emulator UI dump did not finish' }
    [xml]$tree = (Invoke-Lab @('shell','cat',$uiPath)) -join ''
    $tree
}

function Try-TapControl([string]$Pattern, [string]$PackagePattern) {
    $tree = Read-View
    $node = $tree.SelectNodes('//node') | Where-Object {
        $_.GetAttribute('package') -match $PackagePattern -and
            ($_.GetAttribute('text') -match $Pattern -or $_.GetAttribute('content-desc') -match $Pattern)
    } | Select-Object -First 1
    if (!$node -or $node.GetAttribute('bounds') -notmatch '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') {
        return $false
    }
    Invoke-Lab @('shell','input','tap',
        ([int](([int]$Matches[1]+[int]$Matches[3])/2)).ToString(),
        ([int](([int]$Matches[2]+[int]$Matches[4])/2)).ToString()) | Out-Null
    return $true
}

function Tap-LabControl([string]$Pattern) {
    for ($n = 0; $n -lt 4; $n++) {
        if (Try-TapControl $Pattern '^org[.]andhub[.]feasibility[.]transport$') { return }
    }
    throw "Expected emulator control unavailable: $Pattern"
}

function Start-Owner {
    Invoke-Lab @('shell','am','start','-W','-n',$activity) | Out-Null
    Start-Sleep -Milliseconds 500
}

function Allow-LabNotifications {
    $controller = '^com[.](google[.])?android[.]permissioncontroller$'
    for ($attempt = 0; $attempt -lt 3; $attempt++) {
        if (Try-TapControl '^Allow$' $controller) { return }
        Tap-LabControl '^Start fixture session$'
        Start-Sleep -Milliseconds 450
        if (Try-TapControl '^Allow$' $controller) { return }
    }
    throw 'Notification permission dialog did not accept a grant on the clean lab install.'
}

function Start-Session([string]$Stage) {
    Invoke-Lab @('shell','log','-t','AndHubTransportLab',"$run-$Stage") | Out-Null
    $watch = [Diagnostics.Stopwatch]::StartNew()
    Tap-LabControl '^Start fixture session$'
    for ($i = 0; $i -lt 32; $i++) {
        $active = $false
        foreach ($line in (Invoke-Lab @('logcat','-d','-s','AndHubTransportLab:I','*:S'))) {
            if ($line.Contains("$run-$Stage")) { $active = $true; continue }
            if ($active -and $line -match 'LOOPBACK_(START_FAILED|LINKAGE_FAILED).*$') { throw $Matches[0] }
            if ($active -and $line -match 'LOOPBACK_READY') {
                "LAB_LOOPBACK_READY stage=$Stage tap_to_observation_ms=$($watch.ElapsedMilliseconds)" | Write-Host
                $tree = Read-View
                $match = $tree.SelectNodes('//node') | Where-Object {
                    $_.GetAttribute('package') -eq $app -and $_.GetAttribute('text') -match '^Fixture key [a-f0-9]{48}$'
                } | Select-Object -First 1
                if (!$match) { throw 'Ephemeral local fixture key unavailable' }
                return $match.GetAttribute('text').Substring(12)
            }
        }
        if ($i -eq 8) {
            $tree = Read-View
            $stopped = $tree.SelectNodes('//node') | Where-Object {
                $_.GetAttribute('package') -eq $app -and $_.GetAttribute('text') -eq 'Stopped'
            } | Select-Object -First 1
            if ($stopped) { Tap-LabControl '^Start fixture session$' }
        }
        Start-Sleep -Milliseconds 375
    }
    throw "Fixture listener did not report readiness: $Stage"
}

function Run-Wire([string]$Check) {
    & node (Join-Path $PSScriptRoot 'probe.mjs') $Check
    if ($LASTEXITCODE -ne 0) { throw "Transport test failed: $Check" }
}

function Report-Pss([string]$Stage) {
    $line = Invoke-Lab @('shell','dumpsys','meminfo',$app) |
        Where-Object { $_ -match 'TOTAL PSS:\s*\d+' } | Select-Object -First 1
    if ($line -and $line -match 'TOTAL PSS:\s*(\d+)') { "LAB_PSS stage=$Stage kb=$($Matches[1])" }
}

function Check-ListenerScope {
    $addresses = Invoke-Lab @('shell','ip','-o','-4','addr','show','scope','global')
    $tested = 0
    foreach ($line in $addresses) {
        if ($line -notmatch '\binet ((\d{1,3}\.){3}\d{1,3})/') { continue }
        $address = $Matches[1]
        $report = @(& $adb -s $Serial shell nc -w 2 $address 18765 2>&1 | ForEach-Object { "$_" })
        if ($LASTEXITCODE -eq 0 -or ($report -join ' ') -notmatch 'refused') {
            throw 'Could not verify refusal on an emulator interface address.'
        }
        $tested++
    }
    if ($tested -eq 0) { throw 'No emulator interface addresses available for isolation check.' }
    "NON_LOOPBACK_IPV4_REFUSED addresses=$tested"
}

if ($Serial -notmatch '^emulator-\d+$' -or
    (Invoke-Lab @('emu','avd','name') | Select-Object -First 1) -ne 'Pixel_4') {
    throw 'This lab requires the Pixel_4 AVD.'
}
$forwarded = $false
$wifi = $null
$data = $null
try {
    $probePackages = Invoke-Lab @('shell','pm','list','packages','--user','0',$app)
    if ($probePackages -contains "package:$app") { Invoke-Lab @('uninstall',$app) | Out-Null }
    Invoke-Lab @('install',$apk) | Out-Null
    Invoke-Lab @('forward','--no-rebind',$forward,$forward) | Out-Null
    $forwarded = $true
    Invoke-Lab @('shell','input','keyevent','KEYCODE_WAKEUP') | Out-Null
    Invoke-Lab @('shell','wm','dismiss-keyguard') | Out-Null
    Start-Owner
    Run-Wire 'closed'
    Report-Pss 'activity-only'
    Allow-LabNotifications
    $original = Start-Session 'first'
    $env:ANDHUB_LAB_FIXTURE_KEY = $original
    if ($Mode -eq 'inspector') {
        if (!$Inspector -or !(Test-Path -LiteralPath $Inspector -PathType Leaf)) {
            throw 'Pass the pinned MCP Inspector CLI JavaScript entry point with -Inspector.'
        }
        & node (Join-Path $PSScriptRoot 'inspect.mjs') (Resolve-Path -LiteralPath $Inspector).Path
        if ($LASTEXITCODE -ne 0) { throw 'Independent Inspector checks failed' }
        return
    }
    Run-Wire 'wire'
    Check-ListenerScope
    if ($Mode -eq 'wire') { return }

    Tap-LabControl '^Close owner screen$'
    Run-Wire 'health'
    Report-Pss 'headless-listening'
    Run-Wire 'latency'

    $wifi = Invoke-Lab @('shell','settings','get','global','wifi_on') | Select-Object -First 1
    $data = Invoke-Lab @('shell','settings','get','global','mobile_data') | Select-Object -First 1
    if ($wifi -notmatch '^[01]$' -or $data -notmatch '^[01]$') { throw 'Cannot verify the emulator network toggles' }
    if ($wifi -eq '1') { Invoke-Lab @('shell','svc','wifi','disable') | Out-Null }
    if ($data -eq '1') { Invoke-Lab @('shell','svc','data','disable') | Out-Null }
    if ((Invoke-Lab @('shell','settings','get','global','mobile_data') | Select-Object -First 1) -ne '0') {
        throw 'Emulated cellular data did not turn off'
    }
    for ($i = 0; $i -lt 10; $i++) {
        if ((Invoke-Lab @('shell','settings','get','global','wifi_on') | Select-Object -First 1) -eq '0') { break }
        Start-Sleep -Milliseconds 350
    }
    if ((Invoke-Lab @('shell','settings','get','global','wifi_on') | Select-Object -First 1) -ne '0') {
        throw 'Emulated Wi-Fi did not turn off'
    }
    Run-Wire 'health'
    'OFFLINE_LOOPBACK_PASS'
    if ($wifi -eq '1') { Invoke-Lab @('shell','svc','wifi','enable') | Out-Null }
    if ($data -eq '1') { Invoke-Lab @('shell','svc','data','enable') | Out-Null }
    $wifi = $null
    $data = $null

    Start-Owner
    Tap-LabControl '^Stop fixture session$'
    Run-Wire 'closed'
    'OWNER_STOP_PASS'
    $second = Start-Session 'second'
    if ($second -eq $original) { throw 'The fixture key was reused' }
    Run-Wire 'rejected'
    $env:ANDHUB_LAB_FIXTURE_KEY = $second
    Run-Wire 'health'
    Invoke-Lab @('shell','am','force-stop',$app) | Out-Null
    Run-Wire 'closed'
    Start-Owner
    Run-Wire 'closed'
    'PROCESS_DEATH_NO_AUTO_LISTENER_PASS'
    $env:ANDHUB_LAB_FIXTURE_KEY = Start-Session 'third'
    Run-Wire 'health'
    'EXPLICIT_RESTART_PASS'

    Invoke-Lab @('shell','input','keyevent','KEYCODE_SLEEP') | Out-Null
    Run-Wire 'closed'
    'SCREEN_OFF_STOP_PASS'
    Invoke-Lab @('shell','input','keyevent','KEYCODE_WAKEUP') | Out-Null
    Invoke-Lab @('shell','wm','dismiss-keyguard') | Out-Null
} finally {
    Remove-Item Env:ANDHUB_LAB_FIXTURE_KEY -ErrorAction SilentlyContinue
    if ($wifi -eq '1') { Invoke-Lab @('shell','svc','wifi','enable') | Out-Null }
    if ($data -eq '1') { Invoke-Lab @('shell','svc','data','enable') | Out-Null }
    if ($forwarded) { Invoke-Lab @('forward','--remove',$forward) | Out-Null }
    Invoke-Lab @('shell','rm','-f',$uiPath) | Out-Null
    if ((Invoke-Lab @('shell','pm','list','packages','--user','0',$app)) -contains "package:$app") {
        Invoke-Lab @('uninstall',$app) | Out-Null
    }
}
