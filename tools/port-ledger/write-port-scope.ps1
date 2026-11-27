# Generates docs/port-scope.jsonl, the port scope manifest (S0081 work item A): the donor-scope
# prefixes of the handoff source map (docs/BOOTSTRAP_HANDOFF.md section 5) plus one row per file or
# glob that the triage (work item C) deliberately excluded or recorded as a gap. The manifest is
# written by this script and never by hand; the hand-authored input is docs/port-scope-decisions.jsonl.
#
# Scope shape, one decision each:
#   - whole packages the handoff names as the streams sub-program: its stream, broadcast and radio
#     packages, the playback resilience core, the broadcast flavor source sets, the phone-side Data
#     Layer (wearGms), the stream test resources;
#   - name rules in the mixed packages (database, repositories, models, player helpers, widgets,
#     resources): only files whose name carries the sub-program - *Stream*, *Streaming*, *Broadcast*,
#     *Rtsp*, *Cast*, plus the two player classes the handoff names (BandwidthAdaptiveLoadControl,
#     VideoPlayerManager) and the broadcast entry widget;
#   - the whole FastMediaSorter wear module (wear/src) and the watch face module (watchface/src),
#     whose file-work groups are excluded by glob in the decisions, not file by file.
#
# The flavor source sets beyond broadcast and the help scripts that appear in the ledger are outside
# the scope by decision: this product does not inherit the FastMediaSorter flavor matrix (handoff
# section 3) and its own view layer was written new (S0011). The summary row reports how many ledger
# rows lie outside the scope so the fact stays visible.
#
# Usage:
#   pwsh -NoProfile -File tools/port-ledger/write-port-scope.ps1 [-Decisions <path>] [-Manifest <path>]
#        [-SourceRoot <path>] [-Ledger <path>]
# Exit codes: 0 written; 2 the inputs could not be read or a decision is invalid.
# Nothing under the FastMediaSorter root is ever written (this repository's standing rule).

[CmdletBinding()]
param(
    [string] $Decisions,
    [string] $Manifest,
    [string] $SourceRoot,
    [string] $Ledger
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '_ledger.ps1')

