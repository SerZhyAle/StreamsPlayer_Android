#requires -Version 7.0
<#
.SYNOPSIS
    The port drift gate (S0073): a FastMediaSorter change that is not carried and not accepted is a failure the day
    it appears, not a surprise at the release.

.DESCRIPTION
    Runs the comparison of check-drift.ps1 (the one Get-DriftResults of _ledger.ps1) and judges it against an
    accepted-debt baseline, tools/port-ledger/port-drift-baseline.txt, a set baseline that only falls
    (CHECK-BASELINE 3). The last line on stdout is the verdict line (CHECK-VERDICT 2).

    Default mode. An uncarried row is a ledger row in state DRIFT, SOURCE GONE or NO DEST (check-drift.ps1). Findings:
      NEW-DRIFT       - an uncarried row that no baseline line covers: FastMediaSorter changed the file after the
                        baseline was taken (or after the line's hash), and nobody carried or decided it;
      STALE-BASELINE  - a baseline line that covers no uncarried row any more: the change was carried or decided, the
                        source changed again, or no ledger row names the source. The set only falls: delete the line;
      BASELINE-RISE   - a baseline line that the committed copy (HEAD) lacks: an edit that would absorb a finding
                        without a commit (CHECK-BASELINE 0.12 item B.1). Commit the edit, with its reason, and the
                        next run passes;
      BAD-BASELINE    - a baseline line that is not `<source>|<sha256 or missing>|<yyyy-MM-dd>`, or names a source twice.
    A baseline line is `<source path>|<source SHA-256 when accepted>|<date accepted>`. It covers every uncarried
    row of that source while the source still hashes to the recorded value; the next FastMediaSorter change to the
    file ends the cover, the same rule as decide-drift.ps1.

    -Release mode (handoff section 9 item 7). The baseline is ignored: every uncarried row is an UNCARRIED finding.
    It exits 0 exactly when check-drift.ps1 does. The pre-release sweep runs this mode.

    Scope and features (S0092). check-drift.ps1 reads only ledger rows, so it cannot see a file FastMediaSorter added
    after the port or a feature it shipped after the port. The gate therefore also runs the scope check and the
    feature check of S0081 (check-scope.ps1, check-features.ps1; manifests docs/port-scope.jsonl and
    docs/feature-parity.jsonl of the destination root). Findings:
      UNPORTED        - a donor-scope file that is neither a ledger row, an excluded row nor a gap row (the
                        PORT-LEDGER rule 5 status NEW SOURCE);
      NEW IN FMS      - an active FastMediaSorter feature record of the declared scope with no manifest row;
      REMOVED, BROKEN - a manifest row whose record left the scope, or a row whose pointer, ticket or reason is bad.
    UNPORTED and NEW IN FMS are accepted by a second set baseline, tools/port-ledger/port-scope-baseline.txt, lines
    `UNPORTED|<source path>|<date>` and `NEW IN FMS|<feature id>|<date>`; it follows the same rules as the drift
    baseline (STALE-BASELINE, BASELINE-RISE, BAD-BASELINE) and is read only when it has a line. REMOVED and BROKEN are
    never accepted. -Release ignores both baselines. A manifest that is absent is never a silent PASS: the verdict
    line says `scope NOT CHECKED` (or `features NOT CHECKED`) and a line above it says why; a check that cannot run
    is COULD NOT VERIFY.

    Drift becomes a ticket (S0092). In the default mode every new finding - NEW-DRIFT, UNPORTED, NEW IN FMS - that no
    spec under PLAN/ already lists (`- port-drift-item: <key>`) is an item to capture. The gate prints, per area, the
    exact spec-draft command of the sza plugin for one Draft ticket (slug port-drift-carry-<area>-<yyyymmdd>) and writes
    the ticket text under temp/port-drift/<yyyymmdd>/ (scratch). With -Capture it runs those commands; with
    -CaptureCheck it only answers whether every new finding has a ticket. In these two modes the exit code and the
    verdict line answer the capture question and not the drift verdict (0 every new finding has a ticket, 1 one has
    none or a capture failed, 2 could not verify); the findings are still listed. A scheduled daily run is
    register-drift-capture-task.ps1, opt-in. Neither mode combines with -Release.

    Exit code (CHECK-VERDICT): 0 PASS; 1 at least one finding (FAIL); 2 COULD NOT VERIFY - no source root, a malformed
    ledger, no baseline file, no committed copy of the baseline to compare with, a manifest or inventory that the scope
    or feature check cannot read.

.PARAMETER SourceRoot
    FastMediaSorter root; defaults as in check-drift.ps1.
.PARAMETER Ledger
    The ledger file; defaults to docs/port-ledger.jsonl.
.PARAMETER DestinationRoot
    The root the ledger's destinations are relative to; defaults to this repository.
.PARAMETER Baseline
    The baseline file; defaults to tools/port-ledger/port-drift-baseline.txt.
.PARAMETER CommittedBaseline
    A file that stands for the committed copy of the baseline. Defaults to `git show HEAD:<baseline path>`; a baseline
    outside this repository (the self-test fixture) needs it.
.PARAMETER Release
    Ignore the baseline: any uncarried row is a FAIL.
.PARAMETER Summary
    Print the family sync status before the verdict: uncarried count, count by module, decided count, baseline size,
    the newest uncarried source change, and the finding counts of the contract check and of the outbound check.
.PARAMETER WithAge
    With -Summary, also the oldest uncarried change date. Release class: it runs git log in FastMediaSorter once per
    drifted row (5.3 s for 160 rows when measured).
.PARAMETER ShowAccepted
    Print every uncarried row that the baseline covers, one line each (CHECK-BASELINE 8: a baseline never hides a finding).
.PARAMETER CatalogRoot
    The contracts catalog, for the contract-sync count of -Summary; defaults to P:\Contracts.
.PARAMETER ScopeManifest
    The scope manifest; defaults to docs/port-scope.jsonl under the destination root.
.PARAMETER FeatureManifest
    The feature manifest; defaults to docs/feature-parity.jsonl under the destination root.
.PARAMETER FeatureInventory
    The FastMediaSorter feature inventory; defaults to docs/ALL_FEATURES.jsonl under the source root.
.PARAMETER ScopeBaseline
    The UNPORTED and NEW IN FMS baseline; defaults to tools/port-ledger/port-scope-baseline.txt. An absent file is an
    empty baseline.
.PARAMETER CommittedScopeBaseline
    A file that stands for the committed copy of the scope baseline, as -CommittedBaseline does for the drift baseline.
.PARAMETER Capture
    File one Draft ticket per batch of new findings that no spec lists yet (needs the baseline, so not with -Release).
.PARAMETER CaptureCheck
    Answer only whether every new finding has a ticket: exit 0 or 1 (2 could not verify), nothing is written.
.PARAMETER DraftScript
    A script to run instead of the sza plugin's spec-draft through tools/harness.ps1 (the self-test stand-in).
.PARAMETER Date
    The capture date, yyyy-MM-dd; defaults to today. It names the ticket slugs and the scratch folder.

.EXAMPLE
    pwsh -NoProfile -File tools/port-ledger/assert-port-drift.ps1
    pwsh -NoProfile -File tools/port-ledger/assert-port-drift.ps1 -Release
    pwsh -NoProfile -File tools/port-ledger/assert-port-drift.ps1 -Summary
    pwsh -NoProfile -File tools/port-ledger/assert-port-drift.ps1 -Capture
    pwsh -NoProfile -File tools/port-ledger/assert-port-drift.ps1 -CaptureCheck
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $SourceRoot,
    [string] $Ledger,
    [string] $DestinationRoot,
    [string] $Baseline,
    [string] $CommittedBaseline,
    [string] $CatalogRoot = 'P:\Contracts',
    [string] $ScopeManifest,
    [string] $FeatureManifest,
    [string] $FeatureInventory,
    [string] $ScopeBaseline,
    [string] $CommittedScopeBaseline,
    [string] $DraftScript,
    [string] $Date = (Get-Date).ToString('yyyy-MM-dd'),
    [switch] $Release,
    [switch] $Summary,
    [switch] $WithAge,
    [switch] $ShowAccepted,
    [switch] $Capture,
    [switch] $CaptureCheck
)

