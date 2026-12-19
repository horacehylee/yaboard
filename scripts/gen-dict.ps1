# Regenerates app/src/main/assets/cantonese.tsv from rime-cantonese sources.
# Toneless concatenated Jyutping keys, sorted by key then weight.

$ErrorActionPreference = 'Stop'
$names = 'jyut6ping3.chars', 'jyut6ping3.words', 'jyut6ping3.phrase', 'jyut6ping3.lettered', 'jyut6ping3.maps'
$files = @{}
foreach ($n in $names) {
    $p = Join-Path $env:TEMP "$n.dict.yaml"
    if (-not (Test-Path $p)) {
        Invoke-WebRequest -UseBasicParsing -Uri "https://raw.githubusercontent.com/rime/rime-cantonese/main/$n.dict.yaml" -OutFile $p
    }
    $files[$n] = [IO.File]::ReadAllLines($p)
}

function BodyIdx($lines) {
    for ($i = 0; $i -lt $lines.Count; $i++) { if ($lines[$i] -eq '...') { return $i } }
    return -1
}

function IsHan([string]$word) {
    $c = [int][char]$word[0]
    ($c -ge 0x2E80 -and $c -le 0x9FFF) -or ($c -ge 0xF900 -and $c -le 0xFAFF) -or ($c -ge 0x20000 -and $c -le 0x323AF)
}

function TonelessKey([string]$code) {
    (($code -replace '-\d+', '') -replace '\d', '' -replace '\s', '').ToLowerInvariant()
}

$charKey = @{}
$chars = $files['jyut6ping3.chars']
for ($i = (BodyIdx $chars) + 1; $i -lt $chars.Count; $i++) {
    $line = $chars[$i]
    if (-not $line -or $line.StartsWith('#')) { continue }
    $f = $line -split "`t"
    if ($f.Count -lt 2) { continue }
    $word = $f[0].Trim()
    if ($word.Length -ne 1) { continue }
    $key = TonelessKey $f[1].Trim()
    if ($key.Length -gt 0 -and -not $charKey.ContainsKey($word)) { $charKey[$word] = $key }
}

$map = @{}
function Add-Entry([string]$word, [string]$key, [double]$weight) {
    if ($word.Length -eq 0 -or $key.Length -eq 0) { return }
    $id = "$key|$word"
    if (-not $map.ContainsKey($id) -or $map[$id] -lt $weight) { $map[$id] = $weight }
}

foreach ($n in 'jyut6ping3.chars', 'jyut6ping3.words', 'jyut6ping3.lettered', 'jyut6ping3.maps') {
    $lines = $files[$n]
    for ($i = (BodyIdx $lines) + 1; $i -lt $lines.Count; $i++) {
        $line = $lines[$i]
        if (-not $line -or $line.StartsWith('#')) { continue }
        $f = $line -split "`t"
        if ($f.Count -lt 2) { continue }
        $word = $f[0].Trim()
        if (-not (IsHan $word)) { continue }
        $weight = 100.0
        if ($f.Count -ge 3) {
            $ws = $f[2].Trim().TrimEnd('%')
            $w = 0.0
            if ([double]::TryParse($ws, [Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::InvariantCulture, [ref]$w)) { $weight = $w }
        }
        Add-Entry $word (TonelessKey $f[1].Trim()) $weight
    }
}

# Phrase list is word-only; derive the key from per-character readings.
$phrase = $files['jyut6ping3.phrase']
for ($i = (BodyIdx $phrase) + 1; $i -lt $phrase.Count; $i++) {
    $word = if ($phrase[$i]) { $phrase[$i].Trim() } else { '' }
    if ($word.Length -lt 2 -or $word.Length -gt 8) { continue }
    if (-not (IsHan $word)) { continue }
    $key = ''
    $ok = $true
    foreach ($ch in $word.ToCharArray()) {
        if (-not $charKey.ContainsKey([string]$ch)) { $ok = $false; break }
        $key += $charKey[[string]$ch]
    }
    if (-not $ok) { continue }
    Add-Entry $word $key 100.0
}

# Hand-curated everyday words, weighted above corpus noise.
$extra = Join-Path $PSScriptRoot 'cantonese-extra.txt'
foreach ($word in [IO.File]::ReadAllLines($extra)) {
    $word = $word.Trim()
    if ($word.Length -lt 2) { continue }
    $key = ''
    $ok = $true
    foreach ($ch in $word.ToCharArray()) {
        if (-not $charKey.ContainsKey([string]$ch)) { $ok = $false; break }
        $key += $charKey[[string]$ch]
    }
    if (-not $ok) { continue }
    Add-Entry $word $key 300.0
}

$out = foreach ($kv in $map.GetEnumerator()) {
    $parts = $kv.Key -split '\|', 2
    [pscustomobject]@{ k = $parts[0]; w = $parts[1]; f = [int][math]::Round($kv.Value) }
}
$sorted = $out | Sort-Object k, @{ Expression = 'f'; Descending = $true }
$rows = foreach ($e in $sorted) { "$($e.k)`t$($e.w)`t$($e.f)" }
$dest = Join-Path (Resolve-Path (Join-Path $PSScriptRoot '..')) 'app\src\main\assets\cantonese.tsv'
New-Item -ItemType Directory -Force (Split-Path $dest) | Out-Null
[IO.File]::WriteAllLines($dest, $rows, [Text.UTF8Encoding]::new($false))
Write-Output "entries $($rows.Count) bytes $((Get-Item $dest).Length)"
