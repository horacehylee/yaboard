# Prints the live keyboard state as logcat text: YaBoardState (mode, buffer,
# candidates, field text around the cursor) and YaBoardKeys (visible key
# centers for ime-key.ps1). This is the smoke-verification interface:
# assert on this output, not on screenshots.
param([string]$Serial = "emulator-5554")

. (Join-Path $PSScriptRoot "ime-common.ps1")
$adb = Get-Adb
Ensure-YaBoardIme -Adb $adb -Serial $Serial

& $adb -s $Serial shell am broadcast -a com.horace.yaboard.DEBUG_STATE | Out-Null
Start-Sleep -Milliseconds 600
& $adb -s $Serial logcat -d -s YaBoardState YaBoardKeys
