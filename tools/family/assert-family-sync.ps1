#requires -Version 7.0
<#
.SYNOPSIS
    The family end-state acceptance (S0083): the owner's ordered state of 2026-11-13 as six predicates, run one after
    the other and answered once.

.DESCRIPTION
    The owner ordered that this app has all the functionality of its sub-program of FastMediaSorter, stands alone, looks
    like its siblings, develops together with them, overlaps them in documentation and belongs to one family bound by
    canon and contracts. Each clause is a predicate with a measured command (PLAN/S0083, section 1):

      E1  nothing of the donor's scope or features is missing   check-scope, check-features
      E2  standalone: no coupling to the donor product          tools/family/check-standalone.ps1
      E3  the apps look alike                                   assert-look-parity, assert-termbase
      E4  developed together, nothing uncarried either way      assert-port-drift -Release, check-outbound,
                                                                record-outbound -Outbound, assert-port-drift -CaptureCheck (S0092)
      E5  documentation overlaps and its gates hold             assert-shared-behaviour-topics, assert-docs, assert-help-map
      E6  one family, bound by canon and contracts              check-sync, the canon's check-compliance

    Every step runs whatever an earlier one found (CHECK-VERDICT rule 9), its own last stdout line is quoted before
    the aggregate's (rule 14), and one table says, per step, the verdict, the command and its exit code.

    Mapping of a child's exit code to a step verdict (CHECK-VERDICT rule 15, written down on purpose):
      0  PASS - except that a PASS whose last line says `NOT CHECKED` is NOT CHECKED: a gate that names part of its
         scope as unchecked has not proven the predicate, and never counts as a pass
      1  FAIL
      2  COULD NOT VERIFY
      3  PASS WITH ADVISORIES (the child ran and found something it could not attribute)
      4  COULD NOT VERIFY (the reserved non-verdict; an aggregator converts it to 2)
      anything else  FAIL
    A step whose tool does not exist, or whose owner ticket has not built it yet, is NOT CHECKED. It rolls up as
    COULD NOT VERIFY: never a pass, and not a defect found either.

    Aggregate word (rule 14): any FAIL makes FAIL; else any NOT CHECKED, COULD NOT VERIFY or NOT RUN makes COULD NOT
    VERIFY; else any advisory makes PASS WITH ADVISORIES; else PASS. A compliance warning of the canon check is an
    advisory, named by rule id.

    Not in the command, by design: the outward half of E6 (the family landing S0045 and the hub row S0048 answering from
    outside) and the device items of the handoff section 9. The run prints their ticket status as a note and says they
    are not measured here. The carrier tickets S0073-S0082 are printed the same way; the ticket closes only when they
    are closed, which the aggregate does not decide.

    Cost. The steps are fast commands of CLAUDE.md section 5a, each measured; the sum is not, because E5 holds
    tools/docs/assert-docs.ps1, which is release class. The aggregate is therefore a release-class command: run it at
    the release (the sweep does, as a report) and between releases only with -Only for the predicates whose steps sum
    to 5 s or less.

    Exit codes (CHECK-VERDICT): 0 PASS or PASS WITH ADVISORIES; 1 at least one FAIL; 2 COULD NOT VERIFY (a step that
    could not run, a predicate not selected with -Only, a bad argument). The last line on stdout is the verdict line.

.PARAMETER RepoRoot
    Repository root; default two levels above this script's folder.
.PARAMETER Only
    Predicate ids to run (E1..E6). The others print NOT RUN and the aggregate can then be FAIL or COULD NOT VERIFY, never
    PASS: a narrower set than the family is not the family (CHECK-VERDICT rule 10).
.PARAMETER CatalogRoot
    The shared contracts catalog, for check-sync and the topic gate; default P:\Contracts.
.PARAMETER FmsRoot
    The FastMediaSorter Android repository, read-only, for the topic gate; default P:\ANDROID\FastMediaSorter_mob_v2.
.PARAMETER WindowsRoot
    The StreamsPlayer for Windows repository, read-only, for the topic gate; default P:\WINDOWS\Streams_Player.
.PARAMETER CanonRoot
    The installed `sza` plugin root (the folder that holds tools/check-compliance.ps1); default the newest installed
    version, found the way tools/harness.ps1 finds the harness.
