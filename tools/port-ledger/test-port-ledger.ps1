#requires -Version 7.0
<#
.SYNOPSIS
    Self-test of the port ledger tools, on a throw-away source tree and ledger in the temp folder.

.DESCRIPTION
    Exercises the whole life of a row - port, in step, drift, decision, a second change, carry, removal -
    through the real scripts as child processes, so the exit codes are the ones a release run would see.
    Touches nothing in this repository and nothing in FastMediaSorter. Exit 0 when every check holds.
#>
[CmdletBinding(PositionalBinding = $false)]
param()

$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$work = Join-Path ([System.IO.Path]::GetTempPath()) ("port-ledger-test-" + [guid]::NewGuid().ToString('N').Substring(0, 8))
$source = Join-Path $work 'fms'
$destination = Join-Path $work 'sp'
$ledger = Join-Path $work 'ledger.jsonl'
New-Item -ItemType Directory -Path "$source/app/src", "$destination/phone/src" -Force | Out-Null

$failures = 0
function Check([string] $Name, [bool] $Condition, [string] $Detail = '') {
    if ($Condition) { Write-Host "  ok    $Name" }
    else { $script:failures++; Write-Host "  FAIL  $Name $Detail" -ForegroundColor Red }
}
function Run([string] $Script, [string[]] $Arguments) {
    $output = & pwsh -NoProfile -File (Join-Path $here $Script) @Arguments 2>&1 | Out-String
    return [pscustomobject]@{ Exit = $LASTEXITCODE; Output = $output }
}
$common = @('-SourceRoot', $source, '-Ledger', $ledger, '-DestinationRoot', $destination)
$commonNoDest = @('-SourceRoot', $source, '-Ledger', $ledger)

