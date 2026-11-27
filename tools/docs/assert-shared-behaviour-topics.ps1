#requires -Version 7.0
<#
.SYNOPSIS
    Gate of S0080 (family-docs-behaviour-parity): the family topic table, its sibling citations and the registry's contract field.

.DESCRIPTION
    Holds docs/design/SHARED_BEHAVIOUR_DOCS.md honest: the ten topic rows complete and unchanged in shape,
    every sibling citation resolving on disk in the read-only sibling roots, every contract citation naming
    a contract id this repository holds a pointer to (and, for STREAM-BANK, a document of the catalog),
    every drift-watch citation a destination of a port-ledger row, and every `contract` value of the
    document registry naming a contract id that the topic table's Contract column also carries - the
    table is the per-page record the registry points to (DOC-INTERNAL-QUALITY 0.13 item X).

    Links of the table inside this repository are owned by assert-doc-links.ps1 and are not re-judged here.

    Findings, one per line, then the verdict line:
      MISSING-TOPIC        a topic id the table omits (T1..T10)
      EXTRA-TOPIC          a topic row outside T1..T10
      BAD-CONTRACT         a contract citation names no pointer file, no catalog document, or is malformed
      BAD-SIBLING          a sibling citation resolves to no file in its root, or a cell without `no page` and without citations
      BAD-DRIFT            a drift-watch citation is no file of this repository or no destination of the port ledger
      BAD-CONTRACT-VALUE   a registry `contract` value is malformed or names no pointer or no catalog document
      REGISTRY-TABLE-LINK  a registry `contract` value names a contract id the topic table's Contract column never carries

.PARAMETER RepoRoot
    Repository root. Default: two levels above this script's folder.

.PARAMETER CatalogRoot
    The shared contracts catalog, the operator's locator (like tools/contracts/check-sync.ps1).

.PARAMETER FmsRoot
    The FastMediaSorter Android repository, read-only.

.PARAMETER WindowsRoot
    The StreamsPlayer for Windows repository, read-only.

.NOTES
    Exit codes (CHECK-VERDICT): 0 passed; 1 at least one finding; 2 could not verify (a missing or unreadable
    input). The last line on stdout is the verdict line.
#>
[CmdletBinding()]
param(
    [string]$RepoRoot = '',
    [Parameter(Mandatory)][string]$CatalogRoot,
    [Parameter(Mandatory)][string]$FmsRoot,
    [Parameter(Mandatory)][string]$WindowsRoot
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '_docs-lib.ps1')

$findings = [Collections.Generic.List[string]]::new()
function Add-Finding([string]$Kind, [string]$Message) { $findings.Add("$Kind $Message") }

$topicPath = 'docs/design/SHARED_BEHAVIOUR_DOCS.md'
$topics = @('T1', 'T2', 'T3', 'T4', 'T5', 'T6', 'T7', 'T8', 'T9', 'T10')

