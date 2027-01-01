# Shared helpers for the ime-* scripts. Dot-source: . (Join-Path $PSScriptRoot "ime-common.ps1")

function Get-Adb {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $root = Split-Path $PSScriptRoot -Parent
    $props = Join-Path $root "local.properties"
    if (Test-Path $props) {
        $line = Get-Content $props | Where-Object { $_ -like "sdk.dir=*" } | Select-Object -First 1
        if ($line) {
            $sdk = $line.Substring(8).Replace('\:', ':').Replace('\\', '\')
            return (Join-Path $sdk "platform-tools\adb.exe")
        }
    }
    throw "adb not found: add it to PATH or set sdk.dir in local.properties"
}

# Installs and reinstalls can leave Gboard (or nothing) as the active IME;
# every harness entry point re-selects YaBoard before driving input.
function Ensure-YaBoardIme {
    param([string]$Adb, [string]$Serial)
    $current = (& $Adb -s $Serial shell settings get secure default_input_method 2>$null)
    if ("$current".Trim() -ne "com.horace.yaboard/.ImeService") {
        & $Adb -s $Serial shell ime enable com.horace.yaboard/.ImeService | Out-Null
        & $Adb -s $Serial shell ime set com.horace.yaboard/.ImeService | Out-Null
        Start-Sleep -Milliseconds 800
    }
}
