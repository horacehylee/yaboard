# Gradle with a full captured log: prints the tail and the result line, and
# never lets a truncated pipeline report success (Select-Object -First kills
# gradle mid-build and leaves a stale APK that still "installs").
param(
    [Parameter(Position = 0, ValueFromRemainingArguments)][string[]]$Tasks = @(":app:assembleDebug"),
    [switch]$Install,
    [switch]$Force,
    [string]$Serial = "emulator-5554"
)

. (Join-Path $PSScriptRoot "ime-common.ps1")
$adb = Get-Adb
$root = Split-Path $PSScriptRoot -Parent
$log = Join-Path $env:TEMP "yaboard-build.log"

$extra = @()
if ($Force) { $extra += "--rerun-tasks" }
& (Join-Path $root "gradlew.bat") @Tasks @extra --console=plain 2>&1 | Tee-Object -FilePath $log | Out-Null
Get-Content $log -Tail 15
if (-not (Select-String -Path $log -Pattern "BUILD SUCCESSFUL" -Quiet)) {
    throw "build failed; full log: $log"
}
if ($Install) {
    $apk = Join-Path $root "app\build\outputs\apk\debug\yaboard-0.1.0-x86_64-debug.apk"
    & $adb -s $Serial install -r $apk | Out-Null
    & $adb -s $Serial shell ime set com.horace.yaboard/.ImeService | Out-Null
    Write-Output "installed"
}
