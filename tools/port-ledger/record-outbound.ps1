#requires -Version 7.0
<#
.SYNOPSIS
    Records a hand-off of an outbound candidate in docs/port-outbound.jsonl, or lists the rows not yet
    sent.

.DESCRIPTION
    The other direction of the port drift (S0078): a fix or an improvement made here first to a ported
    file - listed by check-outbound.ps1, classified by phase B - is offered to FastMediaSorter as a
    hand-off, never by editing that tree from here. This script writes one row per hand-off, identified
    by the destination and source pair: the destination's normalized hash the row is recorded against
    (destSha256, computed, not typed), the change in words (summary), its kind, the channel it travels
    by, the date it was sent on, the FastMediaSorter ticket id when one exists, the status and a note.

    Calling it again with the same pair updates that row: only the parameters passed are changed, the
    rest stand, and destSha256 is re-recorded as it is now. A status change to accepted or declined
    requires a note - the same rule as drift decisions, never silence. A behaviour change is
    catalog-first (handoff section 6a rule 3): the catalog is amended before it is implemented anywhere,
    and an outbound row never replaces that.

      record-outbound.ps1 -Source <fms path> -Destination <path here> -Summary ".." -Kind defect
          adds a proposed row (or updates the existing one)
      record-outbound.ps1 -Outbound [-Ledger <file>]
          lists the rows not yet sent; exit 1 while at least one is `proposed`

.PARAMETER Source
    Path of the FastMediaSorter file relative to its root, as in the port ledger row.
.PARAMETER Destination
    Path of the ported file relative to this repository's root, as in the port ledger row.
.PARAMETER Summary
    The change in words, at least a short sentence.
.PARAMETER Kind
    behaviour | defect | test | doc.
.PARAMETER Channel
    How the change reaches FastMediaSorter (the owner's choice, S0078 question D1 - for example the
    cross-project capture of the `sza` plugin, or notes to the owner in the ticket).
.PARAMETER Status
    proposed | sent | accepted | declined | carried; defaults to proposed on a new row.
.PARAMETER SentOn
    yyyy-MM-dd the row was sent on; defaults to -Date once the status is sent or carried.
.PARAMETER FmsRef
    The FastMediaSorter ticket id, when one exists (cited with its repository name, always).
.PARAMETER Note
    Mandatory with the accepted and declined statuses: how the other side answered.
.PARAMETER Date
    yyyy-MM-dd that defaults -SentOn; defaults to today.
.PARAMETER Outbound
    List the rows not yet sent instead of recording one.
.PARAMETER Ledger
    Hand-off record; defaults to docs/port-outbound.jsonl.
.PARAMETER DestinationRoot
    Root the destination path is relative to; defaults to this repository (the self-test points it
    elsewhere).
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $Source,
    [string] $Destination,
    [string] $Summary,
    [ValidateSet('behaviour', 'defect', 'test', 'doc')]
    [string] $Kind,
    [ValidateSet('proposed', 'sent', 'accepted', 'declined', 'carried')]
    [string] $Status,
    [string] $Channel,
    [string] $SentOn,
    [string] $FmsRef,
    [string] $Note,
    [string] $Date = (Get-Date -Format 'yyyy-MM-dd'),
    [switch] $Outbound,
    [string] $Ledger,
    [string] $DestinationRoot
)

. (Join-Path $PSScriptRoot '_ledger.ps1')
$ErrorActionPreference = 'Stop'
trap { Write-Host "record-outbound: $($_.Exception.Message)" -ForegroundColor Red; exit 2 }

$ledgerPath = Resolve-OutboundLedgerPath $Ledger

if ($Outbound) {
    $rows = Read-PortOutboundLedger $ledgerPath
    $pending = @($rows | Where-Object { $_['status'] -eq 'proposed' })
    if ($pending.Count -eq 0) {
        Write-Host "OK: no outbound row waiting to be sent ($($rows.Count) row(s) in $ledgerPath)."
        exit 0
    }
    Write-Host "Outbound rows not yet sent ($($pending.Count) of $($rows.Count) row(s) in $ledgerPath):"
    foreach ($row in $pending) {
        Write-Host ("  proposed     {0}  <-  {1}  ({2}, recorded {3})" -f $row['destination'], $row['source'], $row['kind'], $(if ($row.ContainsKey('sentOn')) { 'sent ' + $row['sentOn'] } else { 'never sent' }))
    }
    exit 1
}

foreach ($name in 'Source', 'Destination', 'Summary') {
    if ([string]::IsNullOrWhiteSpace((Get-Variable -Name $name).Value)) { throw "-$name is required to record a hand-off (or pass -Outbound to list those not yet sent)." }
}
foreach ($name in 'Date', 'SentOn') {
    $value = (Get-Variable -Name $name -ErrorAction SilentlyContinue).Value
    if ($value -and $value -notmatch '^\d{4}-\d{2}-\d{2}$') { throw "-$name '$value' is not yyyy-MM-dd." }
}

$sourcePath = ConvertTo-LedgerPath $Source 'Source'
$destinationPath = ConvertTo-LedgerPath $Destination 'Destination'
$destinationFile = Join-Path (Resolve-DestinationRoot $DestinationRoot) $destinationPath
if (-not (Test-Path -LiteralPath $destinationFile -PathType Leaf)) {
    throw "Destination file '$destinationPath' does not exist in this repository; nothing was handed off from a missing file."
}
if ($Summary.Trim().Length -lt 12) {
    throw 'The summary is the hand-off: write the change in words (at least a short sentence).'
}
if ($Status -in 'accepted', 'declined' -and [string]::IsNullOrWhiteSpace($Note)) {
    throw "A(n) $Status row is closed by a note, never silence: write how FastMediaSorter answered."
}

$rows = Read-PortOutboundLedger $ledgerPath
$row = $null
foreach ($candidate in $rows) {
    if ($candidate['source'] -eq $sourcePath -and $candidate['destination'] -eq $destinationPath) { $row = $candidate; break }
}
$isNew = $null -eq $row
if ($isNew) {
    if (-not $Kind) { throw 'A new row needs -Kind (behaviour, defect, test, doc).' }
    $row = [ordered]@{ destination = $destinationPath; source = $sourcePath }
    $rows.Add($row)
}

$row['destSha256'] = Get-NormalizedDestinationSha256 $destinationFile
$row['summary'] = $Summary.Trim()
if ($Kind) { $row['kind'] = $Kind }
$row['status'] = if ($Status) { $Status } elseif ($isNew) { 'proposed' } else { $row['status'] }
if ($Channel) { $row['channel'] = $Channel.Trim() }
if ($FmsRef) { $row['fmsRef'] = $FmsRef.Trim() }
if ($Note) { $row['note'] = $Note.Trim() }
if ($row['status'] -in 'sent', 'carried', 'accepted', 'declined') {
    $row['sentOn'] = if ($SentOn) { $SentOn } elseif (-not ($row.Keys -contains 'sentOn') -or [string]::IsNullOrWhiteSpace([string]$row['sentOn'])) { $Date } else { $row['sentOn'] }
}

Write-PortOutboundLedger $ledgerPath $rows
$action = if ($isNew) { 'recorded' } else { 'updated' }
Write-Host "record-outbound: $sourcePath -> $destinationPath $action as $($row['status']) ($($row['kind'])), destination hash $($row['destSha256'].Substring(0, 12))."
exit 0
