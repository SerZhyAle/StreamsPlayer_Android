# Shared helpers of the port ledger tools (handoff section 6a, mechanism 2). Dot-sourced by the scripts of
# this folder; it runs nothing on its own.
#
# The ledger is docs/port-ledger.jsonl, one JSON object per line, one line per ported file:
#
#   source        path in FastMediaSorter, relative to its root, forward slashes
#   sourceSha256  SHA-256 of that file's bytes when it was ported (or last carried), lower-case hex
#   destination   path in this repository, relative to its root, forward slashes
#   portedOn      yyyy-MM-dd
#   destSha256    optional (S0078): SHA-256 of the destination after normalization - line endings
#                  to LF, the package com.sza.streamsplayer renamed back to com.sza.fastmediasorter -
#                  recorded at the port, at every -Refresh and once by the backfill pass. Optional so
#                  readers that do not know it (check-drift.ps1, decide-drift.ps1) keep working.
#   outboundBaseline  yyyy-MM-dd, present when destSha256 was recorded by the one-time backfill
#                  (backfill-outbound.ps1) rather than at a port or a carry: edits of that destination
#                  from before the date are not detectable, later phase B compares by content.
#   carriedOn     yyyy-MM-dd, present once a later FastMediaSorter change was carried across
#   decision      present when a change was deliberately left uncarried:
#                   sourceSha256  the source version the decision is about ("missing" for a removed source)
#                   note          why, in words - mandatory
#                   decidedOn     yyyy-MM-dd
#   outboundJudgment  present when an edit made here was read and judged NOT an outbound change (S0107),
#                  the other direction's counterpart of `decision` (judge-outbound.ps1):
#                   destSha256    the normalized destination version the judgment is about
#                   note          why, in words - mandatory
#                   judgedOn      yyyy-MM-dd
#                  It covers that destination version only: the next edit here is EDITED again until it is
#                  judged too, and a carry (record-port.ps1 -Refresh) drops it with the old baseline.
#
# A row is in step while the source still hashes to sourceSha256. A changed source is drift until someone
# either carries the change (record-port.ps1 -Refresh) or writes the decision (decide-drift.ps1). The
# other direction (S0078): while the destination still hashes (normalized) to destSha256, nothing was
# edited here since the port or the last carry; a destination that differs is an outbound candidate.
#
# The hand-off record of the other direction is docs/port-outbound.jsonl, one JSON object per line, one
# row per hand-off, written by record-outbound.ps1:
#   destination, source  the pair the change belongs to (forward-slash, relative paths, as in the ledger)
#   destSha256           the normalized destination hash the row was recorded against
#   summary              the change in words - mandatory
#   kind                 behaviour | defect | test | doc
#   channel              how it reaches FastMediaSorter (the owner's choice, S0078 question D1)
#   sentOn               yyyy-MM-dd, once the row left this repository
#   fmsRef               the FastMediaSorter ticket id, when one exists
#   status               proposed | sent | accepted | declined | carried
#   note                 mandatory for accepted and declined - never silence

Set-StrictMode -Version Latest

$script:RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$script:DefaultLedger = Join-Path $script:RepoRoot 'docs\port-ledger.jsonl'
$script:DefaultSourceRoot = 'P:\ANDROID\FastMediaSorter_mob_v2'

function Resolve-LedgerPath {
    param([string] $Ledger)
    if ($Ledger) { return $Ledger }
    return $script:DefaultLedger
}

function Resolve-DestinationRoot {
    param([string] $DestinationRoot)
    if (-not $DestinationRoot) { return $script:RepoRoot }
    if (-not (Test-Path -LiteralPath $DestinationRoot -PathType Container)) {
        throw "Destination root '$DestinationRoot' does not exist."
    }
    return (Resolve-Path -LiteralPath $DestinationRoot).Path
}

function Resolve-SourceRoot {
    param([string] $SourceRoot)
    $root = if ($SourceRoot) { $SourceRoot }
            elseif ($env:STREAMSPLAYER_FMS_ROOT) { $env:STREAMSPLAYER_FMS_ROOT }
            else { $script:DefaultSourceRoot }
    if (-not (Test-Path -LiteralPath $root -PathType Container)) {
        throw "FastMediaSorter source root '$root' does not exist. Pass -SourceRoot or set STREAMSPLAYER_FMS_ROOT."
    }
    return (Resolve-Path -LiteralPath $root).Path
}

