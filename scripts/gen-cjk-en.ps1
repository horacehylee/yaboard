# Builds app/src/main/assets/cangjie3.tsv and english.tsv.
# Same key\word\weight format the prefix engine reads.

$ErrorActionPreference = 'Stop'

function Sort-And-Write($map, $dest) {
    $out = foreach ($kv in $map.GetEnumerator()) {
        $parts = $kv.Key -split '\|', 2
        [pscustomobject]@{ k = $parts[0]; w = $parts[1]; f = $kv.Value }
    }
    $sorted = $out | Sort-Object k, @{ Expression = 'f'; Descending = $true }
    $rows = foreach ($e in $sorted) { "$($e.k)`t$($e.w)`t$($e.f)" }
    [IO.File]::WriteAllLines($dest, $rows, [Text.UTF8Encoding]::new($false))
    Write-Output "$dest entries $($rows.Count)"
}

$root = Resolve-Path (Join-Path $PSScriptRoot '..')
$assets = Join-Path $root 'app\src\main\assets'
New-Item -ItemType Directory -Force $assets | Out-Null

# Cangjie 3: code\tword\tfreq
$cjSrc = Join-Path $env:TEMP 'cangjie3.txt'
if (-not (Test-Path $cjSrc)) {
    Invoke-WebRequest -UseBasicParsing -Uri 'https://raw.githubusercontent.com/definite/ibus-table-chinese/master/tables/cangjie/cangjie3.txt' -OutFile $cjSrc
}
$cjMap = @{}
$inTable = $false
foreach ($line in [IO.File]::ReadAllLines($cjSrc)) {
    if ($line -eq 'BEGIN_TABLE') { $inTable = $true; continue }
    if (-not $inTable -or -not $line -or $line.StartsWith('#')) { continue }
    if ($line -eq 'END_TABLE') { break }
    $f = $line -split "`t"
    if ($f.Count -lt 2) { continue }
    $word = $f[1].Trim(); $code = $f[0].Trim().ToLowerInvariant()
    if ($word.Length -eq 0) { continue }
    $ok = $true
    foreach ($ch in $code.ToCharArray()) { if ($ch -lt 'a' -or $ch -gt 'y') { $ok = $false; break } }
    if (-not $ok -or $code.Length -eq 0) { continue }
    $freq = 100.0
    if ($f.Count -ge 3) {
        $w = 0.0
        if ([double]::TryParse($f[2].Trim(), [Globalization.NumberStyles]::Float, [Globalization.CultureInfo]::InvariantCulture, [ref]$w)) { $freq = $w }
    }
    $id = "$code|$word"
    if (-not $cjMap.ContainsKey($id) -or $cjMap[$id] -lt $freq) { $cjMap[$id] = $freq }
}
# Prefer short full codes inside the same weight.
$cjWeighted = @{}
foreach ($kv in $cjMap.GetEnumerator()) {
    $parts = $kv.Key -split '\|', 2
    $cjWeighted[$kv.Key] = $kv.Value - $parts[0].Length
}
Sort-And-Write $cjWeighted (Join-Path $assets 'cangjie3.tsv')

# Cangjie 3 phrases: rime-essay word frequencies keyed by the concatenated
# per-character codes, so the composer can rank char chains against real
# words. Essay is Traditional natively, so no s2t conversion runs here.
# Only phrases at or above $minPhraseFreq make the asset: the long tail is
# noise the composer's char chains already cover, and the frequency cut
# keeps the APK small.
$minPhraseFreq = 1000
$essaySrc = Join-Path $env:TEMP 'essay.txt'
if (-not (Test-Path $essaySrc)) {
    Invoke-WebRequest -UseBasicParsing -Uri 'https://raw.githubusercontent.com/rime/rime-essay/master/essay.txt' -OutFile $essaySrc
}
$charCode = @{}
foreach ($kv in $cjMap.GetEnumerator()) {
    $parts = $kv.Key -split '\|', 2
    $w = $kv.Value - $parts[0].Length
    if (-not $charCode.ContainsKey($parts[1]) -or $charCode[$parts[1]][0] -lt $w) {
        $charCode[$parts[1]] = @($w, $parts[0])
    }
}
$phraseMap = @{}
foreach ($line in [IO.File]::ReadAllLines($essaySrc)) {
    $f = $line -split "`t"
    if ($f.Count -lt 2) { continue }
    $word = $f[0].Trim()
    if ($word.Length -lt 2 -or $word.Length -gt 4) { continue }
    $freq = 0L
    if (-not [long]::TryParse($f[1].Trim(), [ref]$freq) -or $freq -lt $minPhraseFreq) { continue }
    $code = ''
    $ok = $true
    foreach ($ch in $word.ToCharArray()) {
        $key = $ch.ToString()
        if (-not $charCode.ContainsKey($key)) { $ok = $false; break }
        $code += $charCode[$key][1]
    }
    if (-not $ok) { continue }
    $w = [Math]::Min(100000.0, [Math]::Round($freq / 10.0))
    $id = "$code|$word"
    if (-not $phraseMap.ContainsKey($id) -or $phraseMap[$id] -lt $w) { $phraseMap[$id] = $w }
}
Sort-And-Write $phraseMap (Join-Path $assets 'cangjie3-phrases.tsv')