. (Join-Path $PSScriptRoot '_ledger.ps1')
. (Join-Path $PSScriptRoot '_drift-capture.ps1')
$ErrorActionPreference = 'Stop'

$uncarriedStates = 'DRIFT', 'SOURCE GONE', 'NO DEST'
$scopeNote = 'scope NOT CHECKED'
$exitCode = 0
$verdictLine = ''

$findings = [System.Collections.Generic.List[string]]::new()
function Add-Finding([string] $Kind, [string] $Message) {
    $script:findings.Add(('{0,-15} {1}' -f $Kind, $Message))
}

function Short([string] $Hash) { return $Hash.Substring(0, [Math]::Min(12, $Hash.Length)) }

# A baseline line is `source|sha256-or-missing|date`; blank lines and `#` lines are comments. Returns the entries by
# source; a malformed or repeated line becomes a BAD-BASELINE finding when $Report is set.
function Read-DriftBaselineLines {
    param([string[]] $Lines, [string] $What, [bool] $Report)
    $entries = [ordered]@{}
    $number = 0
    foreach ($raw in $Lines) {
        $number++
        $line = if ($null -eq $raw) { '' } else { $raw.Trim() }
        if (-not $line -or $line.StartsWith('#')) { continue }
        $parts = @($line -split '\|')
        $problem = $null
        if ($parts.Count -ne 3) { $problem = 'expected <source>|<sha256 or missing>|<yyyy-MM-dd>' }
        else {
            $source = $parts[0].Trim(); $sha = $parts[1].Trim(); $date = $parts[2].Trim()
            if (-not $source -or $source.StartsWith('/') -or $source -match '\\' -or $source -match '^[A-Za-z]:') { $problem = "source '$source' is not a relative forward-slash path" }
            elseif ($sha -notmatch '^([0-9a-f]{64}|missing)$') { $problem = "'$sha' is not a lower-case SHA-256 or 'missing'" }
            elseif ($date -notmatch '^\d{4}-\d{2}-\d{2}$') { $problem = "'$date' is not yyyy-MM-dd" }
            elseif ($entries.Contains($source)) { $problem = "$source is named twice" }
        }
        if ($problem) {
            if ($Report) { Add-Finding 'BAD-BASELINE' "$What line ${number}: $problem" }
            continue
        }
        $entries[$source] = [pscustomobject]@{ Source = $source; Sha = $sha; Date = $date; Line = $number }
    }
    return $entries
}