# Ledger paths are forward-slash, relative and inside their root; anything else would let a row point
# outside the two trees it is meant to relate.
function ConvertTo-LedgerPath {
    param([Parameter(Mandatory)][string] $Path, [Parameter(Mandatory)][string] $What)
    $normal = ($Path -replace '\\', '/').Trim()
    $normal = $normal -replace '^\./', ''
    if ($normal -eq '' -or $normal.StartsWith('/') -or $normal -match '^[A-Za-z]:' -or
        ($normal -split '/') -contains '..') {
        throw "$What path '$Path' must be relative to its repository root and stay inside it."
    }
    return $normal
}

function Get-Sha256 {
    param([Parameter(Mandatory)][string] $FilePath)
    return (Get-FileHash -LiteralPath $FilePath -Algorithm SHA256).Hash.ToLowerInvariant()
}

# The outbound hash (S0078): the destination's SHA-256 after normalization - line endings to LF and the
# package com.sza.streamsplayer renamed back to com.sza.fastmediasorter - so the comparison sees an edit's
# substance, not the mechanical changes every port applies. The fastmediasorter spelling exists nowhere
# in a destination, so the rename cannot collide with a line this product wrote on purpose.
function Get-NormalizedDestinationSha256 {
    param([Parameter(Mandatory)][string] $FilePath)
    $text = [System.IO.File]::ReadAllText($FilePath)
    $text = $text.Replace("`r`n", "`n").Replace("`r", "`n")
    $text = $text.Replace('com.sza.streamsplayer', 'com.sza.fastmediasorter')
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($text)
    return [System.Convert]::ToHexString([System.Security.Cryptography.SHA256]::HashData($bytes)).ToLowerInvariant()
}

function Read-PortLedger {
    param([Parameter(Mandatory)][string] $Path)
    $rows = [System.Collections.Generic.List[object]]::new()
    if (-not (Test-Path -LiteralPath $Path)) { return , $rows }
    $number = 0
    foreach ($line in [System.IO.File]::ReadAllLines($Path)) {
        $number++
        if ([string]::IsNullOrWhiteSpace($line)) { continue }
        try { $row = $line | ConvertFrom-Json -AsHashtable -ErrorAction Stop }
        catch { throw "$Path line ${number}: not valid JSON ($($_.Exception.Message))." }
        foreach ($key in 'source', 'sourceSha256', 'destination', 'portedOn') {
            if (-not $row.ContainsKey($key) -or [string]::IsNullOrWhiteSpace([string]$row[$key])) {
                throw "$Path line ${number}: row has no '$key'."
            }
        }
        if ($row['sourceSha256'] -notmatch '^[0-9a-f]{64}$') {
            throw "$Path line ${number}: sourceSha256 is not a lower-case SHA-256."
        }
        if ($row.ContainsKey('destSha256') -and $row['destSha256'] -notmatch '^[0-9a-f]{64}$') {
            throw "$Path line ${number}: destSha256 is not a lower-case SHA-256."
        }
        if ($row.ContainsKey('outboundBaseline') -and $row['outboundBaseline'] -notmatch '^\d{4}-\d{2}-\d{2}$') {
            throw "$Path line ${number}: outboundBaseline is not yyyy-MM-dd."
        }
        if ($row.ContainsKey('outboundJudgment')) {
            $judgment = $row['outboundJudgment']
            if ($judgment -isnot [System.Collections.IDictionary]) {
                throw "$Path line ${number}: outboundJudgment is not an object."
            }
            if (-not $judgment.Contains('destSha256') -or [string]$judgment['destSha256'] -notmatch '^[0-9a-f]{64}$') {
                throw "$Path line ${number}: outboundJudgment.destSha256 is not a lower-case SHA-256."
            }
            if (-not $judgment.Contains('note') -or [string]::IsNullOrWhiteSpace([string]$judgment['note'])) {
                throw "$Path line ${number}: outboundJudgment has no note - a judgment is the reason, never silence."
            }
            if (-not $judgment.Contains('judgedOn') -or [string]$judgment['judgedOn'] -notmatch '^\d{4}-\d{2}-\d{2}$') {
                throw "$Path line ${number}: outboundJudgment.judgedOn is not yyyy-MM-dd."
            }
        }
        $rows.Add($row)
    }
    return , $rows
}

