#requires -Version 7.0
<#
.SYNOPSIS
  Pre-release sweep and release dry-run pipeline for StreamsPlayer Android.

.DESCRIPTION
  Executes pre-release verification per TESTING_AND_QA.md §5 and RELEASE_AND_DISTRIBUTION.md §2:
  1. Port ledger drift gate in release mode (tools/port-ledger/assert-port-drift.ps1 -Release)
  2. Repository compliance check (check-compliance.ps1)
  3. Secrets and signing material leak check (ensures no key/secret is tracked by git)
  4. Release builds of all modules and variants
  5. Signature verification of release APKs via apksigner (v2 scheme from out-of-repo keystore)
  6. Package version code and version name verification (PACKAGE-VERSIONING rules)
  7. Written PASS/FAIL verdict file naming the judged version.
  The release tier also runs every Gradle unit suite and the tool self-tests before the verdict, and the documents are
  judged here: the help map, the documentation gates (tools/docs/assert-docs.ps1), the site, the permissions tables,
  the contract sync (tools/contracts/check-sync.ps1), the contract lag gate (the canon's contract-lag.ps1 for this
  product's registry rows, S0143) and the family topic table
  (tools/docs/assert-shared-behaviour-topics.ps1).

.PARAMETER OutDir
  Directory to write verdict files to. Defaults to 'temp/S0010'.

.PARAMETER SkipBuild
  Skip gradle release builds (for quick verification of existing artifacts).

.PARAMETER CatalogRoot
  The shared contracts catalog. Omitted, the sweep reads it from the locator line of CLAUDE.md, the one file of the
  repository that names the catalog (CONTRACTS section 3, compliance rule SZA-CTR02).

.PARAMETER FmsRoot
  The FastMediaSorter Android repository, read-only, for the family topic gate.

.PARAMETER WindowsRoot
  The StreamsPlayer for Windows repository, read-only, for the family topic gate.

.PARAMETER AuditSerial
  adb serial of the booted S0025 audit emulator (AVD sp_audit_api35, API 35). With it the sweep builds the store debug
  APK (unless -SkipBuild), installs it and runs the S0025 phase A smoke - cold start, catalog actions, 3 minutes idle
  (decision 14.6, 2026-11-08). The smoke is a report: its verdict is recorded and printed and never changes the
  sweep's PASS/FAIL (decision 14.1, 2026-11-08). Without it the report says the smoke did not run.

.PARAMETER AuditApk
  The debug APK the smoke installs and measures, relative to the repository root.
#>
[CmdletBinding()]
param(
    [string]$OutDir = 'temp/S0010',
    [switch]$SkipBuild,
    [string]$CatalogRoot = '',
    [string]$FmsRoot = 'P:\ANDROID\FastMediaSorter_mob_v2',
    [string]$WindowsRoot = 'P:\WINDOWS\Streams_Player',
    [string]$AuditSerial = '',
    [string]$AuditApk = 'phone/build/outputs/apk/store/debug/phone-store-debug.apk',
    [string]$UploadKeystoreProperties = ''
)

$ErrorActionPreference = 'Stop'
$repoRoot = Resolve-Path (Join-Path $PSScriptRoot '..\..')

Write-Host "=== StreamsPlayer Pre-Release Sweep & Dry-Run ===" -ForegroundColor Cyan
Write-Host "Repository root: $repoRoot"

$verdict = [ordered]@{
    product = "StreamsPlayer"
    timestamp = (Get-Date -Format "yyyy-MM-ddTHH:mm:sszzz")
    modules = @("phone", "wear", "watchface")
    checks = @{}
    reports = [ordered]@{}
    artifacts = @()
    verdict = "FAIL"
    verdictReason = ""
}

$allPass = $true

# Helper
function Record-Check {
    param([string]$Name, [bool]$Passed, [string]$Details)
    $verdict.checks[$Name] = [ordered]@{
        status = if ($Passed) { "PASS" } else { "FAIL" }
        details = $Details
    }
    if (-not $Passed) {
        $script:allPass = $false
        Write-Host "[-] $Name : FAIL - $Details" -ForegroundColor Red
    } else {
        Write-Host "[+] $Name : PASS - $Details" -ForegroundColor Green
    }
}

# A report is printed and recorded beside the checks and never changes the verdict.
function Record-Report {
    param([string]$Name, [string]$Status, [string]$Details)
    $verdict.reports[$Name] = [ordered]@{
        status = $Status
        details = $Details
    }
    Write-Host "[i] $Name : $Status (report, never gates) - $Details" -ForegroundColor Cyan
}

function Invoke-ReleaseLedgerBuild {
    # RELEASE-LEDGER 0.2 / canon RELEASE_AND_DISTRIBUTION section 10: record the build, never fail the sweep.
    param(
        [Parameter(Mandatory)][string]$Package,
        [Parameter(Mandatory)][string]$Flavor,
        [Parameter(Mandatory)][string]$Kind,
        [Parameter(Mandatory)][string]$Version,
        [string]$Artifact = ''
    )
    $harness = Join-Path $repoRoot 'tools/harness.ps1'
    if (-not (Test-Path -LiteralPath $harness -PathType Leaf)) {
        Write-Warning "Release ledger skipped: $harness not found."
        return
    }
    $ledgerArgs = @('-NoProfile', '-File', $harness, 'releases/release-ledger', 'build',
        '-Package', $Package, '-Flavor', $Flavor, '-Kind', $Kind, '-Version', $Version)
    if (-not [string]::IsNullOrWhiteSpace($Artifact)) { $ledgerArgs += @('-Artifact', $Artifact) }
    try {
        & pwsh @ledgerArgs
        if ($LASTEXITCODE -ne 0) {
            Write-Warning "Release ledger build hook exited $LASTEXITCODE for $Package/$Flavor $Kind $Version (sweep verdict unchanged)."
        }
    } catch {
        Write-Warning "Release ledger build hook failed for $Package/$Flavor $Kind $Version (sweep verdict unchanged): $($_.Exception.Message)"
    }
}

# Release-tier self-tests and unit suites. Continue after a failure so the verdict records every check.
$releaseSelfTests = @(
    @{ Name = 'ReleaseSyntaxSelfTests'; Path = 'tools/release/test-check-syntax.ps1'; Verdict = '(?m)^release-syntax-selftest: PASS \(3 cases\)' },
    @{ Name = 'AuditSelfTests'; Path = 'tools/audit/run-selftests.ps1'; Verdict = '(?m)^audit-selftests: PASS \(' },
    @{ Name = 'PortLedgerSelfTests'; Path = 'tools/port-ledger/test-port-ledger.ps1'; Verdict = '(?m)^test-port-ledger: all checks passed\s*$' },
    @{ Name = 'HelpGateSelfTests'; Path = 'tools/help/test-help-gate.ps1'; Verdict = '(?m)^help-gate-selftest: PASS \(' },
    @{ Name = 'DocsGateSelfTests'; Path = 'tools/docs/test-docs-gates.ps1'; Verdict = '(?m)^docs-gates-selftest: PASS \(' },
    @{ Name = 'PromotionGateSelfTests'; Path = 'tools/promotion/test-promotion-gate.ps1'; Verdict = '(?m)^promotion-gate-selftest: PASS \(' },
    @{ Name = 'FamilySyncSelfTests'; Path = 'tools/family/test-family-sync.ps1'; Verdict = '(?m)^family-sync-selftest: PASS \(' },
    @{ Name = 'LauncherSelfTests'; Path = 'tools/ci/test-launcher.ps1'; Verdict = '(?m)^PASS: download-failure \(exit 1\)\s*$' },
    @{ Name = 'PlayUploadSelfTests'; Path = 'tools/release/test-play-upload.ps1'; Verdict = '(?m)^play-upload-selftest: PASS \(' }
)
foreach ($test in $releaseSelfTests) {
    try {
        $testOut = & pwsh -NoProfile -File (Join-Path $repoRoot $test.Path) 2>&1 | Out-String
        $testCode = $LASTEXITCODE
        Record-Check $test.Name ($testCode -eq 0 -and $testOut -match $test.Verdict) "exit $testCode; $testOut"
    } catch {
        Record-Check $test.Name $false $_.Exception.Message
    }
}

$releaseSuites = @(
    @{ Name = 'BuildLogicTests'; Arguments = @('-p', (Join-Path $repoRoot 'build-logic'), ':convention:test', '--rerun-tasks', '--console=plain'); Tasks = @(':convention:test') },
    @{ Name = 'AllUnitTests'; Arguments = @('-p', $repoRoot, 'test', '--rerun-tasks', '--console=plain'); Tasks = @(':exchange-core:test', ':phone:testStoreDebugUnitTest', ':phone:testNoLegalDebugUnitTest', ':wear:testStoreDebugUnitTest', ':wear:testNoLegalDebugUnitTest') }
)
foreach ($suite in $releaseSuites) {
    try {
        $suiteOut = & (Join-Path $repoRoot 'gradlew.bat') @($suite.Arguments) 2>&1 | Out-String
        $suiteCode = $LASTEXITCODE
        $missingTasks = @($suite.Tasks | Where-Object { $suiteOut -notmatch ('(?m)^> Task ' + [regex]::Escape($_) + '\s*$') })
        Record-Check $suite.Name ($suiteCode -eq 0 -and $suiteOut -match '(?m)^BUILD SUCCESSFUL\b' -and $missingTasks.Count -eq 0) "exit $suiteCode; missing executed tasks: $($missingTasks -join ', '); $suiteOut"
    } catch {
        Record-Check $suite.Name $false $_.Exception.Message
    }
}

# 1. Port Ledger Drift Gate (S0073, handoff section 9 item 7): release mode ignores the accepted-debt baseline, so one
# uncarried FastMediaSorter change without a carry or a written decision fails the release. Exit 0 exactly when
# check-drift.ps1 exits 0.
try {
    $driftScript = Join-Path $repoRoot 'tools/port-ledger/assert-port-drift.ps1'
    $driftOut = & pwsh -NoProfile -File $driftScript -Release 2>&1 | Out-String
    $driftCode = $LASTEXITCODE
    $driftVerdict = ($driftOut -split '\r?\n' | Where-Object { $_ -match '^assert-port-drift: ' } | Select-Object -Last 1)
    if ($driftCode -eq 0 -and $driftVerdict -match '^assert-port-drift: PASS') {
        Record-Check "PortLedgerDrift" $true $driftVerdict
    } else {
        Record-Check "PortLedgerDrift" $false "Port drift gate failed (exit $driftCode): $driftOut"
    }
} catch {
    Record-Check "PortLedgerDrift" $false $_.Exception.Message
}

# 1b. Help map gate (S0035, CONTEXT-HELP rule 19): every surface counted against the help map, every page present
# in every authored language, every link resolved; the debt it accepts only falls.
try {
    $helpOut = & pwsh -NoProfile -File (Join-Path $repoRoot 'tools/help/assert-help-map.ps1') 2>&1 | Out-String
    $helpVerdict = ($helpOut -split '\r?\n' | Where-Object { $_ -match '^assert-help-map: ' } | Select-Object -Last 1)
    if ($LASTEXITCODE -eq 0 -and $helpVerdict -match '^assert-help-map: PASS') {
        Record-Check "HelpMap" $true $helpVerdict
    } else {
        Record-Check "HelpMap" $false "Help gate failed: $helpOut"
    }
} catch {
    Record-Check "HelpMap" $false $_.Exception.Message
}

# 1c. Documentation gates (S0051, DOC-INTERNAL-QUALITY and DOC-EXTERNAL-QUALITY): the registry in both directions, links, the
# house style, translation freshness, the term base and the help pages against their sources.
try {
    $docsOut = & pwsh -NoProfile -File (Join-Path $repoRoot 'tools/docs/assert-docs.ps1') 2>&1 | Out-String
    $docsCode = $LASTEXITCODE
    $docsVerdict = ($docsOut -split '\r?\n' | Where-Object { $_ -match '^assert-docs: ' } | Select-Object -Last 1)
    Record-Check "Docs" ($docsCode -eq 0 -and $docsVerdict -match '^assert-docs: PASS') "exit $docsCode; $docsOut"
} catch {
    Record-Check "Docs" $false $_.Exception.Message
}

# 1d. Promotion sources (S0014, canon PROMOTION.md sections 1 and 2): no other product's name and no piracy word in a
# published source or a discoverability field, the Play listing inside its limits and in the pillar order, honest topics.
try {
    $promoOut = & pwsh -NoProfile -File (Join-Path $repoRoot 'tools/promotion/assert-promotion.ps1') 2>&1 | Out-String
    $promoCode = $LASTEXITCODE
    $promoVerdict = ($promoOut -split '\r?\n' | Where-Object { $_ -match '^assert-promotion: ' } | Select-Object -Last 1)
    Record-Check "Promotion" ($promoCode -eq 0 -and $promoVerdict -match '^assert-promotion: PASS') "exit $promoCode; $promoOut"
} catch {
    Record-Check "Promotion" $false $_.Exception.Message
}

# 2. Canon Compliance Check
try {
    $pluginDirs = Get-ChildItem -Directory "$env:USERPROFILE\.claude\plugins\cache\sza-unified-rules\sza" -ErrorAction SilentlyContinue |
        ForEach-Object {
            $parsed = $null
            [void][version]::TryParse($_.Name, [ref]$parsed)
            [pscustomobject]@{ Path = $_.FullName; Version = $parsed }
        } |
        Sort-Object @{ Expression = { $null -ne $_.Version }; Descending = $true },
                    @{ Expression = { $_.Version }; Descending = $true }

    $compScript = $null
    foreach ($d in $pluginDirs) {
        $candidate = Join-Path $d.Path 'tools\check-compliance.ps1'
        if (Test-Path $candidate) {
            $compScript = $candidate
            break
        }
    }
    if ($compScript -and (Test-Path $compScript)) {
        $compOut = & pwsh -NoProfile -File $compScript 2>&1 | Out-String
        if ($LASTEXITCODE -eq 0 -and $compOut -match '0 error\(s\), 0 warning\(s\)') {
            Record-Check "Compliance" $true "0 errors, 0 warnings (overlay B, canon)"
        } else {
            Record-Check "Compliance" $false "Compliance check reported issues: $compOut"
        }
    } else {
        Record-Check "Compliance" $false "check-compliance.ps1 script not located"
    }
} catch {
    Record-Check "Compliance" $false $_.Exception.Message
}

# 3. Secret & Signing Material Leak Check. A tracked match passes only when the canon stamp exempts its exact path under
# SZA-SEC01 with a reason - the same record the canon compliance check reads (S0047: the self-signed test identity of
# BroadcastTunnelTlsTest, S0046 A7). Every other match fails the sweep.
try {
    $trackedKeys = @(& git -C $repoRoot ls-files "*keystore*" "*jks*" "*p12*" "*secret*" "*token*" "keystore.properties" | Where-Object { $_ })
    $secExempt = @()
    $stampPath = Join-Path $repoRoot '.sza-canon.json'
    if (Test-Path -LiteralPath $stampPath) {
        $stamp = Get-Content -Raw -LiteralPath $stampPath | ConvertFrom-Json
        $secExempt = @($stamp.exemptions | Where-Object { $_.id -ceq 'SZA-SEC01' -and $_.path -and $_.reason } | ForEach-Object { $_.path })
    }
    $exemptedKeys = @($trackedKeys | Where-Object { $secExempt -ccontains $_ })
    $leakedKeys = @($trackedKeys | Where-Object { $secExempt -cnotcontains $_ })
    $exemptNote = if ($exemptedKeys.Count -gt 0) { "; exempted by .sza-canon.json SZA-SEC01: $($exemptedKeys -join ', ')" } else { '' }
    if ($leakedKeys.Count -eq 0) {
        Record-Check "NoTrackedSecrets" $true "No keystore, properties, or secret files tracked by git$exemptNote"
    } else {
        Record-Check "NoTrackedSecrets" $false "Found tracked secrets/keys: $($leakedKeys -join ', ')$exemptNote"
    }
} catch {
    Record-Check "NoTrackedSecrets" $false $_.Exception.Message
}

# 4. Contract sync (S0051): pointers, own registry rows and vendored vectors, from the one table of bindings in check-sync.ps1.
$catalogRootPath = $CatalogRoot
if (-not $catalogRootPath) {
    $claudeText = Get-Content -Raw -LiteralPath (Join-Path $repoRoot 'CLAUDE.md')
    if ($claudeText -match 'catalog at `([^`]+)`') {
        $catalogRootPath = $matches[1]
    }
}
if (-not $catalogRootPath) {
    Write-Host 'The contracts catalog is not located: pass -CatalogRoot or keep the locator line in CLAUDE.md.' -ForegroundColor Yellow
}
try {
    $syncOut = & pwsh -NoProfile -File (Join-Path $repoRoot 'tools/contracts/check-sync.ps1') -CatalogRoot $catalogRootPath 2>&1 | Out-String
    $syncCode = $LASTEXITCODE
    $syncVerdict = ($syncOut -split '\r?\n' | Where-Object { $_ -match '^contract-sync: ' } | Select-Object -Last 1)
    Record-Check "ContractSync" ($syncCode -eq 0 -and $syncVerdict -match '^contract-sync: PASS') "exit $syncCode; $syncOut"
} catch {
    Record-Check "ContractSync" $false $_.Exception.Message
}

# 4a. Contract lag (S0143, the catch-up ticket's step 5): before the version is cut, every synchronization row of this
# product is re-read against the catalog it names. The check is the canon's own contract-lag script (sza plugin,
# adopted, never copied), resolved the way tools/harness.ps1 resolves the harness: a `behind` row fails the sweep; a
# `partial`, `pending` or `unparsed` row prints and passes while its registry row carries its dated reason - the
# printed list is the catch-up work the release session reads and answers.
$contractLag = $null
if ($env:SZA_HARNESS_ROOT) {
    $contractLag = Join-Path (Split-Path $env:SZA_HARNESS_ROOT -Parent) 'contract-lag.ps1'
} else {
    $lagHome = if ($env:USERPROFILE) { $env:USERPROFILE } elseif ($env:HOME) { $env:HOME } else { $null }
    if ($lagHome) {
        $lagCache = Join-Path $lagHome '.claude/plugins/cache/sza-unified-rules/sza'
        if (Test-Path -LiteralPath $lagCache) {
            $lagNewest = Get-ChildItem -LiteralPath $lagCache -Directory -ErrorAction SilentlyContinue |
                ForEach-Object {
                    $parsed = $null
                    [void][version]::TryParse($_.Name, [ref]$parsed)
                    [pscustomobject]@{ Path = $_.FullName; Version = $parsed }
                } |
                Sort-Object @{ Expression = { $null -ne $_.Version }; Descending = $true }, @{ Expression = { $_.Version }; Descending = $true } |
                Select-Object -First 1
            if ($lagNewest) { $contractLag = Join-Path $lagNewest.Path 'tools/contract-lag.ps1' }
        }
    }
}
if ($contractLag -and (Test-Path -LiteralPath $contractLag)) {
    try {
        $lagOut = & pwsh -NoProfile -File $contractLag -CatalogRoot $catalogRootPath -Product 'streams-mob' -FailOnLag 2>&1 | Out-String
        $lagCode = $LASTEXITCODE
        Record-Check "ContractLag" ($lagCode -eq 0) "exit $lagCode; $lagOut"
    } catch {
        Record-Check "ContractLag" $false $_.Exception.Message
    }
} else {
    Record-Check "ContractLag" $false "contract-lag.ps1 not found (install the sza plugin or set SZA_HARNESS_ROOT)"
}

# 4b. Family topic table (S0080): the shared behaviour documents, their sibling citations and the registry's contract field.
try {
    $sharedOut = & pwsh -NoProfile -File (Join-Path $repoRoot 'tools/docs/assert-shared-behaviour-topics.ps1') -CatalogRoot $catalogRootPath -FmsRoot $FmsRoot -WindowsRoot $WindowsRoot 2>&1 | Out-String
    $sharedCode = $LASTEXITCODE
    $sharedVerdict = ($sharedOut -split '\r?\n' | Where-Object { $_ -match '^assert-shared-behaviour-topics: ' } | Select-Object -Last 1)
    Record-Check "SharedBehaviourTopics" ($sharedCode -eq 0 -and $sharedVerdict -match '^assert-shared-behaviour-topics: PASS') "exit $sharedCode; $sharedOut"
} catch {
    Record-Check "SharedBehaviourTopics" $false $_.Exception.Message
}

# 4c. Family end-state acceptance (S0083): the six predicates of the owner's ordered state, in their release form. A report,
# never a gate: whether the first public package waits for every predicate (the gaps of S0081) is the owner's decision
# (S0081 question D1), and the sweep must not decide it by failing. The verdict line and the table go to the record.
try {
    $familyOut = & pwsh -NoProfile -File (Join-Path $repoRoot 'tools/family/assert-family-sync.ps1') -CatalogRoot $catalogRootPath -FmsRoot $FmsRoot -WindowsRoot $WindowsRoot 2>&1 | Out-String
    $familyCode = $LASTEXITCODE
    $familyVerdict = ($familyOut -split '\r?\n' | Where-Object { $_ -match '^assert-family-sync: ' } | Select-Object -Last 1)
    $familyWord = if ($familyVerdict -match '^assert-family-sync: (PASS WITH ADVISORIES|PASS|FAIL|COULD NOT VERIFY)') { $Matches[1] } else { 'COULD NOT VERIFY' }
    Record-Report 'FamilyEndState' $familyWord "exit $familyCode; $familyVerdict"
} catch {
    Record-Report 'FamilyEndState' 'COULD NOT VERIFY' $_.Exception.Message
}

# 5. Release Build (F1/F2: single Europe/Malta stamp pinned per family; APKs with product key, store AABs with upload key)
$resolvedUploadProps = $UploadKeystoreProperties
if ([string]::IsNullOrWhiteSpace($resolvedUploadProps)) { $resolvedUploadProps = $env:STREAMSPLAYER_UPLOAD_KEYSTORE_PROPERTIES }
if ([string]::IsNullOrWhiteSpace($resolvedUploadProps)) {
    $defaultUploadProps = 'P:\ANDROID\StreamsPlayer_credentials\keystores\keystore.properties'
    if (Test-Path -LiteralPath $defaultUploadProps -PathType Leaf) { $resolvedUploadProps = $defaultUploadProps }
}

# The version pair each store bundle was built with in this run (S0047 acceptance 1: the verdict names the pair of the
# uploaded artifact). With -SkipBuild the bundles come from an earlier run and their rows name no pair.
$bundlePins = @{}
if (-not $SkipBuild) {
    Write-Host "`nBuilding release variants across all modules..." -ForegroundColor Yellow
    $zone = [TimeZoneInfo]::FindSystemTimeZoneById('Europe/Malta')
    $instant = [TimeZoneInfo]::ConvertTimeFromUtc([datetime]::UtcNow, $zone).ToString('yyMMddHHmm')
    $pinnedVersionName = '{0}.{1}{2}.{3}{4}{5}{6}.{7}{8}{9}' -f @($instant.ToCharArray())
    $moduleSpecs = @(
        @{ Module = 'watchface'; Partition = [math]::Floor([int]$instant.Substring(8, 2) / 10); ApkTasks = @(':watchface:assembleRelease'); BundleTask = ':watchface:bundleRelease' },
        @{ Module = 'wear'; Partition = 6 + [math]::Floor([int]$instant.Substring(8, 2) / 15); ApkTasks = @(':wear:assembleStoreRelease', ':wear:assembleNoLegalRelease'); BundleTask = ':wear:bundleStoreRelease' },
        @{ Module = 'phone'; Partition = [math]::Floor([int]$instant.Substring(8, 2) / 10); ApkTasks = @(':phone:assembleStoreRelease', ':phone:assembleNoLegalRelease'); BundleTask = ':phone:bundleStoreRelease' }
    )
    foreach ($spec in $moduleSpecs) {
        $moduleCode = [int]$instant.Substring(0, 8) * 10 + [int]$spec.Partition
        $apkLabel = $spec.ApkTasks -join ' '
        Write-Host "-> ./gradlew $apkLabel -Psp.versionName=$pinnedVersionName -Psp.versionCode=$moduleCode" -ForegroundColor Gray
        & "$repoRoot\gradlew.bat" -p $repoRoot @($spec.ApkTasks) "-Psp.versionName=$pinnedVersionName" "-Psp.versionCode=$moduleCode" '--console=plain'
        $apkOk = ($LASTEXITCODE -eq 0)
        foreach ($task in $spec.ApkTasks) {
            Record-Check "Build-$task" $apkOk $(if ($apkOk) { "Built $pinnedVersionName ($moduleCode)" } else { "Build task failed with exit code $LASTEXITCODE" })
        }
    }
    $previousSigningProps = $env:STREAMSPLAYER_KEYSTORE_PROPERTIES
    try {
        if (-not [string]::IsNullOrWhiteSpace($resolvedUploadProps)) {
            $env:STREAMSPLAYER_KEYSTORE_PROPERTIES = $resolvedUploadProps
        }
        foreach ($spec in $moduleSpecs) {
            $moduleCode = [int]$instant.Substring(0, 8) * 10 + [int]$spec.Partition
            $bundleTask = $spec.BundleTask
            Write-Host "-> ./gradlew $bundleTask -Psp.versionName=$pinnedVersionName -Psp.versionCode=$moduleCode" -ForegroundColor Gray
            & "$repoRoot\gradlew.bat" -p $repoRoot $bundleTask "-Psp.versionName=$pinnedVersionName" "-Psp.versionCode=$moduleCode" '--console=plain'
            if ($LASTEXITCODE -ne 0) {
                Record-Check "Build-$bundleTask" $false "Build task failed with exit code $LASTEXITCODE"
            } else {
                Record-Check "Build-$bundleTask" $true "Built $pinnedVersionName ($moduleCode)"
                $bundlePins[$spec.Module] = @{ VersionName = $pinnedVersionName; VersionCode = [long]$moduleCode }
            }
        }
    } finally {
        $env:STREAMSPLAYER_KEYSTORE_PROPERTIES = $previousSigningProps
    }
}

# Check the privacy tables against the release manifests produced above (or existing artifacts with -SkipBuild).
try {
    $permissionsOut = & pwsh -NoProfile -File (Join-Path $repoRoot 'tools/privacy/permissions.ps1') 2>&1 | Out-String
    $permissionsCode = $LASTEXITCODE
    Record-Check 'Permissions' ($permissionsCode -eq 0 -and $permissionsOut -match '(?m)^OK permissions: ') "exit $permissionsCode; $permissionsOut"
} catch {
    Record-Check 'Permissions' $false $_.Exception.Message
}

# The hosted privacy pages must equal their sources (S0063): a policy edit nobody rendered into site/ fails the verdict.
try {
    $siteOut = & pwsh -NoProfile -File (Join-Path $repoRoot 'tools/site/build-site.ps1') -Check 2>&1 | Out-String
    $siteCode = $LASTEXITCODE
    Record-Check 'Site' ($siteCode -eq 0 -and $siteOut -match '(?m)^OK site: ') "exit $siteCode; $siteOut"
} catch {
    Record-Check 'Site' $false $_.Exception.Message
}

# 5. Locate Built APKs
$apkTargets = @(
    @{ Module = "watchface"; Variant = "release"; Path = "watchface/build/outputs/apk/release/watchface-release.apk"; Family = "watchface" },
    @{ Module = "wear"; Variant = "storeRelease"; Path = "wear/build/outputs/apk/store/release/wear-store-release.apk"; Family = "wear" },
    @{ Module = "wear"; Variant = "noLegalRelease"; Path = "wear/build/outputs/apk/noLegal/release/wear-noLegal-release.apk"; Family = "wear" },
    @{ Module = "phone"; Variant = "storeRelease"; Path = "phone/build/outputs/apk/store/release/phone-store-release.apk"; Family = "phone" },
    @{ Module = "phone"; Variant = "noLegalRelease"; Path = "phone/build/outputs/apk/noLegal/release/phone-noLegal-release.apk"; Family = "phone" }
)

# 6. Locate apksigner and zipalign, verify APK/AAB signatures and 16 KB page alignment (F2/F3)
$buildToolsDir = (Get-ChildItem -Directory "$env:LOCALAPPDATA\Android\Sdk\build-tools" -ErrorAction SilentlyContinue |
    Where-Object Name -Match '^\d+\.\d+\.\d+$' | Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1).FullName
$apksigner = if ($buildToolsDir) { Join-Path $buildToolsDir 'apksigner.bat' } else { $null }
$zipalign = if ($buildToolsDir) { Join-Path $buildToolsDir 'zipalign.exe' } else { $null }
$productFingerprint = '61cf0209340f65d127291faedeee64e998ecc5dfa4b9f04a79e084cb22f1f497'
$uploadFingerprint = 'a8680eeac0a22cf3f0b1c78b8d2b981abe5e68d0b6629eb349bbd0c3878bfbd0'

foreach ($target in $apkTargets) {
    $apkFull = Join-Path $repoRoot $target.Path
    if (-not (Test-Path $apkFull)) {
        Record-Check "Apk-$($target.Module)-$($target.Variant)" $false "APK not found at $($target.Path)"
        continue
    }

    $apkFile = Get-Item $apkFull
    $hash = (Get-FileHash -Algorithm SHA256 $apkFull).Hash
    $metaPath = Join-Path (Split-Path $apkFull -Parent) 'output-metadata.json'
    $artVersionName = 'unknown'
    $artVersionCode = $null
    if (Test-Path $metaPath) {
        try {
            $metaEl = (Get-Content $metaPath -Raw | ConvertFrom-Json).elements[0]
            $artVersionName = [string]$metaEl.versionName
            $artVersionCode = [long]$metaEl.versionCode
        } catch { }
    }

    # apksigner verify + exact product-key SHA-256 check
    $signOut = & $apksigner verify --verbose --print-certs $apkFull 2>&1 | Out-String
    $apkFp = [regex]::Match($signOut, 'certificate SHA-256 digest:\s*([a-fA-F0-9]{64})').Groups[1].Value.ToLowerInvariant()
    $signPass = ($LASTEXITCODE -eq 0 -and $signOut -match 'Verifies' -and $apkFp -eq $productFingerprint)

    Record-Check "Signing-$($target.Module)-$($target.Variant)" $signPass "Size: $($apkFile.Length) bytes, SHA256: $hash, Cert: $apkFp"

    if ($zipalign -and (Test-Path $zipalign -PathType Leaf)) {
        $alignOut = & $zipalign -c -P 16 -v 4 $apkFull 2>&1 | Out-String
        $alignPass = ($LASTEXITCODE -eq 0)
        Record-Check "PageSize16KB-$($target.Module)-$($target.Variant)" $alignPass $(if ($alignPass) { 'zipalign -c -P 16 PASS' } else { "zipalign -c -P 16 FAIL (exit $LASTEXITCODE): $alignOut" })
    } else {
        Record-Check "PageSize16KB-$($target.Module)-$($target.Variant)" $false 'zipalign.exe not found in Android SDK build-tools'
    }

    $verdict.artifacts += [ordered]@{
        module = $target.Module
        variant = $target.Variant
        versionName = $artVersionName
        versionCode = $artVersionCode
        relativePath = $target.Path
        sizeBytes = $apkFile.Length
        sha256 = $hash
        certificateSha256 = $apkFp
        signatureVerified = $signPass
    }
}

$expectedAabFp = if (-not [string]::IsNullOrWhiteSpace($resolvedUploadProps)) { $uploadFingerprint } else { $productFingerprint }
$aabTargets = @(
    @{ Module = 'watchface'; Variant = 'release'; Dir = 'watchface/build/outputs/bundle/release' },
    @{ Module = 'wear'; Variant = 'storeRelease'; Dir = 'wear/build/outputs/bundle/storeRelease' },
    @{ Module = 'phone'; Variant = 'storeRelease'; Dir = 'phone/build/outputs/bundle/storeRelease' }
)
foreach ($bt in $aabTargets) {
    $aabFile = Get-ChildItem -LiteralPath (Join-Path $repoRoot $bt.Dir) -Filter '*.aab' -File -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $aabFile) {
        Record-Check "SigningBundle-$($bt.Module)" $false "AAB not found under $($bt.Dir)"
        continue
    }
    $jarVerOut = & jarsigner -verify $aabFile.FullName 2>&1 | Out-String
    $jarOk = ($LASTEXITCODE -eq 0 -and $jarVerOut -match 'jar verified')
    $certOut = & keytool -printcert -jarfile $aabFile.FullName 2>&1 | Out-String
    $aabFp = [regex]::Match($certOut, 'SHA256:\s*([A-Fa-f0-9:]+)').Groups[1].Value.Replace(':', '').ToLowerInvariant()
    $aabPass = ($jarOk -and $LASTEXITCODE -eq 0 -and $aabFp -eq $expectedAabFp)
    $aabHash = (Get-FileHash -Algorithm SHA256 $aabFile.FullName).Hash
    Record-Check "SigningBundle-$($bt.Module)" $aabPass "Size: $($aabFile.Length) bytes, SHA256: $aabHash, Cert: $aabFp (expected $expectedAabFp)"
    $relAab = "$($bt.Dir)/$($aabFile.Name)"
    $aabPin = $bundlePins[$bt.Module]
    $verdict.artifacts += [ordered]@{
        module = $bt.Module
        variant = "$($bt.Variant)-aab"
        versionName = if ($aabPin) { $aabPin.VersionName } else { $null }
        versionCode = if ($aabPin) { $aabPin.VersionCode } else { $null }
        relativePath = $relAab
        sizeBytes = $aabFile.Length
        sha256 = $aabHash
        certificateSha256 = $aabFp
        signatureVerified = $aabPass
    }
}

