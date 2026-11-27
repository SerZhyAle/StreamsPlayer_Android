#requires -Version 7.0
<#
.SYNOPSIS
    GOOGLE-PLAY 0.1 rung-2 pre-upload gate for store App Bundles (.aab) and release notes.

.DESCRIPTION
    Checks each provided release .aab against tools/release/play-history.json before upload:
      - Rule 1: bundle package matches expected applicationId (`com.sza.streamsplayer` for phone/wear,
        `com.sza.streamsplayer.watchface` for watchface; watchface must carry hasCode="false").
      - Rule 6: versionCode is strictly greater than every previously used code for that console app
        (phone and wear share one space), distinct between phone and wear in the same run, and <= 2100000000.
      - Rule 8: targetSdk meets the form factor's target-API floor and floorReadDate is within MaxFloorAgeDays.
      - Rule 9: builds a universal APK (`bundletool build-apks --mode=universal`) and runs `aapt2 dump badging`
        to verify no higher minSdk, no dropped ABI and no newly added required `uses-feature` vs baseline.
      - Rule 22: compares merged manifest `FOREGROUND_SERVICE_*` permissions and `foregroundServiceType` values
        against declared App content types and the previous release baseline.
      - Rule 26 (with -CheckReleaseNotes): validates `## 8. Release notes` blocks in
        docs/play/PLAY_RELEASE_RECORD.md (`en-US`, `ru-RU`, `uk` only, <= 500 characters each).

    Exit codes (CHECK-VERDICT):
      0  play-upload: PASS (...)
      1  play-upload: FAIL (...)
      2  play-upload: COULD NOT VERIFY (...)
