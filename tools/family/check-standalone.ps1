#requires -Version 7.0
<#
.SYNOPSIS
    Predicate E2 of the family end state (S0083): the product tree has no coupling to the donor product.

.DESCRIPTION
    "Standalone apps" (handoff section 9 items 4 and 5, CLAUDE.md section 3) means this repository builds, installs and
    updates without FastMediaSorter. The static half of that is two greps over what git sees, tracked or untracked and
    not ignored:

      R1  the donor package `com.sza.fastmediasorter` (or its path form `com/sza/fastmediasorter`) in any file outside
          the places that are allowed to name it: docs/, PLAN/, tools/port-ledger/ (the ledger carries the rename),
          tools/family/ (this check and its self-test) and the root *.md files.
      R2  a build-script coupling: in a Gradle script, a version catalog or gradle.properties, on a line that is not a
          comment, the donor's name (any case), an `includeBuild(` of anything but build-logic, a drive-letter path or
          a path that leaves the repository (`../` other than `../gradle/`).

    What it does not prove, and says so: runtime independence (a hosted link or a downloaded asset that lives in the
    donor's repository, a resource named after the donor), the build in a tree that has no donor beside it, and the
    handoff section 9 device items 1-3. The donor-name mentions of the product sources are counted on a note line and
    never judged: a family cross-link or a ticket reference is not coupling.

    Exit codes (CHECK-VERDICT): 0 no finding; 1 at least one finding; 2 could not verify (not a git checkout, git
    failed). The last line on stdout is the verdict line.

.PARAMETER RepoRoot
    Repository root; default two levels above this script's folder. The self-test names a throw-away repository.

.EXAMPLE
    pwsh -NoProfile -File tools/family/check-standalone.ps1
#>
[CmdletBinding()]
param([string]$RepoRoot = '')

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = if ($RepoRoot) { $RepoRoot } else { Join-Path $PSScriptRoot '../..' }
$root = [IO.Path]::GetFullPath($root).TrimEnd('\', '/')

function Exit-Verdict([int]$Code, [string]$Line) {
    Write-Host $Line
    exit $Code
}

# Where the donor package may be named: the records of the port, the tickets and the documents.
$allowedPrefixes = @('docs/', 'PLAN/', 'tools/port-ledger/', 'tools/family/')
function Test-Allowed([string]$Path) {
    foreach ($prefix in $allowedPrefixes) { if ($Path.StartsWith($prefix, [StringComparison]::Ordinal)) { return $true } }
    return ($Path -notmatch '/' -and $Path -match '\.md$')
}

$listed = & git -C $root ls-files --cached --others --exclude-standard 2>&1
if ($LASTEXITCODE -ne 0) {
    Exit-Verdict 2 "check-standalone: COULD NOT VERIFY (git ls-files failed in ${root}: $($listed -join ' '))"
}
$files = @($listed | ForEach-Object { ([string]$_).Trim('"') } | Where-Object { $_ } |
        Where-Object { Test-Path -LiteralPath (Join-Path $root $_) -PathType Leaf })

$findings = [Collections.Generic.List[string]]::new()

# R1 - the donor package outside the allowed places.
$packagePattern = 'com[./]sza[./]fastmediasorter'
$grepR1 = & git -C $root grep -I -n --untracked --exclude-standard -E $packagePattern 2>&1
if ($LASTEXITCODE -gt 1) {
    Exit-Verdict 2 "check-standalone: COULD NOT VERIFY (git grep failed: $($grepR1 -join ' '))"
}
foreach ($hit in @($grepR1 | Where-Object { $_ })) {
    $text = [string]$hit
    $path = ($text -split ':', 2)[0]
    if (-not (Test-Allowed $path)) { $findings.Add("R1 ${text}") }
}

# R2 - a coupling in a build script.
$buildFile = '(\.gradle|\.gradle\.kts|\.toml|\.properties)$'
$comment = '^\s*(//|#|\*|/\*)'
$couplings = @(
    '(?i)fastmediasorter',
    'includeBuild\(\s*(file\()?\s*"(?!build-logic")',
    '(?<![A-Za-z0-9])[A-Z]:[\\/]',
    '\.\./(?!gradle/)'
)
foreach ($path in $files) {
    if ($path -notmatch $buildFile) { continue }
    if ($path -match '\.properties$' -and $path -ne 'gradle.properties') { continue }
    $number = 0
    foreach ($line in [IO.File]::ReadAllLines((Join-Path $root $path))) {
        $number++
        if ($line -match $comment) { continue }
        foreach ($pattern in $couplings) {
            if ($line -match $pattern) { $findings.Add("R2 ${path}:${number}: $($line.Trim())"); break }
        }
    }
}

# Note, never judged: product sources that name the donor (comments, ticket references, family links).
$noteRoots = @('phone', 'wear', 'watchface', 'exchange-core', 'build-logic') | Where-Object { Test-Path -LiteralPath (Join-Path $root $_) }
$mentions = 0
if (@($noteRoots).Count -gt 0) {
    $named = & git -C $root grep -I -l -i --untracked --exclude-standard 'fastmediasorter' -- @($noteRoots) 2>&1
    if ($LASTEXITCODE -le 1) { $mentions = @($named | Where-Object { $_ }).Count }
}
Write-Host "note: $mentions product source file(s) name the donor (comments, ticket references, family links, resource names); not coupling, not judged here"
Write-Host 'note: not proven here - runtime independence (hosted links, downloaded assets), a build with no donor tree beside it, handoff section 9 items 1-3 (device)'

if ($findings.Count -gt 0) {
    foreach ($finding in $findings) { Write-Host "  $finding" }
    Exit-Verdict 1 "check-standalone: FAIL ($($findings.Count) finding(s) in $($files.Count) files)"
}
Exit-Verdict 0 "check-standalone: PASS ($($files.Count) files scanned, 0 findings)"