function Get-CommittedBaselineLines {
    param([string] $BaselinePath, [string] $Override)
    if ($Override) {
        if (-not (Test-Path -LiteralPath $Override -PathType Leaf)) { throw "the committed copy '$Override' of the baseline does not exist" }
        return , @([System.IO.File]::ReadAllLines($Override))
    }
    $full = (Resolve-Path -LiteralPath $BaselinePath).Path
    $repo = $script:RepoRoot
    if (-not $full.StartsWith($repo + [System.IO.Path]::DirectorySeparatorChar, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "the baseline '$full' lies outside the repository; pass -CommittedBaseline"
    }
    $relative = $full.Substring($repo.Length + 1) -replace '\\', '/'
    $text = @(git -C $repo show "HEAD:$relative" 2>$null)
    if ($LASTEXITCODE -ne 0) {
        throw "the committed copy of $relative is not readable (is the file in HEAD yet?); commit it, or pass -CommittedBaseline"
    }
    return , $text
}

# A scope baseline line is `UNPORTED|<source path>|<date>` or `NEW IN FMS|<feature id>|<date>`; blank lines and `#` lines are
# comments. Returns the entries by `kind|value`; a malformed or repeated line becomes a BAD-BASELINE finding when $Report is set.
function Read-ScopeBaselineLines {
    param([string[]] $Lines, [string] $What, [bool] $Report)
    $entries = [ordered]@{}
    $number = 0
    foreach ($raw in $Lines) {
        $number++
        $line = if ($null -eq $raw) { '' } else { $raw.Trim() }
        if (-not $line -or $line.StartsWith('#')) { continue }
        $parts = @($line -split '\|')
        $problem = $null
        if ($parts.Count -ne 3) { $problem = 'expected UNPORTED|<source path>|<yyyy-MM-dd> or NEW IN FMS|<feature id>|<yyyy-MM-dd>' }
        else {
            $kind = $parts[0].Trim(); $value = $parts[1].Trim(); $date = $parts[2].Trim()
            if ($kind -cnotin 'UNPORTED', 'NEW IN FMS') { $problem = "'$kind' is not UNPORTED or NEW IN FMS" }
            elseif ($kind -ceq 'UNPORTED' -and (-not $value -or $value.StartsWith('/') -or $value -match '\\' -or $value -match '^[A-Za-z]:')) { $problem = "source '$value' is not a relative forward-slash path" }
            elseif ($kind -ceq 'NEW IN FMS' -and $value -notmatch '^[A-Za-z0-9][A-Za-z0-9._-]*$') { $problem = "'$value' is not a feature id" }
            elseif ($date -notmatch '^\d{4}-\d{2}-\d{2}$') { $problem = "'$date' is not yyyy-MM-dd" }
            elseif ($entries.Contains("$kind|$value")) { $problem = "$kind $value is named twice" }
        }
        if ($problem) {
            if ($Report) { Add-Finding 'BAD-BASELINE' "$What line ${number}: $problem" }
            continue
        }
        $entries["$kind|$value"] = [pscustomobject]@{ Kind = $kind; Value = $value; Date = $date; Line = $number }
    }
    return $entries
}

# Runs a check script that has a -Json form and returns its parsed JSON line. A check that could not run (exit 2, or no
# JSON at all) throws, so the gate ends COULD NOT VERIFY and never reads it as a green.
function Invoke-CheckJson {
    param([string] $Script, [string[]] $Arguments, [string] $Name)
    $text = & pwsh -NoProfile -File (Join-Path $PSScriptRoot $Script) @Arguments '-Json' 2>&1 | Out-String
    $code = $LASTEXITCODE
    $jsonLine = ($text -split '\r?\n' | Where-Object { $_.TrimStart().StartsWith('{') } | Select-Object -Last 1)
    if (-not $jsonLine) { throw "$Name could not run (exit $code): $($text.Trim())" }
    $result = $jsonLine | ConvertFrom-Json
    if ($code -eq 2 -or $result.verdict -eq 'COULD NOT VERIFY') {
        $why = if ($result.PSObject.Properties['why']) { $result.why } else { "exit $code" }
        throw "$Name could not run: $why"
    }
    return $result
}

# The scope check and the feature check of S0081 against the manifests of the destination root. A manifest that is not
# there is NOT CHECKED, said in the report and in the verdict line; a check that cannot run throws.
function Get-ScopeResults {
    param([string] $DestRoot, [string] $SrcRoot, [string] $LedgerFile)
    $scopeManifest = if ($ScopeManifest) { $ScopeManifest } else { Join-Path $DestRoot 'docs/port-scope.jsonl' }
    $featureManifest = if ($FeatureManifest) { $FeatureManifest } else { Join-Path $DestRoot 'docs/feature-parity.jsonl' }
    $inventory = if ($FeatureInventory) { $FeatureInventory } else { Join-Path $SrcRoot 'docs/ALL_FEATURES.jsonl' }
    $hasScope = Test-Path -LiteralPath $scopeManifest -PathType Leaf
    $hasFeatures = Test-Path -LiteralPath $featureManifest -PathType Leaf

    $out = [ordered]@{
        ScopeChecked = $hasScope; FeaturesChecked = $hasFeatures
        ScopeLine = ''; FeatureLine = ''
        Unported = @(); NewInFms = @(); Removed = @(); Broken = @()
        ScopeFiles = 0; FeatureRecords = 0
    }
    if ($hasScope) {
        $scope = Invoke-CheckJson 'check-scope.ps1' @('-SourceRoot', $SrcRoot, '-Ledger', $LedgerFile, '-Manifest', $scopeManifest) 'the scope check'
        $out.Unported = @($scope.unported)
        $out.ScopeFiles = [int]$scope.scopeFiles
        $out.ScopeLine = 'scope: {0} files in scope, {1} ported, {2} excluded, {3} gap, {4} UNPORTED (the PORT-LEDGER rule 5 status NEW SOURCE)' -f $scope.scopeFiles, $scope.ported, $scope.excluded, $scope.gaps, @($scope.unported).Count
    }
    if ($hasFeatures) {
        $features = Invoke-CheckJson 'check-features.ps1' @('-Manifest', $featureManifest, '-Inventory', $inventory, '-DestinationRoot', $DestRoot) 'the feature check'
        $out.NewInFms = @($features.newInFms)
        $out.Removed = @($features.removed)
        $out.Broken = @($features.broken)
        $out.FeatureRecords = [int]$features.scopeIds
        $out.FeatureLine = 'features: {0} records in scope, {1} manifest rows, {2} pendingD1, {3} NEW IN FMS, {4} REMOVED, {5} BROKEN' -f $features.scopeIds, $features.rows, $features.pendingD1, @($features.newInFms).Count, @($features.removed).Count, @($features.broken).Count
    }
    if (-not $hasScope) { $out.ScopeLine = "scope manifest: not present ($scopeManifest) - a file that FastMediaSorter added after the port is invisible to this gate" }
    if (-not $hasFeatures) { $out.FeatureLine = "feature manifest: not present ($featureManifest) - a feature that FastMediaSorter added after the port is invisible to this gate" }
    return [pscustomobject]$out
}

function Get-ModuleOf([string] $Destination) {
    if ($Destination -match '^(phone|wear|watchface|exchange-core)/') { return $Matches[1] }
    return 'other'
}

function Get-LastVerdictLine {
    param([string] $Text, [string] $Prefix)
    return ($Text -split '\r?\n' | Where-Object { $_ -match ('^' + [regex]::Escape($Prefix)) } | Select-Object -Last 1)
}

try {
    if ($WithAge) { $Summary = [System.Management.Automation.SwitchParameter]::new($true) }
    if ($Capture -and $CaptureCheck) { throw '-Capture and -CaptureCheck are two modes; pick one' }
    if (($Capture -or $CaptureCheck) -and $Release) { throw '-Capture and -CaptureCheck name new drift against the baseline, which -Release ignores; run them without -Release' }
    if ($Date -notmatch '^\d{4}-\d{2}-\d{2}$') { throw "-Date '$Date' is not yyyy-MM-dd" }
    $captureMode = $Capture -or $CaptureCheck

    $ledgerPath = Resolve-LedgerPath $Ledger
    $rows = Read-PortLedger $ledgerPath
    $root = Resolve-SourceRoot $SourceRoot
    $destinationRoot = Resolve-DestinationRoot $DestinationRoot
    $results = Get-DriftResults -Rows $rows -SourceRoot $root -DestinationRoot $destinationRoot
    $results = @($results)
    $uncarried = @($results | Where-Object { $_.State -in $uncarriedStates })
    $inStepCount = @($results | Where-Object State -eq 'in step').Count
    $decidedCount = @($results | Where-Object State -eq 'decided').Count

    $baselinePath = if ($Baseline) { $Baseline } else { Join-Path $PSScriptRoot 'port-drift-baseline.txt' }
    $entries = [ordered]@{}
    $covered = @()
    $captureItems = [System.Collections.Generic.List[object]]::new()
    if (-not $Release) {
        if (-not (Test-Path -LiteralPath $baselinePath -PathType Leaf)) { throw "baseline not found: $baselinePath" }
        $entries = Read-DriftBaselineLines ([System.IO.File]::ReadAllLines($baselinePath)) 'baseline' $true
        $committedLines = Get-CommittedBaselineLines $baselinePath $CommittedBaseline
        $committed = Read-DriftBaselineLines $committedLines 'committed baseline' $false

        $used = @{}
        foreach ($row in $uncarried) {
            $entry = if ($entries.Contains($row.Source)) { $entries[$row.Source] } else { $null }
            if ($entry -and $entry.Sha -eq $row.Current) {
                $used[$row.Source] = $true
                $covered += $row
            }
            else {
                $why = if ($entry) { " (the baseline line is for $(Short $entry.Sha), the source is now $(Short $row.Current))" } else { '' }
                Add-Finding 'NEW-DRIFT' ("{0} {1} -> {2}; in step since {3}{4}. Carry it (record-port.ps1 -Refresh) or decide it (decide-drift.ps1)." -f $row.State, $row.Source, $row.Destination, $row.PortedOn, $why)
                $captureItems.Add((New-DriftItem $row.State ('{0} {1} @ {2}' -f $row.State, $row.Source, (Short $row.Current)) (Get-ModuleOf $row.Destination)))
            }
        }
        foreach ($entry in $entries.Values) {
            if (-not $used.ContainsKey($entry.Source)) {
                $named = @($results | Where-Object Source -eq $entry.Source)
                $reason = if ($named.Count -eq 0) { 'no ledger row names this source' }
                          elseif (@($named | Where-Object { $_.State -in $uncarriedStates }).Count -gt 0) { "superseded: FastMediaSorter changed the file again (accepted $(Short $entry.Sha), now $(Short $named[0].Current))" }
                          else { 'carried or decided: nothing is uncarried for this source' }
                Add-Finding 'STALE-BASELINE' "$($entry.Source): $reason. The baseline only falls: delete the line."
            }
            $id = '{0}|{1}' -f $entry.Source, $entry.Sha
            $known = $committed.Contains($entry.Source) -and $committed[$entry.Source].Sha -eq $entry.Sha
            if (-not $known) {
                Add-Finding 'BASELINE-RISE' "$id|$($entry.Date) is not in the committed baseline; accepting debt is an edit made on purpose - commit it with its reason."
            }
        }
    }
    else {
        foreach ($row in $uncarried) {
            Add-Finding 'UNCARRIED' ("{0} {1} -> {2}; in step since {3}. Release ignores the baseline: carry it (record-port.ps1 -Refresh) or decide it (decide-drift.ps1)." -f $row.State, $row.Source, $row.Destination, $row.PortedOn)
        }
    }

    # ---- scope and features (S0092): UNPORTED files and NEW IN FMS records, against the scope baseline
    $scopeResults = Get-ScopeResults $destinationRoot $root $ledgerPath
    $scopeEntries = [ordered]@{}
    $scopeBaselinePath = if ($ScopeBaseline) { $ScopeBaseline } else { Join-Path $PSScriptRoot 'port-scope-baseline.txt' }
    $scopeAccepted = [System.Collections.Generic.List[string]]::new()
    $unportedCount = 0
    $newInFmsCount = 0
    if ($scopeResults.ScopeChecked -or $scopeResults.FeaturesChecked) {
        $committedScope = [ordered]@{}
        if (-not $Release -and (Test-Path -LiteralPath $scopeBaselinePath -PathType Leaf)) {
            $scopeEntries = Read-ScopeBaselineLines ([System.IO.File]::ReadAllLines($scopeBaselinePath)) 'scope baseline' $true
            if ($scopeEntries.Count -gt 0) {
                $committedScope = Read-ScopeBaselineLines (Get-CommittedBaselineLines $scopeBaselinePath $CommittedScopeBaseline) 'committed scope baseline' $false
            }
        }
        $scopeUsed = @{}
        foreach ($file in @($scopeResults.Unported)) {
            $id = "UNPORTED|$file"
            if (-not $Release -and $scopeEntries.Contains($id)) { $scopeUsed[$id] = $true; $scopeAccepted.Add("UNPORTED $file"); continue }
            $unportedCount++
            Add-Finding 'UNPORTED' "$file - port it (record-port.ps1) or write its excluded or gap row in docs/port-scope-decisions.jsonl and run write-port-scope.ps1."
            if (-not $Release) { $captureItems.Add((New-DriftItem 'UNPORTED' "UNPORTED $file" (Get-SourceBatch $file))) }
        }
        foreach ($featureId in @($scopeResults.NewInFms)) {
            $id = "NEW IN FMS|$featureId"
            if (-not $Release -and $scopeEntries.Contains($id)) { $scopeUsed[$id] = $true; $scopeAccepted.Add("NEW IN FMS $featureId"); continue }
            $newInFmsCount++
            Add-Finding 'NEW IN FMS' "$featureId - add its row to docs/feature-parity.jsonl."
            if (-not $Release) { $captureItems.Add((New-DriftItem 'NEW IN FMS' "NEW IN FMS $featureId" 'features')) }
        }
        foreach ($featureId in @($scopeResults.Removed)) {
            Add-Finding 'REMOVED' "$featureId - the record left the declared scope; remove or move its row in docs/feature-parity.jsonl."
        }
        foreach ($detail in @($scopeResults.Broken)) { Add-Finding 'BROKEN' "$detail - fix the row in docs/feature-parity.jsonl." }
        foreach ($entry in $scopeEntries.Values) {
            $id = "$($entry.Kind)|$($entry.Value)"
            $judged = if ($entry.Kind -ceq 'UNPORTED') { $scopeResults.ScopeChecked } else { $scopeResults.FeaturesChecked }
            if ($judged -and -not $scopeUsed.ContainsKey($id)) {
                Add-Finding 'STALE-BASELINE' "$($entry.Kind) $($entry.Value): nothing is $($entry.Kind) for it any more (accounted for, changed or gone). The baseline only falls: delete the line."
            }
            if (-not $committedScope.Contains($id)) {
                Add-Finding 'BASELINE-RISE' "$id|$($entry.Date) is not in the committed scope baseline; accepting debt is an edit made on purpose - commit it with its reason."
            }
        }
    }
    $scopeNote = if (-not $scopeResults.ScopeChecked) { 'scope NOT CHECKED' }
                 elseif (-not $scopeResults.FeaturesChecked) { 'features NOT CHECKED' }
                 else { 'scope and features checked' }

    # ---- drift becomes a ticket (S0092): which new findings have no ticket yet, and in which batches
    $fresh = @()
    $alreadyTicketed = 0
    $batches = @()
    if (-not $Release -and $captureItems.Count -gt 0) {
        $ticketed = Get-TicketedDriftItems $destinationRoot
        $fresh = @($captureItems | Where-Object { -not $ticketed.ContainsKey($_.Key) })
        $alreadyTicketed = $captureItems.Count - $fresh.Count
        # No @(..) around the call: the function returns its array wrapped once, and @(..) would wrap it a second time.
        if ($fresh.Count -gt 0) { $batches = Get-DriftBatches $fresh $destinationRoot $Date }
    }

    # ---- the report
    $byState = @($uncarriedStates | ForEach-Object { $state = $_; '{0} {1}' -f $state, @($uncarried | Where-Object State -eq $state).Count }) -join ', '
    Write-Host "Port drift gate: $($results.Count) row(s) in $ledgerPath"
    Write-Host "Source root: $root"
    Write-Host "  in step $inStepCount, decided $decidedCount, uncarried $($uncarried.Count) ($byState)"
    if ($Release) {
        Write-Host '  mode: release - the baseline is ignored'
    }
    else {
        $coveredSources = @($covered | Select-Object -ExpandProperty Source -Unique).Count
        Write-Host "  accepted by the baseline: $($covered.Count) row(s) in $coveredSources source(s) ($baselinePath)"
        if ($ShowAccepted) {
            foreach ($row in $covered) { Write-Host ("    accepted     {0}  ->  {1}" -f $row.Source, $row.Destination) }
        }
        if ($scopeEntries.Count -gt 0) {
            Write-Host "  accepted by the scope baseline: $($scopeAccepted.Count) item(s) ($scopeBaselinePath)"
            if ($ShowAccepted) {
                foreach ($item in $scopeAccepted) { Write-Host "    accepted     $item" }
            }
        }
    }
    Write-Host "  $($scopeResults.ScopeLine)"
    Write-Host "  $($scopeResults.FeatureLine)"

    if ($Summary) {
        Write-Host ''
        Write-Host 'Family sync status'
        Write-Host "  uncarried: $($uncarried.Count) of $($results.Count) row(s); decided: $decidedCount"
        $modules = [ordered]@{ 'phone' = 0; 'wear' = 0; 'watchface' = 0; 'exchange-core' = 0; 'other' = 0 }
        foreach ($row in $uncarried) { $modules[(Get-ModuleOf $row.Destination)]++ }
        Write-Host ('  by module: ' + (($modules.Keys | ForEach-Object { "$_ $($modules[$_])" }) -join ', '))
        Write-Host "  baseline: $(if ($Release) { 'not read in release mode' } else { "$($entries.Count) line(s) covering $($covered.Count) row(s)" })"

        $times = @($uncarried | Where-Object { $_.Current -ne 'missing' } | ForEach-Object {
            $file = Join-Path $root $_.Source
            if (Test-Path -LiteralPath $file -PathType Leaf) { [pscustomobject]@{ Source = $_.Source; When = (Get-Item -LiteralPath $file).LastWriteTime } }
        })
        if ($times.Count -gt 0) {
            $newest = $times | Sort-Object When -Descending | Select-Object -First 1
            Write-Host "  newest uncarried change (file modified): $($newest.When.ToString('yyyy-MM-dd')) $($newest.Source)"
        }
        else { Write-Host '  newest uncarried change (file modified): none' }

        if ($WithAge) {
            $oldest = $null
            foreach ($row in @($uncarried | Where-Object State -eq 'DRIFT')) {
                $dates = @(git -C $root log "--since=$($row.PortedOn)" '--format=%ad' '--date=short' --reverse -- $row.Source 2>$null)
                if ($LASTEXITCODE -eq 0 -and $dates.Count -gt 0 -and $dates[0] -match '^\d{4}-\d{2}-\d{2}$') {
                    if (-not $oldest -or [string]::CompareOrdinal($dates[0], $oldest.Date) -lt 0) { $oldest = [pscustomobject]@{ Date = $dates[0]; Source = $row.Source } }
                }
            }
            if ($oldest) { Write-Host "  oldest uncarried change (git commit date since the port): $($oldest.Date) $($oldest.Source)" }
            else { Write-Host '  oldest uncarried change (git commit date since the port): not available' }
        }

        $syncScript = Join-Path $script:RepoRoot 'tools/contracts/check-sync.ps1'
        if (-not (Test-Path -LiteralPath $syncScript -PathType Leaf)) { Write-Host '  contract sync: not present (tools/contracts/check-sync.ps1)' }
        elseif (-not (Test-Path -LiteralPath $CatalogRoot -PathType Container)) { Write-Host "  contract sync: not run, the catalog '$CatalogRoot' was not found" }
        else {
            $syncOut = & pwsh -NoProfile -File $syncScript -CatalogRoot $CatalogRoot 2>&1 | Out-String
            $syncLine = Get-LastVerdictLine $syncOut 'contract-sync: '
            if ($syncLine -match '\((\d+) finding') { Write-Host "  contract sync: $($Matches[1]) finding(s) ($syncLine)" }
            elseif ($syncLine -match 'PASS') { Write-Host "  contract sync: 0 finding(s) ($syncLine)" }
            elseif ($syncLine) { Write-Host "  contract sync: not counted ($syncLine)" }
            else { Write-Host '  contract sync: no verdict line' }
        }

        $outboundScript = Join-Path $PSScriptRoot 'check-outbound.ps1'
        if (-not (Test-Path -LiteralPath $outboundScript -PathType Leaf)) { Write-Host '  outbound check: not present (tools/port-ledger/check-outbound.ps1, S0078)' }
        else {
            $outboundOut = & pwsh -NoProfile -File $outboundScript 2>&1 | Out-String
            $outboundLine = ($outboundOut -split '\r?\n' | Where-Object { $_.Trim() } | Select-Object -Last 1)
            Write-Host "  outbound check: exit $LASTEXITCODE, $outboundLine"
        }
        Write-Host ''
    }

    foreach ($finding in $findings) { Write-Host $finding -ForegroundColor Yellow }

    # ---- the capture block: the exact spec-draft command per batch; -Capture runs them, -CaptureCheck only counts
    $capturedNow = 0
    $ticketsNow = 0
    $failedCaptures = 0
    if (-not $Release -and $captureItems.Count -gt 0) {
        Write-Host ''
        if ($fresh.Count -eq 0) {
            Write-Host "Drift to capture: none - all $($captureItems.Count) new finding(s) are already listed by a ticket."
        }
        else {
            Write-Host "Drift to capture: $($fresh.Count) of $($captureItems.Count) new finding(s) have no ticket, in $($batches.Count) batch(es); $alreadyTicketed already listed by a ticket."
            foreach ($batch in $batches) {
                Write-Host "  $($batch.Slug) ($($batch.Items.Count) item(s))"
                if ($CaptureCheck) { continue }
                $textFile = Write-DriftDraftFile $destinationRoot $batch $Date
                $argv = Get-DriftCaptureArguments $destinationRoot $batch $textFile $DraftScript
                Write-Host ('    ' + (Format-DriftCommand $argv))
                if (-not $Capture) { continue }
                $captureOut = & pwsh @argv 2>&1 | Out-String
                $captureCode = $LASTEXITCODE
                $draftedLine = ($captureOut -split '\r?\n' | Where-Object { $_ -match '^drafted ' } | Select-Object -Last 1)
                if ($captureCode -eq 0 -and $draftedLine) {
                    Write-Host "    captured: $draftedLine"
                    $capturedNow += $batch.Items.Count
                    $ticketsNow++
                }
                else {
                    $failedCaptures++
                    $tail = (($captureOut.Trim() -split '\r?\n') | Select-Object -Last 3) -join ' | '
                    Write-Host "    CAPTURE FAILED (exit $captureCode): $tail" -ForegroundColor Yellow
                }
            }
        }
    }

    if ($Capture) {
        if ($failedCaptures -gt 0) {
            $exitCode = 1
            $verdictLine = "assert-port-drift: FAIL (capture: $failedCaptures of $($batches.Count) ticket(s) could not be captured; $scopeNote)"
        }
        else {
            $verdictLine = "assert-port-drift: PASS (capture: $($captureItems.Count) new finding(s), $capturedNow captured now in $ticketsNow ticket(s), $alreadyTicketed already listed by a ticket; $scopeNote)"
        }
    }
    elseif ($CaptureCheck) {
        if ($fresh.Count -gt 0) {
            $exitCode = 1
            $verdictLine = "assert-port-drift: FAIL (capture: $($fresh.Count) of $($captureItems.Count) new finding(s) have no ticket, $($batches.Count) batch(es); run with -Capture; $scopeNote)"
        }
        else {
            $verdictLine = "assert-port-drift: PASS (capture: $($captureItems.Count) new finding(s), all listed by a ticket; $scopeNote)"
        }
    }
    elseif ($findings.Count -gt 0) {
        $exitCode = 1
        $detail = if ($Release) {
            $extra = ''
            if ($unportedCount -gt 0) { $extra += ", $unportedCount UNPORTED" }
            if ($newInFmsCount -gt 0) { $extra += ", $newInFmsCount NEW IN FMS" }
            "$($uncarried.Count) uncarried row(s)$extra, the baseline is ignored"
        } else { "$($findings.Count) finding(s)" }
        $verdictLine = "assert-port-drift: FAIL ($detail; $scopeNote)"
    }
    else {
        $detail = if ($Release) { "$($results.Count) row(s), 0 uncarried, $decidedCount decided, release" }
                  else {
                      $acceptedScope = if ($scopeAccepted.Count -gt 0) { ", $($scopeAccepted.Count) UNPORTED or NEW IN FMS item(s) accepted by the scope baseline" } else { '' }
                      "$($results.Count) row(s): $inStepCount in step, $decidedCount decided, $($covered.Count) uncarried row(s) accepted by the baseline$acceptedScope"
                  }
        $verdictLine = "assert-port-drift: PASS ($detail; $scopeNote)"
    }
}
catch {
    $exitCode = 2
    $verdictLine = "assert-port-drift: COULD NOT VERIFY ($($_.Exception.Message -replace '\s*\r?\n\s*', ' '))"
}

Write-Host $verdictLine
exit $exitCode
