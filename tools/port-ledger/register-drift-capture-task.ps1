#requires -Version 7.0
<#
.SYNOPSIS
    Registers (or removes) the daily scheduled run that files Draft tickets for new port drift on this machine (S0092).

.DESCRIPTION
    Opt-in. Nothing in this repository registers it: the owner runs this script once, or does not (S0073 decision D1,
    option (b); option (a) is the release plus the rule of CLAUDE.md section 5a, and needs nothing).

    The task, `StreamsPlayer-port-drift-capture`, runs once a day, as the current user and only while that user is
    logged on:

        pwsh -NoProfile -File <repository>/tools/port-ledger/assert-port-drift.ps1 -Capture

    in the repository folder. That reads FastMediaSorter (never writes there), judges the ledger and the scope and
    feature manifests against the two baselines, and files one Draft ticket per area for every new finding that no spec
    under PLAN/ lists yet. Every captured ticket is a Draft: the owner orders or holds it in the release plan. The run
    needs both baselines in HEAD (tools/port-ledger/port-drift-baseline.txt, port-scope-baseline.txt) - without them the
    gate says COULD NOT VERIFY and files nothing - and the sza plugin installed for the user (tools/harness.ps1 finds it).
    It needs the repository drive to be present when the task starts; a missed run starts when the machine is next on
    (StartWhenAvailable), and one run is never started on top of another.

    A run that files tickets leaves their text under temp/port-drift/<yyyymmdd>/ (scratch, gitignored); the gate's
    own output is not kept: read the tickets, or run the gate by hand.

.PARAMETER At
    The time of day, HH:mm, 24 hours; default 09:00.
.PARAMETER Force
    Replace a task that is already registered.
.PARAMETER Unregister
    Remove the task.
.PARAMETER Show
    Print the task and its last result, if it is registered.
.PARAMETER WhatIf
    Print what would be registered and register nothing.

    Exit codes: 0 done (or nothing to do); 1 the task system refused, or the task is already registered (use -Force);
    2 bad invocation (a time that is not HH:mm, the scheduled-task cmdlets are not available).
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string] $At = '09:00',
    [switch] $Force,
    [switch] $Unregister,
    [switch] $Show,
    [switch] $WhatIf
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$taskName = 'StreamsPlayer-port-drift-capture'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$gate = Join-Path $PSScriptRoot 'assert-port-drift.ps1'

try {
    if ($At -notmatch '^([01]\d|2[0-3]):[0-5]\d$') { throw "-At '$At' is not HH:mm (24 hours)" }
    $pwsh = (Get-Command pwsh -ErrorAction Stop).Source
    $argument = "-NoProfile -File `"$gate`" -Capture"

    if ($WhatIf) {
        if ($Unregister) { Write-Host "WhatIf: would remove the scheduled task '$taskName'." }
        else {
            Write-Host "WhatIf: would register the scheduled task '$taskName', daily at $At, as the current user:"
            Write-Host "  $pwsh $argument"
            Write-Host "  working directory: $repoRoot"
        }
        exit 0
    }

    if (-not (Get-Command Register-ScheduledTask -ErrorAction SilentlyContinue)) { throw 'the scheduled-task cmdlets are not available on this system' }
}
catch {
    Write-Host "register-drift-capture-task: $($_.Exception.Message)"
    exit 2
}

try {
    $existing = Get-ScheduledTask -TaskName $taskName -ErrorAction SilentlyContinue
    if ($Show) {
        if (-not $existing) { Write-Host "register-drift-capture-task: '$taskName' is not registered."; exit 0 }
        $info = Get-ScheduledTaskInfo -TaskName $taskName
        Write-Host "register-drift-capture-task: '$taskName' is $($existing.State); last run $($info.LastRunTime), last result $($info.LastTaskResult), next run $($info.NextRunTime)."
        exit 0
    }
    if ($Unregister) {
        if (-not $existing) { Write-Host "register-drift-capture-task: '$taskName' is not registered; nothing to remove."; exit 0 }
        Unregister-ScheduledTask -TaskName $taskName -Confirm:$false
        Write-Host "register-drift-capture-task: removed '$taskName'."
        exit 0
    }
    if ($existing -and -not $Force) {
        Write-Host "register-drift-capture-task: '$taskName' is already registered; -Force replaces it, -Show describes it."
        exit 1
    }
    $action = New-ScheduledTaskAction -Execute $pwsh -Argument $argument -WorkingDirectory $repoRoot
    $trigger = New-ScheduledTaskTrigger -Daily -At $At
    $settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -MultipleInstances IgnoreNew -ExecutionTimeLimit (New-TimeSpan -Minutes 10)
    Register-ScheduledTask -TaskName $taskName -Action $action -Trigger $trigger -Settings $settings -Force `
        -Description 'StreamsPlayer: files Draft tickets for new FastMediaSorter port drift (tools/port-ledger/assert-port-drift.ps1 -Capture, S0092).' | Out-Null
    Write-Host "register-drift-capture-task: registered '$taskName', daily at ${At}: pwsh $argument (in $repoRoot)."
    exit 0
}
catch {
    Write-Host "register-drift-capture-task: $($_.Exception.Message)"
    exit 1
}
