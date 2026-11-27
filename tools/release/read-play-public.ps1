#requires -Version 7.0
<#
.SYNOPSIS
    GOOGLE-PLAY 0.1 rung-3 public store page read-back (rule 20).

.DESCRIPTION
    Checks the public Google Play listing URLs for `com.sza.streamsplayer` and
    `com.sza.streamsplayer.watchface` across `hl=en`, `hl=ru` and `hl=uk`.
    When -AllowNotPublished is set, HTTP 404 across all checked pages passes as the
    expected pre-launch state; without it, any non-200 response fails.
    When -ExpectedVersion is supplied on a live 200 page, checks that the served
    HTML contains that version string.

    Exit codes (CHECK-VERDICT):
      0  play-public: PASS (...)
      1  play-public: FAIL (...)
      2  play-public: COULD NOT VERIFY (...)
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [ValidateSet('all', 'main', 'watchface')][string]$App = 'all',
    [switch]$AllowNotPublished,
    [string]$ExpectedVersion = '',
    [int]$TimeoutSec = 10,
    [string]$StubResponsesJson = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$targets = @()
if ($App -in @('all', 'main')) { $targets += 'com.sza.streamsplayer' }
if ($App -in @('all', 'watchface')) { $targets += 'com.sza.streamsplayer.watchface' }
$locales = @('en', 'ru', 'uk')

$stubs = $null
if ($StubResponsesJson) {
    if (-not (Test-Path -LiteralPath $StubResponsesJson -PathType Leaf)) {
        Write-Output "play-public: COULD NOT VERIFY (stub file not found: $StubResponsesJson)"
        exit 2
    }
    $stubs = [IO.File]::ReadAllText($StubResponsesJson) | ConvertFrom-Json -AsHashtable
}

$findings = [System.Collections.Generic.List[string]]::new()
$checked = 0

try {
    foreach ($id in $targets) {
        foreach ($hl in $locales) {
            $url = "https://play.google.com/store/apps/details?id=$id&hl=$hl"
            $checked++
            $status = 0
            $body = ''
            if ($null -ne $stubs) {
                if (-not $stubs.ContainsKey($url)) {
                    throw "Stub file lacks URL '$url'"
                }
                $status = [int]$stubs[$url].status
                $body = [string]($stubs[$url].body ?? '')
            } else {
                try {
                    $resp = Invoke-WebRequest -Uri $url -Method Get -TimeoutSec $TimeoutSec -UseBasicParsing -SkipHttpErrorCheck
                    $status = [int]$resp.StatusCode
                    $body = [string]$resp.Content
                } catch {
                    throw "Network error reading ${url}: $($_.Exception.Message)"
                }
            }

            if ($AllowNotPublished) {
                if ($status -eq 404) {
                    Write-Host "PRELAUNCH $url -> HTTP 404 (expected)"
                } elseif ($status -eq 200) {
                    Write-Host "LIVE $url -> HTTP 200"
                } else {
                    $msg = "$url returned unexpected HTTP $status"
                    $findings.Add($msg)
                    Write-Host "FAIL $msg"
                }
            } else {
                if ($status -ne 200) {
                    $msg = "$url returned HTTP $status (expected 200)"
                    $findings.Add($msg)
                    Write-Host "FAIL $msg"
                } elseif ($ExpectedVersion -and -not $body.Contains($ExpectedVersion)) {
                    $msg = "$url (HTTP 200) does not mention expected version '$ExpectedVersion'"
                    $findings.Add($msg)
                    Write-Host "FAIL $msg"
                } else {
                    Write-Host "LIVE $url -> HTTP 200"
                }
            }
        }
    }

    if ($findings.Count -gt 0) {
        Write-Output "play-public: FAIL ($($findings.Count) finding(s) across $checked page(s))"
        exit 1
    }
    Write-Output "play-public: PASS ($checked page(s) checked)"
    exit 0
} catch {
    Write-Output "play-public: COULD NOT VERIFY ($($_.Exception.Message))"
    exit 2
}