# 6a. Google Play rung-2 pre-upload checks (S0145, GOOGLE-PLAY 0.1 rules 1, 6, 8, 9, 22, 26)
try {
    $phoneAab = (Get-ChildItem -LiteralPath (Join-Path $repoRoot 'phone/build/outputs/bundle/storeRelease') -Filter '*.aab' -File -ErrorAction SilentlyContinue | Select-Object -First 1).FullName
    $wearAab = (Get-ChildItem -LiteralPath (Join-Path $repoRoot 'wear/build/outputs/bundle/storeRelease') -Filter '*.aab' -File -ErrorAction SilentlyContinue | Select-Object -First 1).FullName
    $faceAab = (Get-ChildItem -LiteralPath (Join-Path $repoRoot 'watchface/build/outputs/bundle/release') -Filter '*.aab' -File -ErrorAction SilentlyContinue | Select-Object -First 1).FullName
    if (-not ($phoneAab -and $wearAab -and $faceAab)) {
        Record-Check 'PlayUploadGate' $false 'One or more store .aab bundles missing (phone/wear/watchface)'
    } else {
        $playArgs = @('-NoProfile', '-File', (Join-Path $repoRoot 'tools/release/check-play-upload.ps1'), '-PhoneBundle', $phoneAab, '-WearBundle', $wearAab, '-WatchfaceBundle', $faceAab, '-CheckReleaseNotes')
        $bundletoolAll = Get-ChildItem -LiteralPath (Join-Path $repoRoot 'temp/S0047/release-build') -Filter 'bundletool-all-*.jar' -File -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
        if ($bundletoolAll -and -not $env:BUNDLETOOL_JAR) { $playArgs += @('-BundletoolJar', $bundletoolAll.FullName) }
        $playOut = & pwsh @playArgs 2>&1 | Out-String
        $playCode = $LASTEXITCODE
        Record-Check 'PlayUploadGate' ($playCode -eq 0 -and $playOut -match '(?m)^play-upload: PASS ') "exit $playCode; $playOut"
    }
} catch {
    Record-Check 'PlayUploadGate' $false $_.Exception.Message
}