try {
    $script:root = Resolve-DocsRoot -Given $RepoRoot -ScriptRoot $PSScriptRoot
    $tableFile = Join-Path $script:root $topicPath
    if (-not (Test-Path -LiteralPath $tableFile -PathType Leaf)) { throw "$topicPath does not exist" }
    $text = Read-DocsText $tableFile

    # The catalog: pointer ids of this repository, and the documents and section headings of the catalog.
    $pointers = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    foreach ($pointer in (Get-DiskMatches -Root $script:root -Pattern 'docs/contracts/*.md')) {
        $null = $pointers.Add([IO.Path]::GetFileNameWithoutExtension($pointer))
    }
    $catalogRoot = [IO.Path]::GetFullPath($CatalogRoot)
    if (-not (Test-Path -LiteralPath $catalogRoot -PathType Container)) { throw "catalog root not found: $CatalogRoot" }

    function Test-ContractToken([string]$Token, [string]$Where, [string]$Kind) {
        if ($Token -notmatch '^(?:(STREAM-BANK|LIVE-BROADCAST|USER-PLAYLIST|DEVICE-EXCHANGE)(?: (\d{1,2}))?)( \([^)]+\))?$') {
            Add-Finding $Kind "${Where}: '$Token' is not a contract id with an optional document number"
            return
        }
        $id = $Matches[1]
        if (-not $pointers.Contains($id)) { Add-Finding $Kind "${Where}: '$Token' names no pointer in docs/contracts/"; return }
        if ($id -eq 'STREAM-BANK') {
            $number = $Matches[2]
            if ($null -eq $number) { return }
            $docs = @(Get-ChildItem -LiteralPath (Join-Path $catalogRoot 'stream-catalog') -Filter ("{0:d2}_*.md" -f [int]$number) -File -ErrorAction SilentlyContinue)
            if ($docs.Count -eq 0) { Add-Finding $Kind "${Where}: '$Token' names no document of the catalog" }
            return
        }
        if (-not (Test-Path -LiteralPath (Join-Path $catalogRoot ($id.ToLowerInvariant() + '/README.md')) -PathType Leaf)) {
            Add-Finding $Kind "${Where}: '$Token' names no contract in the catalog"
        }
    }

    # The topic table: one row per topic, six columns, every citation resolving. The drift-watch column
    # cites port-ledger destinations, so the ledger is read first.
    $ledger = Read-DocsText (Join-Path $script:root 'docs/port-ledger.jsonl')
    $destinations = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    foreach ($row in ($ledger -split "`n")) {
        if (-not $row.Trim()) { continue }
        $dest = [string](Get-RecordField ($row | ConvertFrom-Json) 'destination')
        if ($dest) { $null = $destinations.Add($dest.Replace('\', '/')) }
    }
    $seen = @{}
    $tableContracts = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    $fmsCitations = 0; $winCitations = 0; $driftCitations = 0; $contractCitations = 0
    $inTable = $false
    foreach ($line in ($text.Split("`n"))) {
        if ($line -match '^## 1\. Topic table') { $inTable = $true; continue }
        if ($inTable -and $line -match '^## ') { break }
        if (-not $inTable) { continue }
        if ($line -notmatch '^\| ') { continue }
        if ($line -match '^\|[-\s|]+$') { continue }
        $cells = @($line -split '\|')
        if ($line -match '^\| Topic ') { # the header row
            if ($cells.Count -ne 8) {
                Add-Finding 'BAD-CONTRACT' "the topic table header: expected columns Topic, Contract, This product, FastMediaSorter, StreamsPlayer for Windows, Drift watch"
            } elseif ($cells[3] -notmatch 'This product' -or $cells[5] -notmatch 'StreamsPlayer for Windows' -or $cells[6] -notmatch 'Drift watch') {
                Add-Finding 'BAD-CONTRACT' "the topic table header: expected columns Topic, Contract, This product, FastMediaSorter, StreamsPlayer for Windows, Drift watch"
            }
            continue
        }
        if ($cells.Count -ne 8) { Add-Finding 'EXTRA-TOPIC' "a table row does not shape a topic row"; continue }
        $id = ([regex]::Match($cells[1], '^ ?(T\d{1,2})(?!\d)')).Groups[1].Value
        if ($topics -notcontains $id) { Add-Finding 'EXTRA-TOPIC' "row '$id' is outside T1..T10"; continue }
        if ($seen.ContainsKey($id)) { Add-Finding 'EXTRA-TOPIC' "row '$id' appears twice" }
        $seen[$id] = $true

        foreach ($m in [regex]::Matches($cells[2], '`([^`]+)`')) {
            $contractCitations++
            Test-ContractToken $m.Groups[1].Value.Trim() "${topicPath} $id contract" 'BAD-CONTRACT'
            if ($m.Groups[1].Value.Trim() -match '^(STREAM-BANK|LIVE-BROADCAST|USER-PLAYLIST|DEVICE-EXCHANGE)') {
                $null = $tableContracts.Add($Matches[1])
            }
        }
        $spans = @([regex]::Matches($cells[4], '`([^`]+)`') | ForEach-Object { $_.Groups[1].Value.Trim() })
        if ($spans.Count -gt 0 -and -not ($spans | Where-Object { $_ -like 'docs/*' })) {
            Add-Finding 'BAD-SIBLING' "${topicPath} $id FastMediaSorter: no citation and no 'no page'"
        }
        foreach ($span in ($spans | Where-Object { $_ -like 'docs/*' })) {
            $fmsCitations++
            if (-not (Test-Path -LiteralPath (Join-Path $FmsRoot ($span -replace '/', [IO.Path]::DirectorySeparatorChar)))) {
                Add-Finding 'BAD-SIBLING' "${topicPath} $id FastMediaSorter: '$span' resolves to no file"
            }
        }
        $spans = @([regex]::Matches($cells[5], '`([^`]+)`') | ForEach-Object { $_.Groups[1].Value.Trim() })
        if ($spans.Count -eq 0 -and $cells[5] -notmatch 'no page') {
            Add-Finding 'BAD-SIBLING' "${topicPath} $id Windows: no citation and no 'no page'"
        }
        foreach ($span in ($spans | Where-Object { $_ -like 'docs/*' })) {
            $winCitations++
            if (-not (Test-Path -LiteralPath (Join-Path $WindowsRoot ($span -replace '/', [IO.Path]::DirectorySeparatorChar)))) {
                Add-Finding 'BAD-SIBLING' "${topicPath} $id Windows: '$span' resolves to no file"
            }
        }
        foreach ($m in [regex]::Matches($cells[6], '`([^`]+)`')) {
            $span = $m.Groups[1].Value.Trim()
            $driftCitations++
            if (-not (Test-Path -LiteralPath (Join-Path $script:root ($span -replace '/', [IO.Path]::DirectorySeparatorChar)))) {
                Add-Finding 'BAD-DRIFT' "${topicPath} $id drift: '$span' is no file of this repository"
                continue
            }
            if (-not $destinations.Contains($span)) { Add-Finding 'BAD-DRIFT' "${topicPath} $id drift: '$span' is no destination of a port-ledger row" }
        }
    }
    foreach ($topic in $topics) {
        if (-not $seen.ContainsKey($topic)) { Add-Finding 'MISSING-TOPIC' "the topic table omits $topic" }
    }

    # The registry's contract values: shaped, resolving, and named in the topic table.
    $registryContractValues = 0
    foreach ($record in (Read-DocRegistry -Root $script:root)) {
        $field = Get-RecordField $record 'contract'
        if ($null -eq $field) { continue }
        $values = if ($field -is [array]) { @($field) } else { @([string]$field) }
        foreach ($value in $values) {
            $registryContractValues++
            $normalized = [string]$value
            Test-ContractToken $normalized ("registry $(Get-RecordField $record 'id') contract") 'BAD-CONTRACT-VALUE'
            if ($normalized -match '^(STREAM-BANK|LIVE-BROADCAST|USER-PLAYLIST|DEVICE-EXCHANGE)') {
                if (-not $tableContracts.Contains($Matches[1])) {
                    Add-Finding 'REGISTRY-TABLE-LINK' "registry $(Get-RecordField $record 'id'): '$normalized' names a contract id the topic table's Contract column never carries"
                }
            }
        }
    }

    foreach ($finding in $findings) { Write-Host $finding }
    if ($findings.Count -gt 0) {
        Write-Host "assert-shared-behaviour-topics: FAIL ($($findings.Count) finding(s))"
        exit 1
    }
    Write-Host "assert-shared-behaviour-topics: PASS (topics=$($seen.Count) contracts=$contractCitations fms=$fmsCitations win=$winCitations drift=$driftCitations registry=$registryContractValues)"
    exit 0
} catch {
    Write-Host $_.Exception.Message
    Write-Host "assert-shared-behaviour-topics: COULD NOT VERIFY ($($_.Exception.Message))"
    exit 2
}
