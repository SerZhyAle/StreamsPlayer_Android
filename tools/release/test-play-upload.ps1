#requires -Version 7.0
<#
.SYNOPSIS
    Fast self-test for check-play-upload.ps1 and read-play-public.ps1 (<= 5 s).

.DESCRIPTION
    Exercises positive and negative paths of GOOGLE-PLAY 0.1 rung-2 and rung-3 gates
    using disposable scratch files under temp/scratch/.
    Exit codes (CHECK-VERDICT): 0 PASS, 1 FAIL, 2 COULD NOT VERIFY.
#>
[CmdletBinding(PositionalBinding = $false)]
param()

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

Add-Type -AssemblyName System.IO.Compression.FileSystem

$repoRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$checkScript = Join-Path $PSScriptRoot 'check-play-upload.ps1'
$publicScript = Join-Path $PSScriptRoot 'read-play-public.ps1'
$work = Join-Path $repoRoot ('temp/scratch/play-upload-' + [guid]::NewGuid().ToString('N'))

try {
    New-Item -ItemType Directory -Path $work -Force | Out-Null

    # Create stub bundletool.ps1 and aapt2.ps1 driven by sidecar .manifest.xml / .badging.txt next to each fake .aab
    $stubBundletool = Join-Path $work 'stub-bundletool.ps1'
    @'
$cmd = $args[0]
$kv = @{}
foreach ($a in $args[1..($args.Count - 1)]) {
    if ($a -match '^--([^=]+)=(.+)$') { $kv[$Matches[1]] = $Matches[2] }
}
$bundle = $kv['bundle']
switch ($cmd) {
    'validate' { exit 0 }
    'dump' {
        $manifestFile = "$bundle.manifest.xml"
        Get-Content -LiteralPath $manifestFile -Raw | Write-Output
        exit 0
    }
    'build-apks' {
        $out = $kv['output']
        if (Test-Path -LiteralPath $out) { Remove-Item -LiteralPath $out -Force }
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $zip = [System.IO.Compression.ZipFile]::Open($out, 'Create')
        try {
            $entry = $zip.CreateEntry('universal.apk')
            $w = [System.IO.StreamWriter]::new($entry.Open())
            $w.Write([IO.File]::ReadAllText("$bundle.badging.txt"))
            $w.Dispose()
        } finally { $zip.Dispose() }
        exit 0
    }
    default { exit 2 }
}
'@ | Set-Content -LiteralPath $stubBundletool -Encoding utf8

    $stubAapt2 = Join-Path $work 'stub-aapt2.ps1'
    @'
$apk = $args[-1]
Get-Content -LiteralPath $apk -Raw | Write-Output
exit 0
'@ | Set-Content -LiteralPath $stubAapt2 -Encoding utf8

    function New-FakeBundle {
        param(
            [string]$Name,
            [string]$Pkg,
            [long]$VersionCode,
            [string]$VersionName,
            [int]$MinSdk,
            [int]$TargetSdk,
            [string[]]$FgsPerms = @(),
            [string[]]$FgsTypes = @(),
            [string[]]$ReqFeatures = @(),
            [string[]]$Abis = @('arm64-v8a', 'armeabi-v7a'),
            [string]$HasCode = ''
        )
        $aab = Join-Path $work "$Name.aab"
        'stub-aab' | Set-Content -LiteralPath $aab -Encoding ascii
        $permXml = ($FgsPerms | ForEach-Object { "  <uses-permission android:name=`"$_`" />" }) -join "`n"
        $svcXml = ($FgsTypes | ForEach-Object { "    <service android:name=`".Svc$_`" android:foregroundServiceType=`"$_`" />" }) -join "`n"
        $hasCodeAttr = if ($HasCode) { " android:hasCode=`"$HasCode`"" } else { '' }
        @"
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="$Pkg"
    android:versionCode="$VersionCode"
    android:versionName="$VersionName">
  <uses-sdk android:minSdkVersion="$MinSdk" android:targetSdkVersion="$TargetSdk" />
$permXml
  <application$hasCodeAttr>
$svcXml
  </application>
</manifest>
"@ | Set-Content -LiteralPath "$aab.manifest.xml" -Encoding utf8

        $featLines = ($ReqFeatures | ForEach-Object { "uses-feature: name='$_'" }) -join "`n"
        $abiLine = if ($Abis.Count -gt 0) { "native-code: " + (($Abis | ForEach-Object { "'$_'" }) -join ' ') } else { '' }
        @"
package: name='$Pkg' versionCode='$VersionCode' versionName='$VersionName'
sdkVersion:'$MinSdk'
targetSdkVersion:'$TargetSdk'
$featLines
$abiLine
"@ | Set-Content -LiteralPath "$aab.badging.txt" -Encoding utf8
        return $aab
    }

    $histEmpty = Join-Path $work 'history-empty.json'
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'play-history.json') -Destination $histEmpty

    $histWithBase = Join-Path $work 'history-base.json'
    $h = Get-Content -LiteralPath $histEmpty -Raw | ConvertFrom-Json -Depth 10
    $h.apps.'com.sza.streamsplayer'.usedVersionCodes = @(261115100, 261115106)
    $h.apps.'com.sza.streamsplayer'.modules.phone.baseline = [pscustomobject]@{
        minSdk = 26
        abis = @('arm64-v8a', 'armeabi-v7a')
        requiredFeatures = @()
        fgsPermissions = @('android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK', 'android.permission.FOREGROUND_SERVICE_MICROPHONE', 'android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION')
        fgsTypes = @('mediaPlayback', 'microphone', 'mediaProjection')
    }
    $h | ConvertTo-Json -Depth 10 | Set-Content -LiteralPath $histWithBase -Encoding utf8

    $goodPhone = New-FakeBundle -Name 'good-phone' -Pkg 'com.sza.streamsplayer' -VersionCode 261116100 -VersionName '2.61.1161.000' -MinSdk 26 -TargetSdk 36 `
        -FgsPerms @('android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK') -FgsTypes @('mediaPlayback')
    $goodWear = New-FakeBundle -Name 'good-wear' -Pkg 'com.sza.streamsplayer' -VersionCode 261116106 -VersionName '2.61.1161.000' -MinSdk 28 -TargetSdk 36 `
        -FgsPerms @('android.permission.FOREGROUND_SERVICE_MICROPHONE') -FgsTypes @('microphone') -ReqFeatures @('android.hardware.type.watch')
    $goodFace = New-FakeBundle -Name 'good-face' -Pkg 'com.sza.streamsplayer.watchface' -VersionCode 261116101 -VersionName '2.61.1161.000' -MinSdk 36 -TargetSdk 36 `
        -ReqFeatures @('android.hardware.type.watch') -Abis @() -HasCode 'false'

    $badCodePhone = New-FakeBundle -Name 'bad-code' -Pkg 'com.sza.streamsplayer' -VersionCode 261115105 -VersionName '2.61.1151.050' -MinSdk 26 -TargetSdk 36
    $badFloorPhone = New-FakeBundle -Name 'bad-floor' -Pkg 'com.sza.streamsplayer' -VersionCode 261116102 -VersionName '2.61.1161.020' -MinSdk 26 -TargetSdk 35
    $badFeatPhone = New-FakeBundle -Name 'bad-feat' -Pkg 'com.sza.streamsplayer' -VersionCode 261116103 -VersionName '2.61.1161.030' -MinSdk 26 -TargetSdk 36 `
        -ReqFeatures @('android.hardware.screen.portrait')
    $badAbiPhone = New-FakeBundle -Name 'bad-abi' -Pkg 'com.sza.streamsplayer' -VersionCode 261116104 -VersionName '2.61.1161.040' -MinSdk 26 -TargetSdk 36 `
        -Abis @('arm64-v8a')
    $badFgsPhone = New-FakeBundle -Name 'bad-fgs' -Pkg 'com.sza.streamsplayer' -VersionCode 261116105 -VersionName '2.61.1161.050' -MinSdk 26 -TargetSdk 36 `
        -FgsPerms @('android.permission.FOREGROUND_SERVICE_LOCATION') -FgsTypes @('location')
    $hexGoodPhone = New-FakeBundle -Name 'hex-good-phone' -Pkg 'com.sza.streamsplayer' -VersionCode 261116107 -VersionName '2.61.1161.070' -MinSdk 26 -TargetSdk 36 `
        -FgsPerms @('android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK', 'android.permission.FOREGROUND_SERVICE_MICROPHONE', 'android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION') `
        -FgsTypes @('0x00000002', '0x00000020', '0x00000082')
    $hexBadPhone = New-FakeBundle -Name 'hex-bad-phone' -Pkg 'com.sza.streamsplayer' -VersionCode 261116108 -VersionName '2.61.1161.080' -MinSdk 26 -TargetSdk 36 `
        -FgsPerms @('android.permission.FOREGROUND_SERVICE_LOCATION') -FgsTypes @('0x00000008')

    function New-FakeJar {
        param([string]$JarPath, [string]$ManifestBody)
        $dir = Split-Path -Parent $JarPath
        if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Path $dir -Force | Out-Null }
        if (Test-Path -LiteralPath $JarPath) { Remove-Item -LiteralPath $JarPath -Force }
        $zip = [System.IO.Compression.ZipFile]::Open($JarPath, 'Create')
        try {
            $entry = $zip.CreateEntry('META-INF/MANIFEST.MF')
            $w = [System.IO.StreamWriter]::new($entry.Open())
            $w.Write($ManifestBody)
            $w.Dispose()
        } finally { $zip.Dispose() }
    }

    function Invoke-ScriptCase {
        param([string]$ScriptPath, [string[]]$ScriptArgs)
        $ht = @{}
        for ($i = 0; $i -lt $ScriptArgs.Count; $i++) {
            $tok = $ScriptArgs[$i]
            if ($tok.StartsWith('-')) {
                $key = $tok.Substring(1)
                if (($i + 1) -lt $ScriptArgs.Count -and -not $ScriptArgs[$i + 1].StartsWith('-')) {
                    $ht[$key] = $ScriptArgs[$i + 1]
                    $i++
                } else {
                    $ht[$key] = $true
                }
            }
        }
        $ps = [powershell]::Create()
        try {
            $null = $ps.AddScript('param($p, $h) & $p @h; $LASTEXITCODE').AddArgument($ScriptPath).AddArgument($ht)
            $raw = $ps.Invoke()
            $code = if ($raw.Count -gt 0 -and $raw[-1] -is [int]) { [int]$raw[-1] } else { 0 }
            $outLines = [System.Collections.Generic.List[string]]::new()
            for ($i = 0; $i -lt ($raw.Count - 1); $i++) { $outLines.Add([string]$raw[$i]) }
            foreach ($m in $ps.Streams.Information) { $outLines.Add($m.ToString()) }
            foreach ($e in $ps.Streams.Error) { $outLines.Add($e.ToString()) }
            return [pscustomobject]@{ ExitCode = $code; Output = ($outLines -join "`n") }
        } finally {
            $ps.Dispose()
        }
    }

    $agpFakeJar = Join-Path $work 'bundletool-1.18.3.jar'
    New-FakeJar -JarPath $agpFakeJar -ManifestBody "Manifest-Version: 1.0`r`nClass-Path: guava.jar`r`n"

    $cases = @(
        @{ Name = 'first-pass-all-3-plus-notes'; Cli = $true; Code = 0; Match = 'play-upload: PASS'; Args = @('-PhoneBundle', $goodPhone, '-WearBundle', $goodWear, '-WatchfaceBundle', $goodFace, '-HistoryPath', $histEmpty, '-CheckReleaseNotes', '-AsOfDate', '2026-11-16', '-BundletoolJar', $stubBundletool, '-Aapt2Path', $stubAapt2) },
        @{ Name = 'phone-wear-same-versionCode'; Code = 1; Match = 'shares versionCode'; Args = @('-PhoneBundle', $goodPhone, '-WearBundle', $goodPhone, '-HistoryPath', $histEmpty, '-AsOfDate', '2026-11-16', '-BundletoolJar', $stubBundletool, '-Aapt2Path', $stubAapt2) },
        @{ Name = 'rule6-code-not-above-used'; Code = 1; Match = 'must exceed max used'; Args = @('-PhoneBundle', $badCodePhone, '-HistoryPath', $histWithBase, '-AsOfDate', '2026-11-16', '-BundletoolJar', $stubBundletool, '-Aapt2Path', $stubAapt2) },
        @{ Name = 'rule8-targetSdk-below-floor'; Code = 1; Match = 'targetSdk 35 < Play floor 36'; Args = @('-PhoneBundle', $badFloorPhone, '-HistoryPath', $histWithBase, '-AsOfDate', '2026-11-16', '-BundletoolJar', $stubBundletool, '-Aapt2Path', $stubAapt2) },
        @{ Name = 'rule8-stale-floor-reading'; Code = 1; Match = 'days old'; Args = @('-PhoneBundle', $goodPhone, '-HistoryPath', $histWithBase, '-AsOfDate', '2027-01-15', '-BundletoolJar', $stubBundletool, '-Aapt2Path', $stubAapt2) },
        @{ Name = 'rule9-new-required-feature'; Code = 1; Match = 'android.hardware.screen.portrait'; Args = @('-PhoneBundle', $badFeatPhone, '-HistoryPath', $histWithBase, '-AsOfDate', '2026-11-16', '-BundletoolJar', $stubBundletool, '-Aapt2Path', $stubAapt2) },
        @{ Name = 'rule9-dropped-abi'; Code = 1; Match = 'armeabi-v7a'; Args = @('-PhoneBundle', $badAbiPhone, '-HistoryPath', $histWithBase, '-AsOfDate', '2026-11-16', '-BundletoolJar', $stubBundletool, '-Aapt2Path', $stubAapt2) },
        @{ Name = 'rule22-new-fgs-type'; Code = 1; Match = 'location'; Args = @('-PhoneBundle', $badFgsPhone, '-HistoryPath', $histWithBase, '-AsOfDate', '2026-11-16', '-BundletoolJar', $stubBundletool, '-Aapt2Path', $stubAapt2) },
        @{ Name = 'rule22-hex-fgs-decoded-pass'; Code = 0; Match = 'fgs=[mediaPlayback,mediaProjection,microphone]'; Args = @('-PhoneBundle', $hexGoodPhone, '-HistoryPath', $histWithBase, '-AsOfDate', '2026-11-16', '-BundletoolJar', $stubBundletool, '-Aapt2Path', $stubAapt2) },
        @{ Name = 'rule22-hex-fgs-undeclared-fail'; Code = 1; Match = "undeclared foregroundServiceType 'location'"; Args = @('-PhoneBundle', $hexBadPhone, '-HistoryPath', $histWithBase, '-AsOfDate', '2026-11-16', '-BundletoolJar', $stubBundletool, '-Aapt2Path', $stubAapt2) },
        @{ Name = 'bundletool-nonrunnable-jar-rejected'; Code = 2; Match = 'Main-Class'; Args = @('-PhoneBundle', $goodPhone, '-HistoryPath', $histEmpty, '-AsOfDate', '2026-11-16', '-BundletoolJar', $agpFakeJar, '-Aapt2Path', $stubAapt2) }
    )

    foreach ($c in $cases) {
        if ($c.ContainsKey('Cli') -and $c.Cli) {
            $out = & pwsh -NoProfile -File $checkScript @($c.Args) 2>&1 | Out-String
            $code = $LASTEXITCODE
        } else {
            $res = Invoke-ScriptCase -ScriptPath $checkScript -ScriptArgs $c.Args
            $out = $res.Output
            $code = $res.ExitCode
        }
        if ($code -ne $c.Code -or $out -notmatch [regex]::Escape($c.Match)) {
            Write-Host "play-upload-selftest: FAIL ($($c.Name), expected exit $($c.Code) & '$($c.Match)', got exit ${code}: $out)"
            exit 1
        }
    }

    # In-process unit checks for Resolve-Bundletool jar discovery and Resolve-ForegroundServiceTypes bitmask decoding
    $parseErr = $null; $tokens = $null
    $ast = [System.Management.Automation.Language.Parser]::ParseFile($checkScript, [ref]$tokens, [ref]$parseErr)
    $fnDefs = $ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -in @('Test-RunnableBundletoolJar', 'Select-RunnableBundletoolJar', 'Resolve-Bundletool', 'Resolve-ForegroundServiceTypes') }, $true)
    $varDefs = $ast.FindAll({ param($n) $n -is [System.Management.Automation.Language.AssignmentStatementAst] -and $n.Left.Extent.Text -eq '$script:FgsTypeFlags' }, $true)
    $helperCode = (($varDefs + $fnDefs) | ForEach-Object { $_.Extent.Text }) -join "`n"
    Invoke-Expression $helperCode

    $decodedCombo = Resolve-ForegroundServiceTypes -RawValue '0x00000082|0x00010000|specialUse'
    if (($decodedCombo -join ',') -ne 'mediaPlayback,microphone,0x10000,specialUse') {
        Write-Host "play-upload-selftest: FAIL (decode-combo got '$($decodedCombo -join ',')')"
        exit 1
    }

    $fakeHome = Join-Path $work 'fake-home'
    $fakeRepo = Join-Path $work 'fake-repo'
    $gradleBt = Join-Path $fakeHome '.gradle/caches/modules-2/files-2.1/com.android.tools.build/bundletool/1.18.3/hash1'
    New-FakeJar -JarPath (Join-Path $gradleBt 'bundletool-1.18.3.jar') -ManifestBody "Manifest-Version: 1.0`r`nClass-Path: guava.jar`r`n"

    $savedRepo = $repoRoot; $savedEnvJar = $env:BUNDLETOOL_JAR; $savedProfile = $env:USERPROFILE; $savedPath = $env:PATH
    try {
        $repoRoot = $fakeRepo
        $env:BUNDLETOOL_JAR = ''
        $env:USERPROFILE = $fakeHome
        $env:PATH = ''

        $threwNoRunnable = $false
        try { [void](Resolve-Bundletool -Explicit '') } catch { $threwNoRunnable = $_.Exception.Message -match 'library jars without Main-Class' }
        if (-not $threwNoRunnable) {
            Write-Host 'play-upload-selftest: FAIL (agp-library-jar-should-be-skipped)'
            exit 1
        }

        $allGradleJar = Join-Path $fakeHome '.gradle/caches/modules-2/files-2.1/com.android.tools.build/bundletool/1.18.3/hash2/bundletool-all-1.18.3.jar'
        New-FakeJar -JarPath $allGradleJar -ManifestBody "Manifest-Version: 1.0`r`nMain-Class: com.android.tools.build.bundletool.BundleToolMain`r`n"
        $pickedGradle = Resolve-Bundletool -Explicit ''
        if ($pickedGradle -ne $allGradleJar) {
            Write-Host "play-upload-selftest: FAIL (expected gradle bundletool-all jar, got '$pickedGradle')"
            exit 1
        }

        $repoAllJar = Join-Path $fakeRepo 'temp/S0047/release-build/bundletool-all-1.18.3.jar'
        New-FakeJar -JarPath $repoAllJar -ManifestBody "Manifest-Version: 1.0`r`nMain-Class: com.android.tools.build.bundletool.BundleToolMain`r`n"
        $pickedRepo = Resolve-Bundletool -Explicit ''
        if ($pickedRepo -ne $repoAllJar) {
            Write-Host "play-upload-selftest: FAIL (expected repo release-build bundletool-all jar, got '$pickedRepo')"
            exit 1
        }
    } finally {
        $repoRoot = $savedRepo; $env:BUNDLETOOL_JAR = $savedEnvJar; $env:USERPROFILE = $savedProfile; $env:PATH = $savedPath
    }

    # Test read-play-public.ps1 offline via stub JSON (404 prelaunch pass, 404 live fail, 200 live pass)
    $stub404 = Join-Path $work 'stub-404.json'
    $stub200 = Join-Path $work 'stub-200.json'
    $map404 = @{}
    $map200 = @{}
    foreach ($id in @('com.sza.streamsplayer', 'com.sza.streamsplayer.watchface')) {
        foreach ($hl in @('en', 'ru', 'uk')) {
            $u = "https://play.google.com/store/apps/details?id=$id&hl=$hl"
            $map404[$u] = @{ status = 404; body = '' }
            $map200[$u] = @{ status = 200; body = '2.61.1161.000' }
        }
    }
    $map404 | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $stub404 -Encoding utf8
    $map200 | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $stub200 -Encoding utf8

    $pubPre = & pwsh -NoProfile -File $publicScript -AllowNotPublished -StubResponsesJson $stub404 2>&1 | Out-String
    if ($LASTEXITCODE -ne 0 -or $pubPre -notmatch 'play-public: PASS') {
        Write-Host "play-upload-selftest: FAIL (public-prelaunch exit $LASTEXITCODE; $pubPre)"
        exit 1
    }
    $pubFail = & pwsh -NoProfile -File $publicScript -StubResponsesJson $stub404 2>&1 | Out-String
    if ($LASTEXITCODE -ne 1 -or $pubFail -notmatch 'play-public: FAIL') {
        Write-Host "play-upload-selftest: FAIL (public-live-404 exit $LASTEXITCODE; $pubFail)"
        exit 1
    }
    $pubLive = & pwsh -NoProfile -File $publicScript -ExpectedVersion '2.61.1161.000' -StubResponsesJson $stub200 2>&1 | Out-String
    if ($LASTEXITCODE -ne 0 -or $pubLive -notmatch 'play-public: PASS') {
        Write-Host "play-upload-selftest: FAIL (public-live-200 exit $LASTEXITCODE; $pubLive)"
        exit 1
    }

    Write-Output "play-upload-selftest: PASS ($($cases.Count + 7) cases)"
    exit 0
} catch {
    Write-Output "play-upload-selftest: COULD NOT VERIFY ($($_.Exception.Message))"
    exit 2
} finally {
    if (Test-Path -LiteralPath $work) {
        Remove-Item -LiteralPath $work -Recurse -Force -ErrorAction SilentlyContinue
    }
}