# 6a-public. Google Play rung-3 public store page read-back (report, never gates before launch)
try {
    $pubOut = & pwsh -NoProfile -File (Join-Path $repoRoot 'tools/release/read-play-public.ps1') -AllowNotPublished 2>&1 | Out-String
    $pubCode = $LASTEXITCODE
    $pubLine = ($pubOut -split '\r?\n' | Where-Object { $_ -match '^play-public: ' } | Select-Object -Last 1)
    $pubWord = if ($pubCode -eq 0 -and $pubLine -match '^play-public: PASS ') { 'PASS' } elseif ($pubCode -eq 1) { 'FAIL' } else { 'COULD NOT VERIFY' }
    Record-Report 'PlayPublicReadBack' $pubWord "exit $pubCode; $pubLine"
} catch {
    Record-Report 'PlayPublicReadBack' 'COULD NOT VERIFY' $_.Exception.Message
}

# 6b. S0025 phase A smoke (decision 14.6): cold start, catalog actions and 3 minutes idle on the audit emulator. A report,
# never a gate (decision 14.1): an emulator with software rendering is not a trustworthy gate and retry-to-green is
# forbidden, so nothing here touches $allPass.
if (-not $AuditSerial) {
    Record-Report 'AuditSmoke' 'NOT RUN' 'no -AuditSerial: boot the audit emulator (AVD sp_audit_api35) and pass its serial'
} else {
    try {
        $smokeApk = Join-Path $repoRoot $AuditApk
        $adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
        if (-not (Test-Path $adb)) { $adb = (Get-Command adb -ErrorAction SilentlyContinue)?.Source }
        $python = (Get-Command python -ErrorAction SilentlyContinue)?.Source
        $pythonPreArgs = @()
        if (-not $python) {
            $python = (Get-Command py -ErrorAction SilentlyContinue)?.Source
            $pythonPreArgs = @('-3')
        }
        if (-not $adb) { throw 'adb not found' }
        if (-not $python) { throw 'neither python nor py is on PATH' }
        if (-not $SkipBuild) {
            $smokeBuildOut = & "$repoRoot\gradlew.bat" -p $repoRoot ':phone:assembleStoreDebug' --console=plain 2>&1 | Out-String
            if ($LASTEXITCODE -ne 0) { throw "store debug build exited $($LASTEXITCODE): $smokeBuildOut" }
        }
        if (-not (Test-Path $smokeApk)) { throw "debug APK not found at $AuditApk" }
        $installOut = & $adb -s $AuditSerial install -r -d $smokeApk 2>&1 | Out-String
        if ($LASTEXITCODE -ne 0) { throw "adb install exited $($LASTEXITCODE): $installOut" }
        $smokeRunId = 'smoke-' + (Get-Date -Format 'yyyyMMdd-HHmmss')
        $smokeArgs = $pythonPreArgs + @((Join-Path $repoRoot 'tools/audit/rig.py'), 'phase-a', '--serial', $AuditSerial, '--apk', $smokeApk, '--run-id', $smokeRunId)
        $smokeOut = & $python @smokeArgs 2>&1 | Out-String
        $smokeCode = $LASTEXITCODE
        $smokeLine = ($smokeOut -split '\r?\n' | Where-Object { $_ -match '^phase-a: ' } | Select-Object -Last 1)
        $smokeWord = if ($smokeLine -match '^phase-a: (PASS|FAIL|COULD NOT VERIFY)\b') { $matches[1] } else { 'COULD NOT VERIFY' }
        Record-Report 'AuditSmoke' $smokeWord "exit $smokeCode; $smokeLine; run folder temp/S0025/$smokeRunId"
    } catch {
        Record-Report 'AuditSmoke' 'COULD NOT VERIFY' $_.Exception.Message
    }
}

