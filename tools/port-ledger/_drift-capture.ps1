# Drift becomes a ticket (S0092 work item 2): the helpers that turn the new findings of
# assert-port-drift.ps1 into batches, one Draft ticket per batch, and know which findings already carry
# a ticket. Dot-sourced by assert-port-drift.ps1; it has no entry point of its own.
#
# A finding is a capture item with a stable key:
#   DRIFT|SOURCE GONE|NO DEST <source> @ <12 hex of the current source hash>   (an uncarried ledger row)
#   UNPORTED <source path>                                                      (a donor-scope file, S0081)
#   NEW IN FMS <feature id>                                                     (an inventory record, S0081)
# A captured Draft lists its items one per line, `- port-drift-item: <key>`, so the tickets themselves are the
# record: a key found in any spec under PLAN/ (open or closed) is ticketed and is not captured again. The
# next FastMediaSorter change to a source file changes the hash in its key, so it is new again.

Set-StrictMode -Version Latest

$script:DriftItemPrefix = '- port-drift-item: '

function New-DriftItem {
    param([string] $Kind, [string] $Key, [string] $Batch)
    return [pscustomobject]@{ Kind = $Kind; Key = $Key; Batch = $Batch }
}

# The batch of a donor path that has no ledger row: the module its tree maps to.
function Get-SourceBatch([string] $Source) {
    if ($Source -match '^app_v2/') { return 'phone' }
    if ($Source -match '^(wear|watchface)/') { return $Matches[1] }
    return 'other'
}

# key -> ticket id, for every `- port-drift-item:` line of every spec under PLAN/ (PLAN/DONE included).
function Get-TicketedDriftItems {
    param([Parameter(Mandatory)][string] $Root)
    $found = @{}
    $plan = Join-Path $Root 'PLAN'
    if (-not (Test-Path -LiteralPath $plan -PathType Container)) { return $found }
    foreach ($file in Get-ChildItem -LiteralPath $plan -Recurse -File -Filter 'S*.md') {
        if ($file.Name -match '^(STRMOB-\d{4}|S\d{4})_') { $ticket = $Matches[1] } else { continue }
        foreach ($line in [System.IO.File]::ReadLines($file.FullName)) {
            if (-not $line.StartsWith($script:DriftItemPrefix)) { continue }
            $key = $line.Substring($script:DriftItemPrefix.Length).Trim()
            if ($key -and -not $found.ContainsKey($key)) { $found[$key] = $ticket }
        }
    }
    return $found
}

# port-drift-carry-<batch>-<yyyymmdd>, with -2, -3 .. when a ticket of that name already exists (a second
# capture on the same day for the same batch).
function Get-DriftSlug {
    param([string] $Root, [string] $Batch, [string] $Date)
    $base = 'port-drift-carry-{0}-{1}' -f $Batch, ($Date -replace '-', '')
    $slug = $base
    $number = 1
    $plan = Join-Path $Root 'PLAN'
    while ((Test-Path -LiteralPath $plan -PathType Container) -and
           @(Get-ChildItem -LiteralPath $plan -Recurse -File -Filter "S*_$slug.md" |
             Where-Object { $_.Name -match "^(STRMOB-\d{4}|S\d{4})_$([regex]::Escape($slug))\.md$" }).Count -gt 0) {
        $number++
        $slug = "$base-$number"
    }
    return $slug
}

# One batch per area, the items ordered by key. Returns an array of { Batch, Slug, Items }.
function Get-DriftBatches {
    param($Items, [string] $Root, [string] $Date)
    $batches = @()
    foreach ($group in @($Items | Group-Object Batch | Sort-Object Name)) {
        $batches += [pscustomobject]@{
            Batch = $group.Name
            Slug  = (Get-DriftSlug $Root $group.Name $Date)
            Items = @($group.Group | Sort-Object Key)
        }
    }
    return , $batches
}

# The words of the Draft ticket: what changed, what each kind of item asks for, and the item lines.
function Get-DriftDraftText {
    param($Batch, [string] $Date)
    $kinds = @($Batch.Items | ForEach-Object { $_.Kind } | Select-Object -Unique)
    $lines = [System.Collections.Generic.List[string]]::new()
    $lines.Add("Port drift carry - $($Batch.Batch) - $Date")
    $lines.Add('')
    $lines.Add("Captured by tools/port-ledger/assert-port-drift.ps1 on $Date (S0092). FastMediaSorter changed after the port, or added something that the port ledger and the scope and feature manifests do not account for. The standing law (CLAUDE.md section 2, mechanism 2) asks that nothing stays uncarried and unrecorded: every item below ends carried, decided or recorded as an exclusion or a gap.")
    $lines.Add('')
    $lines.Add('What each kind of item asks for:')
    if ($kinds | Where-Object { $_ -in 'DRIFT', 'SOURCE GONE', 'NO DEST' }) {
        $lines.Add('- DRIFT, SOURCE GONE, NO DEST: carry the change (port it by hand, then `record-port.ps1 -Refresh`) or decide it (`decide-drift.ps1 -Note`); a baseline line is accepted debt, not an answer.')
    }
    if ($kinds -contains 'UNPORTED') {
        $lines.Add('- UNPORTED: port the file (`record-port.ps1`), or write an excluded or gap row for it in docs/port-scope-decisions.jsonl and regenerate docs/port-scope.jsonl with `write-port-scope.ps1`.')
    }
    if ($kinds -contains 'NEW IN FMS') {
        $lines.Add('- NEW IN FMS: add a row for the feature id to docs/feature-parity.jsonl (`present` with a pointer that exists, `excluded` or `not-applicable` with a reason, `gap` with its ticket).')
    }
    $lines.Add('')
    $lines.Add("Items ($($Batch.Items.Count)):")
    foreach ($item in $Batch.Items) { $lines.Add($script:DriftItemPrefix + $item.Key) }
    return ($lines -join "`n") + "`n"
}

# Writes the Draft text of one batch under <Root>/temp/port-drift/<yyyymmdd>/ (scratch, gitignored); returns the path.
function Write-DriftDraftFile {
    param([string] $Root, $Batch, [string] $Date)
    $directory = Join-Path $Root ('temp/port-drift/' + ($Date -replace '-', ''))
    New-Item -ItemType Directory -Path $directory -Force | Out-Null
    $path = Join-Path $directory "draft-$($Batch.Slug).txt"
    [System.IO.File]::WriteAllText($path, (Get-DriftDraftText $Batch $Date), [System.Text.UTF8Encoding]::new($false))
    return $path
}

# The arguments of one capture: the harness forwarder to the sza plugin's spec-draft, or a stand-in script.
function Get-DriftCaptureArguments {
    param([string] $Root, $Batch, [string] $TextFile, [string] $DraftScript)
    $complexity = "medium - $($Batch.Items.Count) item(s) captured by the drift gate, sized by count only; the spec pass rewrites it"
    $tail = @('-Project', $Root, '-Slug', $Batch.Slug, '-TextFile', $TextFile, '-Complexity', $complexity)
    if ($DraftScript) { return @('-NoProfile', '-File', $DraftScript) + $tail }
    return @('-NoProfile', '-File', (Join-Path $script:RepoRoot 'tools/harness.ps1'), 'portfolio/spec-draft') + $tail
}

function Format-DriftCommand([string[]] $Arguments) {
    $quoted = $Arguments | ForEach-Object { if ($_ -match '[\s"]') { '"' + $_.Replace('"', '\"') + '"' } else { $_ } }
    return 'pwsh ' + ($quoted -join ' ')
}
