param(
    [string]$Sdk = 'D:\Android\Sdk',
    [string]$Jdk = 'C:\Program Files\Android\Android Studio\jbr',
    [string]$ArtifactDirectory = 'build/ipc-preview',
    [string]$TargetPlatforms = 'android-x64',
    [switch]$ScopedLab
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$output = [IO.Directory]::CreateDirectory((Join-Path $root $ArtifactDirectory)).FullName
$apksigner = Join-Path $Sdk 'build-tools/36.0.0/apksigner.bat'
$env:JAVA_HOME = $Jdk
$env:ANDROID_HOME = $Sdk

function Run-Gradle([string[]]$GradleArguments) {
    & .\gradlew.bat --console=plain --offline --no-daemon --max-workers=1 `
        '-Dorg.gradle.jvmargs=-Xmx1450m -XX:MaxMetaspaceSize=700m -XX:ReservedCodeCacheSize=160m' `
        '-Pkotlin.compiler.execution.strategy=in-process' @GradleArguments
    if ($LASTEXITCODE) { throw 'Android IPC preview build failed' }
}

function Get-Signer([string]$Apk) {
    $reported = @(& $apksigner verify --print-certs $Apk)
    if ($LASTEXITCODE) { throw 'Preview APK signature verification failed' }
    $digest = @($reported | ForEach-Object {
        if ($_ -match '^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})$') { $Matches[1] }
    })
    if ($digest.Count -ne 1) { throw 'The preview APK must have one signer' }
    $digest[0].ToLowerInvariant()
}

function Make-Key([string]$Alias) {
    $key = Join-Path $output "$Alias.p12"
    if (!(Test-Path -LiteralPath $key)) {
        & (Join-Path $Jdk 'bin/keytool.exe') -genkeypair -storetype PKCS12 -keystore $key -storepass android -keypass android -alias preview -dname "CN=AndHub Pixel 4 $Alias" -keyalg RSA -keysize 2048 -validity 365 | Out-Null
        if ($LASTEXITCODE) { throw 'Disposable fixture signing key could not be created' }
    }
    $key
}

function Sign-Sample([string]$Flavor, [string]$Key, [string]$Name) {
    $inputApk = Join-Path $root "build/ipc-sample/outputs/apk/$Flavor/debug/ipc-sample-$Flavor-debug.apk"
    $fixtureApk = Join-Path $output "$Name.apk"
    & $apksigner sign --ks $Key --ks-pass pass:android --ks-key-alias preview --out $fixtureApk $inputApk
    if ($LASTEXITCODE) { throw "Signing failed for $Name" }
    Get-Signer $fixtureApk
}

Push-Location (Join-Path $root 'android')
try {
    Run-Gradle @(':app:assembleDebug', "-Ptarget-platform=$TargetPlatforms", "-PandhubScopedLab=$($ScopedLab.IsPresent.ToString().ToLowerInvariant())")
    $hostApk = Join-Path $output 'host.apk'
    Copy-Item -LiteralPath (Join-Path $root 'build/app/outputs/flutter-apk/app-debug.apk') -Destination $hostApk -Force
    $hostPin = Get-Signer $hostApk
    $first = Make-Key 'expenses-fixture'
    $second = Make-Key 'reconciliation-fixture'
    $pin = "-PandhubPreviewHostSigner=$hostPin"
    Run-Gradle @(':ipc-sample:assembleExpensesDebug', ':ipc-sample:assembleReconciliationDebug',
        ':ipc-sample:assembleSharedDebug', ':ipc-sample:assembleUnknownDebug', $pin)
    $expensePin = Sign-Sample 'expenses' $first 'expenses'
    $reconcilePin = Sign-Sample 'reconciliation' $second 'reconciliation'
    $wrongPin = Sign-Sample 'expenses' $second 'wrong-signer'
    $sharedPin = Sign-Sample 'shared' $first 'shared'
    $unknownPin = Sign-Sample 'unknown' $first 'unknown'
    Run-Gradle @(':ipc-sample:assembleExpensesDebug', $pin, '-PandhubPreviewSampleVersion=2')
    $upgradePin = Sign-Sample 'expenses' $first 'expenses-update'
    if (@($hostPin, $expensePin, $reconcilePin | Sort-Object -Unique).Count -ne 3 -or
        $wrongPin -ne $reconcilePin -or $sharedPin -ne $expensePin -or $unknownPin -ne $expensePin -or $upgradePin -ne $expensePin) {
        throw 'The independent signer matrix did not verify'
    }
    'P4_SIGNERS_PASS host_and_two_distinct_clients wrong_signer_control same_signer_update'
} finally {
    Pop-Location
}