# 7. Final Verdict
$judgedVersion = if ($verdict.artifacts.Count -gt 0) {
    $firstMeta = Join-Path (Split-Path (Join-Path $repoRoot $verdict.artifacts[0].relativePath) -Parent) "output-metadata.json"
    if (Test-Path $firstMeta) {
        try { [string]((Get-Content $firstMeta -Raw | ConvertFrom-Json).elements[0].versionName) } catch { "unknown" }
    } else { "unknown" }
} else { "unknown" }
# S0047 A3: a verdict names the version it judged (canon invariant 5). No literal stand-in: with no version read from
# the built packages the verdict records "unknown" and is a FAIL.
if ([string]::IsNullOrWhiteSpace($judgedVersion)) { $judgedVersion = "unknown" }
Record-Check 'JudgedVersion' ($judgedVersion -ne 'unknown') "judged version: $judgedVersion"

$verdict.versionJudged = $judgedVersion

if ($allPass) {
    $verdict.verdict = "PASS"
    $verdict.verdictReason = "All 5 release packages built and verified, signatures valid, 0 drift, 0 compliance errors, 0 secrets tracked."
    Write-Host "`n>>> PRE-RELEASE SWEEP VERDICT: PASS ($judgedVersion) <<<" -ForegroundColor Green
} else {
    $verdict.verdict = "FAIL"
    $verdict.verdictReason = "One or more pre-release gates failed."
    Write-Host "`n>>> PRE-RELEASE SWEEP VERDICT: FAIL ($judgedVersion) <<<" -ForegroundColor Red
}

