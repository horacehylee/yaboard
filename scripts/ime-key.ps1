# Taps keyboard keys by name from the live key map (ime-state.ps1 prints it).
# Example: .\ime-key.ps1 t e s t space
param(
    [Parameter(Position = 0, Mandatory, ValueFromRemainingArguments)][string[]]$Keys,
    [string]$Serial = "emulator-5554"
)

. (Join-Path $PSScriptRoot "ime-common.ps1")
$adb = Get-Adb
Ensure-YaBoardIme -Adb $adb -Serial $Serial

foreach ($key in $Keys) {
    # Re-fetch the map per tap: page switches (symbols, 123) change the keys.
    & $adb -s $Serial shell am broadcast -a com.horace.yaboard.DEBUG_STATE | Out-Null
    Start-Sleep -Milliseconds 500
    $line = (& $adb -s $Serial logcat -d -s YaBoardKeys | Select-String "YaBoardKeys" | Select-Object -Last 1).Line
    if (-not $line) { throw "no key map received: is the keyboard showing?" }
    $map = @{}
    foreach ($entry in (($line -split "YaBoardKeys: ", 2)[1] -split ";")) {
        $pair = $entry -split ":"
        if ($pair.Count -eq 2 -and $pair[1].Contains(",")) { $map[$pair[0].Trim()] = $pair[1].Trim() }
    }
    $xy = $map[$key]
    if (-not $xy) { throw "unknown key '$key'. available: $($map.Keys -join ' ')" }
    $point = $xy -split ","
    & $adb -s $Serial shell input tap $point[0] $point[1] | Out-Null
    Start-Sleep -Milliseconds 150
}
Write-Output ("tapped: " + ($Keys -join " "))