$repoRoot = $script:RepoRoot
try {
$decisionsPath = Resolve-LedgerPath ([string]::IsNullOrWhiteSpace($Decisions) ? $script:DefaultScopeDecisions : $Decisions)
$manifestPath = Resolve-LedgerPath ([string]::IsNullOrWhiteSpace($Manifest) ? $script:DefaultScopeManifest : $Manifest)
$srcRoot = Resolve-SourceRoot $SourceRoot
$ledgerPath = Resolve-LedgerPath ([string]::IsNullOrWhiteSpace($Ledger) ? $script:DefaultLedger : $Ledger)

$prefixes = @(
    # Streams, broadcast and radio packages of the phone module (handoff section 5, phone part).
    'app_v2/src/main/java/com/sza/fastmediasorter/broadcast/',
    'app_v2/src/main/java/com/sza/fastmediasorter/core/playback/resilience/',
    'app_v2/src/main/java/com/sza/fastmediasorter/data/broadcast/',
    'app_v2/src/main/java/com/sza/fastmediasorter/domain/radio/',
    'app_v2/src/main/java/com/sza/fastmediasorter/domain/usecase/broadcast/',
    'app_v2/src/main/java/com/sza/fastmediasorter/domain/usecase/streams/',
    'app_v2/src/main/java/com/sza/fastmediasorter/ui/broadcast/',
    'app_v2/src/main/java/com/sza/fastmediasorter/ui/streams/',
    # The broadcast flavor source sets the product ports its two variants from.
    'app_v2/src/standard/java/com/sza/fastmediasorter/broadcast/',
    'app_v2/src/noLegal/java/com/sza/fastmediasorter/broadcast/',
    'app_v2/src/wearStub/java/com/sza/fastmediasorter/broadcast/',
    'app_v2/src/testStandard/java/com/sza/fastmediasorter/broadcast/',
    'app_v2/src/testNoLegal/java/com/sza/fastmediasorter/broadcast/',
    'app_v2/src/broadcastSource/',
    'app_v2/src/testBroadcastSource/',
    # The phone-side half of the Data Layer pairing with the watch.
    'app_v2/src/wearGms/java/',
    # The stream test fixtures (catalog format, facets, favicons, m3u import).
    'app_v2/src/test/resources/stream-bank/',
    'app_v2/src/test/resources/streams/',
    'app_v2/src/test/resources/user-playlist/',
    # The whole FastMediaSorter wear module and the watch face module.
    'wear/src/',
    'watchface/src/'
)
$nameGlobs = @(
    # Stream tables inside the app-wide Room database.
    'app_v2/src/main/java/com/sza/fastmediasorter/data/local/db/*Stream*.kt',
    # Stream and broadcast repositories and stores inside the app-wide repository package.
    'app_v2/src/main/java/com/sza/fastmediasorter/data/repository/**/*Stream*.kt',
    'app_v2/src/main/java/com/sza/fastmediasorter/data/repository/**/*Streaming*.kt',
    'app_v2/src/main/java/com/sza/fastmediasorter/data/repository/**/*Broadcast*.kt',
    'app_v2/src/main/java/com/sza/fastmediasorter/data/repository/**/*Rtsp*.kt',
    # Stream models, media kinds and broadcast link models inside the shared model package.
    'app_v2/src/main/java/com/sza/fastmediasorter/domain/model/**/*Stream*.kt',
    'app_v2/src/main/java/com/sza/fastmediasorter/domain/model/**/*Streaming*.kt',
    'app_v2/src/main/java/com/sza/fastmediasorter/domain/model/**/*Broadcast*.kt',
    'app_v2/src/main/java/com/sza/fastmediasorter/domain/model/**/*Rtsp*.kt',
    'app_v2/src/main/java/com/sza/fastmediasorter/domain/model/**/*Radio*.kt',
    # The stream path of the shared fullscreen player: the named classes of the handoff and the
    # stream, cast and broadcast helpers beside them.
    'app_v2/src/main/java/com/sza/fastmediasorter/ui/player/helpers/*Stream*.kt',
    'app_v2/src/main/java/com/sza/fastmediasorter/ui/player/helpers/*Streaming*.kt',
    'app_v2/src/main/java/com/sza/fastmediasorter/ui/player/helpers/*Cast*.kt',
    'app_v2/src/main/java/com/sza/fastmediasorter/ui/player/helpers/*Broadcast*.kt',
    'app_v2/src/main/java/com/sza/fastmediasorter/ui/player/helpers/BandwidthAdaptiveLoadControl.kt',
    'app_v2/src/main/java/com/sza/fastmediasorter/ui/player/helpers/VideoPlayerManager.kt',
    # The channel tile widget and the broadcast entry widget.
    'app_v2/src/main/java/com/sza/fastmediasorter/widget/Stream*.kt',
    'app_v2/src/main/java/com/sza/fastmediasorter/widget/BroadcastEntryWidgetProvider.kt',
    # The app manifest the stream entries and the widget registrations live in.
    'app_v2/src/main/AndroidManifest.xml',
    # Stream, broadcast and radio layouts, drawables and menus by name.
    'app_v2/src/main/res/**/*stream*.xml',
    'app_v2/src/main/res/**/*streams*.xml',
    'app_v2/src/main/res/**/*broadcast*.xml',
    'app_v2/src/main/res/**/*radio*.xml',
    # The test mirrors of every rule above.
    'app_v2/src/test/java/com/sza/fastmediasorter/data/local/db/*Stream*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/data/repository/**/*Stream*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/data/repository/**/*Streaming*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/data/repository/**/*Broadcast*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/data/repository/**/*Rtsp*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/domain/model/**/*Stream*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/domain/model/**/*Streaming*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/domain/model/**/*Broadcast*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/domain/model/**/*Rtsp*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/domain/model/**/*Radio*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/ui/player/helpers/*Stream*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/ui/player/helpers/*Streaming*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/ui/player/helpers/*Cast*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/ui/player/helpers/*Broadcast*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/ui/player/helpers/BandwidthAdaptiveLoadControl*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/ui/player/helpers/VideoPlayerManager*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/widget/Stream*.kt',
    'app_v2/src/test/java/com/sza/fastmediasorter/broadcast/**',
    'app_v2/src/test/java/com/sza/fastmediasorter/core/playback/resilience/**',
    'app_v2/src/test/java/com/sza/fastmediasorter/data/broadcast/**',
    'app_v2/src/test/java/com/sza/fastmediasorter/domain/usecase/broadcast/**',
    'app_v2/src/test/java/com/sza/fastmediasorter/domain/usecase/streams/**',
    'app_v2/src/test/java/com/sza/fastmediasorter/ui/broadcast/**',
    'app_v2/src/test/java/com/sza/fastmediasorter/ui/streams/**'
)

$decisionRows = Read-PortScopeDecisions $decisionsPath
$ledgerRows = Read-PortLedger $ledgerPath
$ledgerSources = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
foreach ($row in $ledgerRows) { [void]$ledgerSources.Add($row['source']) }

# Every decision must live inside the scope it decides about: a decision that covers nothing is a
# silent lie. The longest literal head of the decision path decides.
$scopeRow = [ordered]@{
    kind       = 'prefixes'
    schema     = 1
    source     = 'docs/BOOTSTRAP_HANDOFF.md section 5'
    ticket     = 'S0081'
    decidedOn  = (Get-Date -Format 'yyyy-MM-dd')
    prefixes   = $prefixes
    nameGlobs  = $nameGlobs
}
$dirRegexes = @($prefixes | ForEach-Object { ConvertTo-ScopeRegex $_ })
$globRegexes = @($nameGlobs | ForEach-Object { ConvertTo-ScopeRegex $_ })
function Test-InsideScope {
    param([Parameter(Mandatory)][string] $Path)
    foreach ($r in $dirRegexes) { if ($r.IsMatch($Path)) { return $true } }
    foreach ($r in $globRegexes) { if ($r.IsMatch($Path)) { return $true } }
    return $false
}
$excludedRows = [System.Collections.Generic.List[object]]::new()
$gapRows = [System.Collections.Generic.List[object]]::new()
foreach ($row in $decisionRows) {
    if (-not (Test-InsideScope ([string]$row['path']))) {
        throw "Decision path '$($row['path'])' is not inside the scope of the source map. Extend the scope first, not the decisions."
    }
    if ($row['kind'] -eq 'gap') {
        if (-not (Find-TicketSpec -Ticket ([string]$row['ticket']) -Root $repoRoot)) {
            throw "Gap row '$($row['path'])' names ticket $($row['ticket']), which has no spec file under PLAN/ yet."
        }
    }
    $clean = [ordered]@{ kind = [string]$row['kind']; path = [string]$row['path'] }
    if ($row.ContainsKey('reason')) { $clean['reason'] = [string]$row['reason'] }
    if ($row.ContainsKey('ref')) { $clean['ref'] = [string]$row['ref'] }
    if ($row.ContainsKey('ticket')) { $clean['ticket'] = [string]$row['ticket'] }
    $clean['decidedOn'] = [string]$row['decidedOn']
    if ($row.ContainsKey('note')) { $clean['note'] = [string]$row['note'] }
    if ($row['kind'] -eq 'excluded') { $excludedRows.Add($clean) } else { $gapRows.Add($clean) }
}

$walk = Get-ScopeFiles -SourceRoot $srcRoot -PrefixesRow $scopeRow
if ($walk.MissingRoots.Count -gt 0) {
    throw "Scope roots missing under the FastMediaSorter tree: $($walk.MissingRoots -join ', '). The manifest no longer matches the tree."
}

$excludedRegexes = @($excludedRows | ForEach-Object { ConvertTo-ScopeRegex $_['path'] })
$gapRegexes = @($gapRows | ForEach-Object { ConvertTo-ScopeRegex $_['path'] })
function Find-Decision {
    param([string] $Path, $Regexes, $Rows)
    for ($i = 0; $i -lt $Regexes.Count; $i++) {
        if ($Regexes[$i].IsMatch($Path)) { return $Rows[$i] }
    }
    return $null
}

$portedCount = 0; $excludedCount = 0; $gapCount = 0; $unported = [System.Collections.Generic.List[string]]::new()
$coverage = [System.Collections.Generic.List[object]]::new()
foreach ($rule in @($prefixes | ForEach-Object { @{ rule = $_; regex = (ConvertTo-ScopeRegex $_) } }) +
                 @($nameGlobs | ForEach-Object { @{ rule = $_; regex = (ConvertTo-ScopeRegex $_) } })) {
    $files = 0; $ported = 0
    foreach ($rel in $walk.Files) {
        if (-not $rule.regex.IsMatch($rel)) { continue }
        $files++
        if ($ledgerSources.Contains($rel)) { $ported++ }
    }
    if ($files -gt 0) { $coverage.Add([ordered]@{ rule = $rule.rule; files = $files; ported = $ported }) }
}
foreach ($rel in $walk.Files) {
    if ($ledgerSources.Contains($rel)) { $portedCount++; continue }
    if ($null -ne (Find-Decision $rel $excludedRegexes $excludedRows)) { $excludedCount++; continue }
    if ($null -ne (Find-Decision $rel $gapRegexes $gapRows)) { $gapCount++; continue }
    $unported.Add($rel)
}
$outsideLedgerRows = 0
foreach ($row in $ledgerRows) {
    if (-not (Test-InsideScope $row['source'])) { $outsideLedgerRows++ }
}

$summary = [ordered]@{
    kind                = 'summary'
    countedOn           = (Get-Date -Format 'yyyy-MM-dd')
    scopeFiles          = $walk.Files.Count
    ported              = $portedCount
    excluded            = $excludedCount
    gaps                = $gapCount
    unportedAtWrite     = $unported.Count
    ledgerRowsOutsideScope = $outsideLedgerRows
    coverage            = $coverage
    note                = 'Counts at generation time; check-scope.ps1 recomputes them live. Ledger rows outside the scope are deliberate (flavor source sets and help scripts this product ports one by one) and are not scope findings.'
}

$rows = [System.Collections.Generic.List[object]]::new()
$rows.Add($scopeRow)
foreach ($r in $excludedRows) { $rows.Add($r) }
foreach ($r in $gapRows) { $rows.Add($r) }
$rows.Add($summary)
Write-PortScopeManifest -Path $manifestPath -Rows $rows

Write-Host "port-scope: wrote $manifestPath ($($walk.Files.Count) files in scope, $portedCount ported, $excludedCount excluded, $gapCount gaps, $($unported.Count) UNPORTED at write time, $outsideLedgerRows ledger rows outside scope)"
if ($unported.Count -gt 0) {
    Write-Host "port-scope: the UNPORTED files are still open work item C; see check-scope.ps1 for the live list."
}
exit 0
} catch {
    Write-Host "port-scope: could not write the manifest - $($_.Exception.Message)"
    exit 2
}