try {
    # --- an empty ledger is green
    $r = Run 'check-drift.ps1' $common
    Check 'an absent ledger is in step' ($r.Exit -eq 0) $r.Output
    [System.IO.File]::WriteAllText($ledger, '')
    $r = Run 'check-drift.ps1' $common
    Check 'an empty ledger is in step' ($r.Exit -eq 0 -and $r.Output -match 'OK: nothing uncarried') $r.Output

    # --- port two files
    [System.IO.File]::WriteAllText("$source/app/src/A.kt", "class A { fun a() = 1 }`n")
    [System.IO.File]::WriteAllText("$source/app/src/B.kt", "class B`n")
    [System.IO.File]::WriteAllText("$destination/phone/src/A.kt", "class A { fun a() = 1 }`n")
    [System.IO.File]::WriteAllText("$destination/phone/src/B.kt", "class B`n")

    $r = Run 'record-port.ps1' ($common + @('-Source', 'app/src/B.kt', '-Destination', 'phone/src/B.kt', '-Date', '2026-10-02'))
    Check 'port B' ($r.Exit -eq 0) $r.Output
    $r = Run 'record-port.ps1' ($common + @('-Source', 'app\src\A.kt', '-Destination', 'phone\src\A.kt', '-Date', '2026-10-02'))
    Check 'port A (backslashes are normalised)' ($r.Exit -eq 0) $r.Output

    $lines = Get-Content -LiteralPath $ledger
    Check 'two rows, ordered by source' ($lines.Count -eq 2 -and $lines[0] -like '{"source":"app/src/A.kt"*' -and $lines[1] -like '{"source":"app/src/B.kt"*')
    $expectedHash = (Get-FileHash -LiteralPath "$source/app/src/A.kt" -Algorithm SHA256).Hash.ToLowerInvariant()
    Check 'the recorded hash is the SHA-256 of the source bytes' ($lines[0] -like "*`"sourceSha256`":`"$expectedHash`"*")
    Check 'LF line endings, no BOM' (([System.IO.File]::ReadAllBytes($ledger) | Select-Object -First 1) -eq [byte][char]'{' -and
        -not ([System.IO.File]::ReadAllText($ledger)).Contains("`r"))

    $r = Run 'record-port.ps1' ($common + @('-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt'))
    Check 'the same pair twice is refused' ($r.Exit -eq 2 -and $r.Output -match 'already has') $r.Output
    $r = Run 'record-port.ps1' ($common + @('-Source', 'app/src/B.kt', '-Destination', 'phone/src/A.kt'))
    Check 'one destination, one source' ($r.Exit -eq 2 -and $r.Output -match 'one destination has one source') $r.Output
    $r = Run 'record-port.ps1' ($common + @('-Source', 'app/src/A.kt', '-Destination', 'phone/src/Missing.kt'))
    Check 'a destination that is not there is refused' ($r.Exit -eq 2 -and $r.Output -match 'does not exist') $r.Output
    $r = Run 'record-port.ps1' ($common + @('-Source', '../escape.kt', '-Destination', 'phone/src/A.kt'))
    Check 'a path that leaves its root is refused' ($r.Exit -eq 2 -and $r.Output -match 'stay inside') $r.Output

    $r = Run 'check-drift.ps1' $common
    Check 'in step right after the port' ($r.Exit -eq 0 -and $r.Output -match '2 in step') $r.Output

    # --- FastMediaSorter changes A: drift
    [System.IO.File]::WriteAllText("$source/app/src/A.kt", "class A { fun a() = 2 }`n")
    $r = Run 'check-drift.ps1' $common
    Check 'a changed source is drift (exit 1, listed)' ($r.Exit -eq 1 -and $r.Output -match 'DRIFT\s+app/src/A\.kt' -and $r.Output -notmatch 'DRIFT\s+app/src/B\.kt') $r.Output
    $r = Run 'check-drift.ps1' ($common + @('-Json'))
    $json = $r.Output | ConvertFrom-Json
    Check 'json report counts' ($r.Exit -eq 1 -and $json.rows -eq 2 -and $json.inStep -eq 1 -and $json.uncarried.Count -eq 1)

    # --- the decision
    $r = Run 'decide-drift.ps1' ($commonNoDest + @('-Source', 'app/src/A.kt', '-Note', 'n/a'))
    Check 'a one-word note is not a decision' ($r.Exit -eq 2) $r.Output
    $r = Run 'decide-drift.ps1' ($commonNoDest + @('-Source', 'app/src/B.kt', '-Note', 'B has not changed at all'))
    Check 'an unchanged file has nothing to decide' ($r.Exit -eq 2 -and $r.Output -match 'nothing to decide') $r.Output
    $r = Run 'decide-drift.ps1' ($commonNoDest + @('-Source', 'app/src/A.kt', '-Note', 'The change is the sorter-only branch of the fix.'))
    Check 'a written decision is accepted' ($r.Exit -eq 0) $r.Output
    $r = Run 'check-drift.ps1' $common
    Check 'a decided change is not uncarried, and its note is shown' ($r.Exit -eq 0 -and $r.Output -match 'decided\s+app/src/A\.kt' -and $r.Output -match 'sorter-only') $r.Output

    # --- the decision covers one source version only
    [System.IO.File]::WriteAllText("$source/app/src/A.kt", "class A { fun a() = 3 }`n")
    $r = Run 'check-drift.ps1' $common
    Check 'a second change is drift again' ($r.Exit -eq 1 -and $r.Output -match 'DRIFT\s+app/src/A\.kt') $r.Output

    # --- carry it
    [System.IO.File]::WriteAllText("$destination/phone/src/A.kt", "class A { fun a() = 3 }`n")
    $r = Run 'record-port.ps1' ($common + @('-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt', '-Refresh', '-Date', '2026-10-09'))
    Check 'carry is recorded' ($r.Exit -eq 0) $r.Output
    $row = (Get-Content -LiteralPath $ledger | Select-Object -First 1) | ConvertFrom-Json
    Check 'the row keeps portedOn, gains carriedOn, loses the old decision' ($row.portedOn -eq '2026-10-02' -and $row.carriedOn -eq '2026-10-09' -and $null -eq $row.decision)
    $r = Run 'check-drift.ps1' $common
    Check 'in step after the carry' ($r.Exit -eq 0 -and $r.Output -match '2 in step') $r.Output

    # --- the source file disappears
    Remove-Item -LiteralPath "$source/app/src/B.kt"
    $r = Run 'check-drift.ps1' $common
    Check 'a removed source is reported' ($r.Exit -eq 1 -and $r.Output -match 'SOURCE GONE\s+app/src/B\.kt') $r.Output
    $r = Run 'decide-drift.ps1' ($commonNoDest + @('-Source', 'app/src/B.kt', '-Note', 'FastMediaSorter folded B into A; we keep B.'))
    Check 'a removal can be decided' ($r.Exit -eq 0) $r.Output
    $r = Run 'check-drift.ps1' $common
    Check 'a decided removal is not uncarried' ($r.Exit -eq 0) $r.Output

    # --- the destination disappears
    Remove-Item -LiteralPath "$destination/phone/src/A.kt"
    $r = Run 'check-drift.ps1' $common
    Check 'a missing destination is reported' ($r.Exit -eq 1 -and $r.Output -match 'NO DEST\s+app/src/A\.kt') $r.Output

    # --- the check cannot run
    $r = Run 'check-drift.ps1' @('-SourceRoot', (Join-Path $work 'nowhere'), '-Ledger', $ledger)
    Check 'a missing source root is exit 2, not a green' ($r.Exit -eq 2) $r.Output
    [System.IO.File]::WriteAllText($ledger, "not json`n")
    $r = Run 'check-drift.ps1' $common
    Check 'a malformed ledger is exit 2, not a green' ($r.Exit -eq 2 -and $r.Output -match 'not valid JSON') $r.Output

    # --- the port drift gate (S0073): helpers. The ledger rows are written directly from file contents, so a case
    # --- costs one child process, the gate itself. The baseline and its stand-in for the committed copy are files.
    $gate = Join-Path $work 'gate'
    $gs = Join-Path $gate 'fms'
    $gd = Join-Path $gate 'sp'
    $gl = Join-Path $gate 'ledger.jsonl'
    $gb = Join-Path $gate 'baseline.txt'
    $gc = Join-Path $gate 'committed.txt'
    New-Item -ItemType Directory -Path "$gs/app/src", "$gd/phone/src" -Force | Out-Null
    function Sha([string] $Text) {
        return [System.Convert]::ToHexString([System.Security.Cryptography.SHA256]::HashData([System.Text.Encoding]::UTF8.GetBytes($Text))).ToLowerInvariant()
    }
    function SetSource([string] $Name, [string] $Text) {
        [System.IO.File]::WriteAllText("$gs/app/src/$Name.kt", $Text)
        [System.IO.File]::WriteAllText("$gd/phone/src/$Name.kt", $Text)
    }
    # One item per row: the file name, the content the row recorded, and optionally the content a decision covers.
    function SetLedger([object[]] $Items) {
        $lines = foreach ($item in $Items) {
            $row = [ordered]@{ source = "app/src/$($item[0]).kt"; sourceSha256 = (Sha $item[1]); destination = "phone/src/$($item[0]).kt"; portedOn = '2026-10-02' }
            if ($item.Count -gt 2) { $row['decision'] = [ordered]@{ sourceSha256 = (Sha $item[2]); note = 'The change is the sorter-only branch.'; decidedOn = '2026-11-13' } }
            $row | ConvertTo-Json -Compress
        }
        [System.IO.File]::WriteAllText($gl, $(if ($lines) { (@($lines) -join "`n") + "`n" } else { '' }))
    }
    function BaselineLine([string] $Name, [string] $Text) { return "app/src/$Name.kt|$(Sha $Text)|2026-11-13" }
    function SetBaseline([string[]] $Lines, [string[]] $CommittedLines = $null) {
        $text = (@('# test baseline') + $Lines) -join "`n"
        [System.IO.File]::WriteAllText($gb, $text + "`n")
        $committedText = if ($null -eq $CommittedLines) { $text } else { (@('# test baseline') + $CommittedLines) -join "`n" }
        [System.IO.File]::WriteAllText($gc, $committedText + "`n")
    }
    function Gate([string[]] $Extra = @()) {
        return Run 'assert-port-drift.ps1' (@('-SourceRoot', $gs, '-Ledger', $gl, '-DestinationRoot', $gd, '-Baseline', $gb, '-CommittedBaseline', $gc) + $Extra)
    }

    # --- the port drift gate, part 1: accepted debt, new drift, a stale line, a rise, the release mode, an empty ledger
    SetSource 'A' 'A2'
    SetSource 'B' 'B1'
    SetLedger @(@('A', 'A1'), @('B', 'B1'))
    SetBaseline @(BaselineLine 'A' 'A2')
    $r = Gate
    Check 'drift that the baseline accepts passes, and the scope is reported as not checked' ($r.Exit -eq 0 -and $r.Output -match '(?m)^assert-port-drift: PASS \(.*scope NOT CHECKED\)\s*$' -and $r.Output -match 'scope manifest: not present') $r.Output
    Check 'the verdict line is the last line' (($r.Output -split '\r?\n' | Where-Object { $_.Trim() } | Select-Object -Last 1) -match '^assert-port-drift: PASS')

    SetSource 'B' 'B2'
    $r = Gate
    Check 'new drift outside the baseline fails and names the file' ($r.Exit -eq 1 -and $r.Output -match 'NEW-DRIFT\s+DRIFT app/src/B\.kt' -and $r.Output -notmatch 'NEW-DRIFT\s+DRIFT app/src/A\.kt' -and $r.Output -match '(?m)^assert-port-drift: FAIL \(1 finding\(s\)') $r.Output

    SetSource 'B' 'B1'
    SetSource 'A' 'A3'
    $r = Gate
    Check 'a second change to an accepted source is new drift and leaves a stale line' ($r.Exit -eq 1 -and $r.Output -match 'NEW-DRIFT\s+DRIFT app/src/A\.kt.*baseline line is for' -and $r.Output -match 'STALE-BASELINE\s+app/src/A\.kt: superseded') $r.Output

    SetSource 'A' 'A2'
    SetLedger @(@('A', 'A2'), @('B', 'B1'))
    $r = Gate
    Check 'a baseline line whose change was carried is stale: the baseline only falls' ($r.Exit -eq 1 -and $r.Output -match 'STALE-BASELINE\s+app/src/A\.kt: carried or decided' -and $r.Output -notmatch 'NEW-DRIFT') $r.Output

    SetLedger @(@('A', 'A1'), @('B', 'B1'))
    SetBaseline @(BaselineLine 'A' 'A2') @()
    $r = Gate
    Check 'a baseline line that the committed copy lacks is a rise' ($r.Exit -eq 1 -and $r.Output -match 'BASELINE-RISE\s+app/src/A\.kt\|' -and $r.Output -notmatch 'NEW-DRIFT') $r.Output

    SetBaseline @(BaselineLine 'A' 'A2')
    $r = Gate @('-Release')
    Check '-Release ignores the baseline: accepted drift is still a failure' ($r.Exit -eq 1 -and $r.Output -match 'UNCARRIED\s+DRIFT app/src/A\.kt' -and $r.Output -match '(?m)^assert-port-drift: FAIL \(1 uncarried row\(s\), the baseline is ignored') $r.Output

    SetSource 'A' 'A1'
    $r = Run 'assert-port-drift.ps1' @('-SourceRoot', $gs, '-Ledger', $gl, '-DestinationRoot', $gd, '-Baseline', (Join-Path $gate 'no-such-baseline.txt'), '-Release')
    Check '-Release passes when nothing is uncarried, and reads no baseline' ($r.Exit -eq 0 -and $r.Output -match 'assert-port-drift: PASS \(.*release') $r.Output

    SetLedger @()
    SetBaseline @()
    $r = Gate
    Check 'an empty ledger passes' ($r.Exit -eq 0 -and $r.Output -match 'assert-port-drift: PASS \(0 row\(s\)') $r.Output

    # --- the port drift gate, part 2: a decision, a removed source, the summary, the cases that cannot run, the age
    SetSource 'A' 'A2'
    SetSource 'B' 'B1'
    SetLedger @(@('A', 'A1', 'A2'), @('B', 'B1'))
    SetBaseline @()
    $r = Gate
    Check 'a decided change is not uncarried and needs no baseline line' ($r.Exit -eq 0 -and $r.Output -match '1 decided') $r.Output

    SetSource 'A' 'A1'
    [System.IO.File]::WriteAllText("$gd/phone/src/D.kt", 'D1')
    SetLedger @(@('A', 'A1'), @('B', 'B1'), @('D', 'D1'))
    SetBaseline @("app/src/D.kt|missing|2026-11-13")
    $r = Gate
    Check 'a removed source that the baseline accepts passes' ($r.Exit -eq 0 -and $r.Output -match 'SOURCE GONE 1' -and $r.Output -match '1 uncarried row\(s\) accepted') $r.Output
    SetBaseline @()
    $r = Gate
    Check 'a removed source outside the baseline fails' ($r.Exit -eq 1 -and $r.Output -match 'NEW-DRIFT\s+SOURCE GONE app/src/D\.kt') $r.Output

    SetLedger @(@('A', 'A1'), @('B', 'B1'))
    SetSource 'A' 'A2'
    SetBaseline @(BaselineLine 'A' 'A2')
    $r = Gate @('-Summary', '-CatalogRoot', (Join-Path $gate 'no-catalog'))
    Check '-Summary prints the family sync status, the contract sync and the outbound lines' ($r.Exit -eq 0 -and $r.Output -match 'Family sync status' -and $r.Output -match 'uncarried: 1 of 2 row\(s\)' -and $r.Output -match 'by module: phone 1, wear 0, watchface 0, exchange-core 0, other 0' -and $r.Output -match 'baseline: 1 line\(s\) covering 1 row\(s\)' -and $r.Output -match 'newest uncarried change' -and $r.Output -match 'contract sync: not run' -and $r.Output -match 'outbound check:') $r.Output

    $r = Run 'assert-port-drift.ps1' @('-SourceRoot', (Join-Path $gate 'nowhere'), '-Ledger', $gl, '-DestinationRoot', $gd, '-Baseline', $gb, '-CommittedBaseline', $gc)
    Check 'a missing source root is COULD NOT VERIFY (exit 2), not a green' ($r.Exit -eq 2 -and $r.Output -match '(?m)^assert-port-drift: COULD NOT VERIFY') $r.Output
    $r = Run 'assert-port-drift.ps1' @('-SourceRoot', $gs, '-Ledger', $gl, '-DestinationRoot', $gd, '-Baseline', $gb)
    Check 'a baseline with no committed copy to compare with is COULD NOT VERIFY' ($r.Exit -eq 2 -and $r.Output -match 'COULD NOT VERIFY.*-CommittedBaseline') $r.Output

    SetBaseline @('app/src/A.kt|not-a-hash|2026-11-13')
    $r = Gate
    Check 'a malformed baseline line is a finding' ($r.Exit -eq 1 -and $r.Output -match 'BAD-BASELINE\s+baseline line 2') $r.Output

    # The age: the oldest commit that touched an uncarried source since the port date, in a throw-away git repository.
    $gg = Join-Path $gate 'git-fms'
    New-Item -ItemType Directory -Path "$gg/app/src" -Force | Out-Null
    $gitIdentity = @('-c', 'user.name=test', '-c', 'user.email=test@example.invalid', '-c', 'commit.gpgsign=false')
    git -C $gg init -q *> $null
    [System.IO.File]::WriteAllText("$gg/app/src/A.kt", 'A1')
    $env:GIT_AUTHOR_DATE = $env:GIT_COMMITTER_DATE = '2026-10-01T12:00:00'
    git -C $gg add -A *> $null
    git -C $gg @gitIdentity commit -q -m 'port point' *> $null
    [System.IO.File]::WriteAllText("$gg/app/src/A.kt", 'A2')
    $env:GIT_AUTHOR_DATE = $env:GIT_COMMITTER_DATE = '2026-10-20T12:00:00'
    git -C $gg add -A *> $null
    git -C $gg @gitIdentity commit -q -m 'later change' *> $null
    Remove-Item Env:GIT_AUTHOR_DATE, Env:GIT_COMMITTER_DATE
    SetLedger @(,@('A', 'A1'))
    SetBaseline @(BaselineLine 'A' 'A2')
    $r = Run 'assert-port-drift.ps1' @('-SourceRoot', $gg, '-Ledger', $gl, '-DestinationRoot', $gd, '-Baseline', $gb, '-CommittedBaseline', $gc, '-WithAge', '-CatalogRoot', (Join-Path $gate 'no-catalog'))
    Check '-WithAge names the oldest uncarried change since the port date' ($r.Exit -eq 0 -and $r.Output -match 'oldest uncarried change .*: 2026-10-20 app/src/A\.kt') $r.Output

    # --- the other direction (S0078): destSha256 at the port, the backfill, check-outbound, record-outbound.
    # --- A destination written the way a port writes it (CRLF line endings, the package renamed) hashes,
    # --- after normalization, to the same text the source holds: destSha256 equals the source text's hash.
    $ob = Join-Path $work 'outbound'
    $obs = Join-Path $ob 'fms'
    $obd = Join-Path $ob 'sp'
    $obl = Join-Path $ob 'ledger.jsonl'
    $obo = Join-Path $ob 'outbound.jsonl'
    New-Item -ItemType Directory -Path "$obs/app/src", "$obd/phone/src" -Force | Out-Null
    $portText = "package com.sza.fastmediasorter`n`nclass A { fun a() = 1 }`n"
    [System.IO.File]::WriteAllText("$obs/app/src/A.kt", $portText)
    [System.IO.File]::WriteAllText("$obd/phone/src/A.kt", $portText.Replace('com.sza.fastmediasorter', 'com.sza.streamsplayer').Replace("`n", "`r`n"))
    $r = Run 'record-port.ps1' @('-SourceRoot', $obs, '-Ledger', $obl, '-DestinationRoot', $obd, '-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt', '-Date', '2026-10-02')
    Check 'port the row for the outbound cases' ($r.Exit -eq 0) $r.Output
    $row = (Get-Content -LiteralPath $obl) | ConvertFrom-Json
    $portTextHash = Sha $portText
    Check 'record-port writes destSha256 of the normalized destination (LF, package renamed back)' ($row.destSha256 -eq $portTextHash) "destSha256 $($row.destSha256)"
    Check 'a port records no outboundBaseline (its hash dates from the port)' ($null -eq $row.outboundBaseline)

    $r = Run 'check-outbound.ps1' @('-Ledger', $obl, '-DestinationRoot', $obd)
    Check 'a fresh port is in step outbound: CRLF and the rename are not an edit' ($r.Exit -eq 0 -and $r.Output -match 'no destination edited here') $r.Output

    # --- an edit made here is listed, and only that row
    [System.IO.File]::WriteAllText("$obd/phone/src/A.kt", $portText.Replace('com.sza.fastmediasorter', 'com.sza.streamsplayer').Replace("fun a() = 1", "fun a() = 2"))
    [System.IO.File]::WriteAllText("$obs/app/src/B.kt", 'B1')
    [System.IO.File]::WriteAllText("$obd/phone/src/B.kt", 'B1')
    $r = Run 'record-port.ps1' @('-SourceRoot', $obs, '-Ledger', $obl, '-DestinationRoot', $obd, '-Source', 'app/src/B.kt', '-Destination', 'phone/src/B.kt', '-Date', '2026-10-02')
    Check 'port the second row' ($r.Exit -eq 0) $r.Output
    $r = Run 'check-outbound.ps1' @('-Ledger', $obl, '-DestinationRoot', $obd)
    Check 'a destination edited here is listed (exit 1); the unedited one is not' ($r.Exit -eq 1 -and $r.Output -match 'EDITED\s+phone/src/A\.kt' -and $r.Output -notmatch 'phone/src/B\.kt') $r.Output
    $r = Run 'check-outbound.ps1' (@('-Ledger', $obl, '-DestinationRoot', $obd) + @('-Json'))
    $json = $r.Output | ConvertFrom-Json
    Check 'outbound json report counts' ($r.Exit -eq 1 -and $json.rows -eq 2 -and $json.inStep -eq 1 -and $json.edited -eq 1)

    # --- carrying a FastMediaSorter change re-records the destination hash and drops the backfill marker
    $carriedText = "package com.sza.fastmediasorter`n`nclass A { fun a() = 3 }`n"
    [System.IO.File]::WriteAllText("$obs/app/src/A.kt", $carriedText)
    [System.IO.File]::WriteAllText("$obd/phone/src/A.kt", $carriedText.Replace('com.sza.fastmediasorter', 'com.sza.streamsplayer'))
    $r = Run 'record-port.ps1' @('-SourceRoot', $obs, '-Ledger', $obl, '-DestinationRoot', $obd, '-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt', '-Refresh', '-Date', '2026-11-13')
    Check 'the carry records the new destSha256' ($r.Exit -eq 0) $r.Output
    $row = (Get-Content -LiteralPath $obl | Where-Object { $_ -match 'app/src/A\.kt' }) | ConvertFrom-Json
    Check 'destSha256 follows the carried destination' ($row.destSha256 -eq (Sha $carriedText))
    $r = Run 'check-outbound.ps1' @('-Ledger', $obl, '-DestinationRoot', $obd)
    Check 'nothing edited here after the carry' ($r.Exit -eq 0) $r.Output

    # --- the backfill: rows recorded before phase A get destSha256 with the outboundBaseline date
    [System.IO.File]::WriteAllText("$obs/app/src/C.kt", 'C1')
    [System.IO.File]::WriteAllText("$obd/phone/src/C.kt", 'C1')
    $oldRow = [ordered]@{ source = 'app/src/C.kt'; sourceSha256 = (Sha 'C1'); destination = 'phone/src/C.kt'; portedOn = '2026-10-02' }
    [System.IO.File]::WriteAllText($obl, ((Get-Content -LiteralPath $obl) + ($oldRow | ConvertTo-Json -Compress)) -join "`n")
    $r = Run 'backfill-outbound.ps1' @('-Ledger', $obl, '-DestinationRoot', $obd, '-Date', '2026-11-13')
    Check 'the backfill records the missing hash and reports the rest' ($r.Exit -eq 0 -and $r.Output -match 'recorded now: 1; already carried destSha256: 2') $r.Output
    $row = (Get-Content -LiteralPath $obl | Where-Object { $_ -match 'app/src/C\.kt' }) | ConvertFrom-Json
    Check 'the backfilled row carries destSha256 and outboundBaseline' ($row.destSha256 -eq (Sha 'C1') -and $row.outboundBaseline -eq '2026-11-13')
    $before = [System.IO.File]::ReadAllText($obl)
    $r = Run 'backfill-outbound.ps1' @('-Ledger', $obl, '-DestinationRoot', $obd, '-Date', '2026-11-14')
    Check 'the backfill is idempotent and never moves a hash to absorb an edit' ($r.Exit -eq 0 -and [System.IO.File]::ReadAllText($obl) -eq $before) $r.Output

    # --- a row without destSha256 is NO BASE; a missing destination is NO DEST
    [System.IO.File]::WriteAllText("$obs/app/src/D.kt", 'D1')
    [System.IO.File]::WriteAllText("$obd/phone/src/D.kt", 'D1')
    [System.IO.File]::WriteAllText($obl, ((Get-Content -LiteralPath $obl) +
        (@{ source = 'app/src/D.kt'; sourceSha256 = (Sha 'D1'); destination = 'phone/src/D.kt'; portedOn = '2026-10-02' } | ConvertTo-Json -Compress)) -join "`n")
    $r = Run 'check-outbound.ps1' @('-Ledger', $obl, '-DestinationRoot', $obd)
    Check 'a row with no recorded hash cannot be judged: NO BASE' ($r.Exit -eq 1 -and $r.Output -match 'NO BASE\s+phone/src/D\.kt') $r.Output
    $r = Run 'backfill-outbound.ps1' @('-Ledger', $obl, '-DestinationRoot', $obd, '-Date', '2026-11-13')
    Check 'the backfill records the row' ($r.Exit -eq 0 -and $r.Output -match 'recorded now: 1') $r.Output
    Remove-Item -LiteralPath "$obd/phone/src/D.kt"
    $r = Run 'check-outbound.ps1' @('-Ledger', $obl, '-DestinationRoot', $obd)
    Check 'a missing destination is NO DEST in the outbound run too' ($r.Exit -eq 1 -and $r.Output -match 'NO DEST\s+phone/src/D\.kt') $r.Output
    $r = Run 'check-outbound.ps1' @('-Ledger', (Join-Path $ob 'nowhere.jsonl'), '-DestinationRoot', $obd)
    Check 'an absent ledger is in step outbound by definition' ($r.Exit -eq 0) $r.Output
    [System.IO.File]::WriteAllText($obl, "not json`n")
    $r = Run 'check-outbound.ps1' @('-Ledger', $obl, '-DestinationRoot', $obd)
    Check 'a malformed ledger is exit 2 outbound, not a green' ($r.Exit -eq 2 -and $r.Output -match 'not valid JSON') $r.Output

    # --- record-outbound: the hand-off record
    [System.IO.File]::WriteAllText($obl, @(@{ source = 'app/src/A.kt'; sourceSha256 = (Sha $carriedText); destination = 'phone/src/A.kt'; portedOn = '2026-10-02'; destSha256 = (Sha ($carriedText.Replace('com.sza.fastmediasorter', 'com.sza.streamsplayer'))) } | ConvertTo-Json -Compress) -join "`n")
    $r = Run 'record-outbound.ps1' (@('-Ledger', $obo, '-DestinationRoot', $obd) + @('-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt', '-Summary', 'The live-edge recovery retry window was tightened here first.'))
    Check 'a new hand-off row needs a kind' ($r.Exit -eq 2 -and $r.Output -match 'needs -Kind') $r.Output
    $r = Run 'record-outbound.ps1' (@('-Ledger', $obo, '-DestinationRoot', $obd) + @('-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt', '-Summary', 'short'))
    Check 'a one-word summary is not a hand-off' ($r.Exit -eq 2 -and $r.Output -match 'at least a short sentence') $r.Output
    $r = Run 'record-outbound.ps1' (@('-Ledger', $obo, '-DestinationRoot', $obd) + @('-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt', '-Summary', 'The live-edge recovery retry window was tightened here first.', '-Kind', 'defect'))
    Check 'a hand-off row is recorded as proposed, with the destination hash' ($r.Exit -eq 0 -and $r.Output -match 'recorded as proposed') $r.Output
    $orow = (Get-Content -LiteralPath $obo) | ConvertFrom-Json
    Check 'the row carries destination, source, destSha256, summary, kind, status' ($orow.destination -eq 'phone/src/A.kt' -and $orow.source -eq 'app/src/A.kt' -and $orow.destSha256 -eq (Sha $carriedText) -and $orow.kind -eq 'defect' -and $orow.status -eq 'proposed')

    $r = Run 'record-outbound.ps1' (@('-Ledger', $obo, '-DestinationRoot', $obd) + @('-Outbound'))
    Check '-Outbound lists the row not yet sent' ($r.Exit -eq 1 -and $r.Output -match 'proposed\s+phone/src/A\.kt') $r.Output
    $r = Run 'record-outbound.ps1' (@('-Ledger', $obo, '-DestinationRoot', $obd) + @('-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt', '-Summary', 'The live-edge recovery retry window was tightened here first.', '-Kind', 'defect', '-Status', 'accepted'))
    Check 'an accepted row without a note is refused' ($r.Exit -eq 2 -and $r.Output -match 'never silence') $r.Output
    $r = Run 'record-outbound.ps1' (@('-Ledger', $obo, '-DestinationRoot', $obd) + @('-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt', '-Summary', 'The live-edge recovery retry window was tightened here first.', '-Status', 'sent', '-Channel', 'capture draft in the fms-a queue', '-FmsRef', 'FMS S4301'))
    Check 'an update keeps the kind, sets the status and the channel' ($r.Exit -eq 0 -and $r.Output -match 'updated as sent') $r.Output
    $orow = (Get-Content -LiteralPath $obo) | ConvertFrom-Json
    Check 'the sent row gained sentOn and fmsRef and kept its kind' ($orow.status -eq 'sent' -and $orow.kind -eq 'defect' -and $orow.sentOn -match '^\d{4}-\d{2}-\d{2}$' -and $orow.fmsRef -eq 'FMS S4301')
    $r = Run 'record-outbound.ps1' (@('-Ledger', $obo, '-DestinationRoot', $obd) + @('-Outbound'))
    Check 'a sent row is not waiting any more' ($r.Exit -eq 0 -and $r.Output -match 'no outbound row waiting') $r.Output
    $r = Run 'record-outbound.ps1' (@('-Ledger', $obo, '-DestinationRoot', $obd) + @('-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt', '-Summary', 'The live-edge recovery retry window was tightened here first.', '-Status', 'declined', '-Note', 'FastMediaSorter keeps its own window: its streams subsystem holds the streams, this one does not.'))
    Check 'a declined row closes with a note' ($r.Exit -eq 0) $r.Output
    $orow = (Get-Content -LiteralPath $obo) | ConvertFrom-Json
    Check 'the declined row carries its note' ($orow.status -eq 'declined' -and $orow.note -match 'keeps its own window')
    $r = Run 'record-outbound.ps1' (@('-Ledger', (Join-Path $ob 'no-such-outbound.jsonl'), '-DestinationRoot', $obd) + @('-Outbound'))
    Check 'an absent hand-off record lists nothing' ($r.Exit -eq 0) $r.Output

    # --- S0107: an edit judged NOT outbound - pinned to the destination hash, visible as `judged`, never a finding
    $jw = Join-Path $work 'judge'
    $jws = Join-Path $jw 'fms'
    $jwd = Join-Path $jw 'sp'
    $jwl = Join-Path $jw 'ledger.jsonl'
    $jwo = Join-Path $jw 'outbound.jsonl'
    New-Item -ItemType Directory -Path "$jws/app/src", "$jwd/phone/src" -Force | Out-Null
    $jtext = "package com.sza.fastmediasorter`n`nclass A { fun a() = 1 }`n"
    $jsp = { param($n) $jtext.Replace('com.sza.fastmediasorter', 'com.sza.streamsplayer').Replace('a() = 1', "a() = $n") }
    [System.IO.File]::WriteAllText("$jws/app/src/A.kt", $jtext)
    [System.IO.File]::WriteAllText("$jws/app/src/B.kt", 'B1')
    [System.IO.File]::WriteAllText("$jwd/phone/src/A.kt", (& $jsp 1))
    [System.IO.File]::WriteAllText("$jwd/phone/src/B.kt", 'B1')
    $jbase = @('-SourceRoot', $jws, '-Ledger', $jwl, '-DestinationRoot', $jwd)
    $jjudge = @('-Ledger', $jwl, '-DestinationRoot', $jwd, '-OutboundLedger', $jwo)
    $jcheck = @('-Ledger', $jwl, '-DestinationRoot', $jwd)
    $r = Run 'record-port.ps1' ($jbase + @('-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt', '-Date', '2026-10-02'))
    Check 'port the row for the judgment cases' ($r.Exit -eq 0) $r.Output
    $r = Run 'record-port.ps1' ($jbase + @('-Source', 'app/src/B.kt', '-Destination', 'phone/src/B.kt', '-Date', '2026-10-02'))
    Check 'port the second row for the judgment cases' ($r.Exit -eq 0) $r.Output

    $r = Run 'judge-outbound.ps1' ($jjudge + @('-Destination', 'phone/src/A.kt', '-Note', 'The product keeps this edit to itself.'))
    Check 'a destination not edited here has nothing to judge (exit 2)' ($r.Exit -eq 2 -and $r.Output -match 'nothing to judge') $r.Output
    [System.IO.File]::WriteAllText("$jwd/phone/src/A.kt", (& $jsp 2))
    $r = Run 'judge-outbound.ps1' ($jjudge + @('-Destination', 'phone/src/A.kt', '-Note', 'n/a'))
    Check 'a one-word note is not a judgment' ($r.Exit -eq 2 -and $r.Output -match 'at least a short sentence') $r.Output
    $r = Run 'judge-outbound.ps1' ($jjudge + @('-Destination', 'phone/src/Z.kt', '-Note', 'The product keeps this edit to itself.'))
    Check 'a destination with no ledger row is refused' ($r.Exit -eq 2 -and $r.Output -match 'No ledger row') $r.Output
    $r = Run 'judge-outbound.ps1' ($jjudge + @('-Destination', 'phone/src/A.kt', '-Source', 'app/src/B.kt', '-Note', 'The product keeps this edit to itself.'))
    Check 'a source that is not the row''s own is refused' ($r.Exit -eq 2 -and $r.Output -match 'not app/src/B\.kt') $r.Output
    $r = Run 'check-outbound.ps1' $jcheck
    Check 'before the judgment the edit is EDITED (exit 1)' ($r.Exit -eq 1 -and $r.Output -match 'EDITED\s+phone/src/A\.kt') $r.Output

    $r = Run 'judge-outbound.ps1' ($jjudge + @('-Destination', 'phone/src/A.kt', '-Source', 'app/src/A.kt', '-Note', 'The product keeps this edit to itself.', '-Date', '2026-11-14'))
    Check 'a written judgment of an edited destination is accepted' ($r.Exit -eq 0 -and $r.Output -match 'judged not outbound') $r.Output
    $jrow = (Get-Content -LiteralPath $jwl | Where-Object { $_ -match 'app/src/A\.kt' }) | ConvertFrom-Json
    Check 'the row carries the judgment pinned to the normalized destination hash, with its note and date' ($jrow.outboundJudgment.destSha256 -eq (Sha $jtext.Replace('a() = 1', 'a() = 2')) -and $jrow.outboundJudgment.note -eq 'The product keeps this edit to itself.' -and $jrow.outboundJudgment.judgedOn -eq '2026-11-14')
    Check 'the judgment did not move sourceSha256 or destSha256 (a carry that did not happen is not stated)' ($jrow.sourceSha256 -eq (Sha $jtext) -and $jrow.destSha256 -eq (Sha $jtext) -and $null -eq $jrow.carriedOn)
    $r = Run 'check-outbound.ps1' $jcheck
    Check 'a judged row is visible but not a finding: exit 0, the OK line counts it' ($r.Exit -eq 0 -and $r.Output -match 'judged\s+phone/src/A\.kt' -and $r.Output -match 'OK: no destination edited here \(1 in step, 1 judged not outbound\)') $r.Output
    $r = Run 'check-outbound.ps1' ($jcheck + @('-Json'))
    $json = $r.Output | ConvertFrom-Json
    Check 'outbound json counts the judged row apart from the edited ones' ($r.Exit -eq 0 -and $json.rows -eq 2 -and $json.inStep -eq 1 -and $json.edited -eq 0 -and $json.judged -eq 1 -and @($json.listable).Count -eq 0 -and $json.judgedRows[0].destination -eq 'phone/src/A.kt' -and $json.judgedRows[0].note -match 'keeps this edit')

    # a second row edited here stays a finding beside the judged one
    [System.IO.File]::WriteAllText("$jwd/phone/src/B.kt", 'B2')
    $r = Run 'check-outbound.ps1' $jcheck
    Check 'a new edit is listed beside the judged row, not hidden among it' ($r.Exit -eq 1 -and $r.Output -match 'EDITED\s+phone/src/B\.kt' -and $r.Output -match 'judged\s+phone/src/A\.kt' -and $r.Output -match '1 judged not outbound') $r.Output
    [System.IO.File]::WriteAllText("$jwd/phone/src/B.kt", 'B1')

    # an edit after the judgment makes the row EDITED again; judging again replaces the judgment
    [System.IO.File]::WriteAllText("$jwd/phone/src/A.kt", (& $jsp 3))
    $r = Run 'check-outbound.ps1' $jcheck
    Check 'an edit after the judgment is EDITED again (the pin covers one version)' ($r.Exit -eq 1 -and $r.Output -match 'EDITED\s+phone/src/A\.kt' -and $r.Output -notmatch 'judged\s+phone/src/A\.kt') $r.Output
    $r = Run 'judge-outbound.ps1' ($jjudge + @('-Destination', 'phone/src/A.kt', '-Note', 'Second reading, the product shape again.'))
    Check 'judging the new version replaces the old judgment' ($r.Exit -eq 0 -and $r.Output -match 're-judged') $r.Output
    $r = Run 'check-outbound.ps1' $jcheck
    Check 'the re-judged row is judged again' ($r.Exit -eq 0 -and $r.Output -match 'judged\s+phone/src/A\.kt.*Second reading') $r.Output

    # reverting to the recorded baseline is in step again, judgment or not
    [System.IO.File]::WriteAllText("$jwd/phone/src/A.kt", (& $jsp 1))
    $r = Run 'check-outbound.ps1' $jcheck
    Check 'a destination back at its baseline is in step, not judged' ($r.Exit -eq 0 -and $r.Output -notmatch 'judged\s+phone/src/A\.kt' -and $r.Output -match 'OK: no destination edited here \(2 in step\)') $r.Output
    [System.IO.File]::WriteAllText("$jwd/phone/src/A.kt", (& $jsp 3))

    # a hand-off row says the opposite: refused unless it was declined
    $r = Run 'record-outbound.ps1' ('-Ledger', $jwo, '-DestinationRoot', $jwd, '-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt', '-Summary', 'The recovery retry window was tightened here first.', '-Kind', 'defect')
    Check 'a proposed hand-off row is recorded for the conflict case' ($r.Exit -eq 0) $r.Output
    [System.IO.File]::WriteAllText("$jwd/phone/src/A.kt", (& $jsp 4))
    $r = Run 'judge-outbound.ps1' ($jjudge + @('-Destination', 'phone/src/A.kt', '-Note', 'Third reading, the product shape again.'))
    Check 'a destination with a live hand-off row cannot be judged not outbound' ($r.Exit -eq 2 -and $r.Output -match 'hand-off row' -and $r.Output -match 'status proposed') $r.Output
    $r = Run 'record-outbound.ps1' ('-Ledger', $jwo, '-DestinationRoot', $jwd, '-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt', '-Summary', 'The recovery retry window was tightened here first.', '-Status', 'declined', '-Note', 'FastMediaSorter keeps its own window.')
    $r = Run 'judge-outbound.ps1' ($jjudge + @('-Destination', 'phone/src/A.kt', '-Note', 'Third reading, the product shape again.'))
    Check 'a declined hand-off row does not stand in the way' ($r.Exit -eq 0) $r.Output

    # a row without a baseline cannot be judged; a missing destination neither
    [System.IO.File]::WriteAllText($jwl, ((Get-Content -LiteralPath $jwl) +
        (@{ source = 'app/src/N.kt'; sourceSha256 = (Sha 'N1'); destination = 'phone/src/N.kt'; portedOn = '2026-10-02' } | ConvertTo-Json -Compress)) -join "`n")
    [System.IO.File]::WriteAllText("$jwd/phone/src/N.kt", 'N2')
    $r = Run 'judge-outbound.ps1' ($jjudge + @('-Destination', 'phone/src/N.kt', '-Note', 'No baseline to judge against.'))
    Check 'a row with no recorded hash is refused with the backfill hint' ($r.Exit -eq 2 -and $r.Output -match 'NO BASE' -and $r.Output -match 'backfill-outbound') $r.Output
    $r = Run 'check-outbound.ps1' $jcheck
    Check 'a judgment never covers NO BASE: it stays listed beside the judged row' ($r.Exit -eq 1 -and $r.Output -match 'NO BASE\s+phone/src/N\.kt' -and $r.Output -match 'judged\s+phone/src/A\.kt') $r.Output
    Remove-Item -LiteralPath "$jwd/phone/src/B.kt"
    $r = Run 'judge-outbound.ps1' ($jjudge + @('-Destination', 'phone/src/B.kt', '-Note', 'The file is not here any more.'))
    Check 'a missing destination has no edit to judge' ($r.Exit -eq 2 -and $r.Output -match 'does not exist') $r.Output

    # a carry drops the judgment with the old baseline
    $carried = "package com.sza.fastmediasorter`n`nclass A { fun a() = 9 }`n"
    [System.IO.File]::WriteAllText("$jws/app/src/A.kt", $carried)
    [System.IO.File]::WriteAllText("$jwd/phone/src/A.kt", $carried.Replace('com.sza.fastmediasorter', 'com.sza.streamsplayer'))
    $r = Run 'record-port.ps1' ($jbase + @('-Source', 'app/src/A.kt', '-Destination', 'phone/src/A.kt', '-Refresh', '-Date', '2026-11-14'))
    Check 'the carry is recorded' ($r.Exit -eq 0) $r.Output
    $jrow = (Get-Content -LiteralPath $jwl | Where-Object { $_ -match 'app/src/A\.kt' }) | ConvertFrom-Json
    Check '-Refresh drops the outbound judgment with the old baseline' ($null -eq $jrow.outboundJudgment -and $jrow.carriedOn -eq '2026-11-14' -and $jrow.destSha256 -eq (Sha $carried))

    # a judgment without its reason is a malformed ledger, never a green
    $jh = 'b' * 64
    [System.IO.File]::WriteAllText($jwl, (@{ source = 'app/src/A.kt'; sourceSha256 = $jh; destination = 'phone/src/A.kt'; portedOn = '2026-10-02'; destSha256 = $jh
        outboundJudgment = @{ destSha256 = $jh; judgedOn = '2026-11-14' } } | ConvertTo-Json -Compress))
    $r = Run 'check-outbound.ps1' $jcheck
    Check 'a judgment with no note is exit 2, not a green' ($r.Exit -eq 2 -and $r.Output -match 'outboundJudgment has no note') $r.Output

    # --- S0081: the scope check and the feature check
    $scopeM = Join-Path $work 'port-scope.jsonl'
    $r = Run 'check-scope.ps1' @('-SourceRoot', $source, '-Ledger', $ledger, '-Manifest', $scopeM)
    Check 'an absent scope manifest is exit 2' ($r.Exit -eq 2 -and $r.Output -match 'does not exist') $r.Output
    # The drift and outbound cases above corrupt the ledger and may remove sources; restore a clean pair.
    [System.IO.File]::WriteAllText("$source/app/src/A.kt", "class A { fun a() = 1 }`n")
    [System.IO.File]::WriteAllText("$source/app/src/B.kt", "class B`n")
    $aHash = (Get-FileHash -LiteralPath "$source/app/src/A.kt" -Algorithm SHA256).Hash.ToLowerInvariant()
    $bHash = (Get-FileHash -LiteralPath "$source/app/src/B.kt" -Algorithm SHA256).Hash.ToLowerInvariant()
    [System.IO.File]::WriteAllText($ledger, (@(
        @{ source = 'app/src/A.kt'; sourceSha256 = $aHash; destination = 'phone/src/A.kt'; portedOn = '2026-10-02' },
        @{ source = 'app/src/B.kt'; sourceSha256 = $bHash; destination = 'phone/src/B.kt'; portedOn = '2026-10-02' }
    ) | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n")
    [System.IO.File]::WriteAllText("$source/app/src/C.kt", "class C`n")
    [System.IO.File]::WriteAllText("$source/app/src/D.kt", "class D`n")
    $scopeRows = @(
        @{ kind = 'prefixes'; schema = 1; source = 'test'; prefixes = @('app/src/'); nameGlobs = @('app/src/*.kt') },
        @{ kind = 'excluded'; path = 'app/src/B.kt'; reason = 'sorter-only'; decidedOn = '2026-11-14' },
        @{ kind = 'gap'; path = 'app/src/C.kt'; ticket = 'S0043'; decidedOn = '2026-11-14' }
    )
    [System.IO.File]::WriteAllText($scopeM, ($scopeRows | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n")
    $r = Run 'check-scope.ps1' @('-SourceRoot', $source, '-Ledger', $ledger, '-Manifest', $scopeM)
    Check 'the scope check lists the one UNPORTED file with exit 1' ($r.Exit -eq 1 -and $r.Output -match 'UNPORTED app/src/D\.kt') $r.Output
    $scopeRows += @{ kind = 'excluded'; path = 'app/src/D.kt'; reason = 'flavor-gated'; ref = 'flavor'; decidedOn = '2026-11-14' }
    [System.IO.File]::WriteAllText($scopeM, ($scopeRows | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n")
    $r = Run 'check-scope.ps1' @('-SourceRoot', $source, '-Ledger', $ledger, '-Manifest', $scopeM)
    Check 'ledger plus excluded plus gap rows cover the scope, exit 0' ($r.Exit -eq 0 -and $r.Output -match '0 UNPORTED') $r.Output
    $r = Run 'check-scope.ps1' @('-SourceRoot', $source, '-Ledger', $ledger, '-Manifest', (Join-Path $work 'no-such-scope.jsonl'))
    Check 'a missing manifest is exit 2 again' ($r.Exit -eq 2) $r.Output
    [System.IO.File]::WriteAllText($scopeM, "not json`n")
    $r = Run 'check-scope.ps1' @('-SourceRoot', $source, '-Ledger', $ledger, '-Manifest', $scopeM)
    Check 'a malformed scope manifest is exit 2, not a green' ($r.Exit -eq 2 -and $r.Output -match 'not valid JSON') $r.Output
    $r = Run 'write-port-scope.ps1' @('-SourceRoot', $source, '-Ledger', $ledger, '-Manifest', (Join-Path $work 'gen-scope.jsonl'), '-Decisions', (Join-Path $work 'no-decisions.jsonl'))
    Check 'the writer refuses a tree the embedded scope does not match (exit 2)' ($r.Exit -eq 2) $r.Output

    # --- STRMOB-0183: a gap row may name its ticket by a former id; the lookup finds the renamed or archived spec
    $tRoot = Join-Path $work 'ticket-root'
    New-Item -ItemType Directory -Path "$tRoot/PLAN/DONE" -Force | Out-Null
    [System.IO.File]::WriteAllText("$tRoot/PLAN/STRMOB-0043_renamed.md", "# renamed`n")
    [System.IO.File]::WriteAllText("$tRoot/PLAN/DONE/STRMOB-0028_archived.md", "# archived`n")
    [System.IO.File]::WriteAllText("$tRoot/PLAN/DONE/STRMOB-0099_via-journal.md", "# journal`n")
    [System.IO.File]::WriteAllText("$tRoot/PLAN/spec-catalog.jsonl", (@{ id = 'STRMOB-0099'; file = 'PLAN/DONE/STRMOB-0099_via-journal.md'; formerIds = @('S0077') } | ConvertTo-Json -Compress) + "`n")
    $lookup = {
        param([string] $Ticket)
        $out = & pwsh -NoProfile -Command ". '$PSScriptRoot/_ledger.ps1'; Find-TicketSpec -Ticket '$Ticket' -Root '$tRoot'" 2>&1
        ($out | Out-String).Trim()
    }
    Check 'a gap ticket named by a former id finds the renamed spec (S0043 -> STRMOB-0043)' ((& $lookup 'S0043') -eq 'PLAN/STRMOB-0043_renamed.md') (& $lookup 'S0043')
    Check 'a gap ticket named by a former id finds the archived spec (S0028 -> PLAN/DONE)' ((& $lookup 'S0028') -eq 'PLAN/DONE/STRMOB-0028_archived.md') (& $lookup 'S0028')
    Check 'a gap ticket named by a journal formerIds entry finds the journal file' ((& $lookup 'S0077') -eq 'PLAN/DONE/STRMOB-0099_via-journal.md') (& $lookup 'S0077')
    Check 'a gap ticket with no spec under any name finds nothing' ((& $lookup 'S0500') -eq '') (& $lookup 'S0500')

    $featureM = Join-Path $work 'feature-parity.jsonl'
    $inv = Join-Path $work 'inventory.jsonl'
    # The four cases run on a self-contained root (S0169): the gap ticket's stand-in spec and the present
    # row's pointer target are written here, so no case reads a real PLAN or docs file of this repository.
    $fRoot = Join-Path $work 'froot'
    New-Item -ItemType Directory -Path "$fRoot/PLAN", "$fRoot/docs/help/content" -Force | Out-Null
    [System.IO.File]::WriteAllText("$fRoot/PLAN/S0043_self-test-gap.md", "# S0043 self-test gap stand-in`n")
    [System.IO.File]::WriteAllText("$fRoot/docs/help/content/index.json", '{}')
    $featureRows = @(
        @{ kind = 'scope'; areas = @('Streams'); wearKeyword = 'nobody-matches-this'; extras = @() },
        @{ kind = 'fms'; fmsId = 'rec.present'; status = 'present'; pointer = 'docs/help/content/index.json' },
        @{ kind = 'fms'; fmsId = 'rec.gap'; status = 'gap'; ticket = 'S0043' },
        @{ kind = 'fms'; fmsId = 'rec.na'; status = 'not-applicable'; reason = 'sorter-only machinery' }
    )
    [System.IO.File]::WriteAllText($featureM, ($featureRows | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n")
    $inventoryRows = @(
        @{ id = 'rec.present'; area = 'Streams'; name = 'P'; description = 'd'; status = 'active' },
        @{ id = 'rec.gap'; area = 'Streams'; name = 'G'; description = 'd'; status = 'active' },
        @{ id = 'rec.na'; area = 'Streams'; name = 'N'; description = 'd'; status = 'active' }
    )
    [System.IO.File]::WriteAllText($inv, ($inventoryRows | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n")
    $r = Run 'check-features.ps1' @('-Manifest', $featureM, '-Inventory', $inv, '-DestinationRoot', $fRoot)
    Check 'the feature check is green when every scope record has a row' ($r.Exit -eq 0 -and $r.Output -match 'PASS') $r.Output
    $inventoryRows += @{ id = 'rec.new'; area = 'Streams'; name = 'New'; description = 'd'; status = 'active' }
    [System.IO.File]::WriteAllText($inv, ($inventoryRows | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n")
    $r = Run 'check-features.ps1' @('-Manifest', $featureM, '-Inventory', $inv, '-DestinationRoot', $fRoot)
    Check 'a new FastMediaSorter id without a row is NEW IN FMS, exit 1' ($r.Exit -eq 1 -and $r.Output -match 'NEW IN FMS rec\.new') $r.Output
    $featureRows[1].pointer = 'docs/no-such-pointer.md'
    [System.IO.File]::WriteAllText($featureM, ($featureRows | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n")
    $r = Run 'check-features.ps1' @('-Manifest', $featureM, '-Inventory', $inv, '-DestinationRoot', $fRoot)
    Check 'a present row with a gone pointer is BROKEN, exit 1' ($r.Exit -eq 1 -and $r.Output -match 'POINTER GONE rec\.present') $r.Output
    $r = Run 'check-features.ps1' @('-Manifest', (Join-Path $work 'no-features.jsonl'), '-Inventory', $inv, '-DestinationRoot', $fRoot)
    Check 'an absent feature manifest is exit 2' ($r.Exit -eq 2) $r.Output

    # --- S0092: the gate reads the scope and feature manifests, and new drift becomes a Draft ticket.
    # --- One self-contained tree: donor files under app_v2/ and wear/, a ledger of one row, both manifests, an inventory,
    # --- and a stand-in for the sza plugin's spec-draft that writes the ticket file it was asked for.
    $s9 = Join-Path $work 's92'
    $s9s = Join-Path $s9 'fms'
    $s9d = Join-Path $s9 'sp'
    $s9l = Join-Path $s9 'ledger.jsonl'
    $s9b = Join-Path $s9 'baseline.txt'
    $s9bc = Join-Path $s9 'baseline-committed.txt'
    $s9sb = Join-Path $s9 'scope-baseline.txt'
    $s9sbc = Join-Path $s9 'scope-baseline-committed.txt'
    $s9sm = Join-Path $s9d 'docs/port-scope.jsonl'
    $s9fm = Join-Path $s9d 'docs/feature-parity.jsonl'
    $s9inv = Join-Path $s9s 'docs/ALL_FEATURES.jsonl'
    $s9stub = Join-Path $s9 'stub-draft.ps1'
    New-Item -ItemType Directory -Path "$s9s/app_v2/src", "$s9s/wear/src", "$s9s/docs", "$s9d/docs", "$s9d/PLAN", "$s9d/phone/src" -Force | Out-Null
    $s9h = @{}
    foreach ($name in 'app_v2/src/A.kt', 'app_v2/src/U.kt', 'wear/src/W.kt') {
        [System.IO.File]::WriteAllText("$s9s/$name", "class $([System.IO.Path]::GetFileNameWithoutExtension($name))`n")
        $s9h[$name] = (Get-FileHash -LiteralPath "$s9s/$name" -Algorithm SHA256).Hash.ToLowerInvariant()
    }
    [System.IO.File]::WriteAllText("$s9d/phone/src/A.kt", "class A`n")
    [System.IO.File]::WriteAllText($s9l, (@{ source = 'app_v2/src/A.kt'; sourceSha256 = $s9h['app_v2/src/A.kt']; destination = 'phone/src/A.kt'; portedOn = '2026-10-02' } | ConvertTo-Json -Compress) + "`n")
    [System.IO.File]::WriteAllText($s9b, "# test baseline`n")
    [System.IO.File]::WriteAllText($s9bc, "# test baseline`n")
    function S9Scope([string[]] $Lines) {
        $rows = @(@{ kind = 'prefixes'; schema = 1; source = 'test'; prefixes = @('app_v2/src/', 'wear/src/'); nameGlobs = @('app_v2/src/*.kt') }) +
                @($Lines | Where-Object { $_ } | ForEach-Object { @{ kind = 'excluded'; path = $_; reason = 'sorter-only'; decidedOn = '2026-11-14' } })
        [System.IO.File]::WriteAllText($s9sm, (($rows | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n") + "`n")
    }
    function S9Inventory([string[]] $Ids) {
        [System.IO.File]::WriteAllText($s9inv, ((@($Ids | ForEach-Object { @{ id = $_; area = 'Streams'; name = "Name of $_"; description = 'd'; status = 'active' } } ) | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n") + "`n")
    }
    function S9Features([string[]] $Ids) {
        $rows = @(@{ kind = 'scope'; areas = @('Streams'); wearKeyword = 'nobody-matches-this'; extras = @() }) +
                @($Ids | ForEach-Object { @{ kind = 'fms'; fmsId = $_; status = 'not-applicable'; reason = 'test' } })
        [System.IO.File]::WriteAllText($s9fm, (($rows | ForEach-Object { $_ | ConvertTo-Json -Compress }) -join "`n") + "`n")
    }
    function S9Gate([string[]] $Extra = @()) {
        return Run 'assert-port-drift.ps1' (@('-SourceRoot', $s9s, '-Ledger', $s9l, '-DestinationRoot', $s9d, '-Baseline', $s9b, '-CommittedBaseline', $s9bc,
                '-ScopeBaseline', $s9sb, '-CommittedScopeBaseline', $s9sbc, '-DraftScript', $s9stub, '-Date', '2026-11-14') + $Extra)
    }
    function S9ScopeBaseline([string[]] $Lines, [string[]] $CommittedLines = $null) {
        $text = (@('# test scope baseline') + $Lines) -join "`n"
        [System.IO.File]::WriteAllText($s9sb, $text + "`n")
        $committedText = if ($null -eq $CommittedLines) { $text } else { (@('# test scope baseline') + $CommittedLines) -join "`n" }
        [System.IO.File]::WriteAllText($s9sbc, $committedText + "`n")
    }
    # Each part below starts from a known ticket state, so a part can be run alone (the gate calls dominate the time).
    function S9Reset([string[]] $Seed = @()) {
        Remove-Item -Path (Join-Path $s9d 'PLAN/S9*.md'), (Join-Path $s9d 'stub-calls.txt') -Force -ErrorAction SilentlyContinue
        foreach ($leftover in 'V', 'X') { Remove-Item -LiteralPath "$s9s/app_v2/src/$leftover.kt" -Force -ErrorAction SilentlyContinue }
        $number = 0
        foreach ($entry in $Seed) {
            $number++
            $slug, $key = $entry -split '=', 2
            [System.IO.File]::WriteAllText((Join-Path $s9d ("PLAN/S9{0:D3}_$slug.md" -f $number)), "Seeded ticket`n`nItems (1):`n- port-drift-item: $key`n")
        }
    }
    function S9Calls {
        $path = Join-Path $s9d 'stub-calls.txt'
        if (Test-Path -LiteralPath $path) { return @(Get-Content -LiteralPath $path) }
        return @()
    }
    # The stand-in for spec-draft: records its arguments and writes PLAN/S9xxx_<slug>.md with the text it was given.
    [System.IO.File]::WriteAllText($s9stub, @'
param([string] $Project, [string] $Slug, [string] $TextFile, [string] $Complexity)
$count = @(Get-ChildItem -LiteralPath (Join-Path $Project 'PLAN') -Filter 'S9*.md').Count
$id = 'S9{0:D3}' -f ($count + 1)
Copy-Item -LiteralPath $TextFile -Destination (Join-Path $Project "PLAN/${id}_$Slug.md")
Add-Content -LiteralPath (Join-Path $Project 'stub-calls.txt') -Value "$Slug|$Complexity"
if ($env:S92_STUB_FAIL) { Write-Host 'stub: refused'; exit 1 }
Write-Host "drafted stub:$id file=PLAN/${id}_$Slug.md priority=50 pq=dispatchable position=1/1"
'@)

    # absent manifests: NOT CHECKED, never a PASS over an unchecked scope
    $r = S9Gate
    Check 'absent manifests say NOT CHECKED, not a plain pass' ($r.Exit -eq 0 -and $r.Output -match '(?m)^assert-port-drift: PASS \(.*scope NOT CHECKED\)\s*$' -and $r.Output -match 'scope manifest: not present' -and $r.Output -match 'feature manifest: not present') $r.Output

    # a scope with an UNPORTED file and a feature inventory with a record that has no row
    S9Scope @('wear/src/W.kt')
    S9Inventory @('streams.known', 'streams.fresh')
    S9Features @('streams.known')
    $r = S9Gate @('-Release')
    Check '-Release reports an UNPORTED file and exits 1' ($r.Exit -eq 1 -and $r.Output -match 'UNPORTED\s+app_v2/src/U\.kt' -and $r.Output -notmatch 'UNPORTED\s+app_v2/src/A\.kt' -and $r.Output -notmatch 'UNPORTED\s+wear/src/W\.kt') $r.Output
    Check '-Release reports a NEW IN FMS record' ($r.Output -match 'NEW IN FMS\s+streams\.fresh' -and $r.Output -notmatch 'NEW IN FMS\s+streams\.known') $r.Output
    Check '-Release names both in the verdict and says the scope was checked' ($r.Output -match '(?m)^assert-port-drift: FAIL \(0 uncarried row\(s\), 1 UNPORTED, 1 NEW IN FMS, the baseline is ignored; scope and features checked\)\s*$') $r.Output
    Check 'the report says UNPORTED is the NEW SOURCE of the contract' ($r.Output -match 'UNPORTED \(the PORT-LEDGER rule 5 status NEW SOURCE\)') $r.Output

    # the default mode: both are findings, and the exact capture commands are printed, one batch per area
    $r = S9Gate
    Check 'the default mode fails on both findings' ($r.Exit -eq 1 -and $r.Output -match 'UNPORTED\s+app_v2/src/U\.kt' -and $r.Output -match 'NEW IN FMS\s+streams\.fresh') $r.Output
    Check 'the capture block counts the new findings and names the batches' ($r.Output -match 'Drift to capture: 2 of 2 new finding\(s\) have no ticket, in 2 batch\(es\)' -and $r.Output -match 'port-drift-carry-features-20261114 \(1 item' -and $r.Output -match 'port-drift-carry-phone-20261114 \(1 item') $r.Output
    Check 'the exact command is printed for each batch' ($r.Output -match '(?m)^\s+pwsh -NoProfile -File .*stub-draft\.ps1 .*-Slug port-drift-carry-phone-20261114 -TextFile .*draft-port-drift-carry-phone-20261114\.txt -Complexity "medium - 1 item\(s\)') $r.Output
    $draftFile = Join-Path $s9d 'temp/port-drift/20261114/draft-port-drift-carry-phone-20261114.txt'
    Check 'the ticket text is written, one item line per finding' ((Test-Path -LiteralPath $draftFile) -and ([System.IO.File]::ReadAllText($draftFile)) -match '(?m)^- port-drift-item: UNPORTED app_v2/src/U\.kt$') $r.Output
    $r = S9Gate @('-CaptureCheck')
    Check '-CaptureCheck fails while a finding has no ticket, and writes no command' ($r.Exit -eq 1 -and $r.Output -match '(?m)^assert-port-drift: FAIL \(capture: 2 of 2 new finding\(s\) have no ticket, 2 batch\(es\); run with -Capture' -and $r.Output -notmatch '(?m)^\s+pwsh ') $r.Output
    $r = S9Gate @('-Capture', '-Release')
    Check '-Capture with -Release is COULD NOT VERIFY, not a run' ($r.Exit -eq 2 -and $r.Output -match '(?m)^assert-port-drift: COULD NOT VERIFY') $r.Output

    # -Capture runs the commands; the tickets are then the record, and a second run files nothing
    S9Reset
    $r = S9Gate @('-Capture')
    Check '-Capture files one ticket per batch and passes' ($r.Exit -eq 0 -and $r.Output -match 'captured: drafted stub:S9001' -and $r.Output -match 'captured: drafted stub:S9002' -and $r.Output -match '(?m)^assert-port-drift: PASS \(capture: 2 new finding\(s\), 2 captured now in 2 ticket\(s\), 0 already listed by a ticket;') $r.Output
    Check 'the stand-in received the slug and a complexity line for each batch' (@(S9Calls).Count -eq 2 -and @(S9Calls | Where-Object { $_ -match '^port-drift-carry-(phone|features)-20261114\|medium - 1 item' }).Count -eq 2)
    $r = S9Gate @('-Capture')
    Check 'a second -Capture files nothing: the tickets list the findings' ($r.Exit -eq 0 -and $r.Output -match 'Drift to capture: none - all 2 new finding\(s\) are already listed by a ticket' -and $r.Output -match '2 already listed by a ticket' -and @(S9Calls).Count -eq 2) $r.Output
    $r = S9Gate @('-CaptureCheck')
    Check '-CaptureCheck passes once every finding has a ticket' ($r.Exit -eq 0 -and $r.Output -match '(?m)^assert-port-drift: PASS \(capture: 2 new finding\(s\), all listed by a ticket;') $r.Output
    $r = S9Gate
    Check 'the plain gate still fails: a ticket is not a carry' ($r.Exit -eq 1 -and $r.Output -match '(?m)^assert-port-drift: FAIL \(2 finding\(s\); scope and features checked\)') $r.Output

    # a new FastMediaSorter file is a new item, in a batch of its own area, with a slug that does not collide
    S9Reset @('port-drift-carry-features-20261114=NEW IN FMS streams.fresh', 'port-drift-carry-phone-20261114=UNPORTED app_v2/src/U.kt')
    [System.IO.File]::WriteAllText("$s9s/app_v2/src/V.kt", "class V`n")
    $r = S9Gate
    Check 'a file added later is one new item of the phone batch' ($r.Exit -eq 1 -and $r.Output -match 'Drift to capture: 1 of 3 new finding\(s\) have no ticket, in 1 batch\(es\); 2 already' -and $r.Output -match 'port-drift-carry-phone-20261114-2 \(1 item') $r.Output
    $r = S9Gate @('-Capture')
    Check 'the second ticket of the day takes the next slug' ($r.Exit -eq 0 -and (Test-Path -LiteralPath (Join-Path $s9d 'PLAN/S9003_port-drift-carry-phone-20261114-2.md'))) $r.Output
    $env:S92_STUB_FAIL = '1'
    [System.IO.File]::WriteAllText("$s9s/app_v2/src/X.kt", "class X`n")
    $r = S9Gate @('-Capture')
    Remove-Item Env:S92_STUB_FAIL
    Check 'a refused capture fails the run and names it' ($r.Exit -eq 1 -and $r.Output -match 'CAPTURE FAILED \(exit 1\)' -and $r.Output -match '(?m)^assert-port-drift: FAIL \(capture: 1 of 1 ticket\(s\) could not be captured;') $r.Output

    # the scope baseline: accepted debt, stale, rise, malformed; REMOVED and BROKEN are never accepted
    S9Reset
    S9ScopeBaseline @('UNPORTED|app_v2/src/U.kt|2026-11-14', 'NEW IN FMS|streams.fresh|2026-11-14')
    $r = S9Gate
    Check 'findings that the scope baseline accepts pass and are counted' ($r.Exit -eq 0 -and $r.Output -match 'accepted by the scope baseline: 2 item\(s\)' -and $r.Output -match '2 UNPORTED or NEW IN FMS item\(s\) accepted by the scope baseline; scope and features checked\)') $r.Output
    $r = S9Gate @('-Release')
    Check '-Release ignores the scope baseline' ($r.Exit -eq 1 -and $r.Output -match 'UNPORTED\s+app_v2/src/U\.kt' -and $r.Output -match 'NEW IN FMS\s+streams\.fresh') $r.Output
    S9Scope @('wear/src/W.kt', 'app_v2/src/U.kt')
    $r = S9Gate
    Check 'a baseline line whose file is accounted for is stale: the baseline only falls' ($r.Exit -eq 1 -and $r.Output -match 'STALE-BASELINE\s+UNPORTED app_v2/src/U\.kt' -and $r.Output -notmatch 'STALE-BASELINE\s+NEW IN FMS') $r.Output
    S9Features @('streams.known', 'streams.fresh')
    $r = S9Gate
    Check 'a baseline line whose record got a row is stale too' ($r.Exit -eq 1 -and $r.Output -match 'STALE-BASELINE\s+NEW IN FMS streams\.fresh') $r.Output
    S9Scope @('wear/src/W.kt')
    S9Features @('streams.known')
    S9ScopeBaseline @('UNPORTED|app_v2/src/U.kt|2026-11-14', 'NEW IN FMS|streams.fresh|2026-11-14') @('UNPORTED|app_v2/src/U.kt|2026-11-14')
    $r = S9Gate
    Check 'a scope baseline line that the committed copy lacks is a rise' ($r.Exit -eq 1 -and $r.Output -match 'BASELINE-RISE\s+NEW IN FMS\|streams\.fresh\|' -and $r.Output -notmatch 'BASELINE-RISE\s+UNPORTED') $r.Output
    S9ScopeBaseline @('UNPORTED|app_v2\src\U.kt|2026-11-14', 'NEW IN FMS|streams.fresh|not-a-date')
    $r = S9Gate
    Check 'a malformed scope baseline line is a finding' ($r.Exit -eq 1 -and $r.Output -match 'BAD-BASELINE\s+scope baseline line 2' -and $r.Output -match 'BAD-BASELINE\s+scope baseline line 3') $r.Output
    S9ScopeBaseline @('UNPORTED|app_v2/src/U.kt|2026-11-14', 'NEW IN FMS|streams.fresh|2026-11-14')
    S9Inventory @('streams.known', 'streams.fresh')
    S9Features @('streams.known', 'streams.gone')
    $r = S9Gate
    Check 'a manifest row whose record left the scope is REMOVED, and the baseline does not accept it' ($r.Exit -eq 1 -and $r.Output -match 'REMOVED\s+streams\.gone') $r.Output
    S9Features @('streams.known', 'streams.fresh')
    [System.IO.File]::WriteAllText($s9fm, ([System.IO.File]::ReadAllText($s9fm)) + (@{ kind = 'fms'; fmsId = 'streams.broken'; status = 'present' } | ConvertTo-Json -Compress) + "`n")
    S9Inventory @('streams.known', 'streams.fresh', 'streams.broken')
    $r = S9Gate
    Check 'a present row without a pointer is BROKEN' ($r.Exit -eq 1 -and $r.Output -match 'BROKEN\s+NO POINTER streams\.broken') $r.Output

    # the cases that cannot run are COULD NOT VERIFY, never a green
    S9Features @('streams.known', 'streams.fresh')
    S9Inventory @('streams.known', 'streams.fresh')
    [System.IO.File]::WriteAllText($s9sm, "not json`n")
    $r = S9Gate
    Check 'a malformed scope manifest is COULD NOT VERIFY (exit 2)' ($r.Exit -eq 2 -and $r.Output -match '(?m)^assert-port-drift: COULD NOT VERIFY \(the scope check could not run') $r.Output
    S9Scope @('wear/src/W.kt')
    Remove-Item -LiteralPath $s9inv
    $r = S9Gate
    Check 'a missing inventory is COULD NOT VERIFY (exit 2)' ($r.Exit -eq 2 -and $r.Output -match '(?m)^assert-port-drift: COULD NOT VERIFY \(the feature check could not run') $r.Output
    S9Inventory @('streams.known', 'streams.fresh')
    Remove-Item -LiteralPath $s9fm
    $r = S9Gate
    Check 'a scope manifest alone is checked, and the verdict says the features were not' ($r.Exit -eq 0 -and $r.Output -match '(?m)^assert-port-drift: PASS \(.*features NOT CHECKED\)\s*$' -and $r.Output -match 'feature manifest: not present') $r.Output

    # the daily run is opt-in: -WhatIf shows the task and registers nothing
    $r = Run 'register-drift-capture-task.ps1' @('-WhatIf', '-At', '08:30')
    Check 'the scheduled run is described by -WhatIf and nothing is registered' ($r.Exit -eq 0 -and $r.Output -match 'StreamsPlayer-port-drift-capture' -and $r.Output -match 'assert-port-drift\.ps1" -Capture' -and $r.Output -match '08:30' -and $r.Output -match 'WhatIf') $r.Output
    $r = Run 'register-drift-capture-task.ps1' @('-WhatIf', '-At', '25:99')
    Check 'a time that is not HH:mm is refused' ($r.Exit -eq 2) $r.Output
}
finally {
    Remove-Item -LiteralPath $work -Recurse -Force -ErrorAction SilentlyContinue
}

if ($failures -gt 0) { Write-Host "test-port-ledger: $failures check(s) FAILED" -ForegroundColor Red; exit 1 }
Write-Host 'test-port-ledger: all checks passed'
exit 0
