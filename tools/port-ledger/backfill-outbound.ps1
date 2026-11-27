#requires -Version 7.0
<#
.SYNOPSIS
    The one-time backfill of the outbound baseline (S0078): records destSha256 for every ledger row that
    has none yet.

.DESCRIPTION
    The ledger gained destSha256 after the ports it already held (S0078 phase A). This pass gives every
    destination its normalized hash (line endings to LF, the package com.sza.streamsplayer renamed back
    to com.sza.fastmediasorter) plus `outboundBaseline: <date>` - the date from which an edit of that
    destination is detectable by check-outbound.ps1. Edits made before it are not visible to the hash;
    the one-time classification of phase B compares contents instead and covers them.

    A row that already carries destSha256 (recorded at a port or a carry after S0078) is left alone, so
    the pass is idempotent: run it twice, the ledger does not change, and a hash can never be silently
    moved to absorb an edit that happened in between. A row whose destination is missing is reported,
    not recorded - there is nothing to hash; it stays `NO DEST` in both directions' checks.

    Rows ported from now on get destSha256 from record-port.ps1 and never need this pass; new ports made
    after the backfill carry no outboundBaseline because their hash dates from the port itself.

.PARAMETER Date
    yyyy-MM-dd recorded as outboundBaseline; defaults to today.
.PARAMETER Ledger
    Ledger file; defaults to docs/port-ledger.jsonl.
.PARAMETER DestinationRoot
    Root the destination paths are relative to; defaults to this repository (the self-test points it
    elsewhere).
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $Date = (Get-Date -Format 'yyyy-MM-dd'),
    [string] $Ledger,
    [string] $DestinationRoot
)

. (Join-Path $PSScriptRoot '_ledger.ps1')
$ErrorActionPreference = 'Stop'
trap { Write-Host "backfill-outbound: $($_.Exception.Message)" -ForegroundColor Red; exit 2 }

if ($Date -notmatch '^\d{4}-\d{2}-\d{2}$') { throw "-Date '$Date' is not yyyy-MM-dd." }
$ledgerPath = Resolve-LedgerPath $Ledger
$root = Resolve-DestinationRoot $DestinationRoot

$rows = Read-PortLedger $ledgerPath
$recorded = [System.Collections.Generic.List[string]]::new()
$already = [System.Collections.Generic.List[string]]::new()
$missing = [System.Collections.Generic.List[string]]::new()

foreach ($row in $rows) {
    $destinationFile = Join-Path $root $row['destination']
    if ($row.ContainsKey('destSha256')) { $already.Add($row['destination']); continue }
    if (-not (Test-Path -LiteralPath $destinationFile -PathType Leaf)) { $missing.Add($row['destination']); continue }
    $row['destSha256'] = Get-NormalizedDestinationSha256 $destinationFile
    $row['outboundBaseline'] = $Date
    $recorded.Add($row['destination'])
}

if ($recorded.Count -gt 0) { Write-PortLedger $ledgerPath $rows }

Write-Host "Backfill of the outbound baseline: $($rows.Count) row(s) in $ledgerPath"
Write-Host "  recorded now: $($recorded.Count); already carried destSha256: $($already.Count); no destination: $($missing.Count)"
if ($missing.Count -gt 0) {
    Write-Host '  no destination (not recorded, reported by both directions as NO DEST):' -ForegroundColor Yellow
    foreach ($destination in $missing) { Write-Host "    $destination" -ForegroundColor Yellow }
}
Write-Host "outbound baseline: edits made here to a recorded destination from $Date on are listed by check-outbound.ps1; earlier edits are classified by phase B."
exit 0
