#requires -Version 7.0
<#
.SYNOPSIS
    Gate of S0079 (family-look-parity): the phone and the Wear app say the same words for the
    shared look concepts, per locale, unless the accepted-debt baseline says why not.

.DESCRIPTION
    Reads tools/docs/look-parity-concepts.json: each row pairs one phone string key with one Wear
    string key. For every locale (values, values-ru, values-uk) the gate compares the two resolved
    values. Findings, one per line, then the verdict line:

      LABEL-MISSING    a paired key has no value in a locale of one side
      LABEL-MISMATCH   the two values differ in a locale and no baseline line covers it
      BAD-CONCEPTS     the concepts file itself is defective (malformed id, repeated pair)
      BAD-BASELINE     a baseline line is not `<concept>|<locale or *>|<yyyy-mm-dd>` or repeats one
      STALE-BASELINE   a baseline line covers no finding any more: the divergence was fixed, and the
                       line is deleted in the same edit that fixed it
      BASELINE-RISE    a baseline line the committed copy (HEAD) lacks: an edit that would absorb a
                       finding without a commit. Commit the edit, with its reason, and the gate is
                       clean; the baseline never rises

    The matrix of every shared concept, including the ones without a string pair on both sides, is
    docs/design/FAMILY_LOOK_PARITY.md. The catalog noun (search-catalog) is "channels" on both
    surfaces since S0101: the wear catalog vocabulary moved to the phone's word, and its baseline
    line is deleted.

.PARAMETER RepoRoot
    Repository root. Default: two levels above this script's folder.

.PARAMETER CommittedBaseline
    A file that stands for the committed copy of the baseline. Defaults to
    `git show HEAD:<baseline path>`; a baseline not yet in HEAD makes the gate exit 2, so a fresh
    baseline is measured with this parameter naming the file itself until it is committed.

.NOTES
    Exit codes (CHECK-VERDICT): 0 passed; 1 at least one finding; 2 could not verify (no concepts
    file, JSON that is not readable, no baseline, no committed copy of the baseline). The last line
    on stdout is the verdict line.
#>
[CmdletBinding()]
param(
    [string]$RepoRoot = '',
    [string]$CommittedBaseline = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '_docs-lib.ps1')

$findings = [Collections.Generic.List[string]]::new()
$locales = @('values', 'values-ru', 'values-uk')
$localeCodes = @('en', 'ru', 'uk')
$localeNames = @{ 'values' = 'en'; 'values-ru' = 'ru'; 'values-uk' = 'uk' }
$baselinePath = Join-Path $PSScriptRoot 'look-parity-baseline.txt'

function Read-StringsMap([string]$Root, [string]$Dir) {
    $map = @{}
    $path = Join-Path $Root "$Dir/strings.xml"
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { return $null }
    # STRMOB-0200: a screen may keep its words in a strings_<area>.xml beside strings.xml; every file of the locale counts.
    $files = @($path) + @(Get-ChildItem -LiteralPath (Join-Path $Root $Dir) -Filter 'strings_*.xml' -File |
        Sort-Object Name | ForEach-Object FullName)
    foreach ($file in $files) {
        $text = Read-DocsText $file
        foreach ($m in [regex]::Matches($text, '<string\s+name="([^"]+)"[^>]*>(.*?)</string>', 'Singleline')) {
            $map[$m.Groups[1].Value] = $m.Groups[2].Value.Trim()
        }
    }
    return $map
}