# Ensure output directory exists
$targetOutDir = Join-Path $repoRoot $OutDir
if (-not (Test-Path $targetOutDir)) {
    New-Item -ItemType Directory -Path $targetOutDir -Force | Out-Null
}

$jsonPath = Join-Path $targetOutDir "pre-release-verdict.json"
$mdPath = Join-Path $targetOutDir "pre-release-verdict.md"

$verdict | ConvertTo-Json -Depth 5 | Set-Content -Path $jsonPath -Encoding utf8

$mdContent = @"
# Pre-Release Sweep Verdict: $($verdict.verdict)

- **Product:** StreamsPlayer Android
- **Judged Version:** $($verdict.versionJudged)
- **Timestamp:** $($verdict.timestamp)
- **Verdict:** $($verdict.verdict)
- **Reason:** $($verdict.verdictReason)

## Check Results

| Check | Status | Details |
|---|---|---|
"@

foreach ($k in $verdict.checks.Keys) {
    $c = $verdict.checks[$k]
    $mdContent += "`n| $k | $($c.status) | $($c.details) |"
}

$mdContent += @"


## Reports (never gate)

| Report | Status | Details |
|---|---|---|
"@

foreach ($k in $verdict.reports.Keys) {
    $r = $verdict.reports[$k]
    $mdContent += "`n| $k | $($r.status) | $($r.details) |"
}

