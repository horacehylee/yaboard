# Deterministic smoke baseline: boots the emulator fresh if needed (cold boot
# by design: Quick Boot snapshots restore stale IME processes running old
# code, which once made the keyboard ignore fixes), builds, installs
# (hash-verified against the device copy), selects YaBoard as the IME, opens
# the debug text field, and waits for the keyboard. One call, ready for
# smoke verification.
param(
    [string]$Serial = "",
    [string]$Avd = "",
    [switch]$SkipBuild,
    [switch]$RestartEmulator
)

. (Join-Path $PSScriptRoot "ime-common.ps1")
$adb = Get-Adb
$root = Split-Path $PSScriptRoot -Parent
$sdk = Split-Path (Split-Path $adb -Parent) -Parent
$emu = Join-Path $sdk "emulator\emulator.exe"

function Wait-BootCompleted {
    foreach ($i in 1..60) {
        $boot = "$(& $adb shell getprop sys.boot_completed 2>$null)".Trim()
        if ($boot -eq "1") { return $true }
        Start-Sleep -Seconds 2
    }
    return $false
}

function Start-Emulator {
    if (-not (Test-Path $emu)) { throw "emulator not found at $emu" }
    $avd = $Avd
    if (-not $avd) { $avd = (& $emu -list-avds | Select-Object -First 1) }
    Start-Process -FilePath $emu -ArgumentList @("-avd", $avd, "-no-snapshot", "-no-boot-anim") -WindowStyle Hidden
    & $adb wait-for-device
    if (-not (Wait-BootCompleted)) { throw "emulator did not finish booting" }
}

function Ensure-Emulator {
    if ($RestartEmulator) {
        & $adb -s $Serial emu kill 2>$null
        Start-Sleep -Seconds 4
    }
    $devices = & $adb devices | Out-String
    if ($devices -notmatch "emulator-\d+\s+device") {
        Write-Output "no emulator running; booting..."
        Start-Emulator
    }
    if (-not (Wait-BootCompleted)) { throw "emulator did not finish booting" }
    if (-not $Serial) {
        $line = ((& $adb devices | Out-String) -split "`n" | Where-Object { $_ -match "emulator-\d+\s+device" } | Select-Object -First 1)
        $script:Serial = ($line.Trim() -split "\s+")[0]
    }
}

Ensure-Emulator

$apk = Join-Path $root "app\build\outputs\apk\debug\yaboard-0.1.0-x86_64-debug.apk"
if (-not $SkipBuild) {
    # -Force reruns tasks: incremental compiles can serve stale classes after
    # out-of-band source edits, which once shipped an old build to the device.
    & (Join-Path $PSScriptRoot "build.ps1") :app:assembleDebug -Force
}
if (-not (Test-Path $apk)) { throw "debug APK missing; run scripts/build.ps1 :app:assembleDebug" }

& $adb -s $Serial install -r $apk | Out-Null
# Stale-install guard: adb install -r can succeed while the device keeps the
# old APK; compare hashes and fall back to a clean install.
$devPath = (& $adb -s $Serial shell pm path com.horace.yaboard) -replace "package:", "" -replace "\r", ""
$devApk = Join-Path $env:TEMP "yaboard-device.apk"
& $adb -s $Serial pull $devPath $devApk 2>&1 | Out-Null
$localHash = (Get-FileHash $apk -Algorithm SHA256).Hash
$devHash = (Get-FileHash $devApk -Algorithm SHA256).Hash
if ($localHash -ne $devHash) {
    Write-Output "stale install detected; clean reinstall"
    & $adb -s $Serial uninstall com.horace.yaboard | Out-Null
    & $adb -s $Serial install $apk | Out-Null
}

& $adb -s $Serial shell ime enable com.horace.yaboard/.ImeService | Out-Null
& $adb -s $Serial shell ime set com.horace.yaboard/.ImeService | Out-Null
# Retry the selection: a fresh install re-registers the IME after a short
# delay and the first enable/set can land before the scan finishes.
foreach ($i in 1..3) {
    $current = (& $adb -s $Serial shell settings get secure default_input_method 2>$null)
    if ("$current".Trim() -eq "com.horace.yaboard/.ImeService") { break }
    Start-Sleep -Seconds 2
    & $adb -s $Serial shell ime set com.horace.yaboard/.ImeService | Out-Null
}

& $adb -s $Serial shell am force-stop com.horace.yaboard | Out-Null
& $adb -s $Serial shell "am start -n com.horace.yaboard/.DebugTextActivity" | Out-Null

foreach ($i in 1..8) {
    Start-Sleep -Seconds 1
    $shown = (& $adb -s $Serial shell dumpsys input_method | Select-String "mInputShown") -join ""
    if ($shown -match "true") { Write-Output "ready ($Serial, keyboard shown)"; exit 0 }
    & $adb -s $Serial shell input tap 540 170 | Out-Null
    & $adb -s $Serial shell ime set com.horace.yaboard/.ImeService | Out-Null
}
throw "keyboard did not show; try scripts/ime-reset.ps1 -RestartEmulator"