try {
    $root = Resolve-DocsRoot -Given $RepoRoot -ScriptRoot $PSScriptRoot
    $conceptsPath = Join-Path $PSScriptRoot 'look-parity-concepts.json'
    if (-not (Test-Path -LiteralPath $conceptsPath -PathType Leaf)) { throw 'tools/docs/look-parity-concepts.json not found' }
    $concepts = Read-DocsText $conceptsPath | ConvertFrom-Json
    if ([string](Get-RecordField $concepts 'shape') -ne '1') { $findings.Add('BAD-CONCEPTS shape is not 1') }

    $phoneRoot = Join-Path $root ([string](Get-RecordField $concepts 'phoneRoot'))
    $wearRoot = Join-Path $root ([string](Get-RecordField $concepts 'wearRoot'))
    if (-not (Test-Path $phoneRoot) -or -not (Test-Path $wearRoot)) { throw 'a module res root named by the concepts file is missing' }

    $strings = @{}
    foreach ($side in @(@('phone', $phoneRoot), @('wear', $wearRoot))) {
        foreach ($dir in $locales) {
            $strings["$($side[0]):$dir"] = Read-StringsMap $side[1] $dir
        }
    }

    $seen = @{}
    $pairs = 0
    foreach ($row in @(Get-RecordField $concepts 'concepts')) {
        $id = [string](Get-RecordField $row 'id')
        $phoneKey = [string](Get-RecordField $row 'phone')
        $wearKey = [string](Get-RecordField $row 'wear')
        if ($id -notmatch '^[a-z0-9]+(-[a-z0-9]+)*$' -or -not $phoneKey -or -not $wearKey) {
            $findings.Add("BAD-CONCEPTS concept '$id' has a malformed id or a missing key"); continue
        }
        if ($seen.ContainsKey("$phoneKey->$wearKey")) { $findings.Add("BAD-CONCEPTS the pair $phoneKey -> $wearKey is declared twice"); continue }
        $seen["$phoneKey->$wearKey"] = $true
        $pairs++
        foreach ($dir in $locales) {
            $locale = $localeNames[$dir]
            $phoneValue = $strings["phone:$dir"][$phoneKey]
            $wearValue = $strings["wear:$dir"][$wearKey]
            if ($null -eq $phoneValue) { $findings.Add("LABEL-MISSING $id [$locale]: the phone key '$phoneKey' has no value in $dir"); continue }
            if ($null -eq $wearValue) { $findings.Add("LABEL-MISSING $id [$locale]: the wear key '$wearKey' has no value in $dir"); continue }
            if ($phoneValue -ne $wearValue) {
                $findings.Add("LABEL-MISMATCH $id [$locale]: phone '$phoneValue' vs wear '$wearValue'")
            }
        }
    }

    # The accepted-debt baseline: `<concept>|<locale or *>|<date>`, `#` lines and blank lines are
    # comments. A line covers every current finding of its concept (or of its concept and locale).
    if (-not (Test-Path -LiteralPath $baselinePath -PathType Leaf)) { throw 'tools/docs/look-parity-baseline.txt not found' }
    $baseline = @{}
    $number = 0
    foreach ($line in [System.IO.File]::ReadLines($baselinePath)) {
        $number++
        $trimmed = $line.Trim()
        if (-not $trimmed -or $trimmed.StartsWith('#')) { continue }
        $cells = @($trimmed.Split('|') | ForEach-Object { $_.Trim() })
        if ($cells.Count -ne 3 -or $cells[0] -notmatch '^[a-z0-9]+(-[a-z0-9]+)*$' -or ($cells[1] -ne '*' -and $cells[1] -notin $localeCodes) -or $cells[2] -notmatch '^\d{4}-\d{2}-\d{2}$') {
            $findings.Add("BAD-BASELINE line ${number}: '$trimmed' is not <concept>|<locale or *>|<yyyy-mm-dd>"); continue
        }
        $key = "$($cells[0])|$($cells[1])"
        if ($baseline.ContainsKey($key)) { $findings.Add("BAD-BASELINE line ${number}: '$($cells[0])|$($cells[1])' is accepted twice") }
        $baseline[$key] = $true
    }

    $covered = @{}
    $reported = [Collections.Generic.List[string]]::new()
    foreach ($finding in @($findings)) {
        if ($finding -match '^LABEL-(MISMATCH|MISSING) ([a-z0-9-]+) \[([a-z]+)\]') {
            $concept = $Matches[2]; $locale = $Matches[3]
            if ($baseline.ContainsKey("$concept|$locale")) { $covered["$concept|$locale"] = $true; continue }
            if ($baseline.ContainsKey("$concept|*")) { $covered["$concept|*"] = $true; continue }
        }
        $reported.Add($finding)
    }
    $findings = $reported
    foreach ($key in @($baseline.Keys)) {
        if (-not $covered.ContainsKey($key)) { $findings.Add("STALE-BASELINE $key covers no finding any more") }
    }

    # CHECK-BASELINE 0.12 item B.1, the port-drift gate's rule: the baseline never rises in the
    # working tree. Until the file is in HEAD the gate cannot verify this and says so (exit 2).
    if (-not $CommittedBaseline) {
        $headLines = @()
        $null = git -C $root rev-parse --verify HEAD 2>$null
        if ($LASTEXITCODE -eq 0) {
            $headText = git -C $root "show HEAD:$($baselinePath.Substring($root.Length + 1).Replace('\', '/'))" 2>$null
            if ($LASTEXITCODE -ne 0) { throw 'the baseline is not committed yet; measure with -CommittedBaseline naming the file, or commit' }
            $headLines = $headText
        }
        $headKeys = @{}
        foreach ($line in $headLines) {
            $trimmed = $line.Trim()
            if (-not $trimmed -or $trimmed.StartsWith('#')) { continue }
            $cells = @($trimmed.Split('|') | ForEach-Object { $_.Trim() })
            if ($cells.Count -eq 3) { $headKeys["$($cells[0])|$($cells[1])"] = $true }
        }
        foreach ($key in $baseline.Keys) {
            if (-not $headKeys.ContainsKey($key)) { $findings.Add("BASELINE-RISE $key is not in the committed baseline") }
        }
    }

    foreach ($finding in $findings) { Write-Host $finding }
    if ($findings.Count -gt 0) {
        Write-Host "assert-look-parity: FAIL ($($findings.Count) finding(s))"
        exit 1
    }
    Write-Host "assert-look-parity: PASS (concepts=$pairs baseline=$($baseline.Count))"
    exit 0
} catch {
    Write-Host $_.Exception.Message
    Write-Host "assert-look-parity: COULD NOT VERIFY ($($_.Exception.Message))"
    exit 2
}
