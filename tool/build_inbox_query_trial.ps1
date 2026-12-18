param(
    [string]$Sdk = 'D:\Android\Sdk',
    [string]$Jdk = 'C:\Program Files\Android\Android Studio\jbr',
    [string]$FlutterCache = 'build/phase5-flutter-release/maven',
    [string]$ArtifactDirectory = 'build/inbox-query/artifacts'
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$stage = [IO.Directory]::CreateDirectory((Join-Path $root $ArtifactDirectory)).FullName
$signed = Join-Path $stage 'signed'
if (Test-Path -LiteralPath $signed) { throw 'Choose a fresh artifact directory for a new signing run.' }
$verifiedCache = (Resolve-Path -LiteralPath (Join-Path $root $FlutterCache)).Path
$buildTools = Join-Path $Sdk 'build-tools/36.0.0'
$env:JAVA_HOME = $Jdk
$env:ANDROID_HOME = $Sdk

function Run-Gradle([string[]]$GradleArguments) {
    & .\gradlew.bat --console=plain --offline --max-workers=1 `
        '-Dorg.gradle.jvmargs=-Xmx1800m -XX:MaxMetaspaceSize=750m -XX:ReservedCodeCacheSize=160m' `
        '-Pkotlin.compiler.execution.strategy=in-process' @GradleArguments
    if ($LASTEXITCODE) { throw 'Inbox query Gradle build failed.' }
}

Push-Location $root
try {
    Push-Location (Join-Path $root 'android')
    try {
        $accounts = @('-I', '../tool/android_release_runtime.init.gradle', "-DandhubPhase9Android=$(Get-Location)",
            "-DandhubPhase9FlutterCache=$verifiedCache", '-Ptarget-platform=android-arm64', '-Psplit-per-abi=true',
            '-PandhubInboxQuery=true', ':app:assembleRelease')
        $builtApk = Join-Path $root 'build/app/outputs/apk/release/app-arm64-v8a-release-unsigned.apk'
        $first = Join-Path $stage 'first-unsigned.apk'
        $upgrade = Join-Path $stage 'upgrade-unsigned.apk'
        Run-Gradle ($accounts + '-PandhubInboxQueryVersion=1')
        Copy-Item -LiteralPath $builtApk -Destination $first
        Run-Gradle ($accounts + '-PandhubInboxQueryVersion=2')
        Copy-Item -LiteralPath $builtApk -Destination $upgrade
    } finally { Pop-Location }

    & uv run --offline --python 3.12 python tool/check_foundation_manifests.py --inbox-query --release-apk $upgrade --abi arm64-v8a
    if ($LASTEXITCODE) { throw 'Inbox query manifest guard failed.' }
    & uv run --offline --python 3.12 python tool/sign_pixel4_release_fixtures.py --inbox-query `
        --first $first --upgrade $upgrade --output $signed --jdk $Jdk --build-tools $buildTools
    if ($LASTEXITCODE) { throw 'Inbox query signing failed.' }
    $signatures = Get-Content -LiteralPath (Join-Path $signed 'lab-signatures.json') -Raw | ConvertFrom-Json
    $pin = $signatures[0].certificateSha256

    Push-Location (Join-Path $root 'android')
    try {
        Run-Gradle @(':ipc-sample:assembleExpensesRelease', ':ipc-sample:assembleExpensesDebug',
            ':ipc-sample:assembleReconciliationDebug', '-PandhubPreviewHostPackage=com.example.andhub_sms.inboxquery',
            "-PandhubPreviewHostSigner=$pin")
    } finally { Pop-Location }
    & uv run --offline --python 3.12 python tool/sign_inbox_query_companions.py --output $signed --jdk $Jdk `
        --build-tools $buildTools --companion 'build/ipc-sample/outputs/apk/expenses/release/ipc-sample-expenses-release-unsigned.apk' `
        --expenses 'build/ipc-sample/outputs/apk/expenses/debug/ipc-sample-expenses-debug.apk' `
        --reconciliation 'build/ipc-sample/outputs/apk/reconciliation/debug/ipc-sample-reconciliation-debug.apk'
    if ($LASTEXITCODE) { throw 'Inbox query companion signing failed.' }
} finally { Pop-Location }
