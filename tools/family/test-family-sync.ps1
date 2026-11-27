#requires -Version 7.0
<#
.SYNOPSIS
    Self-test of the family end-state tools (S0083): assert-family-sync.ps1 and check-standalone.ps1, on a throw-away
    tree in the system temp folder.

.DESCRIPTION
    Runs the real scripts as child processes, so the exit codes and the verdict line are what a release run sees.
    Touches nothing in this repository and nothing in the donor. Exit 0 when every check holds.

    Groups, so each half can be measured on its own (the aggregator cases spawn a process per fake step):
      Mixed       one manifest of nine predicates: every verdict a step can take, the precedence, rule 9, the splat
                  of a single switch argument
      Rollup      the roll-up of a predicate and of the aggregate, one fact per run: a missing tool, an unchecked
                  scope, an advisory, the exit code 4, -Only, a bad argument
      Standalone  check-standalone.ps1 on a throw-away git repository: a clean tree, one of every finding, no checkout
      All         the three (default)

    Verdict line: `family-sync-selftest: PASS (<n> checks)` and exit 0, or `FAIL` and exit 1.

.PARAMETER Group
    Mixed | Rollup | Standalone | All.
#>
[CmdletBinding(PositionalBinding = $false)]
param([ValidateSet('Mixed', 'Rollup', 'Standalone', 'All')][string]$Group = 'All')

$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$work = Join-Path ([IO.Path]::GetTempPath()) ('family-sync-test-' + [guid]::NewGuid().ToString('N').Substring(0, 8))
$fake = Join-Path $work 'fake'
New-Item -ItemType Directory -Path $fake -Force | Out-Null

$script:checks = 0
$script:failures = 0
function Check([string]$Name, [bool]$Condition, [string]$Detail = '') {
    $script:checks++
    if ($Condition) { Write-Host "  ok    $Name" }
    else { $script:failures++; Write-Host "  FAIL  $Name $Detail" -ForegroundColor Red }
}

function Write-Fake([string]$Name, [string]$Body) {
    [IO.File]::WriteAllText((Join-Path $fake $Name), $Body.Replace("`r`n", "`n"), [Text.UTF8Encoding]::new($false))
}

function Invoke-Aggregator($Predicates, [string[]]$Extra = @()) {
    $manifest = Join-Path $work ('manifest-' + [guid]::NewGuid().ToString('N').Substring(0, 6) + '.json')
    [IO.File]::WriteAllText($manifest, (ConvertTo-Json -InputObject @{ predicates = $Predicates } -Depth 8), [Text.UTF8Encoding]::new($false))
    $lines = @(& pwsh -NoProfile -File (Join-Path $here 'assert-family-sync.ps1') -RepoRoot $work -Manifest $manifest -CanonRoot $work @Extra 2>&1 | ForEach-Object { "$_" })
    return [pscustomobject]@{ Exit = $LASTEXITCODE; Text = ($lines -join "`n"); Last = ($lines | Where-Object { $_.Trim() } | Select-Object -Last 1) }
}

function Step([string]$Name, [string]$Script, [string[]]$StepArgs = @(), [string]$Rule = '') {
    $step = @{ name = $Name; script = $Script; args = $StepArgs }
    if ($Rule) { $step.advisoryRule = $Rule }
    return $step
}
function Predicate([string]$Id, $Steps) { return @{ id = $Id; title = "title-$($Id.ToLowerInvariant())"; steps = @($Steps) } }
function Verdict-Of($Run, [string]$Id, [string]$Word) { return [bool]($Run.Text -match "(?m)^$Id\s+$([regex]::Escape($Word))\s+title-$($Id.ToLowerInvariant())") }