# Stable order (source, then destination) keeps a diff of the ledger to the rows that changed. Written
# through a temp file so an interrupted run never leaves half a ledger, with LF and no BOM so that the
# committed bytes do not depend on the machine.
function Write-PortLedger {
    param([Parameter(Mandatory)][string] $Path, [Parameter(Mandatory)] $Rows)
    $order = 'source', 'sourceSha256', 'destination', 'portedOn', 'destSha256', 'outboundBaseline', 'carriedOn', 'decision', 'outboundJudgment'
    $sorted = [System.Collections.Generic.List[object]]::new($Rows)
    $sorted.Sort([Comparison[object]] {
        param($a, $b)
        $bySource = [string]::CompareOrdinal($a['source'], $b['source'])
        if ($bySource -ne 0) { $bySource } else { [string]::CompareOrdinal($a['destination'], $b['destination']) }
    })
    $lines = foreach ($row in $sorted) {
        $ordered = [ordered]@{}
        foreach ($key in $order) { if ($row.ContainsKey($key)) { $ordered[$key] = $row[$key] } }
        $ordered | ConvertTo-Json -Compress -Depth 4 -EscapeHandling Default
    }
    $text = if ($lines) { ($lines -join "`n") + "`n" } else { '' }
    $directory = Split-Path -Parent $Path
    if ($directory -and -not (Test-Path -LiteralPath $directory)) { New-Item -ItemType Directory -Path $directory | Out-Null }
    $temp = "$Path.tmp"
    [System.IO.File]::WriteAllText($temp, $text, [System.Text.UTF8Encoding]::new($false))
    Move-Item -LiteralPath $temp -Destination $Path -Force
}

# The one comparison of the ledger with the two trees, shared by check-drift.ps1 and assert-port-drift.ps1 so that
# both judge a row identically. One result per row: State is 'in step', 'decided', 'DRIFT', 'SOURCE GONE' or
# 'NO DEST'; Current is the source file's SHA-256 now, or 'missing'.
function Get-DriftResults {
    param(
        [Parameter(Mandatory)] $Rows,
        [Parameter(Mandatory)][string] $SourceRoot,
        [Parameter(Mandatory)][string] $DestinationRoot
    )
    $results = [System.Collections.Generic.List[object]]::new()
    foreach ($row in $Rows) {
        $sourceFile = Join-Path $SourceRoot $row['source']
        $destinationFile = Join-Path $DestinationRoot $row['destination']
        $current = if (Test-Path -LiteralPath $sourceFile -PathType Leaf) { Get-Sha256 $sourceFile } else { 'missing' }
        $decision = if ($row.ContainsKey('decision')) { $row['decision'] } else { $null }
        $decided = $decision -and $decision['sourceSha256'] -eq $current

        $state = if (-not (Test-Path -LiteralPath $destinationFile -PathType Leaf)) { 'NO DEST' }
                 elseif ($current -eq $row['sourceSha256']) { 'in step' }
                 elseif ($decided) { 'decided' }
                 elseif ($current -eq 'missing') { 'SOURCE GONE' }
                 else { 'DRIFT' }

        $results.Add([pscustomobject]@{
            State       = $state
            Source      = $row['source']
            Destination = $row['destination']
            PortedOn    = if ($row.ContainsKey('carriedOn')) { $row['carriedOn'] } else { $row['portedOn'] }
            Recorded    = $row['sourceSha256']
            Current     = $current
            Decision    = if ($decided) { $decision['note'] } else { $null }
        })
    }
    return , $results
}

function Find-LedgerRow {
    param([Parameter(Mandatory)] $Rows, [Parameter(Mandatory)][string] $Source, [string] $Destination)
    # The leading comma keeps an empty result an empty array: a bare `return @()` unrolls to nothing, and
    # the caller's `.Count` on that $null is an error under strict mode.
    return , @($Rows | Where-Object {
        $_['source'] -eq $Source -and (-not $Destination -or $_['destination'] -eq $Destination)
    })
}

