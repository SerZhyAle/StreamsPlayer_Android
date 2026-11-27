#requires -Version 7.0
<#
.SYNOPSIS
    Build StreamsPlayer packages from the local working tree, or on GitHub Actions with -Remote.
.EXAMPLE
    ./a.ps1 d
.EXAMPLE
    ./a.ps1 r
.EXAMPLE
    ./a.ps1 r -Flavor noLegal -Module phone
.EXAMPLE
    ./a.ps1 d -Remote
#>
[CmdletBinding()]
param(
    [ValidateSet('', 'r', 'd', 'help')][string]$Command = '',
    [string]$Repo = 'SerZhyAle/StreamsPlayer_Android',
    [string]$Ref = 'main',
    [ValidateSet('store', 'noLegal')][string]$Flavor = 'store',
    [ValidateSet('all', 'phone', 'wear', 'watchface')][string]$Module = 'all',
    [switch]$NoWait,
    [switch]$DryRun,
    [switch]$Remote,
    [switch]$BundleOnly,
    [string]$CopyTo = 'C:\GD\WORK'
)
$ErrorActionPreference = 'Stop'
$Flavor = if ($Flavor -eq 'noLegal') { 'noLegal' } else { 'store' }
$Module = $Module.ToLowerInvariant()
if ($Command -in @('', 'help')) {
    Write-Host 'StreamsPlayer package builds (PowerShell 7)'
    Write-Host '  ./a.ps1 d    Debug APKs of the local working tree'
    Write-Host '  ./a.ps1 r    Signed release APKs + AABs of the local working tree (needs keystore.properties)'
    Write-Host 'Options: -Flavor store|noLegal -Module all|phone|wear|watchface -BundleOnly -DryRun'
    Write-Host 'Local builds run Gradle under the Build.Main lock. Results: DOWNLOADS/local-<version>/.'
    Write-Host 'Every built APK is also copied to C:\GD\WORK (-CopyTo <folder>; -CopyTo '''' turns the copy off).'
    Write-Host '  -Remote      Build the committed and pushed GitHub ref instead (GitHub CLI required)'
    Write-Host '               -Repo owner/repo -Ref main -NoWait; results: DOWNLOADS/<run-id>/.'
    exit 0
}

function Copy-ApksToFolder {
    # Hand the built APKs on to the synced work folder. A missing folder is a warning: the drive may be unmounted,
    # and creating the path would leave a stray directory behind.
    param([string[]]$Apks)
    if ([string]::IsNullOrWhiteSpace($CopyTo) -or -not $Apks) { return }
    if (-not (Test-Path -LiteralPath $CopyTo -PathType Container)) {
        Write-Warning "APKs not copied: folder $CopyTo does not exist."
        return
    }
    foreach ($apk in $Apks) {
        Copy-Item -LiteralPath $apk -Destination $CopyTo -Force
        Write-Host "Copied to ${CopyTo}: $(Split-Path -Leaf $apk)"
    }
}

function Invoke-ReleaseLedgerBuild {
    # RELEASE-LEDGER 0.2 / canon RELEASE_AND_DISTRIBUTION section 10: record the build, never fail it.
    param(
        [Parameter(Mandatory)][string]$Package,
        [Parameter(Mandatory)][string]$Flavor,
        [Parameter(Mandatory)][string]$Kind,
        [Parameter(Mandatory)][string]$Version,
        [string]$Artifact = ''
    )
    $harness = Join-Path $PSScriptRoot 'tools/harness.ps1'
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
            Write-Warning "Release ledger build hook exited $LASTEXITCODE for $Package/$Flavor $Kind $Version (build result kept)."
        }
    } catch {
        Write-Warning "Release ledger build hook failed for $Package/$Flavor $Kind $Version (build result kept): $($_.Exception.Message)"
    }
}

function Enter-LocalBuildLock {
    # Several sessions share this tree: queue for the same Build.Main lock the harness scripts use.
    $cache = Join-Path ($env:USERPROFILE ?? $env:HOME) '.claude/plugins/cache/sza-unified-rules/sza'
    $lockLib = @($env:SZA_HARNESS_ROOT) + @(Get-ChildItem -LiteralPath $cache -Directory -ErrorAction SilentlyContinue |
            Sort-Object { [version]$_.Name } -Descending | ForEach-Object { Join-Path $_.FullName 'tools/harness' }) |
        Where-Object { $_ } | ForEach-Object { Join-Path $_ 'locks/agent-lock.ps1' } |
        Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    if (-not $lockLib) {
        Write-Warning 'The harness lock library (sza plugin) was not found; building without the Build.Main lock.'
        return
    }
    $env:SZA_PROJECT_ROOT = $PSScriptRoot
    . $lockLib
    Enter-BuildLockOrExit -Reason 'a.ps1: local package build' -Name 'Build.Main'
}

function Invoke-LocalBuild {
    param([string]$Kind, [string]$Flavor, [string]$Module, [switch]$BundleOnly)
    if ($BundleOnly -and $Kind -ne 'release') { throw '-BundleOnly applies only to release builds (./a.ps1 r).' }
    $modules = if ($Module -eq 'all') { @('phone', 'wear', 'watchface') } else { @($Module) }
    $variantFlavor = if ($Flavor -eq 'store') { 'Store' } else { 'NoLegal' }
    $typeSuffix = if ($Kind -eq 'release') { 'Release' } else { 'Debug' }
    $variantOf = { param($target) if ($target -eq 'watchface') { $typeSuffix } else { "$variantFlavor$typeSuffix" } }
    $gradle = Join-Path $PSScriptRoot ($IsWindows ? 'gradlew.bat' : 'gradlew')

    if ($BundleOnly) {
        $zone = [TimeZoneInfo]::FindSystemTimeZoneById('Europe/Malta')
        $instant = [TimeZoneInfo]::ConvertTimeFromUtc([datetime]::UtcNow, $zone).ToString('yyMMddHHmm')
        $versionName = '{0}.{1}{2}.{3}{4}{5}{6}.{7}{8}{9}' -f @($instant.ToCharArray())
        $modulePlans = @(foreach ($target in $modules) {
            $partition = if ($target -eq 'wear') { 6 + [math]::Floor([int]$instant.Substring(8, 2) / 15) } else { [math]::Floor([int]$instant.Substring(8, 2) / 10) }
            $versionCode = [int]$instant.Substring(0, 8) * 10 + [int]$partition
            $variant = & $variantOf $target
            [pscustomobject]@{ Target = $target; Variant = $variant; VersionCode = $versionCode; Task = ":${target}:bundle$variant" }
        })
        if ($DryRun) {
            foreach ($p in $modulePlans) {
                Write-Host "$gradle $($p.Task) -Psp.versionName=$versionName -Psp.versionCode=$($p.VersionCode) --console=plain"
            }
            Write-Host "Bundles would be copied to: DOWNLOADS/local-$versionName/"
            return
        }
        $keyFile = if ($env:STREAMSPLAYER_KEYSTORE_PROPERTIES) { $env:STREAMSPLAYER_KEYSTORE_PROPERTIES } else { Join-Path $PSScriptRoot 'keystore.properties' }
        if (-not (Test-Path -LiteralPath $keyFile -PathType Leaf)) {
            throw "Release packages need a signing key: $keyFile does not exist (see STREAMSPLAYER_KEYSTORE_PROPERTIES and keystore.properties)."
        }
        Enter-LocalBuildLock
        Push-Location $PSScriptRoot
        try {
            foreach ($p in $modulePlans) {
                & $gradle $p.Task "-Psp.versionName=$versionName" "-Psp.versionCode=$($p.VersionCode)" '--console=plain' | Out-Host
                if ($LASTEXITCODE -ne 0) { throw "Gradle failed for $($p.Target) (exit $LASTEXITCODE)." }
            }
        } finally { Pop-Location }
        $destination = Join-Path $PSScriptRoot "DOWNLOADS/local-$versionName"
        New-Item -ItemType Directory -Path $destination -Force | Out-Null
        $ledgerEntries = @()
        foreach ($p in $modulePlans) {
            $bundleDir = Join-Path $PSScriptRoot "$($p.Target)/build/outputs/bundle/$($p.Variant.Substring(0, 1).ToLowerInvariant() + $p.Variant.Substring(1))"
            $bundles = @(Get-ChildItem -LiteralPath $bundleDir -Filter '*.aab' -File)
            if ($bundles.Count -ne 1) { throw "Expected one release bundle for $($p.Target)." }
            $edition = if ($p.Target -eq 'watchface') { 'watchface' } else { "$($p.Target)-$Flavor" }
            $name = "StreamsPlayer-$edition-release-$versionName.aab"
            Copy-Item -LiteralPath $bundles[0].FullName -Destination (Join-Path $destination $name) -Force
            Write-Host ('  {0}  ({1:N1} MB)' -f $name, ($bundles[0].Length / 1MB))
            $ledgerEntries += [pscustomobject]@{
                Package  = $p.Target
                Flavor   = if ($p.Target -eq 'watchface') { 'default' } else { $Flavor }
                Version  = $versionName
                Artifact = "DOWNLOADS/local-$versionName/$name"
            }
        }
        Write-Host "Bundles built from the local working tree: $destination"
        foreach ($entry in $ledgerEntries) {
            Invoke-ReleaseLedgerBuild -Package $entry.Package -Flavor $entry.Flavor -Kind 'release' -Version $entry.Version -Artifact $entry.Artifact
        }
        return
    }

    $tasks = @(foreach ($target in $modules) {
        ":${target}:assemble$(& $variantOf $target)"
        if ($Kind -eq 'release') { ":${target}:bundle$(& $variantOf $target)" }
    })
    if ($DryRun) {
        Write-Host "$gradle $($tasks -join ' ') --console=plain"
        Write-Host 'Packages would be copied to: DOWNLOADS/local-<version>/'
        if ($CopyTo) { Write-Host "APKs would also be copied to: $CopyTo" }
        return
    }
    if ($Kind -eq 'release') {
        # Without a key the build produces unsigned release packages, which are never what -r is for.
        $keyFile = if ($env:STREAMSPLAYER_KEYSTORE_PROPERTIES) { $env:STREAMSPLAYER_KEYSTORE_PROPERTIES } else { Join-Path $PSScriptRoot 'keystore.properties' }
        if (-not (Test-Path -LiteralPath $keyFile -PathType Leaf)) {
            throw "Release packages need a signing key: $keyFile does not exist (see STREAMSPLAYER_KEYSTORE_PROPERTIES and keystore.properties)."
        }
    }
    Enter-LocalBuildLock
    Push-Location $PSScriptRoot
    try {
        # One invocation: the build stamps every module from the same clock reading.
        & $gradle @tasks '--console=plain' | Out-Host
        if ($LASTEXITCODE -ne 0) { throw "Gradle failed (exit $LASTEXITCODE)." }
    } finally { Pop-Location }

    $packages = @()
    $ledgerEntries = @()
    $versionName = $null
    foreach ($target in $modules) {
        $variant = & $variantOf $target
        $apkRoot = Join-Path $PSScriptRoot ("$target/build/outputs/apk/" + $(if ($target -eq 'watchface') { $Kind } else { "$Flavor/$Kind" }))
        $metadata = Get-Content -LiteralPath (Join-Path $apkRoot 'output-metadata.json') -Raw | ConvertFrom-Json
        if (@($metadata.elements).Count -ne 1) { throw "Expected one APK for $target/$variant." }
        $element = $metadata.elements[0]
        $versionName ??= $element.versionName
        $edition = if ($target -eq 'watchface') { 'watchface' } else { "$target-$Flavor" }
        $apkOutName = "StreamsPlayer-$edition-$Kind-$($element.versionName).apk"
        $packages += [pscustomobject]@{
            Source = Join-Path $apkRoot $element.outputFile
            Name   = $apkOutName
        }
        $ledgerArtifactName = $apkOutName
        if ($Kind -eq 'release') {
            $bundleDir = Join-Path $PSScriptRoot "$target/build/outputs/bundle/$($variant.Substring(0, 1).ToLowerInvariant() + $variant.Substring(1))"
            $bundles = @(Get-ChildItem -LiteralPath $bundleDir -Filter '*.aab' -File)
            if ($bundles.Count -ne 1) { throw "Expected one release bundle for $target." }
            $aabOutName = "StreamsPlayer-$edition-$Kind-$($element.versionName).aab"
            $packages += [pscustomobject]@{ Source = $bundles[0].FullName; Name = $aabOutName }
            $ledgerArtifactName = $aabOutName
        }
        $ledgerEntries += [pscustomobject]@{
            Package  = $target
            Flavor   = if ($target -eq 'watchface') { 'default' } else { $Flavor }
            Version  = [string]$element.versionName
            ArtifactLeaf = $ledgerArtifactName
        }
    }
    $destination = Join-Path $PSScriptRoot "DOWNLOADS/local-$versionName"
    New-Item -ItemType Directory -Path $destination -Force | Out-Null
    foreach ($package in $packages) {
        Copy-Item -LiteralPath $package.Source -Destination (Join-Path $destination $package.Name) -Force
        Write-Host ('  {0}  ({1:N1} MB)' -f $package.Name, ((Get-Item -LiteralPath $package.Source).Length / 1MB))
    }
    Write-Host "Packages built from the local working tree: $destination"
    Copy-ApksToFolder -Apks @($packages | Where-Object { $_.Name -like '*.apk' } | ForEach-Object { Join-Path $destination $_.Name })
    foreach ($entry in $ledgerEntries) {
        Invoke-ReleaseLedgerBuild -Package $entry.Package -Flavor $entry.Flavor -Kind $Kind -Version $entry.Version -Artifact "DOWNLOADS/local-$versionName/$($entry.ArtifactLeaf)"
    }
}

try {
    $kind = if ($Command -eq 'r') { 'release' } else { 'debug' }
    if (-not $Remote) {
        foreach ($name in @('Repo', 'Ref', 'NoWait')) {
            if ($PSBoundParameters.ContainsKey($name)) { throw "-$name selects the GitHub build; add -Remote." }
        }
        Invoke-LocalBuild -Kind $kind -Flavor $Flavor -Module $Module -BundleOnly:$BundleOnly
        exit 0
    }
    if ($BundleOnly) { throw '-BundleOnly is only supported for local builds.' }
    $requestId = [guid]::NewGuid().ToString('N')
    $title = "StreamsPlayer $kind $Flavor $Module [$requestId]"
    $dispatchArgs = @('workflow', 'run', 'android-build.yml', '--repo', $Repo, '--ref', $Ref,
        '-f', "build_type=$kind", '-f', "flavor=$Flavor", '-f', "module=$Module", '-f', "request_id=$requestId")
    if ($DryRun) {
        Write-Host "gh $($dispatchArgs -join ' ')"
        Write-Host "Expected run title: $title"
        exit 0
    }
    if (-not (Get-Command gh -ErrorAction SilentlyContinue)) { throw 'GitHub CLI is required. Install gh and run gh auth login.' }
    & gh repo view $Repo --json nameWithOwner | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Repository $Repo is unavailable. Create it and push the project with android-build.yml first." }
    & gh @dispatchArgs
    if ($LASTEXITCODE -ne 0) { throw 'Workflow dispatch failed. Check that android-build.yml exists on the default branch and selected ref.' }
    # A unique dispatch input identifies this run even when several users build the same ref.
    $run = $null
    $deadline = [datetime]::UtcNow.AddMinutes(3)
    while ([datetime]::UtcNow -lt $deadline) {
        $json = & gh run list --repo $Repo --workflow android-build.yml --event workflow_dispatch --limit 100 --json databaseId,displayTitle,url
        if ($LASTEXITCODE -ne 0) { throw 'Unable to locate the dispatched workflow. Inspect GitHub Actions before dispatching again.' }
        $run = @($json | ConvertFrom-Json | Where-Object displayTitle -eq $title) | Select-Object -First 1
        if ($run) { break }
        Write-Host 'Waiting for GitHub to register the build...'
        Start-Sleep -Seconds 5
    }
    if (-not $run) { throw 'Run registration timed out. Inspect GitHub Actions before dispatching again.' }
    Write-Host "Build: $($run.url)"
    if ($NoWait) {
        Write-Host "Download later: gh run download $($run.databaseId) --repo $Repo --dir DOWNLOADS/$($run.databaseId)"
        exit 0
    }
    & gh run watch $run.databaseId --repo $Repo --exit-status --interval 10
    if ($LASTEXITCODE -ne 0) {
        & gh run view $run.databaseId --repo $Repo --log-failed
        throw "GitHub build failed. See $($run.url)"
    }
    $destination = Join-Path $PSScriptRoot "DOWNLOADS/$($run.databaseId)"
    & gh run download $run.databaseId --repo $Repo --name "streamsplayer-$kind-$Flavor-$($run.databaseId)" --dir $destination
    if ($LASTEXITCODE -ne 0) { throw 'Artifact download failed.' }
    Write-Host "Packages downloaded to: $destination"
    if (Test-Path -LiteralPath $destination -PathType Container) {
        Copy-ApksToFolder -Apks @(Get-ChildItem -LiteralPath $destination -Filter '*.apk' -File -Recurse | ForEach-Object FullName)
    }
    exit 0
} catch {
    Write-Error $_ -ErrorAction Continue
    exit 1
}
