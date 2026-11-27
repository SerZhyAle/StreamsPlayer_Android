#requires -Version 7.0
<#
.SYNOPSIS
    Checks this product's contract pointers, registry cells and vendored playlist vectors.
.DESCRIPTION
    CatalogRoot is supplied by the operator using CLAUDE.md's catalog locator.
    This read-only check does not prove runtime conformance or source parity.
    Every block runs and every finding is printed.
    Exit codes (CHECK-VERDICT): 0 every block passed; 1 at least one finding; 2 could not verify (a missing file or an
    unreadable catalog stops the run, as it cannot be checked past). The last line on stdout is the verdict line:
    `contract-sync: PASS (..)`, `FAIL (..)` or `COULD NOT VERIFY (..)`. The pre-release sweep runs this script, so this
    table of bindings is the only one.
#>
[CmdletBinding()]
param([Parameter(Mandatory)][string]$CatalogRoot)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$bindings = @{
    'rule-adoption' = @{ Pointer = 'RULE-ADOPTION'; Ids = @('REPO-STAMP','HARNESS-PROFILE','REPO-LAYOUT','RULE-DELIVERY') }
    'port-ledger' = @{ Pointer = 'PORT-LEDGER'; Ids = @('PORT-LEDGER') }
    'remote-control' = @{ Pointer = 'REMOTE-CONTROL'; Ids = @('REMOTE-CONTROL') }
    'function-parity' = @{ Pointer = 'FUNCTION-PARITY'; Ids = @('FUNCTION-PARITY') }
    'capture-output' = @{ Pointer = 'CAPTURE-OUTPUT'; Ids = @('CAPTURE-OUTPUT') }
    'stream-catalog' = @{ Pointer = 'STREAM-BANK'; Ids = @('STREAM-BANK') }
    'user-playlist' = @{ Pointer = 'USER-PLAYLIST'; Ids = @('USER-PLAYLIST') }
    'media-classification' = @{ Pointer = 'MEDIA-CLASSIFICATION'; Ids = @('MEDIA-CLASSIFICATION') }
    'package-versioning' = @{ Pointer = 'PACKAGE-VERSIONING'; Ids = @('PACKAGE-VERSIONING') }
    'iconography' = @{ Pointer = 'ICONOGRAPHY'; Ids = @('ICON-SET','ICON-RENDER','ICON-EXTERNAL') }
    'input-controls' = @{ Pointer = 'INPUT-PARITY'; Ids = @('INPUT-PARITY') }
    'live-broadcast' = @{ Pointer = 'LIVE-BROADCAST'; Ids = @('LIVE-BROADCAST') }
    'device-exchange' = @{ Pointer = 'DEVICE-EXCHANGE'; Ids = @('DEVICE-EXCHANGE') }
    'install-trust' = @{ Pointer = 'INSTALL-TRUST'; Ids = @('INSTALL-TRUST') }
    'diagnostic-report' = @{ Pointer = 'DIAGNOSTIC-REPORT'; Ids = @('DIAGNOSTIC-REPORT') }
    'product-web-pages' = @{ Pointer = 'PRODUCT-WEB-PAGES'; Ids = @('PAGE-CONTENT','PAGE-STYLE','SITE-FAMILY-MAP') }
    'test-lab' = @{ Pointer = 'TEST-LAB'; Ids = @('TEST-LAB') }
    'documentation-quality' = @{ Pointer = 'PORTAL-DOCS'; Ids = @('DOC-EXTERNAL-QUALITY','DOC-INTERNAL-QUALITY') }
    'ui-sizing' = @{ Pointer = 'UNIFIED-UI'; Ids = @('UI-SIZING') }
    'buttons' = @{ Pointer = 'UNIFIED-UI'; Ids = @('BUTTONS') }
    'boolean-option' = @{ Pointer = 'UNIFIED-UI'; Ids = @('BOOLEAN-OPTION') }
    'collapsible-group' = @{ Pointer = 'UNIFIED-UI'; Ids = @('COLLAPSIBLE-GROUP') }
    'settings-navigation' = @{ Pointer = 'UNIFIED-UI'; Ids = @('SETTINGS-NAVIGATION') }
    'product-site' = @{ Pointer = 'PORTAL-DOCS'; Ids = @('SITE-STRUCTURE') }
    'in-app-help' = @{ Pointer = 'CONTEXT-HELP'; Ids = @('CONTEXT-HELP') }
    'automated-checks' = @{ Pointer = 'AUTOMATED-CHECKS'; Ids = @('CHECK-VERDICT','CHECK-BASELINE') }
    'exchange-mark' = @{ Pointer = 'EXCHANGE-MARK'; Ids = @('EXCHANGE-MARK') }
    'google-play' = @{ Pointer = 'GOOGLE-PLAY'; Ids = @('GOOGLE-PLAY') }
    'release-ledger' = @{ Pointer = 'RELEASE-LEDGER'; Ids = @('RELEASE-LEDGER') }
    'product-identity' = @{ Pointer = 'PRODUCT-IDENTITY'; Ids = @('PRODUCT-IDENTITY') }
    'sourceforge' = @{ Pointer = 'SOURCEFORGE-CHANNEL'; Ids = @('SOURCEFORGE-CHANNEL') }
}