# The one comparison of the other direction (S0078), shared by check-outbound.ps1 so every reader judges a
# row identically. One result per row: State is 'in step', 'EDITED', 'judged', 'NO DEST' or 'NO BASE'; Current
# is the destination's normalized SHA-256 now, or 'missing' when the file is gone; Since is the date from which
# an edit of this destination is detectable (outboundBaseline, else the carry, else the port). 'judged' (S0107)
# is an edited destination whose current version is the one an outboundJudgment of the row was written about:
# read and judged not outbound, kept visible, never listed as a finding; Judgment is its note, JudgedOn its date.
function Get-OutboundResults {
    param(
        [Parameter(Mandatory)] $Rows,
        [Parameter(Mandatory)][string] $DestinationRoot
    )
    $results = [System.Collections.Generic.List[object]]::new()
    foreach ($row in $Rows) {
        $destinationFile = Join-Path $DestinationRoot $row['destination']
        $recorded = if ($row.ContainsKey('destSha256')) { $row['destSha256'] } else { $null }
        $current = if (Test-Path -LiteralPath $destinationFile -PathType Leaf) { Get-NormalizedDestinationSha256 $destinationFile } else { 'missing' }
        $judgment = if ($row.ContainsKey('outboundJudgment')) { $row['outboundJudgment'] } else { $null }
        $judged = $judgment -and $judgment['destSha256'] -eq $current

        $state = if (-not (Test-Path -LiteralPath $destinationFile -PathType Leaf)) { 'NO DEST' }
                 elseif (-not $recorded) { 'NO BASE' }
                 elseif ($current -eq $recorded) { 'in step' }
                 elseif ($judged) { 'judged' }
                 else { 'EDITED' }

        $results.Add([pscustomobject]@{
            State       = $state
            Source      = $row['source']
            Destination = $row['destination']
            Since       = if ($row.ContainsKey('outboundBaseline')) { $row['outboundBaseline'] }
                          elseif ($row.ContainsKey('carriedOn')) { $row['carriedOn'] }
                          else { $row['portedOn'] }
            Recorded    = if ($recorded) { $recorded } else { '' }
            Current     = $current
            Judgment    = if ($state -eq 'judged') { $judgment['note'] } else { $null }
            JudgedOn    = if ($state -eq 'judged') { $judgment['judgedOn'] } else { $null }
        })
    }
    return , $results
}

# ---- the hand-off record of the other direction (S0078): docs/port-outbound.jsonl ----

$script:DefaultOutboundLedger = Join-Path $script:RepoRoot 'docs\port-outbound.jsonl'
$script:OutboundKinds = 'behaviour', 'defect', 'test', 'doc'
$script:OutboundStatuses = 'proposed', 'sent', 'accepted', 'declined', 'carried'

function Resolve-OutboundLedgerPath {
    param([string] $Ledger)
    if ($Ledger) { return $Ledger }
    return $script:DefaultOutboundLedger
}

function Read-PortOutboundLedger {
    param([Parameter(Mandatory)][string] $Path)
    $rows = [System.Collections.Generic.List[object]]::new()
    if (-not (Test-Path -LiteralPath $Path)) { return , $rows }
    $number = 0
    foreach ($line in [System.IO.File]::ReadAllLines($Path)) {
        $number++
        if ([string]::IsNullOrWhiteSpace($line)) { continue }
        try { $row = $line | ConvertFrom-Json -AsHashtable -ErrorAction Stop }
        catch { throw "$Path line ${number}: not valid JSON ($($_.Exception.Message))." }
        foreach ($key in 'destination', 'source', 'summary', 'kind', 'status') {
            if (-not $row.ContainsKey($key) -or [string]::IsNullOrWhiteSpace([string]$row[$key])) {
                throw "$Path line ${number}: row has no '$key'."
            }
        }
        if ($row['destination'] -match '\\' -or $row['source'] -match '\\') {
            throw "$Path line ${number}: paths use forward slashes."
        }
        if ($row['kind'] -notin $script:OutboundKinds) {
            throw "$Path line ${number}: kind '$($row['kind'])' is not one of $($script:OutboundKinds -join ', ')."
        }
        if ($row['status'] -notin $script:OutboundStatuses) {
            throw "$Path line ${number}: status '$($row['status'])' is not one of $($script:OutboundStatuses -join ', ')."
        }
        if ($row.ContainsKey('destSha256') -and $row['destSha256'] -notmatch '^[0-9a-f]{64}$') {
            throw "$Path line ${number}: destSha256 is not a lower-case SHA-256."
        }
        if ($row.ContainsKey('sentOn') -and -not [string]::IsNullOrWhiteSpace([string]$row['sentOn']) -and
            $row['sentOn'] -notmatch '^\d{4}-\d{2}-\d{2}$') {
            throw "$Path line ${number}: sentOn is not yyyy-MM-dd."
        }
        if ($row['status'] -in 'accepted', 'declined' -and
            (-not $row.ContainsKey('note') -or [string]::IsNullOrWhiteSpace([string]$row['note']))) {
            throw "$Path line ${number}: an accepted or declined row is closed by a note, never silence."
        }
        $rows.Add($row)
    }
    return , $rows
}