#>
[CmdletBinding(PositionalBinding = $false)]
param(
    [string]$PhoneBundle = '',
    [string]$WearBundle = '',
    [string]$WatchfaceBundle = '',
    [string]$HistoryPath = (Join-Path $PSScriptRoot 'play-history.json'),
    [string]$ReleaseRecordPath = '',
    [switch]$CheckReleaseNotes,
    [switch]$AllowSameBaseline,
    [int]$MaxFloorAgeDays = 30,
    [string]$AsOfDate = '',
    [string]$BundletoolJar = '',
    [string]$Aapt2Path = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

Add-Type -AssemblyName System.IO.Compression.FileSystem

$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
if (-not $ReleaseRecordPath) {
    $ReleaseRecordPath = Join-Path $repoRoot 'docs/play/PLAY_RELEASE_RECORD.md'
}

$findings = [System.Collections.Generic.List[string]]::new()
function Add-Finding([string]$Rule, [string]$Message) {
    $script:findings.Add("FAIL [$Rule] $Message")
    Write-Host "FAIL [$Rule] $Message"
}

function Test-RunnableBundletoolJar {
    param([string]$JarPath)
    if (-not $JarPath.EndsWith('.jar', [StringComparison]::OrdinalIgnoreCase)) {
        return $true
    }
    try {
        $zip = [System.IO.Compression.ZipFile]::OpenRead($JarPath)
        try {
            $entry = $zip.GetEntry('META-INF/MANIFEST.MF')
            if ($null -eq $entry) { return $false }
            $reader = [System.IO.StreamReader]::new($entry.Open())
            try {
                $manifestText = $reader.ReadToEnd()
            } finally {
                $reader.Dispose()
            }
            return ($manifestText -match '(?m)^Main-Class:[^\S\r\n]*\S+')
        } finally {
            $zip.Dispose()
        }
    } catch {
        return $false
    }
}

function Select-RunnableBundletoolJar {
    param([System.IO.FileInfo[]]$Candidates)
    $sorted = @($Candidates) |
        Where-Object { $_.Name -notlike '*-sources.jar' -and $_.Name -notlike '*-javadoc.jar' } |
        Sort-Object @{ Expression = { $_.Name -like 'bundletool-all-*' }; Descending = $true }, @{ Expression = { $_.FullName }; Descending = $true }
    foreach ($cand in $sorted) {
        if (Test-RunnableBundletoolJar -JarPath $cand.FullName) {
            return $cand.FullName
        }
    }
    return $null
}

function Resolve-Bundletool {
    param([string]$Explicit)
    if ($Explicit) {
        if (-not (Test-Path -LiteralPath $Explicit -PathType Leaf)) {
            throw "Bundletool not found at '$Explicit'."
        }
        $resolved = (Resolve-Path -LiteralPath $Explicit).Path
        if (-not (Test-RunnableBundletoolJar -JarPath $resolved)) {
            throw "Bundletool jar '$resolved' has no Main-Class manifest attribute (use bundletool-all-*.jar)."
        }
        return $resolved
    }
    if ($env:BUNDLETOOL_JAR -and (Test-Path -LiteralPath $env:BUNDLETOOL_JAR -PathType Leaf)) {
        $resolvedEnv = (Resolve-Path -LiteralPath $env:BUNDLETOOL_JAR).Path
        if (-not (Test-RunnableBundletoolJar -JarPath $resolvedEnv)) {
            throw "BUNDLETOOL_JAR '$resolvedEnv' has no Main-Class manifest attribute (use bundletool-all-*.jar)."
        }
        return $resolvedEnv
    }
    $onPath = Get-Command bundletool -ErrorAction SilentlyContinue
    if ($onPath) { return $onPath.Source }

    $localDirs = [System.Collections.Generic.List[string]]::new()
    $toolsRel = Join-Path $repoRoot 'tools/release'
    if (Test-Path -LiteralPath $toolsRel -PathType Container) { $localDirs.Add($toolsRel) }
    $s0047Rel = Join-Path $repoRoot 'temp/S0047/release-build'
    if (Test-Path -LiteralPath $s0047Rel -PathType Container) { $localDirs.Add($s0047Rel) }
    $tempRoot = Join-Path $repoRoot 'temp'
    if (Test-Path -LiteralPath $tempRoot -PathType Container) {
        foreach ($d in (Get-ChildItem -LiteralPath $tempRoot -Directory -ErrorAction SilentlyContinue)) {
            $rb = Join-Path $d.FullName 'release-build'
            if ((Test-Path -LiteralPath $rb -PathType Container) -and ($rb -notin $localDirs)) {
                $localDirs.Add($rb)
            }
        }
    }
    foreach ($dir in $localDirs) {
        $localJars = @(Get-ChildItem -LiteralPath $dir -Filter 'bundletool-*.jar' -File -ErrorAction SilentlyContinue)
        $picked = Select-RunnableBundletoolJar -Candidates $localJars
        if ($picked) { return $picked }
    }

    $homeDir = if ($env:USERPROFILE) { $env:USERPROFILE } else { $env:HOME }
    if ($homeDir) {
        $gradleCache = Join-Path $homeDir '.gradle/caches/modules-2/files-2.1/com.android.tools.build/bundletool'
        if (Test-Path -LiteralPath $gradleCache -PathType Container) {
            $cacheJars = @(Get-ChildItem -LiteralPath $gradleCache -Recurse -Filter 'bundletool-*.jar' -File -ErrorAction SilentlyContinue)
            $picked = Select-RunnableBundletoolJar -Candidates $cacheJars
            if ($picked) { return $picked }
        }
    }
    throw 'bundletool runnable jar or binary not found (set -BundletoolJar or BUNDLETOOL_JAR; library jars without Main-Class are skipped).'
}

$script:FgsTypeFlags = @(
    @{ Mask = [uint64]0x00000001; Name = 'dataSync' }
    @{ Mask = [uint64]0x00000002; Name = 'mediaPlayback' }
    @{ Mask = [uint64]0x00000004; Name = 'phoneCall' }
    @{ Mask = [uint64]0x00000008; Name = 'location' }
    @{ Mask = [uint64]0x00000010; Name = 'connectedDevice' }
    @{ Mask = [uint64]0x00000020; Name = 'mediaProjection' }
    @{ Mask = [uint64]0x00000040; Name = 'camera' }
    @{ Mask = [uint64]0x00000080; Name = 'microphone' }
    @{ Mask = [uint64]0x00000100; Name = 'health' }
    @{ Mask = [uint64]0x00000200; Name = 'remoteMessaging' }
    @{ Mask = [uint64]0x00000400; Name = 'systemExempted' }
    @{ Mask = [uint64]0x00000800; Name = 'shortService' }
    @{ Mask = [uint64]0x00002000; Name = 'mediaProcessing' }
    @{ Mask = [uint64]0x40000000; Name = 'specialUse' }
)

function Resolve-ForegroundServiceTypes {
    param([string]$RawValue)
    $decoded = [System.Collections.Generic.List[string]]::new()
    if ([string]::IsNullOrWhiteSpace($RawValue)) { return @() }
    foreach ($part in ($RawValue -split '\|')) {
        $trimmed = $part.Trim()
        if (-not $trimmed) { continue }
        [uint64]$mask = 0
        $isNumeric = $false
        if ($trimmed -match '^0[xX]([0-9a-fA-F]+)$') {
            $mask = [uint64]::Parse($Matches[1], [Globalization.NumberStyles]::HexNumber, [Globalization.CultureInfo]::InvariantCulture)
            $isNumeric = $true
        } elseif ($trimmed -match '^\d+$') {
            $mask = [uint64]::Parse($trimmed, [Globalization.NumberStyles]::Integer, [Globalization.CultureInfo]::InvariantCulture)
            $isNumeric = $true
        }
        if (-not $isNumeric) {
            $decoded.Add($trimmed)
            continue
        }
        $remaining = $mask
        foreach ($flag in $script:FgsTypeFlags) {
            if (($remaining -band $flag.Mask) -ne 0) {
                $decoded.Add($flag.Name)
                $remaining = $remaining -bxor $flag.Mask
            }
        }
        if ($remaining -ne 0) {
            $decoded.Add(('0x{0:x}' -f $remaining))
        }
    }
    return @($decoded)
}

function Resolve-Aapt2 {
    param([string]$Explicit)
    if ($Explicit) {
        if (-not (Test-Path -LiteralPath $Explicit -PathType Leaf)) {
            throw "aapt2 not found at '$Explicit'."
        }
        return (Resolve-Path -LiteralPath $Explicit).Path
    }
    $onPath = Get-Command aapt2 -ErrorAction SilentlyContinue
    if ($onPath) { return $onPath.Source }
    $sdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } elseif ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA 'Android/Sdk' } else { '' }
    if ($sdkRoot) {
        $btRoot = Join-Path $sdkRoot 'build-tools'
        if (Test-Path -LiteralPath $btRoot -PathType Container) {
            $exeName = if ($IsWindows) { 'aapt2.exe' } else { 'aapt2' }
            $cand = Get-ChildItem -LiteralPath $btRoot -Directory -ErrorAction SilentlyContinue |
                Sort-Object { $v = $null; if ([version]::TryParse($_.Name, [ref]$v)) { $v } else { [version]'0.0' } } -Descending |
                ForEach-Object { Join-Path $_.FullName $exeName } |
                Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } |
                Select-Object -First 1
            if ($cand) { return $cand }
        }
    }
    throw 'aapt2 executable not found in PATH or Android SDK build-tools.'
}

