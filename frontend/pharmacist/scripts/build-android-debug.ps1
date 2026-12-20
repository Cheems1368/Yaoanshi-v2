param([string]$JavaHome = '', [string]$AndroidSdkRoot = $env:ANDROID_HOME)
$ErrorActionPreference = 'Stop'
if (-not $JavaHome) { $JavaHome = [Environment]::GetEnvironmentVariable('JAVA21_HOME', 'User') }
if (-not $JavaHome) { $JavaHome = $env:JAVA21_HOME }
if (-not $JavaHome -or -not (Test-Path -LiteralPath (Join-Path $JavaHome 'bin/java.exe'))) { throw 'Set JAVA21_HOME to the installed JDK 21 directory.' }
if (-not $AndroidSdkRoot) { $AndroidSdkRoot = [Environment]::GetEnvironmentVariable('ANDROID_HOME', 'User') }
if ($AndroidSdkRoot) { $env:ANDROID_HOME = $AndroidSdkRoot }
$env:JAVA_HOME = $JavaHome
$env:Path = "$JavaHome/bin;$env:Path"
$projectRoot = Split-Path -Parent $PSScriptRoot
Push-Location $projectRoot
try {
    & npm.cmd run build
    if ($LASTEXITCODE -ne 0) { throw 'Web build failed.' }
    & npx.cmd cap sync android
    if ($LASTEXITCODE -ne 0) { throw 'Capacitor sync failed.' }
    Push-Location android
    try {
        & .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --no-daemon
        if ($LASTEXITCODE -ne 0) { throw 'Android tests/build failed.' }
    } finally { Pop-Location }
} finally { Pop-Location }