try {
    Write-Fake 'ok.ps1' "Write-Host 'ok: PASS (fake)'; exit 0"
    Write-Fake 'fail.ps1' "Write-Host 'fail: FAIL (fake)'; exit 1"
    Write-Fake 'cnv.ps1' "Write-Host 'cnv: COULD NOT VERIFY (fake)'; exit 2"
    Write-Fake 'advisory.ps1' "Write-Host 'advisory: PASS WITH ADVISORIES (1)'; exit 3"
    Write-Fake 'four.ps1' "Write-Host 'four: not looked at yet'; exit 4"
    Write-Fake 'seven.ps1' "Write-Host 'seven: odd'; exit 7"
    Write-Fake 'unchecked.ps1' "Write-Host 'gate: PASS (3 rows; scope NOT CHECKED)'; exit 0"
    Write-Fake 'mark.ps1' "Set-Content -LiteralPath (Join-Path `$PSScriptRoot 'ran.txt') -Value 'ran'; Write-Host 'mark: PASS (fake)'; exit 0"
    Write-Fake 'warnings.ps1' "Write-Host 'WARN SZA-AAA1 first'; Write-Host 'WARN SZA-AAA1 second'; Write-Host 'WARN SZA-BBB2 third'; Write-Host 'compliance: 0 error(s), 3 warning(s)'; exit 0"
    Write-Fake 'release-switch.ps1' "param([switch]`$Release); if (`$Release) { Write-Host 'switch: PASS (release)'; exit 0 } else { Write-Host 'switch: FAIL (no switch)'; exit 1 }"

    if ($Group -in @('Mixed', 'All')) {
        Write-Host 'group Mixed'
        $run = Invoke-Aggregator @(
            (Predicate 'P1' @((Step 'ok' 'fake/ok.ps1'), (Step 'switch' 'fake/release-switch.ps1' @('-Release'))))
            (Predicate 'P2' @((Step 'missing' 'fake/not-there.ps1')))
            (Predicate 'P3' @(@{ name = 'later'; pending = 'S9999 item 2' }))
            (Predicate 'P4' @((Step 'fail' 'fake/fail.ps1'), (Step 'mark' 'fake/mark.ps1')))
            (Predicate 'P5' @((Step 'unchecked' 'fake/unchecked.ps1')))
            (Predicate 'P6' @((Step 'advisory' 'fake/advisory.ps1')))
            (Predicate 'P7' @((Step 'warnings' 'fake/warnings.ps1' @() '^WARN (SZA-[A-Z0-9]+)')))
            (Predicate 'P8' @((Step 'cnv' 'fake/cnv.ps1')))
            (Predicate 'P9' @((Step 'seven' 'fake/seven.ps1'))))
        Check 'a passing predicate is PASS, a single switch argument reaches its tool' (Verdict-Of $run 'P1' 'PASS') $run.Text
        Check 'a missing tool is NOT CHECKED' (Verdict-Of $run 'P2' 'NOT CHECKED') $run.Text
        Check 'a step whose owner ticket has not built it is NOT CHECKED' (Verdict-Of $run 'P3' 'NOT CHECKED') $run.Text
        Check 'exit 1 is FAIL' (Verdict-Of $run 'P4' 'FAIL') $run.Text
        Check 'a step after a failing one still ran (rule 9)' (Test-Path -LiteralPath (Join-Path $fake 'ran.txt'))
        Check 'a PASS that names an unchecked scope is NOT CHECKED, never PASS' (Verdict-Of $run 'P5' 'NOT CHECKED') $run.Text
        Check 'exit 3 is PASS WITH ADVISORIES' (Verdict-Of $run 'P6' 'PASS WITH ADVISORIES') $run.Text
        Check 'compliance warnings are advisories named by rule id' ($run.Text -match 'advisory P7 warnings: SZA-AAA1 x2, SZA-BBB2 x1') $run.Text
        Check 'exit 2 is COULD NOT VERIFY' (Verdict-Of $run 'P8' 'COULD NOT VERIFY') $run.Text
        Check 'an unknown exit code is FAIL' (Verdict-Of $run 'P9' 'FAIL') $run.Text
        Check 'a FAIL beside unverified predicates makes the aggregate FAIL, exit 1' ($run.Exit -eq 1 -and $run.Last -eq 'assert-family-sync: FAIL (2: P4, P9)') "exit $($run.Exit): $($run.Last)"
        Check 'every step quotes the last line of its child' ($run.Text -match '> fail: FAIL \(fake\)' -and $run.Text -match '> not built yet - S9999 item 2')
    }

    if ($Group -in @('Rollup', 'All')) {
        Write-Host 'group Rollup'
        $run = Invoke-Aggregator @((Predicate 'P1' @((Step 'ok' 'fake/ok.ps1'))), (Predicate 'P2' @((Step 'ok' '{canon}/fake/ok.ps1'))))
        Check 'all predicates pass: PASS, exit 0, the {canon} token expands' ($run.Exit -eq 0 -and $run.Last -eq 'assert-family-sync: PASS (2 predicates)') "exit $($run.Exit): $($run.Last)"

        $run = Invoke-Aggregator @((Predicate 'P1' @((Step 'ok' 'fake/ok.ps1'))), (Predicate 'P2' @((Step 'ok' 'fake/ok.ps1'), (Step 'missing' 'fake/not-there.ps1'))))
        Check 'one missing tool: COULD NOT VERIFY, exit 2, never PASS' ($run.Exit -eq 2 -and $run.Last -eq 'assert-family-sync: COULD NOT VERIFY (1: P2)') "exit $($run.Exit): $($run.Last)"

        $run = Invoke-Aggregator @((Predicate 'P1' @((Step 'ok' 'fake/ok.ps1'))), (Predicate 'P2' @((Step 'unchecked' 'fake/unchecked.ps1'))))
        Check 'an unchecked scope alone: COULD NOT VERIFY, exit 2' ($run.Exit -eq 2 -and $run.Last -eq 'assert-family-sync: COULD NOT VERIFY (1: P2)') "exit $($run.Exit): $($run.Last)"

        $run = Invoke-Aggregator @((Predicate 'P1' @((Step 'ok' 'fake/ok.ps1'))), (Predicate 'P2' @((Step 'advisory' 'fake/advisory.ps1'))))
        Check 'an advisory alone: PASS WITH ADVISORIES, exit 0' ($run.Exit -eq 0 -and $run.Last -eq 'assert-family-sync: PASS WITH ADVISORIES (1: P2)') "exit $($run.Exit): $($run.Last)"

        $run = Invoke-Aggregator @((Predicate 'P1' @((Step 'four' 'fake/four.ps1'))))
        Check 'the reserved exit 4 is converted to COULD NOT VERIFY, exit 2' ($run.Exit -eq 2 -and (Verdict-Of $run 'P1' 'COULD NOT VERIFY')) "exit $($run.Exit): $($run.Last)"

        $both = @((Predicate 'P1' @((Step 'ok' 'fake/ok.ps1'))), (Predicate 'P2' @((Step 'ok' 'fake/ok.ps1'))))
        $run = Invoke-Aggregator $both @('-Only', 'P1')
        Check '-Only never answers PASS: the unselected predicate is NOT RUN, exit 2' ($run.Exit -eq 2 -and (Verdict-Of $run 'P2' 'NOT RUN') -and $run.Last -eq 'assert-family-sync: COULD NOT VERIFY (1: P2)') "exit $($run.Exit): $($run.Last)"

        $run = Invoke-Aggregator $both @('-Only', 'P7')
        Check 'an unknown predicate id is COULD NOT VERIFY, exit 2, the verdict line is owed' ($run.Exit -eq 2 -and $run.Last -match '^assert-family-sync: COULD NOT VERIFY \(unknown predicate id: P7') "exit $($run.Exit): $($run.Last)"

        $lines = @(& pwsh -NoProfile -File (Join-Path $here 'assert-family-sync.ps1') -RepoRoot $work -Manifest (Join-Path $work 'absent.json') 2>&1 | ForEach-Object { "$_" })
        Check 'an absent manifest is COULD NOT VERIFY, exit 2' ($LASTEXITCODE -eq 2 -and ($lines | Select-Object -Last 1) -match '^assert-family-sync: COULD NOT VERIFY \(manifest not found')
    }

    if ($Group -in @('Standalone', 'All')) {
        Write-Host 'group Standalone'
        $repo = Join-Path $work 'repo'
        foreach ($dir in 'phone/src/main/kotlin', 'wear/src/main/kotlin', 'docs', 'tools/port-ledger', 'build-logic', 'gradle') {
            New-Item -ItemType Directory -Path (Join-Path $repo $dir) -Force | Out-Null
        }
        function Put([string]$Path, [string]$Text) { [IO.File]::WriteAllText((Join-Path $repo $Path), $Text.Replace("`r`n", "`n"), [Text.UTF8Encoding]::new($false)) }
        & git -C $repo init -q 2>&1 | Out-Null
        Put 'phone/src/main/kotlin/A.kt' "package com.sza.streamsplayer`n`nclass A`n"
        Put 'docs/note.md' "The donor package com.sza.fastmediasorter is renamed.`n"
        Put 'tools/port-ledger/x.ps1' "# renames com.sza.fastmediasorter back`n"
        Put 'README.md' "Origin: com.sza.fastmediasorter.`n"
        Put 'settings.gradle.kts' "includeBuild(`"build-logic`")`n// includeBuild(`"../FastMediaSorter_mob_v2`")`n"
        Put 'build-logic/settings.gradle.kts' "from(files(`"../gradle/libs.versions.toml`"))`n"
        Put 'gradle/libs.versions.toml' "# pins follow FastMediaSorter`n[versions]`nkotlin = `"2.0.0`"`n"
        Put 'gradle.properties' "# builds on C:\Users\x and P:\y`norg.gradle.jvmargs=-Xmx2g`n"

        $lines = @(& pwsh -NoProfile -File (Join-Path $here 'check-standalone.ps1') -RepoRoot $repo 2>&1 | ForEach-Object { "$_" })
        $code = $LASTEXITCODE
        Check 'a clean tree passes: the donor named in docs, the ledger tools, a root md, a comment and a donor-free path' ($code -eq 0 -and ($lines | Select-Object -Last 1) -match '^check-standalone: PASS \(\d+ files scanned, 0 findings\)') ($lines -join "`n")

        Put 'phone/src/main/kotlin/B.kt' "import com.sza.fastmediasorter.core.Thing`n"
        Put 'wear/src/main/kotlin/C.kt' "val p = `"com/sza/fastmediasorter/x`"`n"
        Put 'build.gradle.kts' "dependencies { implementation(files(`"../FastMediaSorter_mob_v2/lib.jar`")) }`n"
        $settings = [IO.File]::ReadAllText((Join-Path $repo 'settings.gradle.kts')) + "includeBuild(`"../sibling`")`n"
        Put 'settings.gradle.kts' $settings
        Put 'gradle.properties' "org.gradle.project.cache=P:/shared`n"
        $lines = @(& pwsh -NoProfile -File (Join-Path $here 'check-standalone.ps1') -RepoRoot $repo 2>&1 | ForEach-Object { "$_" })
        $code = $LASTEXITCODE
        $text = $lines -join "`n"
        Check 'one finding of every kind is FAIL, exit 1' ($code -eq 1 -and ($lines | Select-Object -Last 1) -match '^check-standalone: FAIL \(5 finding\(s\)') $text
        Check 'R1 names the package form and the path form in product sources' ($text -match 'R1 phone/src/main/kotlin/B\.kt:1' -and $text -match 'R1 wear/src/main/kotlin/C\.kt:1') $text
        Check 'R2 names a donor name, an escaping include, a path that leaves the repository and a drive path' ($text -match 'R2 build\.gradle\.kts:1' -and $text -match 'R2 settings\.gradle\.kts:3' -and $text -match 'R2 gradle\.properties:1') $text
        Check 'the unproven half is stated on a note line' ($text -match 'note: not proven here - runtime independence')

        $empty = Join-Path $work 'not-a-checkout'
        New-Item -ItemType Directory -Path $empty -Force | Out-Null
        $lines = @(& pwsh -NoProfile -File (Join-Path $here 'check-standalone.ps1') -RepoRoot $empty 2>&1 | ForEach-Object { "$_" })
        Check 'no git checkout is COULD NOT VERIFY, exit 2' ($LASTEXITCODE -eq 2 -and ($lines | Select-Object -Last 1) -match '^check-standalone: COULD NOT VERIFY') ($lines -join "`n")
    }
}
finally {
    Remove-Item -LiteralPath $work -Recurse -Force -ErrorAction SilentlyContinue
}

if ($script:failures -gt 0) {
    Write-Host "family-sync-selftest: FAIL ($($script:failures) of $($script:checks) checks)"
    exit 1
}
Write-Host "family-sync-selftest: PASS ($($script:checks) checks)"
exit 0