# Cangjie 3 Cantonese phrases: CanCLID rime-cantonese word frequencies
# (CC BY 4.0), Traditional Cantonese natively. Covers HK-only words the
# mainland-flavored essay corpus misses, and single chars like 嘅 咗 啲
# that ibus rates near zero, so they rank under their own codes.
$cantoSrc = Join-Path $env:TEMP 'essay-cantonese.txt'
if (-not (Test-Path $cantoSrc)) {
    Invoke-WebRequest -UseBasicParsing -Uri 'https://raw.githubusercontent.com/rime/rime-cantonese/master/essay-cantonese.txt' -OutFile $cantoSrc
}
$minCantoFreq = 1000
$cantoMap = @{}
foreach ($line in [IO.File]::ReadAllLines($cantoSrc)) {
    $f = $line -split "`t"
    if ($f.Count -lt 2) { continue }
    $word = $f[0].Trim()
    if ($word.Length -lt 1 -or $word.Length -gt 4) { continue }
    $freq = 0L
    if (-not [long]::TryParse($f[1].Trim(), [ref]$freq) -or $freq -lt $minCantoFreq) { continue }
    $code = ''
    $ok = $true
    foreach ($ch in $word.ToCharArray()) {
        $key = $ch.ToString()
        if (-not $charCode.ContainsKey($key)) { $ok = $false; break }
        $code += $charCode[$key][1]
    }
    if (-not $ok) { continue }
    $w = [Math]::Min(100000.0, [Math]::Round($freq / 10.0))
    $id = "$code|$word"
    if (-not $cantoMap.ContainsKey($id) -or $cantoMap[$id] -lt $w) { $cantoMap[$id] = $w }
}
Sort-And-Write $cantoMap (Join-Path $assets 'cangjie3-cantonese.tsv')

# Quick (速成): first + last code letter of each Cangjie3 entry.
$quickMap = @{}
$bestCode = @{}
foreach ($kv in $cjMap.GetEnumerator()) {
    $parts = $kv.Key -split '\|', 2
    $code = $parts[0]; $word = $parts[1]; $freq = $kv.Value
    if (-not $bestCode.ContainsKey($word) -or $code.Length -lt $bestCode[$word][1] -or ($code.Length -eq $bestCode[$word][1] -and $freq -gt $bestCode[$word][0])) {
        $bestCode[$word] = @($freq, $code.Length, $code)
    }
}
foreach ($word in $bestCode.Keys) {
    $code = $bestCode[$word][2]
    $q = if ($code.Length -ge 2) { $code[0].ToString() + $code[$code.Length - 1].ToString() } else { $code }
    $id = "$q|$word"
    $w = $bestCode[$word][0] - $code.Length
    if (-not $quickMap.ContainsKey($id) -or $quickMap[$id] -lt $w) { $quickMap[$id] = $w }
}

# Hand-weighted common chars so they top their quick codes.
$commonWeights = @{
    '你' = 90000; '係' = 89000; '唔' = 88000; '佢' = 87000; '嘅' = 86000
    '喺' = 85000; '咁' = 84000; '乜' = 83000; '冇' = 82000; '呢' = 81000
    '嗰' = 80000; '點' = 79000; '嚟' = 78000; '話' = 77000; '睇' = 76000
    '食' = 75000; '飲' = 74000; '行' = 73000; '走' = 72000; '開' = 71000
    '關' = 70000; '收' = 69000; '買' = 68000; '賣' = 67000; '靚' = 66000
    '掂' = 65000; '諗' = 64000; '講' = 63000; '畀' = 62000; '明' = 61000
}
foreach ($word in $commonWeights.Keys) {
    if (-not $bestCode.ContainsKey($word)) { continue }
    $code = $bestCode[$word][2]
    $q = if ($code.Length -ge 2) { $code[0].ToString() + $code[$code.Length - 1].ToString() } else { $code }
    $quickMap["$q|$word"] = $commonWeights[$word]
}
Sort-And-Write $quickMap (Join-Path $assets 'quick3.tsv')

# English: rank-based weights from google-10000-english
$enSrc = Join-Path $env:TEMP 'google-10000-english-usa.txt'
if (-not (Test-Path $enSrc)) {
    Invoke-WebRequest -UseBasicParsing -Uri 'https://raw.githubusercontent.com/first20hours/google-10000-english/master/google-10000-english-usa.txt' -OutFile $enSrc
}
$enMap = @{}
$rank = 0
foreach ($line in [IO.File]::ReadAllLines($enSrc)) {
    $word = $line.Trim().ToLowerInvariant()
    if ($word.Length -eq 0) { continue }
    $ok = $true
    foreach ($ch in $word.ToCharArray()) { if (-not ($ch -ge 'a' -and $ch -le 'z') -and $ch -ne "'") { $ok = $false; break } }
    if (-not $ok) { continue }
    $rank++
    $id = "$word|$word"
    $weight = 100000 - $rank
    if (-not $enMap.ContainsKey($id) -or $enMap[$id] -lt $weight) { $enMap[$id] = $weight }
}
Sort-And-Write $enMap (Join-Path $assets 'english.tsv')