.PARAMETER Manifest
    A JSON file {"predicates":[{id,title,steps:[{name,script,args,pending,advisoryRule}]}]} replacing the built-in
    table; the self-test uses it on a throw-away tree. Script paths are relative to -RepoRoot; the tokens {repo},
    {canon}, {catalog}, {fms} and {windows} are expanded in scripts and arguments.

.EXAMPLE
    pwsh -NoProfile -File tools/family/assert-family-sync.ps1 -Only E2
#>
[CmdletBinding()]
param(
    [string]$RepoRoot = '',
    [string[]]$Only = @(),
    [string]$CatalogRoot = 'P:\Contracts',
    [string]$FmsRoot = 'P:\ANDROID\FastMediaSorter_mob_v2',
    [string]$WindowsRoot = 'P:\WINDOWS\Streams_Player',
    [string]$CanonRoot = '',
    [string]$Manifest = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Exit-Verdict([int]$Code, [string]$Line) {
    Write-Host $Line
    exit $Code
}

$rank = @{ 'PASS' = 0; 'PASS WITH ADVISORIES' = 1; 'COULD NOT VERIFY' = 2; 'NOT RUN' = 2; 'NOT CHECKED' = 3; 'FAIL' = 4 }

function Find-CanonRoot([string]$Given) {
    # The sza plugin root: the folder with tools/check-compliance.ps1. Same lookup order as tools/harness.ps1.
    if ($Given) { return $Given }
    $marker = 'tools/check-compliance.ps1'
    if ($env:SZA_HARNESS_ROOT) {
        $fromHarness = [IO.Path]::GetFullPath((Join-Path $env:SZA_HARNESS_ROOT '../..'))
        if (Test-Path -LiteralPath (Join-Path $fromHarness $marker)) { return $fromHarness }
    }
    $userHome = if ($env:USERPROFILE) { $env:USERPROFILE } elseif ($env:HOME) { $env:HOME } else { $null }
    if (-not $userHome) { return '' }
    $cache = Join-Path $userHome '.claude/plugins/cache/sza-unified-rules/sza'
    if (-not (Test-Path -LiteralPath $cache)) { return '' }
    $versions = foreach ($dir in Get-ChildItem -LiteralPath $cache -Directory -ErrorAction SilentlyContinue) {
        $parsed = $null
        [void][version]::TryParse($dir.Name, [ref]$parsed)
        [pscustomobject]@{ Path = $dir.FullName; Version = $parsed }
    }
    $ordered = @($versions | Sort-Object @{ Expression = { $null -ne $_.Version }; Descending = $true }, @{ Expression = { $_.Version }; Descending = $true })
    foreach ($candidate in $ordered) {
        if (Test-Path -LiteralPath (Join-Path $candidate.Path $marker)) { return $candidate.Path }
    }
    return ''
}

function Get-BuiltInPredicates {
    return @(
        @{ id = 'E1'; title = 'every donor file and feature is here, built or decided (S0081)'; steps = @(
                @{ name = 'check-scope'; script = 'tools/port-ledger/check-scope.ps1' }
                @{ name = 'check-features'; script = 'tools/port-ledger/check-features.ps1' }) }
        @{ id = 'E2'; title = 'standalone: no coupling to the donor product'; steps = @(
                @{ name = 'check-standalone'; script = 'tools/family/check-standalone.ps1' }) }
        @{ id = 'E3'; title = 'the apps look alike (S0079)'; steps = @(
                @{ name = 'assert-look-parity'; script = 'tools/docs/assert-look-parity.ps1' }
                @{ name = 'assert-termbase'; script = 'tools/docs/assert-termbase.ps1' }) }
        @{ id = 'E4'; title = 'developed together: nothing uncarried either way (S0073, S0078)'; steps = @(
                @{ name = 'assert-port-drift -Release'; script = 'tools/port-ledger/assert-port-drift.ps1'; args = @('-Release') }
                @{ name = 'check-outbound'; script = 'tools/port-ledger/check-outbound.ps1' }
                @{ name = 'record-outbound -Outbound'; script = 'tools/port-ledger/record-outbound.ps1'; args = @('-Outbound') }
                @{ name = 'drift-ticket capture'; script = 'tools/port-ledger/assert-port-drift.ps1'; args = @('-CaptureCheck') }) }
        @{ id = 'E5'; title = 'the documentation overlaps and its gates hold (S0080, S0051)'; steps = @(
                @{ name = 'assert-shared-behaviour-topics'; script = 'tools/docs/assert-shared-behaviour-topics.ps1'; args = @('-CatalogRoot', '{catalog}', '-FmsRoot', '{fms}', '-WindowsRoot', '{windows}') }
                @{ name = 'assert-docs'; script = 'tools/docs/assert-docs.ps1' }
                @{ name = 'assert-help-map'; script = 'tools/help/assert-help-map.ps1' }) }
        @{ id = 'E6'; title = 'one family, bound by canon and contracts (S0082)'; steps = @(
                @{ name = 'check-sync'; script = 'tools/contracts/check-sync.ps1'; args = @('-CatalogRoot', '{catalog}') }
                @{ name = 'check-compliance'; script = '{canon}/tools/check-compliance.ps1'; args = @('-RepoRoot', '{repo}'); advisoryRule = '^WARN (SZA-[A-Z0-9]+)' }) }
    )
}

function Get-Field($Object, [string]$Name) {
    if ($null -eq $Object) { return $null }
    if ($Object -is [Collections.IDictionary]) { if ($Object.Contains($Name)) { return $Object[$Name] } else { return $null } }
    $property = $Object.PSObject.Properties[$Name]
    if ($null -eq $property) { return $null }
    return $property.Value
}

function Expand-Tokens([string]$Text, [hashtable]$Tokens) {
    $result = $Text
    foreach ($key in $Tokens.Keys) { $result = $result.Replace("{$key}", [string]$Tokens[$key]) }
    return $result
}

function Invoke-Step($Step, [string]$Root, [hashtable]$Tokens) {
    $name = [string](Get-Field $Step 'name')
    $pending = Get-Field $Step 'pending'
    $scriptText = Get-Field $Step 'script'
    $argsRaw = Get-Field $Step 'args'
    # An array assigned from an if-expression unrolls to a string when it has one element, and a splatted string
    # is split into characters: assign the array directly.
    [string[]]$argList = @()
    if ($null -ne $argsRaw) { $argList = @($argsRaw | ForEach-Object { Expand-Tokens ([string]$_) $Tokens }) }
    $row = [ordered]@{ Name = $name; Verdict = 'NOT CHECKED'; Exit = $null; Seconds = 0.0; Command = ''; Quote = ''; Advisories = @() }

    if ($pending) {
        $row.Command = "(pending: $pending)"
        $row.Quote = "not built yet - $pending"
        return [pscustomobject]$row
    }
    $scriptPath = if ($scriptText) { Expand-Tokens ([string]$scriptText) $Tokens } else { '' }
    if (-not $scriptPath -or $scriptPath.StartsWith('/')) {
        $row.Command = "(tool not located: $scriptText)"
        $row.Quote = "tool not located - $scriptText"
        return [pscustomobject]$row
    }
    $full = if ([IO.Path]::IsPathRooted($scriptPath)) { $scriptPath } else { Join-Path $Root $scriptPath }
    $row.Command = (@([string]$scriptText) + $argList) -join ' '
    if (-not (Test-Path -LiteralPath $full -PathType Leaf)) {
        $row.Quote = "tool missing - $scriptPath"
        return [pscustomobject]$row
    }

    $lines = @()
    $code = 2
    $clock = [Diagnostics.Stopwatch]::StartNew()
    try {
        $lines = @(& pwsh -NoProfile -File $full @argList 2>&1 | ForEach-Object { "$_" })
        $code = $LASTEXITCODE
    } catch {
        $row.Verdict = 'COULD NOT VERIFY'
        $row.Quote = "could not start: $($_.Exception.Message)"
        $row.Seconds = $clock.Elapsed.TotalSeconds
        return [pscustomobject]$row
    }
    $clock.Stop()
    $row.Seconds = $clock.Elapsed.TotalSeconds
    $row.Exit = $code
    $last = @($lines | Where-Object { $_.Trim() } | Select-Object -Last 1)
    $row.Quote = if ($last.Count -gt 0) { $last[0].Trim() } else { '(no output)' }

    switch ($code) {
        0 { $row.Verdict = if ($row.Quote -match 'NOT CHECKED') { 'NOT CHECKED' } else { 'PASS' } }
        1 { $row.Verdict = 'FAIL' }
        2 { $row.Verdict = 'COULD NOT VERIFY' }
        3 { $row.Verdict = 'PASS WITH ADVISORIES'; $row.Advisories = @($row.Quote) }
        4 { $row.Verdict = 'COULD NOT VERIFY' }
        default { $row.Verdict = 'FAIL' }
    }
    $rule = Get-Field $Step 'advisoryRule'
    if ($code -eq 0 -and $rule) {
        $names = @($lines | ForEach-Object { if ($_ -match $rule) { $Matches[1] } })
        if ($names.Count -gt 0) {
            $row.Verdict = 'PASS WITH ADVISORIES'
            $row.Advisories = @($names | Group-Object | Sort-Object Name | ForEach-Object { "$($_.Name) x$($_.Count)" })
        }
    }
    return [pscustomobject]$row
}

function Get-JournalStatuses([string]$Root, [string[]]$Ids) {
    # The latest record per id of the ticket journal, read only: written through the harness, never here.
    $path = Join-Path $Root 'PLAN/spec-catalog.jsonl'
    $found = @{}
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { return $found }
    foreach ($line in [IO.File]::ReadAllLines($path)) {
        if (-not $line.Trim()) { continue }
        try { $record = $line | ConvertFrom-Json } catch { continue }
        $id = [string](Get-Field $record 'id')
        if ($Ids -contains $id) { $found[$id] = [string](Get-Field $record 'status') }
    }
    return $found
}

try {
    $root = if ($RepoRoot) { $RepoRoot } else { Join-Path $PSScriptRoot '../..' }
    $root = [IO.Path]::GetFullPath($root).TrimEnd('\', '/')
    $canon = Find-CanonRoot $CanonRoot
    $tokens = @{ repo = $root; canon = $canon; catalog = $CatalogRoot; fms = $FmsRoot; windows = $WindowsRoot }

    $usingManifest = [bool]$Manifest
    if ($usingManifest) {
        if (-not (Test-Path -LiteralPath $Manifest -PathType Leaf)) {
            Exit-Verdict 2 "assert-family-sync: COULD NOT VERIFY (manifest not found: $Manifest)"
        }
        $predicates = @((Get-Content -LiteralPath $Manifest -Raw | ConvertFrom-Json).predicates)
    } else {
        $predicates = Get-BuiltInPredicates
    }
    $ids = @($predicates | ForEach-Object { [string](Get-Field $_ 'id') })
    $selected = @($Only | ForEach-Object { $_ -split ',' } | ForEach-Object { $_.Trim() } | Where-Object { $_ })
    $unknown = @($selected | Where-Object { $ids -notcontains $_ })
    if ($unknown.Count -gt 0) {
        Exit-Verdict 2 "assert-family-sync: COULD NOT VERIFY (unknown predicate id: $($unknown -join ', '); known: $($ids -join ', '))"
    }

    $total = [Diagnostics.Stopwatch]::StartNew()
    Write-Host "assert-family-sync: the family end state (S0083), $($ids.Count) predicate(s) in $root"
    if ($selected.Count -gt 0) { Write-Host "assert-family-sync: -Only $($selected -join ', '); the others are NOT RUN and the answer can never be PASS" }

    $results = [Collections.Generic.List[object]]::new()
    $stepRows = [Collections.Generic.List[object]]::new()
    foreach ($predicate in $predicates) {
        $id = [string](Get-Field $predicate 'id')
        $title = [string](Get-Field $predicate 'title')
        if ($selected.Count -gt 0 -and $selected -notcontains $id) {
            $results.Add([pscustomobject]@{ Id = $id; Title = $title; Verdict = 'NOT RUN' })
            continue
        }
        $worst = 'PASS'
        foreach ($step in @(Get-Field $predicate 'steps')) {
            $row = Invoke-Step $step $root $tokens
            $stepRows.Add([pscustomobject]@{ Id = $id; Row = $row })
            if ($rank[$row.Verdict] -gt $rank[$worst]) { $worst = $row.Verdict }
        }
        $results.Add([pscustomobject]@{ Id = $id; Title = $title; Verdict = $worst })
    }
    $total.Stop()

    Write-Host ''
    Write-Host ('{0,-4} {1,-32} {2,-21} {3,4} {4,7}  {5}' -f 'Pred', 'Step', 'Verdict', 'Exit', 'Time', 'Command')
    foreach ($entry in $stepRows) {
        $row = $entry.Row
        $exitText = if ($null -eq $row.Exit) { '-' } else { [string]$row.Exit }
        Write-Host ('{0,-4} {1,-32} {2,-21} {3,4} {4,5:N2} s  {5}' -f $entry.Id, $row.Name, $row.Verdict, $exitText, $row.Seconds, $row.Command)
        Write-Host "       > $($row.Quote)"
    }

    Write-Host ''
    Write-Host ('{0,-4} {1,-21} {2}' -f 'Pred', 'Verdict', 'Predicate')
    foreach ($result in $results) { Write-Host ('{0,-4} {1,-21} {2}' -f $result.Id, $result.Verdict, $result.Title) }

    $advisoryLines = @($stepRows | Where-Object { @($_.Row.Advisories).Count -gt 0 } |
            ForEach-Object { "advisory $($_.Id) $($_.Row.Name): $(@($_.Row.Advisories) -join ', ')" })
    if ($advisoryLines.Count -gt 0) { Write-Host ''; $advisoryLines | ForEach-Object { Write-Host $_ } }

    if (-not $usingManifest) {
        $carrierIds = @(73..82 | ForEach-Object { 'S{0:D4}' -f $_ })
        $outwardIds = @('S0045', 'S0048')
        $statuses = Get-JournalStatuses $root ($carrierIds + $outwardIds)
        $open = @($carrierIds | Where-Object { $statuses[$_] -notin @('Verified', 'Archived') } |
                ForEach-Object { "$_ $(if ($statuses.ContainsKey($_)) { $statuses[$_] } else { 'not in the journal' })" })
        Write-Host ''
        Write-Host "note: carrier tickets S0073-S0082: $($carrierIds.Count - $open.Count) of $($carrierIds.Count) closed; open: $($open -join ', ')"
        $outward = @($outwardIds | ForEach-Object { "$_ $(if ($statuses.ContainsKey($_)) { $statuses[$_] } else { 'not in the journal' })" })
        Write-Host "note: outward half of E6, not measured here: $($outward -join ', ') (the landing, the hub row and the cross-links answering from outside); device items of handoff section 9 are not measured here either"
    }
    $class = if ($total.Elapsed.TotalSeconds -gt 5) { ' - release class above 5 s, CLAUDE.md section 5a' } else { '' }
    Write-Host ('note: elapsed {0:N1} s{1}' -f $total.Elapsed.TotalSeconds, $class)

    $failed = @($results | Where-Object { $_.Verdict -eq 'FAIL' } | ForEach-Object { $_.Id })
    $unverified = @($results | Where-Object { $_.Verdict -in @('NOT CHECKED', 'COULD NOT VERIFY', 'NOT RUN') } | ForEach-Object { $_.Id })
    $advised = @($results | Where-Object { $_.Verdict -eq 'PASS WITH ADVISORIES' } | ForEach-Object { $_.Id })
    if ($failed.Count -gt 0) { Exit-Verdict 1 "assert-family-sync: FAIL ($($failed.Count): $($failed -join ', '))" }
    if ($unverified.Count -gt 0) { Exit-Verdict 2 "assert-family-sync: COULD NOT VERIFY ($($unverified.Count): $($unverified -join ', '))" }
    if ($advised.Count -gt 0) { Exit-Verdict 0 "assert-family-sync: PASS WITH ADVISORIES ($($advised.Count): $($advised -join ', '))" }
    Exit-Verdict 0 "assert-family-sync: PASS ($($results.Count) predicates)"
} catch {
    # A verdict line is owed on every path, the failure path included (CHECK-VERDICT rule 11).
    Exit-Verdict 2 "assert-family-sync: COULD NOT VERIFY (internal error: $($_.Exception.Message))"
}