# ---- the scope manifest of S0081: docs/port-scope.jsonl ----
#
# The manifest says which FastMediaSorter files this product's standing law covers (handoff section 5,
# the donor scope). One JSON object per line, written by write-port-scope.ps1, never by hand:
#
#   prefixes row  the donor scope: `prefixes` are directory prefixes (relative to the FastMediaSorter
#                 root, forward slashes, a trailing slash means "everything under it"), `nameGlobs` are
#                 full-path wildcard rules (`*` inside one path segment, `**` across segments) for the
#                 mixed packages where only stream, broadcast and radio named files belong to the scope.
#   excluded row  a file or glob deliberately not ported: `reason` (sorter-only | view-layer-new-from-
#                 windows | flavor-gated | replaced-by-own | not-applicable), `ref` (the deciding ticket
#                 or document), `decidedOn`, optional `note`.
#   gap row       a file that is a real gap of the sub-program: `ticket` (the Draft ticket that will
#                 carry it), `reason`, `decidedOn`, optional `note`.
#   summary row   the counts at generation time, informational.
#
# The ledger rows (ported files) plus the excluded and gap rows must cover every file under the scope;
# whatever is left is UNPORTED and check-scope.ps1 lists it with exit 1.

$script:DefaultScopeManifest = Join-Path $script:RepoRoot 'docs\port-scope.jsonl'
$script:DefaultScopeDecisions = Join-Path $script:RepoRoot 'docs\port-scope-decisions.jsonl'
$script:ScopeReasons = 'sorter-only', 'view-layer-new-from-windows', 'flavor-gated', 'replaced-by-own', 'not-applicable'
# The reasons that name their deciding source in `ref` (S0081 work item A).
$script:ScopeReasonsNeedingRef = 'view-layer-new-from-windows', 'replaced-by-own'

# A scope path is a directory prefix (trailing slash), an exact file, or a full-path wildcard:
# `**` spans zero or more whole segments, `*` stays inside one segment. Case-insensitive, like Windows.
function ConvertTo-ScopeRegex {
    param([Parameter(Mandatory)][string] $Pattern)
    if (-not $Pattern.Contains('*')) {
        $prefix = $Pattern.EndsWith('/')
        $escaped = [regex]::Escape($Pattern.TrimEnd('/'))
        return [regex]::new('^' + $escaped + $(if ($prefix) { '(/|$)' } else { '$' }), 'IgnoreCase')
    }
    $regex = ''
    $segments = $Pattern.Split('/')
    for ($i = 0; $i -lt $segments.Count; $i++) {
        $segment = $segments[$i]
        $isLast = $i -eq $segments.Count - 1
        if ($segment -eq '**') {
            if ($isLast) { $regex = $regex.TrimEnd('/') + '(?:/.*)?' }
            else { $regex += '(?:[^/]+/)*' }
            continue
        }
        $escaped = [regex]::Escape($segment)
        $escaped = $escaped.Replace('\*', '[^/]*').Replace('\?', '[^/]')
        if ($isLast) { $regex += $escaped }
        else { $regex += $escaped + '/' }
    }
    return [regex]::new('^' + $regex + '$', 'IgnoreCase')
}

function Test-ScopePath {
    param([Parameter(Mandatory)][string] $Path, [Parameter(Mandatory)][string] $Pattern)
    if ($Pattern.Contains('*')) { return (ConvertTo-ScopeRegex $Pattern).IsMatch($Path) }
    if ($Pattern.EndsWith('/')) { return $Path.StartsWith($Pattern, [StringComparison]::OrdinalIgnoreCase) }
    return $Path -eq $Pattern
}

