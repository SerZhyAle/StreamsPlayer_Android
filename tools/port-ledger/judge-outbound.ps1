#requires -Version 7.0
<#
.SYNOPSIS
    Writes, next to its ledger row, the judgment that an edit made here to a ported file is NOT an outbound
    change (S0107) - the counterpart of decide-drift.ps1 for the other direction.

.DESCRIPTION
    check-outbound.ps1 lists every ported file edited here since its port or carry. Some of those edits are
    never meant for FastMediaSorter: a product-specific resource (strings, manifest, attrs, dimens) that
    always differs from the donor's, or a carry made in a local shape. Such an edit is read once and judged,
    and the judgment is written here instead of being silenced: the only other ways to quiet the row are
    record-port.ps1 -Refresh, which states a carry that did not happen (it also re-records sourceSha256 and
    drops a drift decision), and a docs/port-outbound.jsonl row, which says the opposite.

    The judgment is pinned to the destination version it was made about (the normalized destSha256 as the
    file is now), exactly as a drift decision is pinned to a source version: the row is reported as `judged`
    - visible, not a finding - while the destination still hashes to that value, and the next edit made here
    is EDITED again until it is judged too (call this script again; it replaces the judgment). A carry
    (record-port.ps1 -Refresh) drops the judgment together with the old baseline.

    The note is mandatory and is the reason, in words ("the product's own EN strings replace the donor
    file", "the S0077 carry in a local shape", not "n/a"). Refused: a row with no recorded destSha256
    (run backfill-outbound.ps1 first), a destination that is missing, a destination that was not edited
    since its baseline (there is nothing to judge), and a destination that has a hand-off row in
    docs/port-outbound.jsonl other than a declined one (that row says the opposite; settle it first).
    The row is identified by its destination, which is unique in the ledger.

.PARAMETER Destination
    Path of the ported file relative to this repository's root, as in the ledger row.
.PARAMETER Source
    Path of the FastMediaSorter file, when you want it checked against the row.
.PARAMETER Note
    Why the edit is not an outbound change.
.PARAMETER Date
    yyyy-MM-dd to record; defaults to today.
.PARAMETER Ledger
    Port ledger; defaults to docs/port-ledger.jsonl.
.PARAMETER DestinationRoot
    Root the destination path is relative to; defaults to this repository (the self-test points it elsewhere).
.PARAMETER OutboundLedger
    Hand-off record the conflict check reads; defaults to docs/port-outbound.jsonl.
.EXAMPLE
    pwsh -NoProfile -File tools/port-ledger/judge-outbound.ps1 -Destination phone/src/main/res/values/dimens.xml -Note "Own design tokens replace the donor's dimens."
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [Parameter(Mandatory)][string] $Destination,
    [string] $Source,
    [Parameter(Mandatory)][string] $Note,
    [string] $Date = (Get-Date -Format 'yyyy-MM-dd'),
    [string] $Ledger,
    [string] $DestinationRoot,
    [string] $OutboundLedger
)

. (Join-Path $PSScriptRoot '_ledger.ps1')
$ErrorActionPreference = 'Stop'
trap { Write-Host "judge-outbound: $($_.Exception.Message)" -ForegroundColor Red; exit 2 }

if ($Date -notmatch '^\d{4}-\d{2}-\d{2}$') { throw "-Date '$Date' is not yyyy-MM-dd." }
if ([string]::IsNullOrWhiteSpace($Note) -or $Note.Trim().Length -lt 12) {
    throw 'The note is the judgment: write the reason in words (at least a short sentence).'
}
$ledgerPath = Resolve-LedgerPath $Ledger
$root = Resolve-DestinationRoot $DestinationRoot
$destinationPath = ConvertTo-LedgerPath $Destination 'Destination'
$sourcePath = if ($Source) { ConvertTo-LedgerPath $Source 'Source' } else { $null }

$rows = Read-PortLedger $ledgerPath
$found = @($rows | Where-Object { $_['destination'] -eq $destinationPath })
if ($found.Count -eq 0) { throw "No ledger row for $destinationPath." }
$row = $found[0]
if ($sourcePath -and $row['source'] -ne $sourcePath) {
    throw "The ledger ports $($row['source']) to $destinationPath, not $sourcePath."
}

$destinationFile = Join-Path $root $destinationPath
if (-not (Test-Path -LiteralPath $destinationFile -PathType Leaf)) {
    throw "Destination file '$destinationPath' does not exist in this repository; there is no edit to judge."
}
if (-not $row.ContainsKey('destSha256')) {
    throw "$destinationPath has no recorded destSha256 (NO BASE): run backfill-outbound.ps1 first, an edit cannot be judged without a baseline."
}
$current = Get-NormalizedDestinationSha256 $destinationFile
if ($current -eq $row['destSha256']) {
    throw "$destinationPath has not been edited here since its port, backfill or carry; there is nothing to judge."
}

$handoffs = Read-PortOutboundLedger (Resolve-OutboundLedgerPath $OutboundLedger)
foreach ($handoff in $handoffs) {
    if ($handoff['destination'] -eq $destinationPath -and $handoff['status'] -ne 'declined') {
        throw "$destinationPath has a hand-off row in the outbound record (status $($handoff['status'])): judging it not outbound would say the opposite. Settle that row first."
    }
}

$replaced = $row.ContainsKey('outboundJudgment')
$row['outboundJudgment'] = [ordered]@{ destSha256 = $current; note = $Note.Trim(); judgedOn = $Date }
Write-PortLedger $ledgerPath $rows
$verb = if ($replaced) { 're-judged' } else { 'judged' }
Write-Host "judge-outbound: $destinationPath $verb not outbound at $($current.Substring(0, 12)): $($Note.Trim())"
exit 0
