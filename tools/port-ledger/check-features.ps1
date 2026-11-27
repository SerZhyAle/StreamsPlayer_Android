# The feature inventory check (S0081 work item E): the active FastMediaSorter feature records of the
# scope declared in docs/feature-parity.jsonl must each have a manifest row; a new FastMediaSorter id
# without a row is NEW IN FMS, a manifest row whose id left the scope is REMOVED. Read-only on
# FastMediaSorter; it never writes there.
#
# The manifest also validates itself here: every present row's pointer must exist, every gap row's
# ticket must have a spec under PLAN/, ids must be unique.
#
# Usage:
#   pwsh -NoProfile -File tools/port-ledger/check-features.ps1 [-Manifest <path>] [-Inventory <path>]
#        [-DestinationRoot <path>] [-Json]
# -DestinationRoot is the root the manifest's pointers and gap tickets are resolved against; it defaults
# to this repository (the port drift gate passes its own, so a throw-away tree is judged on itself).
# Exit codes: 0 the manifest covers the declared scope; 1 at least one finding; 2 the check could
# not run.

[CmdletBinding()]
param(
    [string] $Manifest,
    [string] $Inventory,
    [string] $DestinationRoot,
    [switch] $Json
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '_ledger.ps1')

$script:DefaultFeatureManifest = Join-Path $script:RepoRoot 'docs\feature-parity.jsonl'
$script:DefaultFeatureInventory = 'P:\ANDROID\FastMediaSorter_mob_v2\docs\ALL_FEATURES.jsonl'

function Exit-CouldNotRun {
    param([Parameter(Mandatory)][string] $Why)
    if ($Json) { Write-Output (@{ verdict = 'COULD NOT VERIFY'; why = $Why } | ConvertTo-Json -Compress) }
    else { Write-Host "features: COULD NOT VERIFY - $Why" }
    exit 2
}

$manifestPath = [string]::IsNullOrWhiteSpace($Manifest) ? $script:DefaultFeatureManifest : $Manifest
$inventoryPath = [string]::IsNullOrWhiteSpace($Inventory) ? $script:DefaultFeatureInventory : $Inventory
try { $targetRoot = Resolve-DestinationRoot $DestinationRoot }
catch { Exit-CouldNotRun $_.Exception.Message }

if (-not (Test-Path -LiteralPath $manifestPath)) { Exit-CouldNotRun "Feature manifest '$manifestPath' does not exist." }
if (-not (Test-Path -LiteralPath $inventoryPath)) { Exit-CouldNotRun "FastMediaSorter inventory '$inventoryPath' does not exist." }

$manifestRows = [System.Collections.Generic.List[object]]::new()
$scope = $null
$number = 0
try {
    foreach ($line in [System.IO.File]::ReadAllLines($manifestPath)) {
        $number++
        if ([string]::IsNullOrWhiteSpace($line)) { continue }
        $row = $line | ConvertFrom-Json -AsHashtable -ErrorAction Stop
        if (-not $row.ContainsKey('kind')) { throw "$manifestPath line ${number}: row has no 'kind'." }
        switch ($row['kind']) {
            'scope' {
                if ($null -ne $scope) { throw "$manifestPath line ${number}: more than one scope row." }
                foreach ($key in 'areas', 'wearKeyword') {
                    if (-not $row.ContainsKey($key)) { throw "$manifestPath line ${number}: scope row has no '$key'." }
                }
                $scope = $row
            }
            'fms' {
                foreach ($key in 'fmsId', 'status') {
                    if (-not $row.ContainsKey($key) -or [string]::IsNullOrWhiteSpace([string]$row[$key])) {
                        throw "$manifestPath line ${number}: fms row has no '$key'."
                    }
                }
                if ($row['status'] -notin 'present', 'excluded', 'gap', 'not-applicable') {
                    throw "$manifestPath line ${number}: status '$($row['status'])' is not present, excluded, gap or not-applicable."
                }
                $manifestRows.Add($row)
            }
            'sp-only' { $manifestRows.Add($row) }
            default { throw "$manifestPath line ${number}: unknown kind '$($row['kind'])." }
        }
    }
} catch { Exit-CouldNotRun $_.Exception.Message }
if ($null -eq $scope) { Exit-CouldNotRun "${manifestPath}: no scope row." }

