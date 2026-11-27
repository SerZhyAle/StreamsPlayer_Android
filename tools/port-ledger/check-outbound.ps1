#requires -Version 7.0
<#
.SYNOPSIS
    Lists every ported file that was edited here in this repository since its port or the last carry - the
    opposite direction of check-drift.ps1 (S0078).

.DESCRIPTION
    Handoff section 6a, mechanism 2, both directions: check-drift.ps1 watches FastMediaSorter's tree for
    changes that must be carried to this one; this script watches this repository's tree for a fix or an
    improvement made here to a ported file - an outbound candidate, something FastMediaSorter may be
    missing. A carry-back to FastMediaSorter is a hand-off recorded by record-outbound.ps1, never an edit
    of that tree from here.

    Each row judges the destination against destSha256, the normalized hash the ledger recorded (line
    endings to LF, the package com.sza.streamsplayer renamed back to com.sza.fastmediasorter - a CRLF
    change or the mechanical package rename is never an edit). A row is one of:
      in step   the destination still hashes to destSha256 - nothing was edited here since the port,
                the backfill or the last carry
      EDITED    the destination differs from destSha256 - edited here; an outbound candidate (or a carry
                of a FastMediaSorter change not yet followed by record-port.ps1 -Refresh)
      judged    the destination differs from destSha256, but the row carries an outboundJudgment written
                about exactly this destination version (judge-outbound.ps1, S0107): the edit was read and
                is not an outbound change (a product-specific resource, a local-shape carry). The row stays
                in the report; it is not a finding. The next edit made here makes it EDITED again.
      NO DEST   the destination file is missing from this repository - the ledger is wrong
      NO BASE   the row has no destSha256: recorded before phase A and not backfilled
                (backfill-outbound.ps1)

    An empty (or absent) ledger is in step by definition. A row with outboundBaseline dates its detection
    from that date; edits before it are invisible to the hash and are classified by phase B instead.

    Exit code: 0 nothing listed (judged rows are not listed); 1 at least one EDITED, NO DEST or NO BASE
    row; 2 the check could not run (malformed ledger, bad destination root).

.PARAMETER Json
    Print one JSON object with the counts and the listed rows instead of the text report; `judged` counts
    the judged rows and `judgedRows` names them with their note.
.EXAMPLE
    pwsh -NoProfile -File tools/port-ledger/check-outbound.ps1
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $Ledger,
    [string] $DestinationRoot,
    [switch] $Json
)

. (Join-Path $PSScriptRoot '_ledger.ps1')
$ErrorActionPreference = 'Stop'
trap { Write-Host "check-outbound: $($_.Exception.Message)" -ForegroundColor Red; exit 2 }

$ledgerPath = Resolve-LedgerPath $Ledger
$root = Resolve-DestinationRoot $DestinationRoot

$rows = Read-PortLedger $ledgerPath
$results = Get-OutboundResults -Rows $rows -DestinationRoot $root
$results = @($results)
$listable = @($results | Where-Object { $_.State -in 'EDITED', 'NO DEST', 'NO BASE' })
$judgedRows = @($results | Where-Object State -eq 'judged')

if ($Json) {
    [ordered]@{
        ledger     = $ledgerPath
        rows       = $results.Count
        inStep     = @($results | Where-Object State -eq 'in step').Count
        edited     = @($results | Where-Object State -eq 'EDITED').Count
        judged     = $judgedRows.Count
        listable   = @($listable | ForEach-Object {
            [ordered]@{ state = $_.State; destination = $_.Destination; source = $_.Source
                        since = $_.Since; recorded = $_.Recorded; current = $_.Current }
        })
        judgedRows = @($judgedRows | ForEach-Object {
            [ordered]@{ destination = $_.Destination; source = $_.Source; judgedOn = $_.JudgedOn; note = $_.Judgment }
        })
    } | ConvertTo-Json -Depth 5
    exit ($(if ($listable.Count) { 1 } else { 0 }))
}

Write-Host "Port ledger (outbound): $($results.Count) row(s) in $ledgerPath"
Write-Host "Destination root: $root"
foreach ($result in $listable) {
    Write-Host ("  {0,-12} {1}  <-  {2}  (recorded {3})" -f $result.State, $result.Destination, $result.Source, $result.Since) -ForegroundColor Yellow
}
foreach ($result in $judgedRows) {
    Write-Host ("  {0,-12} {1}  (not outbound, judged {2}: {3})" -f 'judged', $result.Destination, $result.JudgedOn, $result.Judgment) -ForegroundColor DarkGray
}
$inStep = @($results | Where-Object State -eq 'in step').Count
$judgedText = if ($judgedRows.Count) { ", $($judgedRows.Count) judged not outbound" } else { '' }
if ($listable.Count -eq 0) {
    Write-Host "OK: no destination edited here ($inStep in step$judgedText)."
    exit 0
}
$edited = @($results | Where-Object State -eq 'EDITED').Count
Write-Host "EDITED HERE: $($edited) edit(s) and $(($listable.Count - $edited)) unreadable row(s) of $($results.Count) row(s)$judgedText; assess each as an outbound candidate (record-outbound.ps1), judge it not outbound (judge-outbound.ps1) or carry first and -Refresh it." -ForegroundColor Yellow
exit 1