function Read-PortScopeManifest {
    param([Parameter(Mandatory)][string] $Path)
    if (-not (Test-Path -LiteralPath $Path)) {
        throw "Scope manifest '$Path' does not exist. Generate it with write-port-scope.ps1."
    }
    $prefixes = $null; $excluded = [System.Collections.Generic.List[object]]::new()
    $gaps = [System.Collections.Generic.List[object]]::new(); $summary = $null
    $number = 0
    foreach ($line in [System.IO.File]::ReadAllLines($Path)) {
        $number++
        if ([string]::IsNullOrWhiteSpace($line)) { continue }
        try { $row = $line | ConvertFrom-Json -AsHashtable -ErrorAction Stop }
        catch { throw "$Path line ${number}: not valid JSON ($($_.Exception.Message))." }
        if (-not $row.ContainsKey('kind')) { throw "$Path line ${number}: row has no 'kind'." }
        switch ($row['kind']) {
            'prefixes' {
                if ($null -ne $prefixes) { throw "$Path line ${number}: more than one prefixes row." }
                foreach ($key in 'prefixes', 'nameGlobs') {
                    if (-not $row.ContainsKey($key) -or @($row[$key]).Count -eq 0) {
                        throw "$Path line ${number}: prefixes row has no '$key'."
                    }
                }
                $prefixes = $row
            }
            'excluded' {
                foreach ($key in 'path', 'reason', 'decidedOn') {
                    if (-not $row.ContainsKey($key) -or [string]::IsNullOrWhiteSpace([string]$row[$key])) {
                        throw "$Path line ${number}: excluded row has no '$key'."
                    }
                }
                if ($row['reason'] -notin $script:ScopeReasons) {
                    throw "$Path line ${number}: reason '$($row['reason'])' is not one of $($script:ScopeReasons -join ', ')."
                }
                $excluded.Add($row)
            }
            # gap rows: path, ticket, decidedOn (validated above); a reason is optional.
            'gap' {
                foreach ($key in 'path', 'ticket', 'decidedOn') {
                    if (-not $row.ContainsKey($key) -or [string]::IsNullOrWhiteSpace([string]$row[$key])) {
                        throw "$Path line ${number}: gap row has no '$key'."
                    }
                }
                $gaps.Add($row)
            }
            'summary' { $summary = $row }
            default { throw "$Path line ${number}: unknown kind '$($row['kind'])." }
        }
    }
    if ($null -eq $prefixes) { throw "${Path}: no prefixes row." }
    return [pscustomobject]@{ Prefixes = $prefixes; Excluded = $excluded; Gaps = $gaps; Summary = $summary }
}

function Read-PortScopeDecisions {
    param([Parameter(Mandatory)][string] $Path)
    if (-not (Test-Path -LiteralPath $Path)) {
        throw "Scope decisions '$Path' does not exist. It is the hand-authored input of write-port-scope.ps1."
    }
    $rows = [System.Collections.Generic.List[object]]::new()
    $number = 0
    foreach ($line in [System.IO.File]::ReadAllLines($Path)) {
        $number++
        if ([string]::IsNullOrWhiteSpace($line)) { continue }
        try { $row = $line | ConvertFrom-Json -AsHashtable -ErrorAction Stop }
        catch { throw "$Path line ${number}: not valid JSON ($($_.Exception.Message))." }
        if (-not $row.ContainsKey('kind') -or $row['kind'] -notin 'excluded', 'gap') {
            throw "$Path line ${number}: kind must be 'excluded' or 'gap'."
        }
        foreach ($key in 'path', 'decidedOn') {
            if (-not $row.ContainsKey($key) -or [string]::IsNullOrWhiteSpace([string]$row[$key])) {
                throw "$Path line ${number}: row has no '$key'."
            }
        }
        if ($row['kind'] -eq 'excluded') {
            if (-not $row.ContainsKey('reason') -or [string]::IsNullOrWhiteSpace([string]$row['reason'])) {
                throw "$Path line ${number}: an excluded row carries its reason."
            }
            if ($row['reason'] -notin $script:ScopeReasons) {
                throw "$Path line ${number}: reason '$($row['reason'])' is not one of $($script:ScopeReasons -join ', ')."
            }
            if ($row['reason'] -in $script:ScopeReasonsNeedingRef -and
                (-not $row.ContainsKey('ref') -or [string]::IsNullOrWhiteSpace([string]$row['ref']))) {
                throw "$Path line ${number}: reason '$($row['reason'])' carries its deciding source in 'ref'."
            }
        } elseif ($row.ContainsKey('reason') -and $row['reason'] -notin $script:ScopeReasons) {
            throw "$Path line ${number}: reason '$($row['reason'])' is not one of $($script:ScopeReasons -join ', ')."
        }
        if ($row['kind'] -eq 'gap' -and
            (-not $row.ContainsKey('ticket') -or [string]::IsNullOrWhiteSpace([string]$row['ticket']))) {
            throw "$Path line ${number}: a gap row names its ticket."
        }
        if ($row['decidedOn'] -notmatch '^\d{4}-\d{2}-\d{2}$') {
            throw "$Path line ${number}: decidedOn is not yyyy-MM-dd."
        }
        $rows.Add($row)
    }
    return , $rows
}