function Invoke-ExternalTool {
    param([string]$ToolPath, [string[]]$Arguments)
    if ($ToolPath.EndsWith('.jar', [StringComparison]::OrdinalIgnoreCase)) {
        $out = & java -jar $ToolPath @Arguments 2>&1 | Out-String
        return [pscustomobject]@{ ExitCode = $LASTEXITCODE; Output = $out }
    }
    if ($ToolPath.EndsWith('.ps1', [StringComparison]::OrdinalIgnoreCase)) {
        $global:LASTEXITCODE = 0
        $out = & $ToolPath @Arguments 2>&1 | Out-String
        return [pscustomobject]@{ ExitCode = $LASTEXITCODE; Output = $out }
    }
    $out = & $ToolPath @Arguments 2>&1 | Out-String
    return [pscustomobject]@{ ExitCode = $LASTEXITCODE; Output = $out }
}

function Test-ReleaseNotes {
    param([string]$RecordPath)
    if (-not (Test-Path -LiteralPath $RecordPath -PathType Leaf)) {
        throw "Release record not found at '$RecordPath'."
    }
    $text = ([IO.File]::ReadAllText($RecordPath)) -replace "`r`n", "`n"
    $secMatch = [regex]::Match($text, '(?ms)^## 8\. Release notes[^\n]*\n(.*?)(?=^## |\z)')
    if (-not $secMatch.Success) {
        Add-Finding 'Rule 26' "Section '## 8. Release notes' missing from $RecordPath"
        return
    }
    $section = $secMatch.Groups[1].Value
    if ($section -match '(?m)^###\s+uk-UA\b') {
        Add-Finding 'Rule 26' 'Release notes use uk-UA instead of Play Console code uk'
    }
    foreach ($code in @('en-US', 'ru-RU', 'uk')) {
        $m = [regex]::Match($section, "(?ms)^### $([regex]::Escape($code))[ \t]*\n(.*?)(?=^### |\z)")
        if (-not $m.Success) {
            Add-Finding 'Rule 26' "Missing release-note block '### $code' in $RecordPath"
            continue
        }
        $body = $m.Groups[1].Value.Trim()
        if ([string]::IsNullOrWhiteSpace($body)) {
            Add-Finding 'Rule 26' "Release-note block '### $code' is empty"
            continue
        }
        if ($body.Length -gt 500) {
            Add-Finding 'Rule 26' "Release-note block '### $code' is $($body.Length) chars (limit 500)"
        } else {
            Write-Host "PASS [Rule 26] ${code}: $($body.Length)/500 chars"
        }
    }
}