$mdContent += @"


## Verified Release Artifacts

| Module | Variant | Version | VersionCode | Size (bytes) | SHA-256 (prefix) | Signature |
|---|---|---|---|---|---|---|
"@

foreach ($art in $verdict.artifacts) {
    $sig = if ($art.signatureVerified) { "Valid (StreamsPlayer)" } else { "FAILED" }
    $prefix = $art.sha256.Substring(0, 16)
    $vNameCol = if ($art.versionName) { $art.versionName } else { '-' }
    $vCodeCol = if ($null -ne $art.versionCode) { [string]$art.versionCode } else { '-' }
    $mdContent += "`n| $($art.module) | $($art.variant) | $vNameCol | $vCodeCol | $($art.sizeBytes) | $prefix.. | $sig |"
}

$mdContent | Set-Content -Path $mdPath -Encoding utf8

Write-Host "Verdict written to: $jsonPath"
Write-Host "Verdict markdown: $mdPath"

if (-not $SkipBuild) {
    $ledgerCandidates = @(
        @{ Package = 'watchface'; Flavor = 'default'; BuildKey = 'Build-:watchface:bundleRelease'; ArtifactDir = 'watchface/build/outputs/bundle/release'; Filter = '*.aab'; FallbackApk = 'watchface/build/outputs/apk/release/watchface-release.apk' },
        @{ Package = 'wear'; Flavor = 'store'; BuildKey = 'Build-:wear:bundleStoreRelease'; ArtifactDir = 'wear/build/outputs/bundle/storeRelease'; Filter = '*.aab'; FallbackApk = 'wear/build/outputs/apk/store/release/wear-store-release.apk' },
        @{ Package = 'wear'; Flavor = 'noLegal'; BuildKey = 'Build-:wear:assembleNoLegalRelease'; ArtifactDir = ''; Filter = ''; FallbackApk = 'wear/build/outputs/apk/noLegal/release/wear-noLegal-release.apk' },
        @{ Package = 'phone'; Flavor = 'store'; BuildKey = 'Build-:phone:bundleStoreRelease'; ArtifactDir = 'phone/build/outputs/bundle/storeRelease'; Filter = '*.aab'; FallbackApk = 'phone/build/outputs/apk/store/release/phone-store-release.apk' },
        @{ Package = 'phone'; Flavor = 'noLegal'; BuildKey = 'Build-:phone:assembleNoLegalRelease'; ArtifactDir = ''; Filter = ''; FallbackApk = 'phone/build/outputs/apk/noLegal/release/phone-noLegal-release.apk' }
    )
    foreach ($lc in $ledgerCandidates) {
        if ($verdict.checks.ContainsKey($lc.BuildKey) -and $verdict.checks[$lc.BuildKey].status -eq 'PASS') {
            $artPath = $lc.FallbackApk
            if ($lc.ArtifactDir) {
                $aab = Get-ChildItem -LiteralPath (Join-Path $repoRoot $lc.ArtifactDir) -Filter $lc.Filter -File -ErrorAction SilentlyContinue | Select-Object -First 1
                if ($aab) { $artPath = "$($lc.ArtifactDir)/$($aab.Name)" }
            }
            if ($pinnedVersionName) {
                Invoke-ReleaseLedgerBuild -Package $lc.Package -Flavor $lc.Flavor -Kind 'release' -Version $pinnedVersionName -Artifact $artPath
            }
        }
    }
    if ($AuditSerial -and (Test-Path -LiteralPath (Join-Path $repoRoot $AuditApk) -PathType Leaf)) {
        $dbgMeta = Join-Path (Split-Path (Join-Path $repoRoot $AuditApk) -Parent) 'output-metadata.json'
        $dbgVer = ''
        if (Test-Path -LiteralPath $dbgMeta -PathType Leaf) {
            try { $dbgVer = [string]((Get-Content -LiteralPath $dbgMeta -Raw | ConvertFrom-Json).elements[0].versionName) } catch { }
        }
        if ($dbgVer) {
            Invoke-ReleaseLedgerBuild -Package 'phone' -Flavor 'store' -Kind 'debug' -Version $dbgVer -Artifact $AuditApk
        }
    }
}

exit $(if ($allPass) { 0 } else { 1 })
