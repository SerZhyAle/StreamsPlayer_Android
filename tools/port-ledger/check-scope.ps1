# The scope check (S0081 work item B): every FastMediaSorter file under the donor scope of
# docs/port-scope.jsonl must be accounted for - a ledger row (ported), an excluded row (deliberately
# not ported, with a reason), or a gap row (a recorded gap with its ticket). Whatever is left is
# UNPORTED: a file the standing law covers but nothing says what became of it. The check reads
# FastMediaSorter and never writes to it.
#
# Usage:
#   pwsh -NoProfile -File tools/port-ledger/check-scope.ps1 [-Manifest <path>] [-SourceRoot <path>]
#        [-Ledger <path>] [-Json]
# Exit codes: 0 every scope file is accounted for; 1 at least one UNPORTED file; 2 the check could
# not run (no source root, a missing or malformed manifest, a malformed ledger, a scope root that no
# longer exists under the FastMediaSorter tree).

[CmdletBinding()]
param(
    [string] $Manifest,
    [string] $SourceRoot,
    [string] $Ledger,
    [switch] $Json
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '_ledger.ps1')

function Exit-CouldNotRun {
    param([Parameter(Mandatory)][string] $Why)
    if ($Json) { Write-Output (@{ verdict = 'COULD NOT VERIFY'; why = $Why } | ConvertTo-Json -Compress) }
    else { Write-Host "scope: COULD NOT VERIFY - $Why" }
    exit 2
}

try {
    $manifestPath = Resolve-LedgerPath ([string]::IsNullOrWhiteSpace($Manifest) ? $script:DefaultScopeManifest : $Manifest)
    $ledgerPath = Resolve-LedgerPath ([string]::IsNullOrWhiteSpace($Ledger) ? $script:DefaultLedger : $Ledger)
    $srcRoot = Resolve-SourceRoot $SourceRoot
} catch {
    Exit-CouldNotRun $_.Exception.Message
}

try { $scopeManifest = Read-PortScopeManifest $manifestPath }
catch { Exit-CouldNotRun $_.Exception.Message }
try { $ledgerRows = Read-PortLedger $ledgerPath }
catch { Exit-CouldNotRun $_.Exception.Message }

try { $walk = Get-ScopeFiles -SourceRoot $srcRoot -PrefixesRow $scopeManifest.Prefixes }
catch { Exit-CouldNotRun $_.Exception.Message }
if ($walk.MissingRoots.Count -gt 0) {
    Exit-CouldNotRun ("scope roots missing under the FastMediaSorter tree: " + ($walk.MissingRoots -join ', '))
}

$ledgerSources = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
foreach ($row in $ledgerRows) { [void]$ledgerSources.Add($row['source']) }
# A decision that names one exact file is looked up in a set; only the wildcard and prefix decisions
# are matched as regexes. The full regex walk over every decision for every file took 10 s once the
# decisions passed 800 rows (2026-11-14); the answer is the same, the cost is one lookup per file.
function New-DecisionIndex {
    param($Rows)
    $exact = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    $patterns = [System.Collections.Generic.List[regex]]::new()
    foreach ($row in $Rows) {
        $path = [string]$row['path']
        if ($path.Contains('*') -or $path.EndsWith('/')) { $patterns.Add((ConvertTo-ScopeRegex $path)) }
        else { [void]$exact.Add($path) }
    }
    return @{ Exact = $exact; Patterns = $patterns }
}

function Test-Decision {
    param([string] $Path, $Index)
    if ($Index.Exact.Contains($Path)) { return $true }
    foreach ($regex in $Index.Patterns) {
        if ($regex.IsMatch($Path)) { return $true }
    }
    return $false
}

$excludedIndex = New-DecisionIndex $scopeManifest.Excluded
$gapIndex = New-DecisionIndex $scopeManifest.Gaps

$ported = 0; $excluded = 0; $gaps = 0
$unported = [System.Collections.Generic.List[string]]::new()
$gapFiles = [System.Collections.Generic.List[string]]::new()
foreach ($rel in $walk.Files) {
    if ($ledgerSources.Contains($rel)) { $ported++; continue }
    if (Test-Decision $rel $excludedIndex) { $excluded++; continue }
    if (Test-Decision $rel $gapIndex) { $gaps++; $gapFiles.Add($rel); continue }
    $unported.Add($rel)
}

if ($Json) {
    Write-Output (@{
        verdict  = $(if ($unported.Count -eq 0) { 'PASS' } else { 'FAIL' })
        scopeFiles = $walk.Files.Count
        ported   = $ported
        excluded = $excluded
        gaps     = $gaps
        unported = $unported
    } | ConvertTo-Json -Compress -Depth 4)
    exit $(if ($unported.Count -eq 0) { 0 } else { 1 })
}

foreach ($rel in $unported) { Write-Host "UNPORTED $rel" }
Write-Host ("scope: {0} files in scope, {1} ported, {2} excluded, {3} gap, {4} UNPORTED" -f `
    $walk.Files.Count, $ported, $excluded, $gaps, $unported.Count)
exit $(if ($unported.Count -eq 0) { 0 } else { 1 })
