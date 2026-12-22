[CmdletBinding()]
param(
    [string]$Serial = ''
)

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
Set-Location $repoRoot

Write-Host '=== HORIZON OBSERVATORY 2 A07 DEVICE VERIFICATION ===' -ForegroundColor Cyan
$apk = Join-Path $repoRoot 'app\build\outputs\apk\primary\debug\app-primary-debug.apk'
if (-not (Test-Path -LiteralPath $apk -PathType Leaf)) {
    throw "Canonical V2 debug APK not found: $apk. Run the canonical serialized build first."
}

# Validate package identity BEFORE any install action. A stale generic debug-output artifact
# may be a V1 artifact; never install an artifact selected only by a legacy path.
$aaptCandidates = @()
if ($env:LOCALAPPDATA) { $aaptCandidates += (Join-Path $env:LOCALAPPDATA 'Android\Sdk\build-tools\36.0.0\aapt.exe') }
if ($env:ANDROID_SDK_ROOT) { $aaptCandidates += (Join-Path $env:ANDROID_SDK_ROOT 'build-tools\36.0.0\aapt.exe') }
$aaptCommand = Get-Command aapt.exe -ErrorAction SilentlyContinue
if ($aaptCommand) { $aaptCandidates += $aaptCommand.Source }
$aaptPath = $aaptCandidates | Where-Object { $_ -and (Test-Path -LiteralPath $_ -PathType Leaf) } | Select-Object -First 1
if (-not $aaptPath) { throw 'aapt.exe from Android Build Tools 36.0.0 was not found; no install was attempted.' }

$badging = & $aaptPath dump badging $apk 2>&1
if ($LASTEXITCODE -ne 0) { throw "aapt could not inspect the APK; no install was attempted. Output: $($badging -join ' ')" }
$packageLine = $badging | Where-Object { $_ -match "^package: name='([^']+)'" } | Select-Object -First 1
if (-not $packageLine -or $packageLine -notmatch "^package: name='horizon\.observatory\.v2\.debug'") {
    throw "APK package identity is not horizon.observatory.v2.debug; no install was attempted. Observed: $packageLine"
}
Write-Host "Validated package: horizon.observatory.v2.debug" -ForegroundColor Green
$apkHash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash
$apkSize = (Get-Item -LiteralPath $apk).Length
Write-Host "APK: $apk"
Write-Host "Bytes: $apkSize"
Write-Host "SHA-256: $apkHash"

$adbCommand = Get-Command adb.exe -ErrorAction SilentlyContinue
if (-not $adbCommand) {
    $adbCommand = Get-Command adb -ErrorAction SilentlyContinue
}
if (-not $adbCommand) { throw 'adb.exe not found on PATH; no install was attempted.' }
$adb = $adbCommand.Source
$connected = @(& $adb devices | Select-String '\tdevice$')
if ($LASTEXITCODE -ne 0) { throw 'Could not query ADB devices; no install was attempted.' }
if ($Serial) {
    $selected = @($connected | Where-Object { ($_.ToString() -split '\s+')[0] -eq $Serial })
    if ($selected.Count -ne 1) { throw "Specified serial '$Serial' is not exactly one authorized attached device; no install was attempted." }
} else {
    if ($connected.Count -ne 1) { throw "Expected exactly one authorized device, found $($connected.Count). Supply -Serial explicitly to disambiguate; no install was attempted." }
    $Serial = ($connected[0].ToString() -split '\s+')[0]
}

$model = (& $adb -s $Serial shell getprop ro.product.model).Trim()
$manufacturer = (& $adb -s $Serial shell getprop ro.product.manufacturer).Trim()
$release = (& $adb -s $Serial shell getprop ro.build.version.release).Trim()
$sdk = (& $adb -s $Serial shell getprop ro.build.version.sdk).Trim()
Write-Host "Device: $manufacturer $model / Android $release / API $sdk"
$sdkMajor = 0
if ($sdk -match '^\d+$') { $sdkMajor = [int]$sdk }
if ($model -ne 'SM-A075F' -or $sdkMajor -lt 36) {
    throw "Unexpected target $model / API $sdk. Expected Samsung SM-A075F / API 36 or newer; no install was attempted."
}

# This updates only the verified V2 package ID; it does not uninstall or clear data.
& $adb -s $Serial install -r $apk
if ($LASTEXITCODE -ne 0) { throw 'adb install failed.' }

Write-Host '--- V2 package permissions ---'
& $adb -s $Serial shell dumpsys package horizon.observatory.v2.debug |
    Select-String 'android.permission.(ACCESS_FINE_LOCATION|ACCESS_COARSE_LOCATION|READ_PHONE_STATE|POST_NOTIFICATIONS|FOREGROUND_SERVICE_LOCATION)'
Write-Host '--- Recent Horizon logs ---'
& $adb -s $Serial logcat -d -t 250 |
    Select-String 'Horizon|Observatory' |
    Select-Object -Last 120

Write-Host 'V2 package identity and physical device identity verified. Capability/runtime results require a separate Diagnostics and observation-session receipt.' -ForegroundColor Green