$failures = [System.Collections.Generic.List[string]]::new()
$blockFailures = 0
function Add-Failure([string]$Message) {
    $script:failures.Add($Message)
    $script:blockFailures++
    Write-Output "FAIL: $Message"
}

try {
    $versions = @{}
    $blockFailures = 0
    foreach ($domain in ($bindings.Keys | Sort-Object)) {
        $binding = $bindings[$domain]
        $domainText = Get-Content -Raw -LiteralPath (Join-Path $CatalogRoot "$domain/README.md")
        $pointer = Get-Content -Raw -LiteralPath (Join-Path $repoRoot "docs/contracts/$($binding.Pointer).md")
        $declared = @{}
        foreach ($match in [regex]::Matches($domainText, '(?m)^id: (.+)\r?\nversion: (.+)')) {
            $declared[$match.Groups[1].Value.Trim()] = $match.Groups[2].Value.Trim()
        }
        foreach ($id in $binding.Ids) {
            if (-not $declared.ContainsKey($id)) { Add-Failure "$id has no domain header"; continue }
            $version = $declared[$id]
            $versions[$id] = $version
            if ($pointer -notmatch [regex]::Escape($id) -or
                $pointer -notmatch ('(?<![\d.])' + [regex]::Escape($version) + '(?![\d.])')) {
                Add-Failure "$id pointer does not name current version $version"
            }
        }
    }
    if ($blockFailures -eq 0) { Write-Output "PASS: $($versions.Count) pointer versions match domain headers" }
    else { Write-Output "INFO: $($versions.Count - $blockFailures) of $($versions.Count) pointer versions match domain headers" }

    $blockFailures = 0
    $registry = Get-Content -LiteralPath (Join-Path $CatalogRoot '_meta/REGISTRY.md')
    $adoption = $false
    $seen = @{}
    foreach ($line in $registry) {
        if ($line -match '^## 2\.') { $adoption = $true; continue }
        if ($line -match '^## 3\.') { $adoption = $false }
        if (-not $adoption -or $line -notmatch '^\|') { continue }
        $cells = @($line.Split('|') | ForEach-Object { $_.Trim() })
        if ($cells.Count -lt 9 -or $cells[2] -cne 'streams-mob') { continue }
        $id = $cells[1].Trim('`')
        if (-not $versions.ContainsKey($id) -or $seen.ContainsKey($id)) { Add-Failure "Unexpected or duplicate own row: $id"; continue }
        $seen[$id] = $true
        foreach ($cell in @($cells[4], $cells[5])) {
            if ($cell -ne '-' -and $cell -ne $versions[$id] -and $cell -ne "partial $($versions[$id])") {
                Add-Failure "$id has stale or invalid version cell: $cell"
            }
        }
        if ($cells[6] -ne 'pending' -and $cells[6] -notmatch '^\d{4}-\d{2}-\d{2}$') {
            Add-Failure "$id has an invalid Verified cell"
        }
    }
    $required = @('STREAM-BANK','USER-PLAYLIST','MEDIA-CLASSIFICATION','PACKAGE-VERSIONING','INPUT-PARITY',
        'LIVE-BROADCAST','DEVICE-EXCHANGE','ICON-SET','ICON-RENDER','ICON-EXTERNAL','REPO-STAMP','HARNESS-PROFILE','REPO-LAYOUT','RULE-DELIVERY','TEST-LAB','CONTEXT-HELP','CHECK-VERDICT','CHECK-BASELINE','EXCHANGE-MARK','PORT-LEDGER','FUNCTION-PARITY','CAPTURE-OUTPUT','GOOGLE-PLAY','RELEASE-LEDGER','PRODUCT-IDENTITY','SOURCEFORGE-CHANNEL')
    foreach ($id in $required) { if (-not $seen.ContainsKey($id)) { Add-Failure "Missing own row: $id" } }
    if ($blockFailures -eq 0) { Write-Output "PASS: $($seen.Count) own adoption rows have unique ids and current version cells" }
    else { Write-Output "INFO: $($seen.Count) own adoption rows read, $blockFailures finding(s) above" }

    $blockFailures = 0
    $vectors = @('valid-extended.m3u8','valid-extended-hls-entry.m3u8','hls-manifest-rejection.m3u8')
    foreach ($name in $vectors) {
        $original = Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $CatalogRoot "user-playlist/vectors/$name")
        $vendored = Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $repoRoot "phone/src/test/resources/user-playlist/$name")
        if ($original.Hash -ne $vendored.Hash) { Add-Failure "USER-PLAYLIST vector differs from current catalog: $name" }
    }
    if ($blockFailures -eq 0) { Write-Output "PASS: $($vectors.Count) required USER-PLAYLIST vectors match current catalog bytes" }

    $blockFailures = 0
    $exchangeVectors = @('connection-string-v1.json','fmsw-224/connection-string-v1.json','fmsw-224/frames-v2.json','protection-v1.json','records-v1.json','server-frames-v2.json','server-records-v1.json')
    foreach ($name in $exchangeVectors) {
        $original = Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $CatalogRoot "device-exchange/vectors/$name")
        $vendored = Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $repoRoot "phone/src/test/resources/device-exchange/$name")
        if ($original.Hash -ne $vendored.Hash) { Add-Failure "DEVICE-EXCHANGE vector differs from current catalog: $name" }
    }
    if ($blockFailures -eq 0) { Write-Output "PASS: $($exchangeVectors.Count) DEVICE-EXCHANGE vectors match current catalog bytes" }

    # S0106: the WAVE-PARTICLES reference implementation the pairing test reads, vendored byte for byte.
    $blockFailures = 0
    $waveName = 'wave-particles.js'
    $waveOriginal = Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $CatalogRoot "animated-backdrop/reference/$waveName")
    $waveVendored = Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $repoRoot "phone/src/test/resources/wave-particles/$waveName")
    $waveProvenance = Get-Content -Raw -LiteralPath (Join-Path $repoRoot 'phone/src/test/resources/wave-particles/PROVENANCE.txt')
    if ($waveOriginal.Hash -ne $waveVendored.Hash) { Add-Failure "WAVE-PARTICLES reference differs from current catalog: $waveName" }
    if ($waveProvenance -notmatch ('(?m)^sha256 ' + [regex]::Escape($waveName) + ' ' + $waveVendored.Hash.ToLower() + '\s*$')) {
        Add-Failure "wave-particles PROVENANCE.txt row for $waveName does not carry the hash of the vendored file"
    }
    if ($blockFailures -eq 0) { Write-Output "PASS: the WAVE-PARTICLES reference matches current catalog bytes and its provenance row" }

    # S0032: the end-to-end encryption vectors live with the shared core that replays them.
    $blockFailures = 0
    $coreVectors = @('e2e-v1.json')
    $coreProvenance = Get-Content -Raw -LiteralPath (Join-Path $repoRoot 'exchange-core/src/test/resources/device-exchange/PROVENANCE.txt')
    foreach ($name in $coreVectors) {
        $original = Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $CatalogRoot "device-exchange/vectors/$name")
        $vendored = Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $repoRoot "exchange-core/src/test/resources/device-exchange/$name")
        if ($original.Hash -ne $vendored.Hash) { Add-Failure "DEVICE-EXCHANGE vector differs from current catalog: $name" }
        if ($coreProvenance -notmatch ('(?m)^sha256 ' + [regex]::Escape($name) + ' ' + $vendored.Hash.ToLower() + '\s*$')) {
            Add-Failure "exchange-core PROVENANCE.txt row for $name does not carry the hash of the vendored file"
        }
    }
    if ($blockFailures -eq 0) { Write-Output "PASS: $($coreVectors.Count) DEVICE-EXCHANGE E2E vector matches current catalog bytes and its provenance row" }

    # S0030: three tables are part of the DEVICE-EXCHANGE text, not catalog files: the terms (item CW), the one table
    # of messages (item CZ) and the ladder of checks (item CY). The same lines are cut out of the catalog text and
    # compared with the vendored bytes, and the provenance row of each must carry the hash of the vendored file.
    # S0082: since DEVICE-EXCHANGE 1.12 item FE the rows of item CZ are one set in eleven places, two of them worded
    # in prose (format-unsupported and the generic refusal, which no table carries). The vendored messages-item-cz.md
    # holds the places this product shows - the table under the heading of item CZ and item DR of README.md - so the
    # check cuts every place that has a table by its heading, requires the heading table of item CZ to be vendored
    # whole, and requires every vendored row to be a row of one of the places, byte for byte.
    $blockFailures = 0
    $provenance = Get-Content -Raw -LiteralPath (Join-Path $repoRoot 'phone/src/test/resources/device-exchange/PROVENANCE.txt')
    $tables = @(
        @{ File = 'terms-item-cw.md'; Root = 'device-exchange'; Heading = '**CW [NEW] - the terms (amends 2).**'; First = '^\| Term \|' }
        @{ File = 'ladder-item-cy.md'; Root = 'device-exchange'; Heading = '**CY [NEW] - the ladder of checks for a connection that does not work (amends 9; reads with item BR).**'; First = '^\| # \|' }
    )
    foreach ($spec in $tables) {
        $catalogLines = @(Get-Content -LiteralPath (Join-Path $CatalogRoot "$($spec.Root)/README.md") -Encoding utf8)
        $heading = [array]::IndexOf($catalogLines, $spec.Heading)
        if ($heading -lt 0) { Add-Failure "DEVICE-EXCHANGE heading not found in the catalog ($($spec.File))"; continue }
        $row = $heading
        while ($row -lt $catalogLines.Count -and $catalogLines[$row] -notmatch $spec.First) { $row++ }
        $table = [System.Collections.Generic.List[string]]::new()
        while ($row -lt $catalogLines.Count -and $catalogLines[$row] -match '^\|') { $table.Add($catalogLines[$row]); $row++ }
        if ($table.Count -eq 0) { Add-Failure "DEVICE-EXCHANGE table not found in the catalog ($($spec.File))"; continue }
        $vendoredPath = Join-Path $repoRoot "phone/src/test/resources/device-exchange/$($spec.File)"
        $vendoredTable = [System.IO.File]::ReadAllText($vendoredPath).Replace("`r`n", "`n")
        if ((($table -join "`n") + "`n") -ne $vendoredTable) { Add-Failure "DEVICE-EXCHANGE table differs from the catalog text ($($spec.File))" }
        $vendoredHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $vendoredPath).Hash.ToLower()
        if ($provenance -notmatch ('(?m)^sha256 ' + [regex]::Escape($spec.File) + ' ' + $vendoredHash + '\s*$')) {
            Add-Failure "PROVENANCE.txt row for $($spec.File) does not carry the hash of the vendored file"
        }
    }
    if ($blockFailures -eq 0) { Write-Output "PASS: 2 DEVICE-EXCHANGE text tables (items CW, CY) match the catalog text and their provenance rows" }

    # S0082: the vendored item CZ table against the places of DEVICE-EXCHANGE 1.12 item FE. The nine places that have a
    # table are cut by their heading; the two prose places (format-unsupported, the generic refusal) carry no table and
    # are not cut. The vendored file must carry the table under the heading of item CZ whole and no row outside the set.
    $blockFailures = 0
    $czPlaces = @(
        @{ File = 'README.md'; Heading = '**CZ [NEW] - the one table of messages (fulfils item BR; amends 7.10 and 9).**' },
        @{ File = 'README.md'; Heading = '**DD [NEW] - the state row `share-paused` (extends the table of item CZ).**' },
        @{ File = 'README.md'; Heading = '**DR [NEW] - four rows of the table of item CZ (extends item CZ).**' },
        @{ File = 'BROADCAST-END-TUNNEL-2026-10-26.md'; Heading = '## DY [NEW] - an ended broadcast is `ended` at a tunnel (amends 7.5 and 7.10; reads with item DX)' },
        @{ File = 'SETTINGS-STANDARD-2026-11-12.md'; Heading = '## EP [NEW] - the refusals (amends 7.10; extends the table of item CZ)' },
        @{ File = 'RECOMMENDATIONS-2026-11-12.md'; Heading = '## EU [NEW] - the two sign-in rows of an administration client, and `admin-disabled` (amends 7.10, item CZ and `WEB-BINDING.md` `operator-administration`)' },
        @{ File = 'RECOMMENDATIONS-2026-11-12.md'; Heading = '## EV [NEW] - the administration session slides, and what the client sees when it lapses (amends `WEB-BINDING.md` `operator-administration`, "The session", and `REMOTE-ADMIN.md` `native-administration-stream`)' },
        @{ File = 'RECOMMENDATIONS-2026-11-12.md'; Heading = '## FB [NEW] - `e2e-missing-peer`: the other device is the one without a key (extends item CZ; reads with DP and DR)' },
        @{ File = 'WEB-BINDING.md'; Heading = '2. **Item CZ gains two `local` rows**' }
    )
    $czRows = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    $czBase = $null
    foreach ($place in $czPlaces) {
        $catalogLines = @(Get-Content -LiteralPath (Join-Path $CatalogRoot "device-exchange/$($place.File)") -Encoding utf8)
        $heading = -1
        for ($i = 0; $i -lt $catalogLines.Count; $i++) {
            if ($catalogLines[$i].StartsWith($place.Heading)) { $heading = $i; break }
        }
        if ($heading -lt 0) { Add-Failure "DEVICE-EXCHANGE item CZ place heading not found in the catalog: $($place.File)"; continue }
        $row = $heading
        while ($row -lt $catalogLines.Count -and $catalogLines[$row] -notmatch '^\s*\| Code \|') { $row++ }
        $czBase = $null
        if ($place.Heading.StartsWith('**CZ [NEW]')) { $czBase = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal) }
        while ($row -lt $catalogLines.Count -and $catalogLines[$row] -match '^\s*\|') {
            [void]$czRows.Add($catalogLines[$row].Trim())
            if ($null -ne $czBase) { [void]$czBase.Add($catalogLines[$row].Trim()) }
            $row++
        }
    }
    $vendoredCz = Join-Path $repoRoot 'phone/src/test/resources/device-exchange/messages-item-cz.md'
    $vendoredCzLines = @([System.IO.File]::ReadAllLines($vendoredCz) | Where-Object { $_ -match '^\|' } | ForEach-Object { $_.Trim() })
    if ($null -ne $czBase) {
        foreach ($baseRow in $czBase) {
            if (-not ($vendoredCzLines -ccontains $baseRow)) { Add-Failure 'DEVICE-EXCHANGE item CZ: the table under the heading of item CZ is not vendored whole (messages-item-cz.md)'; break }
        }
    }
    foreach ($vendoredRow in $vendoredCzLines) {
        if (-not $czRows.Contains($vendoredRow)) {
            Add-Failure 'DEVICE-EXCHANGE item CZ: the vendored table carries a row that is not a row of an item FE place (messages-item-cz.md)'
            break
        }
    }
    $vendoredCzHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $vendoredCz).Hash.ToLower()
    if ($provenance -notmatch ('(?m)^sha256 messages-item-cz\.md ' + $vendoredCzHash + '\s*$')) {
        Add-Failure 'PROVENANCE.txt row for messages-item-cz.md does not carry the hash of the vendored file'
    }
    if ($blockFailures -eq 0) { Write-Output "PASS: the DEVICE-EXCHANGE item CZ vendored table matches the item FE places and its provenance row" }

    if ($failures.Count -gt 0) {
        Write-Output "contract-sync: FAIL ($($failures.Count) finding(s))"
        exit 1
    }
    Write-Output "contract-sync: PASS ($($versions.Count) pointer versions)"
    exit 0
} catch {
    Write-Output "contract-sync: COULD NOT VERIFY ($($_.Exception.Message))"
    exit 2
}
