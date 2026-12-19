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