# The declared scope set: active records of the declared areas (the wear area through its keyword
# rule), plus the explicit extras. pendingD1 records are declared and acknowledged, not findings.
try { $inventoryRows = Get-Content $inventoryPath | ForEach-Object { $_ | ConvertFrom-Json -AsHashtable } }
catch { Exit-CouldNotRun $_.Exception.Message }
$scopeIds = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
$scopeNames = @{}
foreach ($rec in $inventoryRows) {
    if ($rec['status'] -ne 'active') { continue }
    $inArea = @($scope['areas']) -contains $rec['area']
    $inWear = ($rec['area'] -eq 'Wear OS') -and (($rec['id'] + ' ' + $rec['name'] + ' ' + $rec['description']) -match $scope['wearKeyword'])
    $inExtra = (@($scope['extras']) -contains $rec['id'])
    if ($inArea -or $inWear -or $inExtra) {
        [void]$scopeIds.Add($rec['id'])
        $scopeNames[$rec['id']] = $rec['name']
    }
}
$pending = @{}
foreach ($id in @($scope['pendingD1'])) { if ($id) { $pending[$id] = $true } }

$rowIds = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
$newInFms = [System.Collections.Generic.List[string]]::new()
$removed = [System.Collections.Generic.List[string]]::new()
$broken = [System.Collections.Generic.List[string]]::new()
foreach ($row in $manifestRows) {
    if ($row['kind'] -ne 'fms') { continue }
    $id = $row['fmsId']
    if (-not $rowIds.Add($id)) { $broken.Add("DUPLICATE $id") }
    if (-not $scopeIds.Contains($id)) { $removed.Add($id); continue }
    if ($row['status'] -eq 'present') {
        if (-not $row.ContainsKey('pointer') -or [string]::IsNullOrWhiteSpace([string]$row['pointer'])) {
            $broken.Add("NO POINTER $id"); continue
        }
        if (-not (Test-Path (Join-Path $targetRoot (($row['pointer'] -replace '/', '\'))))) {
            $broken.Add("POINTER GONE $id -> $($row['pointer'])")
        }
    } elseif ($row['status'] -eq 'gap') {
        if (-not $row.ContainsKey('ticket') -or [string]::IsNullOrWhiteSpace([string]$row['ticket'])) {
            $broken.Add("NO TICKET $id"); continue
        }
        $spec = Join-Path $targetRoot ("PLAN\" + $row['ticket'] + "_*.md")
        $specDone = Join-Path $targetRoot ("PLAN\DONE\" + $row['ticket'] + "_*.md")
        if (@(Get-ChildItem $spec -ErrorAction SilentlyContinue).Count -eq 0 -and
            @(Get-ChildItem $specDone -ErrorAction SilentlyContinue).Count -eq 0) {
            $broken.Add("NO TICKET SPEC $id -> $($row['ticket'])")
        }
    } elseif ($row['status'] -in 'excluded', 'not-applicable') {
        if (-not $row.ContainsKey('reason') -or [string]::IsNullOrWhiteSpace([string]$row['reason'])) {
            $broken.Add("NO REASON $id")
        }
    }
}
foreach ($id in $scopeIds) {
    if (-not $rowIds.Contains($id) -and -not $pending.ContainsKey($id)) { $newInFms.Add($id) }
}

$verdict = if ($newInFms.Count -eq 0 -and $removed.Count -eq 0 -and $broken.Count -eq 0) { 'PASS' } else { 'FAIL' }
if ($Json) {
    Write-Output (@{
        verdict = $verdict
        scopeIds = $scopeIds.Count
        rows = $manifestRows.Count
        pendingD1 = $pending.Count
        newInFms = $newInFms
        removed = $removed
        broken = $broken
    } | ConvertTo-Json -Compress -Depth 4)
    exit $(if ($verdict -eq 'PASS') { 0 } else { 1 })
}

foreach ($id in $newInFms) { Write-Host ("NEW IN FMS $id | " + $scopeNames[$id]) }
foreach ($id in $removed) { Write-Host "REMOVED $id" }
foreach ($b in $broken) { Write-Host "BROKEN $b" }
Write-Host ("features: {0} records in scope, {1} manifest rows, {2} pendingD1, {3} NEW IN FMS, {4} REMOVED, {5} BROKEN - {6}" -f `
    $scopeIds.Count, $manifestRows.Count, $pending.Count, $newInFms.Count, $removed.Count, $broken.Count, $verdict)
exit $(if ($verdict -eq 'PASS') { 0 } else { 1 })