# The scope's static roots: the literal head of every rule, up to the first wildcard. A rule without a
# wildcard and without a trailing slash names one exact file (IsFile), everything else a directory the
# walk descends into. A missing exact-file root is fine (the donor deleted the file); a missing directory
# root is a manifest that no longer matches the tree - the caller turns that into "could not run".
function Get-ScopeRoots {
    param([Parameter(Mandatory)] $PrefixesRow)
    $seen = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    $roots = [System.Collections.Generic.List[object]]::new()
    foreach ($rule in @($PrefixesRow['prefixes']) + @($PrefixesRow['nameGlobs'])) {
        if (-not $rule.Contains('*')) {
            $root = $rule.TrimEnd('/')
            $isFile = -not $rule.EndsWith('/')
        } else {
            $literal = @()
            foreach ($segment in $rule.Split('/')) {
                if ($segment -match '\*') { break }
                $literal += $segment
            }
            if ($literal.Count -eq 0) { continue }
            $root = $literal -join '/'
            $isFile = $false
        }
        if ($seen.Add($root)) { $roots.Add([pscustomobject]@{ Root = $root; IsFile = $isFile }) }
    }
    return , ($roots | Sort-Object { $_.Root.Length })
}

function Get-ScopeFiles {
    param(
        [Parameter(Mandatory)][string] $SourceRoot,
        [Parameter(Mandatory)] $PrefixesRow
    )
    $dirPrefixes = @($PrefixesRow['prefixes'])
    $globRules = @($PrefixesRow['nameGlobs']) | ForEach-Object { ConvertTo-ScopeRegex $_ }
    $inScope = [System.Collections.Generic.List[string]]::new()
    $missingRoots = [System.Collections.Generic.List[string]]::new()

    foreach ($root in (Get-ScopeRoots $PrefixesRow)) {
        $full = Join-Path $SourceRoot ($root.Root -replace '/', '\')
        if (-not (Test-Path -LiteralPath $full)) {
            if (-not $root.IsFile) { $missingRoots.Add($root.Root) }
            continue
        }
        $item = Get-Item -LiteralPath $full
        if (-not $item.PSIsContainer) { $inScope.Add($root.Root); continue }
        # Manual stack walk so build and .gradle trees are never entered.
        $stack = [System.Collections.Generic.Stack[string]]::new()
        $stack.Push($full)
        while ($stack.Count -gt 0) {
            $dir = $stack.Pop()
            foreach ($child in (Get-ChildItem -LiteralPath $dir -Force)) {
                if ($child.PSIsContainer) {
                    if ($child.Name -in 'build', '.gradle') { continue }
                    $stack.Push($child.FullName)
                } else {
                    $rel = $child.FullName.Substring($SourceRoot.Length + 1) -replace '\\', '/'
                    $hit = $false
                    foreach ($p in $dirPrefixes) {
                        if ($rel.StartsWith($p, [StringComparison]::OrdinalIgnoreCase)) { $hit = $true; break }
                    }
                    if (-not $hit) {
                        foreach ($g in $globRules) { if ($g.IsMatch($rel)) { $hit = $true; break } }
                    }
                    if ($hit) { $inScope.Add($rel) }
                }
            }
        }
    }
    return [pscustomobject]@{ Files = ($inScope | Sort-Object -Unique); MissingRoots = $missingRoots }
}

# Row order is the caller's and is match precedence: a specific row must come before a broad glob that
# would swallow it. The field order of the S0081 specification keeps a diff of the manifest to the rows
# that changed; written through a temp file with LF and no BOM, as the port ledger. Array-valued fields
# (prefixes, nameGlobs, coverage) keep the key order the caller built the row with.
function Write-PortScopeManifest {
    param([Parameter(Mandatory)][string] $Path, [Parameter(Mandatory)] $Rows)
    $order = 'kind', 'schema', 'source', 'ticket', 'path', 'reason', 'ref', 'decidedOn', 'note'
    $lines = foreach ($row in $Rows) {
        $ordered = [ordered]@{}
        foreach ($key in $order) {
            if ($row.Contains($key) -and -not [string]::IsNullOrWhiteSpace([string]$row[$key])) { $ordered[$key] = $row[$key] }
        }
        foreach ($key in $row.Keys) {
            if ($ordered.Contains($key)) { continue }
            $value = $row[$key]
            if ($value -is [System.Collections.IEnumerable] -and $value -isnot [string]) { $ordered[$key] = $value }
        }
        # Whatever is left (the summary row's own counts) keeps the caller's key order.
        foreach ($key in $row.Keys) {
            if (-not $ordered.Contains($key)) { $ordered[$key] = $row[$key] }
        }
        $ordered | ConvertTo-Json -Compress -Depth 6 -EscapeHandling Default
    }
    $text = if ($lines) { ($lines -join "`n") + "`n" } else { '' }
    $directory = Split-Path -Parent $Path
    if ($directory -and -not (Test-Path -LiteralPath $directory)) { New-Item -ItemType Directory -Path $directory | Out-Null }
    $temp = "$Path.tmp"
    [System.IO.File]::WriteAllText($temp, $text, [System.Text.UTF8Encoding]::new($false))
    Move-Item -LiteralPath $temp -Destination $Path -Force
}

# Stable order (destination, then source) and the field order of the S0078 specification keep a diff of the
# record to the rows that changed; written through a temp file with LF and no BOM, as the port ledger.
function Write-PortOutboundLedger {
    param([Parameter(Mandatory)][string] $Path, [Parameter(Mandatory)] $Rows)
    $order = 'destination', 'source', 'destSha256', 'summary', 'kind', 'channel', 'sentOn', 'fmsRef', 'status', 'note'
    $sorted = [System.Collections.Generic.List[object]]::new($Rows)
    $sorted.Sort([Comparison[object]] {
        param($a, $b)
        $byDestination = [string]::CompareOrdinal($a['destination'], $b['destination'])
        if ($byDestination -ne 0) { $byDestination } else { [string]::CompareOrdinal($a['source'], $b['source']) }
    })
    $lines = foreach ($row in $sorted) {
        $ordered = [ordered]@{}
        foreach ($key in $order) { if ($row.Keys -contains $key -and -not [string]::IsNullOrWhiteSpace([string]$row[$key])) { $ordered[$key] = $row[$key] } }
        $ordered | ConvertTo-Json -Compress -Depth 4 -EscapeHandling Default
    }
    $text = if ($lines) { ($lines -join "`n") + "`n" } else { '' }
    $directory = Split-Path -Parent $Path
    if ($directory -and -not (Test-Path -LiteralPath $directory)) { New-Item -ItemType Directory -Path $directory | Out-Null }
    $temp = "$Path.tmp"
    [System.IO.File]::WriteAllText($temp, $text, [System.Text.UTF8Encoding]::new($false))
    Move-Item -LiteralPath $temp -Destination $Path -Force
}

# Find the spec file of a gap ticket (STRMOB-0183). A decisions row names its ticket by the id it had when it was written; since the
# ticket prefix change of 2026-11-19 (STRMOB-0164) the spec may carry the new id, or sit in PLAN/DONE. Tried in order: the id as
# written (PLAN, PLAN/DONE), the journal record whose id or formerIds holds it (its `file`), the S#### -> STRMOB-#### rule.
# Returns the repository-relative path of the first spec found, or $null.
function Find-TicketSpec {
    param(
        [Parameter(Mandatory)][string] $Ticket,
        [Parameter(Mandatory)][string] $Root
    )
    $candidates = [System.Collections.Generic.List[string]]::new()
    $candidates.Add($Ticket)
    $journal = Join-Path $Root 'PLAN\spec-catalog.jsonl'
    if (Test-Path -LiteralPath $journal) {
        foreach ($line in [System.IO.File]::ReadLines($journal)) {
            if (-not $line.Contains($Ticket)) { continue }
            $rec = $null
            try { $rec = $line | ConvertFrom-Json } catch { continue }
            $former = if ($rec.PSObject.Properties.Name -contains 'formerIds') { @($rec.formerIds) } else { @() }
            if ($rec.id -eq $Ticket -or $former -contains $Ticket) {
                if ($rec.id -ne $Ticket) { $candidates.Add([string]$rec.id) }
                if ($rec.PSObject.Properties.Name -contains 'file' -and $rec.file) {
                    $filePath = Join-Path $Root (([string]$rec.file) -replace '/', '\')
                    if (Test-Path -LiteralPath $filePath) { return [string]$rec.file }
                }
            }
        }
    }
    if ($Ticket -match '^S(\d{4})$') { $candidates.Add("STRMOB-$($Matches[1])") }
    foreach ($id in $candidates) {
        foreach ($dir in 'PLAN', 'PLAN\DONE') {
            $hit = @(Get-ChildItem -Path (Join-Path $Root "$dir\${id}_*.md") -ErrorAction SilentlyContinue) | Select-Object -First 1
            if ($hit) { return ($hit.FullName.Substring($Root.Length).TrimStart('\') -replace '\\', '/') }
        }
    }
    return $null
}