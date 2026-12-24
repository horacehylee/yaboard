# Builds app/src/main/assets cangjie3.tsv, cangjie3-phrases.tsv,
# cangjie3-cantonese.tsv, cangjie3-bigrams.tsv, quick3.tsv and english.tsv.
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

# Every table shares one weight scale, log10(frequency + 1) * 100, so the
# composer's ln() comparisons never mix units. ibus popularity ranks only
# fill chars the corpora never mention.
function ToWeight($freq) { [int][Math]::Round([Math]::Log10($freq + 1) * 100) }

$root = Resolve-Path (Join-Path $PSScriptRoot '..')
$assets = Join-Path $root 'app\src\main\assets'
New-Item -ItemType Directory -Force $assets | Out-Null

# --- Sources ---------------------------------------------------------------

$cjSrc = Join-Path $env:TEMP 'cangjie3.txt'
if (-not (Test-Path $cjSrc)) {
    Invoke-WebRequest -UseBasicParsing -Uri 'https://raw.githubusercontent.com/definite/ibus-table-chinese/master/tables/cangjie/cangjie3.txt' -OutFile $cjSrc
}
$essaySrc = Join-Path $env:TEMP 'essay.txt'
if (-not (Test-Path $essaySrc)) {
    Invoke-WebRequest -UseBasicParsing -Uri 'https://raw.githubusercontent.com/rime/rime-essay/master/essay.txt' -OutFile $essaySrc
}
$cantoSrc = Join-Path $env:TEMP 'essay-cantonese.txt'
if (-not (Test-Path $cantoSrc)) {
    Invoke-WebRequest -UseBasicParsing -Uri 'https://raw.githubusercontent.com/rime/rime-cantonese/master/essay-cantonese.txt' -OutFile $cantoSrc
}

# ibus Cangjie 3: code\word\tfreq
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

# Corpus word frequencies; the max per word across both corpora wins.
function Load-Corpus($src) {
    $map = @{}
    foreach ($line in [IO.File]::ReadAllLines($src)) {
        $f = $line -split "`t"
        if ($f.Count -lt 2) { continue }
        $word = $f[0].Trim()
        $freq = 0L
        if ($word.Length -eq 0 -or -not [long]::TryParse($f[1].Trim(), [ref]$freq)) { continue }
        if (-not $map.ContainsKey($word) -or $map[$word] -lt $freq) { $map[$word] = $freq }
    }
    return $map
}
$essay = Load-Corpus $essaySrc
$canto = Load-Corpus $cantoSrc

# --- Characters ------------------------------------------------------------

# Single-char corpus counts land in the char table so Cantonese particles
# (嘅 咗 啲) rank under their own codes; the phrase tables stay multi-char.
$corpusChar = @{}
foreach ($corpus in @($essay, $canto)) {
    foreach ($kv in $corpus.GetEnumerator()) {
        if ($kv.Key.Length -ne 1) { continue }
        if (-not $corpusChar.ContainsKey($kv.Key) -or $corpusChar[$kv.Key] -lt $kv.Value) {
            $corpusChar[$kv.Key] = $kv.Value
        }
    }
}
# Prefer short full codes inside the same weight.
$cjWeighted = @{}
foreach ($kv in $cjMap.GetEnumerator()) {
    $parts = $kv.Key -split '\|', 2
    $corpusFreq = [double]0
    if ($corpusChar.ContainsKey($parts[1])) { $corpusFreq = $corpusChar[$parts[1]] }
    $freq = [Math]::Max([double]$kv.Value, [double]$corpusFreq)
    $cjWeighted[$kv.Key] = (ToWeight $freq) - $parts[0].Length
}
Sort-And-Write $cjWeighted (Join-Path $assets 'cangjie3.tsv')

# Best code per char on the new scale keys phrases and bigrams.
$charCode = @{}
foreach ($kv in $cjWeighted.GetEnumerator()) {
    $parts = $kv.Key -split '\|', 2
    if (-not $charCode.ContainsKey($parts[1]) -or $charCode[$parts[1]][0] -lt $kv.Value) {
        $charCode[$parts[1]] = @($kv.Value, $parts[0])
    }
}

# --- Phrases ---------------------------------------------------------------

# Corpus word frequencies keyed by concatenated per-character codes, so the
# composer ranks char chains against real words. Both corpora are
# Traditional natively. Multi-char only (the char table owns single chars);
# the frequency cut keeps the APK small.
$minPhraseFreq = 1000
function Build-PhraseMap($corpus, $minFreq) {
    $map = @{}
    foreach ($kv in $corpus.GetEnumerator()) {
        $word = $kv.Key
        if ($word.Length -lt 2 -or $word.Length -gt 4 -or $kv.Value -lt $minFreq) { continue }
        $code = ''
        $ok = $true
        foreach ($ch in $word.ToCharArray()) {
            $key = $ch.ToString()
            if (-not $charCode.ContainsKey($key)) { $ok = $false; break }
            $code += $charCode[$key][1]
        }
        if (-not $ok) { continue }
        $id = "$code|$word"
        $w = ToWeight $kv.Value
        if (-not $map.ContainsKey($id) -or $map[$id] -lt $w) { $map[$id] = $w }
    }
    return $map
}
Sort-And-Write (Build-PhraseMap $essay $minPhraseFreq) (Join-Path $assets 'cangjie3-phrases.tsv')
Sort-And-Write (Build-PhraseMap $canto $minPhraseFreq) (Join-Path $assets 'cangjie3-cantonese.tsv')

# --- Character bigrams -----------------------------------------------------

# Adjacent pairs inside corpus words, keyed by the first char. The composer
# adds ln weight per chain joint and a small penalty when a pair is unknown,
# so soup like 人永 loses to real sequences such as 聖誕.
$minBigramFreq = 200
$bigramMap = @{}
foreach ($corpus in @($essay, $canto)) {
    foreach ($kv in $corpus.GetEnumerator()) {
        $word = $kv.Key
        if ($word.Length -lt 2 -or $word.Length -gt 6) { continue }
        $chars = $word.ToCharArray()
        for ($i = 0; $i -lt $chars.Length - 1; $i++) {
            $id = "$($chars[$i])|$($chars[$i + 1])"
            if (-not $bigramMap.ContainsKey($id)) { $bigramMap[$id] = [long]0 }
            $bigramMap[$id] += $kv.Value
        }
    }
}
$bigramWeighted = @{}
foreach ($kv in $bigramMap.GetEnumerator()) {
    if ($kv.Value -lt $minBigramFreq) { continue }
    $bigramWeighted[$kv.Key] = ToWeight $kv.Value
}
Sort-And-Write $bigramWeighted (Join-Path $assets 'cangjie3-bigrams.tsv')
Write-Output "bigram pairs raw $($bigramMap.Count) kept $($bigramWeighted.Count)"

# --- Quick (速成) ----------------------------------------------------------

# First + last code letter of each Cangjie3 entry, ranked by ibus freq;
# quick candidates never mix with the composer, so the old scale stays.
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

# --- English ---------------------------------------------------------------

# Rank-based weights from google-10000-english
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