$tempDir = Join-Path $repoRoot ('temp/S0145/play-check-' + [guid]::NewGuid().ToString('N'))

try {
    if (-not (Test-Path -LiteralPath $HistoryPath -PathType Leaf)) {
        throw "History file not found at '$HistoryPath'."
    }
    $history = [IO.File]::ReadAllText($HistoryPath) | ConvertFrom-Json -Depth 10

    $asOf = if ($AsOfDate) {
        [datetime]::ParseExact($AsOfDate, 'yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture)
    } else {
        (Get-Date).Date
    }

    $requested = @()
    if ($PhoneBundle) { $requested += [pscustomobject]@{ Module = 'phone'; AppId = 'com.sza.streamsplayer'; Path = $PhoneBundle } }
    if ($WearBundle) { $requested += [pscustomobject]@{ Module = 'wear'; AppId = 'com.sza.streamsplayer'; Path = $WearBundle } }
    if ($WatchfaceBundle) { $requested += [pscustomobject]@{ Module = 'watchface'; AppId = 'com.sza.streamsplayer.watchface'; Path = $WatchfaceBundle } }

    if ($requested.Count -eq 0 -and -not $CheckReleaseNotes) {
        throw 'Supply at least one bundle (-PhoneBundle, -WearBundle, -WatchfaceBundle) or -CheckReleaseNotes.'
    }

    if ($CheckReleaseNotes) {
        Test-ReleaseNotes -RecordPath $ReleaseRecordPath
    }

    if ($requested.Count -gt 0) {
        $bundletool = Resolve-Bundletool -Explicit $BundletoolJar
        $aapt2 = Resolve-Aapt2 -Explicit $Aapt2Path
        New-Item -ItemType Directory -Path $tempDir -Force | Out-Null

        $codesByApp = @{}
        foreach ($item in $requested) {
            if (-not (Test-Path -LiteralPath $item.Path -PathType Leaf)) {
                throw "Bundle not found for $($item.Module): '$($item.Path)'."
            }
            $bundlePath = (Resolve-Path -LiteralPath $item.Path).Path
            $appSpec = $history.apps.($item.AppId)
            if ($null -eq $appSpec) { throw "No app entry '$($item.AppId)' in $HistoryPath." }
            $modSpec = $appSpec.modules.($item.Module)
            if ($null -eq $modSpec) { throw "No module entry '$($item.Module)' under '$($item.AppId)' in $HistoryPath." }

            # 1. Validate bundle
            $valRes = Invoke-ExternalTool -ToolPath $bundletool -Arguments @('validate', "--bundle=$bundlePath")
            if ($valRes.ExitCode -ne 0) {
                Add-Finding 'BundleValidate' "$($item.Module): bundletool validate failed (exit $($valRes.ExitCode)): $($valRes.Output.Trim())"
                continue
            }

            # 2. Dump merged manifest
            $manRes = Invoke-ExternalTool -ToolPath $bundletool -Arguments @('dump', 'manifest', "--bundle=$bundlePath")
            if ($manRes.ExitCode -ne 0) {
                Add-Finding 'ManifestDump' "$($item.Module): bundletool dump manifest failed (exit $($manRes.ExitCode)): $($manRes.Output.Trim())"
                continue
            }
            $xmlStart = $manRes.Output.IndexOf('<manifest')
            if ($xmlStart -lt 0) {
                throw "bundletool dump manifest output for $($item.Module) contained no <manifest> element."
            }
            [xml]$manifestXml = $manRes.Output.Substring($xmlStart)
            $androidNs = 'http://schemas.android.com/apk/res/android'
            $manifestEl = $manifestXml.manifest

            $pkg = $manifestEl.GetAttribute('package')
            $vCodeRaw = $manifestEl.GetAttribute('versionCode', $androidNs)
            $vName = $manifestEl.GetAttribute('versionName', $androidNs)
            $vCode = 0L
            if (-not [long]::TryParse($vCodeRaw, [ref]$vCode)) {
                Add-Finding 'Rule 6' "$($item.Module): unreadable android:versionCode '$vCodeRaw'"
                continue
            }

            # Rule 1: identity parity
            if ($pkg -ne $item.AppId) {
                Add-Finding 'Rule 1' "$($item.Module): bundle package '$pkg' != expected '$($item.AppId)'"
            }
            if ($item.Module -eq 'watchface') {
                $appNode = $manifestEl.SelectSingleNode('application')
                $hasCode = if ($appNode) { $appNode.GetAttribute('hasCode', $androidNs) } else { '' }
                if ($hasCode -ne 'false') {
                    Add-Finding 'Rule 1' "watchface: expected android:hasCode='false', got '$hasCode'"
                }
            }

            # Rule 6: monotonic versionCode across app (phone + wear together) and <= 2.1e9 ceiling (rule 7)
            if ($vCode -gt 2100000000L) {
                Add-Finding 'Rule 6' "$($item.Module): versionCode $vCode exceeds Play ceiling 2100000000"
            }
            $usedCodes = @($appSpec.usedVersionCodes | ForEach-Object { [long]$_ })
            if ($usedCodes.Count -gt 0) {
                $maxUsed = ($usedCodes | Measure-Object -Maximum).Maximum
                if ($AllowSameBaseline) {
                    if ($vCode -lt $maxUsed) {
                        Add-Finding 'Rule 6' "$($item.Module) ($($item.AppId)): versionCode $vCode < max used $maxUsed"
                    }
                } else {
                    if ($vCode -le $maxUsed) {
                        Add-Finding 'Rule 6' "$($item.Module) ($($item.AppId)): versionCode $vCode must exceed max used $maxUsed"
                    }
                }
            }
            if (-not $codesByApp.ContainsKey($item.AppId)) { $codesByApp[$item.AppId] = @{} }
            if ($codesByApp[$item.AppId].ContainsKey($vCode)) {
                Add-Finding 'Rule 6' "$($item.AppId): $($item.Module) shares versionCode $vCode with $($codesByApp[$item.AppId][$vCode])"
            } else {
                $codesByApp[$item.AppId][$vCode] = $item.Module
            }

            # Rule 8: targetSdk vs floor and reading freshness
            $usesSdk = $manifestEl.SelectSingleNode('uses-sdk')
            $minSdk = if ($usesSdk) { [int]$usesSdk.GetAttribute('minSdkVersion', $androidNs) } else { 0 }
            $targetSdk = if ($usesSdk) { [int]$usesSdk.GetAttribute('targetSdkVersion', $androidNs) } else { 0 }
            $floor = [int]$modSpec.targetApiFloor
            if ([string]::IsNullOrWhiteSpace([string]$modSpec.floorReadDate)) {
                Add-Finding 'Rule 8' "$($item.Module): floorReadDate is missing from $HistoryPath"
            } else {
                $readDt = [datetime]::ParseExact([string]$modSpec.floorReadDate, 'yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture)
                $ageDays = ($asOf - $readDt).TotalDays
                if ($ageDays -gt $MaxFloorAgeDays) {
                    Add-Finding 'Rule 8' "$($item.Module): target-API floor reading ($($modSpec.floorReadDate)) is $([int]$ageDays) days old (max $MaxFloorAgeDays)"
                }
            }
            if ($targetSdk -lt $floor) {
                Add-Finding 'Rule 8' "$($item.Module): targetSdk $targetSdk < Play floor $floor"
            }

            # Rule 22: foreground-service permissions & service types
            $fgsPerms = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
            foreach ($permNode in $manifestEl.SelectNodes('uses-permission')) {
                $permName = $permNode.GetAttribute('name', $androidNs)
                if ($permName -like 'android.permission.FOREGROUND_SERVICE_*') {
                    [void]$fgsPerms.Add($permName)
                }
            }
            $fgsTypes = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
            foreach ($svcNode in $manifestEl.SelectNodes('application/service')) {
                $rawTypes = $svcNode.GetAttribute('foregroundServiceType', $androidNs)
                foreach ($t in (Resolve-ForegroundServiceTypes -RawValue $rawTypes)) {
                    [void]$fgsTypes.Add($t)
                }
            }
            $declaredPerms = @($modSpec.declaredFgsPermissions)
            $declaredTypes = @($modSpec.declaredFgsTypes)
            foreach ($p in $fgsPerms) {
                if ($p -notin $declaredPerms) {
                    Add-Finding 'Rule 22' "$($item.Module): undeclared foreground-service permission '$p' (not in App content declaredFgsPermissions)"
                }
            }
            foreach ($t in $fgsTypes) {
                if ($t -notin $declaredTypes) {
                    Add-Finding 'Rule 22' "$($item.Module): undeclared foregroundServiceType '$t' (not in App content declaredFgsTypes)"
                }
            }
            if ($null -ne $modSpec.baseline) {
                $baseFgsPerms = @($modSpec.baseline.fgsPermissions)
                $baseFgsTypes = @($modSpec.baseline.fgsTypes)
                foreach ($p in $fgsPerms) {
                    if ($p -notin $baseFgsPerms) {
                        Add-Finding 'Rule 22' "$($item.Module): new foreground-service permission '$p' not in previous release baseline"
                    }
                }
                foreach ($t in $fgsTypes) {
                    if ($t -notin $baseFgsTypes) {
                        Add-Finding 'Rule 22' "$($item.Module): new foregroundServiceType '$t' not in previous release baseline"
                    }
                }
            }

            # Rule 9: build universal APK + aapt2 dump badging for required features and ABIs
            $apksOut = Join-Path $tempDir "$($item.Module).apks"
            $uniDir = Join-Path $tempDir "$($item.Module)-uni"
            $buildApksRes = Invoke-ExternalTool -ToolPath $bundletool -Arguments @('build-apks', "--bundle=$bundlePath", "--output=$apksOut", '--mode=universal', '--overwrite')
            if ($buildApksRes.ExitCode -ne 0 -or -not (Test-Path -LiteralPath $apksOut -PathType Leaf)) {
                Add-Finding 'Rule 9' "$($item.Module): bundletool build-apks --mode=universal failed (exit $($buildApksRes.ExitCode)): $($buildApksRes.Output.Trim())"
                continue
            }
            New-Item -ItemType Directory -Path $uniDir -Force | Out-Null
            $uniApk = Join-Path $uniDir 'universal.apk'
            $zip = [System.IO.Compression.ZipFile]::OpenRead($apksOut)
            try {
                $entry = $zip.GetEntry('universal.apk')
                if ($null -eq $entry) { throw "universal.apk entry missing in $apksOut" }
                [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $uniApk, $true)
            } finally {
                $zip.Dispose()
            }

            $badgingRes = Invoke-ExternalTool -ToolPath $aapt2 -Arguments @('dump', 'badging', $uniApk)
            if ($badgingRes.ExitCode -ne 0) {
                Add-Finding 'Rule 9' "$($item.Module): aapt2 dump badging failed (exit $($badgingRes.ExitCode)): $($badgingRes.Output.Trim())"
                continue
            }

            $reqFeatures = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
            $abis = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
            $badgingMinSdk = $minSdk
            foreach ($line in ($badgingRes.Output -split '\r?\n')) {
                if ($line -match "^uses-feature:\s+name='([^']+)'") {
                    [void]$reqFeatures.Add($Matches[1])
                } elseif ($line -match "^sdkVersion:'(\d+)'") {
                    $badgingMinSdk = [int]$Matches[1]
                } elseif ($line -match '^native-code:\s*(.+)$') {
                    foreach ($m in [regex]::Matches($Matches[1], "'([^']+)'")) {
                        [void]$abis.Add($m.Groups[1].Value)
                    }
                }
            }

            if ($null -ne $modSpec.baseline) {
                $baseMinSdk = [int]$modSpec.baseline.minSdk
                if ($badgingMinSdk -gt $baseMinSdk) {
                    Add-Finding 'Rule 9' "$($item.Module): minSdk raised from $baseMinSdk to $badgingMinSdk (narrows reach)"
                }
                foreach ($baseAbi in @($modSpec.baseline.abis)) {
                    if (-not $abis.Contains([string]$baseAbi)) {
                        Add-Finding 'Rule 9' "$($item.Module): ABI '$baseAbi' dropped vs baseline (narrows reach)"
                    }
                }
                $baseReq = @($modSpec.baseline.requiredFeatures)
                foreach ($feat in $reqFeatures) {
                    if ($feat -notin $baseReq) {
                        Add-Finding 'Rule 9' "$($item.Module): new required uses-feature '$feat' added vs baseline (narrows reach)"
                    }
                }
            }

            $featText = if ($reqFeatures.Count -gt 0) { (@($reqFeatures) | Sort-Object) -join ',' } else { 'none' }
            $abiText = if ($abis.Count -gt 0) { (@($abis) | Sort-Object) -join ',' } else { 'none' }
            $fgsText = if ($fgsTypes.Count -gt 0) { (@($fgsTypes) | Sort-Object) -join ',' } else { 'none' }
            Write-Host "CHECKED $($item.Module): pkg=$pkg version=$vName ($vCode) minSdk=$badgingMinSdk targetSdk=$targetSdk features=[$featText] abis=[$abiText] fgs=[$fgsText]"
        }
    }

    if ($findings.Count -gt 0) {
        Write-Output "play-upload: FAIL ($($findings.Count) finding(s))"
        exit 1
    }
    Write-Output "play-upload: PASS ($($requested.Count) bundle(s) checked)"
    exit 0
} catch {
    Write-Output "play-upload: COULD NOT VERIFY ($($_.Exception.Message))"
    exit 2
} finally {
    if (Test-Path -LiteralPath $tempDir) {
        Remove-Item -LiteralPath $tempDir -Recurse -Force -ErrorAction SilentlyContinue
    }
}
