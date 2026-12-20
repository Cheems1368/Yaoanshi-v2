param([string]$DeviceId = '', [string]$AndroidSdkRoot = $env:ANDROID_HOME, [switch]$NoInstall, [switch]$Watch)
$ErrorActionPreference = 'Stop'
if (-not $AndroidSdkRoot) { $AndroidSdkRoot = [Environment]::GetEnvironmentVariable('ANDROID_HOME', 'User') }
$adbCommand = Get-Command adb -ErrorAction SilentlyContinue
$adbPath = if ($AndroidSdkRoot) { Join-Path $AndroidSdkRoot 'platform-tools/adb.exe' } elseif ($adbCommand) { $adbCommand.Source } else { '' }
if (-not $adbPath -or -not (Test-Path -LiteralPath $adbPath)) { throw 'Set ANDROID_HOME or pass -AndroidSdkRoot.' }
$projectRoot = Split-Path -Parent $PSScriptRoot
$apkPath = Join-Path $projectRoot 'android/app/build/outputs/apk/debug/app-debug.apk'
foreach ($url in @('http://127.0.0.1:8080/health', 'http://127.0.0.1:3003')) {
    try { Invoke-WebRequest -UseBasicParsing -Uri $url -TimeoutSec 5 | Out-Null }
    catch { throw 'Start the isolated stack first: powershell -NoProfile -ExecutionPolicy Bypass -File ops/local-ocr/start.ps1 -Validation' }
}
if (-not $DeviceId) {
    $devices = @(& $adbPath devices | Select-Object -Skip 1 | Where-Object { $_ -match '\sdevice$' } | ForEach-Object { ($_ -split '\s+')[0] })
    if ($devices.Count -ne 1) { throw 'Connect exactly one authorized Android device, or pass -DeviceId.' }
    $DeviceId = $devices[0]
}
function Restore-UsbForwarding {
    foreach ($port in @(3003, 8080, 9000)) {
        & $adbPath -s $DeviceId reverse "tcp:$port" "tcp:$port" 2>$null | Out-Null
        if ($LASTEXITCODE -ne 0) { return $false }
    }
    return $true
}
if (-not (Restore-UsbForwarding)) { throw 'USB forwarding failed. Check USB debugging authorization.' }
if (-not $NoInstall) {
    if (-not (Test-Path -LiteralPath $apkPath)) { throw 'Build the APK first with npm run android:build.' }
    & $adbPath -s $DeviceId install -r $apkPath
    if ($LASTEXITCODE -ne 0) { throw 'APK installation failed.' }
}
& $adbPath -s $DeviceId shell am start -n com.yaoanshi.pharmacist/.MainActivity | Out-Null
Write-Host 'Pharmacist app opened. USB forwarding is ready.'
if ($Watch) {
    Write-Host 'Monitoring USB reconnects. Ctrl+C stops the monitor only.'
    $wasConnected = $true
    while ($true) {
        $state = (& $adbPath -s $DeviceId get-state 2>$null | Out-String).Trim()
        $connected = $state -eq 'device'
        if ($connected -and -not $wasConnected) {
            if (Restore-UsbForwarding) { Write-Host 'USB forwarding restored.' }
            else { $connected = $false }
        }
        $wasConnected = $connected
        Start-Sleep -Seconds 2
    }
}
