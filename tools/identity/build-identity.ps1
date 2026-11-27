#requires -Version 7.0
<#
.SYNOPSIS
    STRMOB-0167, STRMOB-0193, STRMOB-0197: writes every rendition of the product mark and assets/identity/identity-manifest.json
    (PRODUCT-IDENTITY 0.5/0.6, sections 2, 3.1, 3.4 and 5).

.DESCRIPTION
    The one generator command named in the identity manifest. The master is the vector SVG
    assets/identity/master/mark.svg (master.svg) - the StreamsPlayer for Windows master copied byte for byte (owner,
    2026-11-19: copied, never redrawn here) and pinned by SHA-256 in tools/store/brand-mark.ps1, which reads it for every
    script below (STRMOB-0193). Every rendition below is a render target - never edit one by hand.

    Written by the three store scripts this command runs first (their own docs say when):
      tools/store/derive-launcher-icons.ps1   app.launcher and app.wear - the adaptive foregrounds of the phone and
                                              the wear app (5 densities each) and other.watchface-emblem
      tools/store/derive-watchface-icons.ps1  other.watchface-preview and other.watchface-launcher - the watch
                                              face's picker preview and launcher mipmaps, cut from one capture of
                                              the real face (GOOGLE-PLAY rule 25, the watch face exception)
      tools/store/render-store-assets.ps1     play.icon, play.feature-graphic, github.social-preview, web.og-image
                                              and the watch face listing graphics (other. rows)

    Written by this script (cut from the master, or derived from it):
      site/assets/favicon.ico and phone/src/main/assets/help/favicon.ico
                                              web.favicon-ico (16/32/48, PNG entries; the two files are byte copies,
                                              rule 36)
      site/assets/favicon.svg                 web.favicon-svg - the master's own bytes (rule 37: a vector rendition of
                                              the master, never of the mono form); the site pages link it after the ICO
      phone/src/main/assets/help/img/product-48.png
                                              help.head - the picture beside every help page title
      docs/brand/streamsplayer-icon-256.png   readme.head and hub.card (one picture, two surfaces)
      assets/identity/master/mark-mono.svg    the declared mono form (section 2), derived from the master: every shape
                                              but the plate, its path data copied as the master writes it, in one tone
                                              (currentColor), framed in a square around the mark with a margin of 1/24
                                              a side; the drawing the notification and About display
      phone/src/main/res/drawable/ic_notification_app_logo.xml and wear/src/main/res/drawable/ic_notification_app_logo.xml
                                              app.about and app.notification (two rows under rule 36) -
                                              the mono form as a 24 dp vector drawable (the status bar renders it as an
                                              alpha silhouette)
      phone/src/main/res/values/ic_launcher_background.xml and wear/src/main/res/values/ic_launcher_background.xml
                                              the launcher icon's background layer: the plate colour of the master (a
                                              colour, the background half of app.launcher and app.wear - no row)
      phone/src/main/assets/help/img/glyph-<id>.svg
                                              the vendored ICON-SET glyphs (CONTEXT-HELP 0.6 item R), byte copies of
                                              assets/identity/glyphs/ - vocabulary artwork, not renditions, so they
                                              carry no manifest row (rule 2, section 7)

    Then writes assets/identity/identity-manifest.json. A rerun on unchanged inputs changes no byte (rung 3).

    -Check writes nothing: exit 0 when every generated file equals what would be written and every composer output
    exists, 1 when one differs or is missing (each named), 2 when the generator cannot run. The last line is the
    verdict (CHECK-VERDICT section 2).

.EXAMPLE
    pwsh -NoProfile -File tools/identity/build-identity.ps1
    pwsh -NoProfile -File tools/identity/build-identity.ps1 -Check
#>
[CmdletBinding()]
param(
    [switch] $Check
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$manifestRel = 'assets/identity/identity-manifest.json'
$product = 'StreamsPlayer'
$generator = 'pwsh -NoProfile -File tools/identity/build-identity.ps1'

# The vendored ICON-SET glyphs (assets/identity/glyphs/), pinned byte for byte: copied by file from
# P:\Contracts\iconography\glyphs\ on 2026-11-21 (STRMOB-0167), never redrawn. A hash that does not match means the
# vendored copy drifted from the catalog - re-copy the file, never edit it.
$glyphSha256 = @{
    'action.filter.svg'          = 'A8CF2F72960AB2CCD128FCAC5C57572D2A9391E776701F5A124DA54749A33CB4'
    'action.pin.svg'             = '62266EAA0A24617C7EF568E30ED1D9BB1416AF2808DDB1DBEC9327F64B744985'
    'action.search.svg'          = 'E57B0F6083EFDD7398CC80A690F953BC2D3F9D8FE388A9BBF5ED330F87223676'
    'app.help.svg'               = 'FB1E2FA9EFB662D3BD3DFE513B28F96B8AEA2C1BC989E281F2093E8B2631174A'
    'feature.live-broadcast.svg' = '16617DD7946CD841580FD5265C6A25C3BC24840EF3F3490EBED352D3E353FC44'
    'media.play.svg'             = 'A83417AEDC42D8F21376FD473A25D86B0CEB5025D4F444D6337A765A37B807E7'
    'media.sleep-timer.svg'      = 'C897EB33712A6B2CDF7F44184CEC94565263050C508B95468FA13582972A93F8'
    'nav.close.svg'              = '7512D856FA655619C7C9637CF107DB289B7E023CA5E1435C951D0468923D1CCC'
    'nav.more.svg'               = 'C970673950AB4F255870E756060D2861AA36EF2F3570418FC7A203B9CC7CAD8F'
    'source.recent.svg'          = 'A3CF5362034F34E954234969D0DD6D2573175E7B0B0B5C23BD7C66B645600FF3'
}

# The composer outputs, hashed from disk into the manifest (written by the store scripts, this script never
# rewrites them). Size is given where the surface's contract fixes it; otherwise it is read from the file header.
$composerPng = @(
    @{ Surface = 'app.launcher'; Path = 'phone/src/main/res/mipmap-mdpi/ic_launcher_foreground.png'; Size = 108 }
    @{ Surface = 'app.launcher'; Path = 'phone/src/main/res/mipmap-hdpi/ic_launcher_foreground.png'; Size = 162 }
    @{ Surface = 'app.launcher'; Path = 'phone/src/main/res/mipmap-xhdpi/ic_launcher_foreground.png'; Size = 216 }
    @{ Surface = 'app.launcher'; Path = 'phone/src/main/res/mipmap-xxhdpi/ic_launcher_foreground.png'; Size = 324 }
    @{ Surface = 'app.launcher'; Path = 'phone/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png'; Size = 432 }
    @{ Surface = 'app.wear'; Path = 'wear/src/main/res/mipmap-mdpi/ic_launcher_foreground.png'; Size = 108 }
    @{ Surface = 'app.wear'; Path = 'wear/src/main/res/mipmap-hdpi/ic_launcher_foreground.png'; Size = 162 }
    @{ Surface = 'app.wear'; Path = 'wear/src/main/res/mipmap-xhdpi/ic_launcher_foreground.png'; Size = 216 }
    @{ Surface = 'app.wear'; Path = 'wear/src/main/res/mipmap-xxhdpi/ic_launcher_foreground.png'; Size = 324 }
    @{ Surface = 'app.wear'; Path = 'wear/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png'; Size = 432 }
    @{ Surface = 'other.watchface-emblem'; Path = 'watchface/src/main/res/drawable/brand_emblem.png'; Size = 128 }
    @{ Surface = 'other.watchface-preview'; Path = 'watchface/src/main/res/drawable/preview.png'; Size = 480 }
    @{ Surface = 'other.watchface-launcher'; Path = 'watchface/src/main/res/mipmap-mdpi/ic_watch_face_launcher.png'; Size = 48 }
    @{ Surface = 'other.watchface-launcher'; Path = 'watchface/src/main/res/mipmap-hdpi/ic_watch_face_launcher.png'; Size = 72 }
    @{ Surface = 'other.watchface-launcher'; Path = 'watchface/src/main/res/mipmap-xhdpi/ic_watch_face_launcher.png'; Size = 96 }
    @{ Surface = 'other.watchface-launcher'; Path = 'watchface/src/main/res/mipmap-xxhdpi/ic_watch_face_launcher.png'; Size = 144 }
    @{ Surface = 'other.watchface-launcher'; Path = 'watchface/src/main/res/mipmap-xxxhdpi/ic_watch_face_launcher.png'; Size = 192 }
    @{ Surface = 'play.icon'; Path = 'docs/play/icon-512.png'; Size = 512 }
    @{ Surface = 'play.feature-graphic'; Path = 'docs/play/feature-graphic-1024x500.png' }
    @{ Surface = 'github.social-preview'; Path = 'docs/github/social-preview-1280x640.png' }
    @{ Surface = 'web.og-image'; Path = 'docs/site/social-card-1200x630.png' }
    @{ Surface = 'other.watchface-listing-icon'; Path = 'docs/play/icon-watchface-512.png'; Size = 512 }
    @{ Surface = 'other.watchface-listing-feature'; Path = 'docs/play/feature-graphic-watchface-1024x500.png' }
    @{ Surface = 'other.face-capture'; Path = 'docs/play/face-capture-480.png'; Size = 480 }
)
# Source and licence of the pictures that are not renditions of the master (rule 16): the watch face's listing
# graphics and launcher assets are renders of one capture of the real face (GOOGLE-PLAY rule 25 - a watch face's
# icons are captures, the one exception to rule 4), not pictures of the product mark.
$otherSource = @{
    'other.watchface-emblem'           = 'tools/store/derive-launcher-icons.ps1 from assets/identity/master/mark.svg (the vector master)'
    'other.watchface-preview'          = 'tools/store/derive-watchface-icons.ps1 from docs/play/face-capture-480.png (one capture of the real face on the Wear OS emulator, S0099)'
    'other.watchface-launcher'         = 'tools/store/derive-watchface-icons.ps1 from docs/play/face-capture-480.png (one capture of the real face on the Wear OS emulator, S0099)'
    'other.watchface-listing-icon'     = 'tools/store/render-store-assets.ps1 from docs/play/face-capture-480.png'
    'other.watchface-listing-feature'  = 'tools/store/render-store-assets.ps1 from docs/play/face-capture-480.png'
    'other.face-capture'               = 'captured from the real face on the Wear OS emulator by tools/store/derive-watchface-icons.ps1 (S0099)'
}
$licence = 'own work (MIT)'

function Get-Full([string] $Rel) { Join-Path $root ($Rel -replace '/', [System.IO.Path]::DirectorySeparatorChar) }
function Get-Sha([byte[]] $Bytes) { [Convert]::ToHexString([System.Security.Cryptography.SHA256]::HashData($Bytes)).ToLowerInvariant() }
function Format-Num([double] $Value) { $Value.ToString('0.##', [System.Globalization.CultureInfo]::InvariantCulture) }

function Get-PngSize([byte[]] $Bytes) {
    if ($Bytes.Length -lt 24 -or $Bytes[0] -ne 0x89) { throw 'not a PNG' }
    # Big-endian IHDR width and height. Never shift a [byte] in PowerShell: the result stays a byte and loses the bits.
    $w = [System.Buffers.Binary.BinaryPrimitives]::ReadInt32BigEndian([byte[]] $Bytes[16..19])
    $h = [System.Buffers.Binary.BinaryPrimitives]::ReadInt32BigEndian([byte[]] $Bytes[20..23])
    return @($w, $h)
}

# The whole master (its viewBox) drawn into a $Size px square PNG with a transparent margin, as the master frames it.
function New-Cut([int] $Size) {
    $bmp = [System.Drawing.Bitmap]::new($Size, $Size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    try {
        $g = [System.Drawing.Graphics]::FromImage($bmp)
        try {
            $g.Clear([System.Drawing.Color]::Transparent)
            Add-BrandMaster -G $g -Source $script:brand -Size $Size
        } finally { $g.Dispose() }
        $stream = [System.IO.MemoryStream]::new()
        $bmp.Save($stream, [System.Drawing.Imaging.ImageFormat]::Png)
        return , $stream.ToArray()
    } finally {
        $bmp.Dispose()
    }
}

function New-Ico([int[]] $Sizes) {
    $frames = foreach ($s in $Sizes) { , (New-Cut $s) }
    $stream = [System.IO.MemoryStream]::new()
    $writer = [System.IO.BinaryWriter]::new($stream)
    $writer.Write([uint16] 0); $writer.Write([uint16] 1); $writer.Write([uint16] $Sizes.Count)
    $offset = 6 + 16 * $Sizes.Count
    for ($i = 0; $i -lt $Sizes.Count; $i++) {
        $dim = if ($Sizes[$i] -ge 256) { 0 } else { $Sizes[$i] }
        $writer.Write([byte] $dim); $writer.Write([byte] $dim); $writer.Write([byte] 0); $writer.Write([byte] 0)
        $writer.Write([uint16] 1); $writer.Write([uint16] 32)
        $writer.Write([uint32] $frames[$i].Length); $writer.Write([uint32] $offset)
        $offset += $frames[$i].Length
    }
    foreach ($frame in $frames) { $writer.Write($frame) }
    $writer.Flush()
    return , $stream.ToArray()
}

function Out-Verdict([int] $Code, [string] $Text) {
    Write-Output "identity: $Text"
    exit $Code
}

# ---------- run ----------

Add-Type -AssemblyName System.Drawing
# brand-mark.ps1 names the master, validates its pinned SHA-256 and reads it; it throws when the file drifted or holds
# something its reader does not draw.
. (Join-Path $PSScriptRoot '../store/brand-mark.ps1')
$masterRel = $BrandMasterRel
$masterFull = Get-Full $masterRel
if (-not (Test-Path -LiteralPath $masterFull -PathType Leaf)) {
    Out-Verdict 2 "COULD NOT VERIFY (master $masterRel is missing)"
}
try {
    $script:brand = Get-BrandMarkSource -Root $root
} catch {
    Out-Verdict 2 "COULD NOT VERIFY ($($_.Exception.Message))"
}
$masterBytes = [System.IO.File]::ReadAllBytes($masterFull)

foreach ($name in $glyphSha256.Keys) {
    $path = Get-Full "assets/identity/glyphs/$name"
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
        Out-Verdict 2 "COULD NOT VERIFY (vendored glyph assets/identity/glyphs/$name is missing - copy it from the ICON-SET catalog, never redraw)"
    }
    $hash = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash
    if ($hash -ne $glyphSha256[$name]) {
        Out-Verdict 2 "COULD NOT VERIFY (vendored glyph assets/identity/glyphs/$name has SHA-256 $hash, expected $($glyphSha256[$name]) - re-copy it from the catalog, never redraw)"
    }
}

$composed = [System.Collections.Generic.List[string]]::new()
if (-not $Check) {
    # derive-watchface-icons.ps1 reads the capture with GDI+ and writes it back as its first target, which fails
    # while the source file itself is open (a generic GDI+ save error). Run it on a scratch copy and restore the
    # committed capture bytes afterwards - the capture is an input of the rerun, not a render target.
    $captureRel = 'docs/play/face-capture-480.png'
    $scratchDir = Join-Path $root 'temp/STRMOB-0167'
    New-Item -ItemType Directory -Force $scratchDir | Out-Null
    $scratchCapture = Join-Path $scratchDir 'face-capture-480-copy.png'
    $captureBytes = [System.IO.File]::ReadAllBytes((Get-Full $captureRel))
    [System.IO.File]::WriteAllBytes($scratchCapture, $captureBytes)
    $composers = @(
        @{ Script = 'tools/store/derive-launcher-icons.ps1'; Args = @() }
        @{ Script = 'tools/store/derive-watchface-icons.ps1'; Args = @('-Capture', $scratchCapture) }
        @{ Script = 'tools/store/render-store-assets.ps1'; Args = @() }
    )
    try {
        foreach ($composer in $composers) {
            & pwsh -NoProfile -File (Get-Full $composer.Script) @($composer.Args)
            if ($LASTEXITCODE -ne 0) { throw "$($composer.Script) exited $LASTEXITCODE" }
        }
    } finally {
        $rewritten = [System.IO.File]::ReadAllBytes((Get-Full $captureRel))
        if ((Get-Sha $rewritten) -ne (Get-Sha $captureBytes)) {
            [System.IO.File]::WriteAllBytes((Get-Full $captureRel), $captureBytes)
            Write-Output 'restored docs/play/face-capture-480.png (the capture is an input, kept byte-stable)'
        }
        Remove-Item -LiteralPath $scratchCapture -Force -ErrorAction SilentlyContinue
    }
}

# Everything the generator owns, in memory first: relative path -> bytes.
$generated = [ordered]@{}
$rows = [System.Collections.Generic.List[object]]::new()
try {
    $utf8 = [System.Text.UTF8Encoding]::new($false)
    $fieldHex = $script:brand.FieldHex

    # The mono form (section 2), derived from the master: every shape but the plate, path data as the master writes it,
    # in one tone. Its frame is the square around the mark's bounds with a margin of 1/24 a side - the mark 22 of 24
    # units wide on the 24 dp notification grid. The SVG fills currentColor so it reads on light and dark; the vector
    # drawables carry the fill their platform renders as an alpha silhouette.
    $mb = $script:brand.MarkBounds
    $side = [Math]::Round([Math]::Max([double] $mb.Width, [double] $mb.Height) * 24.0 / 22.0, 2)
    $frameX = [Math]::Round([double] $mb.X + [double] $mb.Width / 2.0 - $side / 2.0, 2)
    $frameY = [Math]::Round([double] $mb.Y + [double] $mb.Height / 2.0 - $side / 2.0, 2)
    $markData = @($script:brand.Mark | ForEach-Object { [System.Security.SecurityElement]::Escape($_.Data) })

    $monoRel = 'assets/identity/master/mark-mono.svg'
    $monoSvg = "<svg xmlns=`"http://www.w3.org/2000/svg`" width=`"24`" height=`"24`" viewBox=`"$(Format-Num $frameX) $(Format-Num $frameY) $(Format-Num $side) $(Format-Num $side)`">`n" +
        (($markData | ForEach-Object { "  <path fill=`"currentColor`" d=`"$_`"/>`n" }) -join '') +
        "</svg>`n"
    $generated[$monoRel] = $utf8.GetBytes($monoSvg)

    function New-MonoDrawable([string] $Head, [string] $Tint, [string] $Fill) {
        $paths = ($markData | ForEach-Object {
            "        <path`n            android:fillColor=`"$Fill`"`n            android:pathData=`"$_`" />`n"
        }) -join ''
        "$Head<vector xmlns:android=`"http://schemas.android.com/apk/res/android`"`n" +
        "    android:width=`"24dp`"`n    android:height=`"24dp`"`n" +
        "    android:viewportWidth=`"$(Format-Num $side)`"`n    android:viewportHeight=`"$(Format-Num $side)`"$Tint>`n" +
        "    <group`n        android:translateX=`"$(Format-Num (-$frameX))`"`n        android:translateY=`"$(Format-Num (-$frameY))`">`n" +
        $paths +
        "    </group>`n</vector>`n"
    }
    $phoneHead = @"
<!--
    S1399: the one status-bar icon every notification this app posts uses.

    A fork of ic_app_logo.xml rather than a reference to it, for the same reason
    ic_notification_screen_capture.xml is a fork: the original
    carries android:tint="?attr/colorControlNormal", a theme attribute cannot resolve outside the app
    theme, and startForeground then throws CannotPostForegroundServiceNotificationException (S0405,
    S0416). Do not add a tint here - the system tints a status-bar icon itself, and it renders this as
    an alpha silhouette, so the white fill is the shape rather than the colour.

    The paths are the product mark's shapes - the declared mono form of PRODUCT-IDENTITY, derived from
    the vector master assets/identity/master/mark.svg (the donor's four-way arrows left with
    STRMOB-0167). Written by tools/identity/build-identity.ps1 - never edit them by hand.
-->

"@
    $wearHead = @"
<!-- The product mark's shapes (the declared mono form of PRODUCT-IDENTITY, derived from the vector master
     assets/identity/master/mark.svg), written by tools/identity/build-identity.ps1 - never edit them by hand.
     STRMOB-0167, STRMOB-0193. -->

"@
    $phoneNotifRel = 'phone/src/main/res/drawable/ic_notification_app_logo.xml'
    $wearNotifRel = 'wear/src/main/res/drawable/ic_notification_app_logo.xml'
    $phoneXml = New-MonoDrawable -Head ($phoneHead -replace "`r`n", "`n") -Tint "`n    android:tint=`"?attr/colorControlNormal`"" -Fill '@color/white'
    $wearXml = New-MonoDrawable -Head ($wearHead -replace "`r`n", "`n") -Tint '' -Fill '@android:color/white'
    $generated[$phoneNotifRel] = $utf8.GetBytes($phoneXml)
    $generated[$wearNotifRel] = $utf8.GetBytes($wearXml)

    # The launcher icon's background layer: the plate colour of the master.
    $launcherBackground = "<?xml version=`"1.0`" encoding=`"utf-8`"?>`n" +
        "<!-- The adaptive launcher icon's background layer: the plate colour of the vector master`n" +
        "     assets/identity/master/mark.svg, written by tools/identity/build-identity.ps1 - never edit it by hand. -->`n" +
        "<resources>`n    <color name=`"ic_launcher_background`">#FF$($fieldHex.TrimStart('#'))</color>`n</resources>`n"
    foreach ($module in 'phone', 'wear') {
        $generated["$module/src/main/res/values/ic_launcher_background.xml"] = $utf8.GetBytes($launcherBackground)
    }

    # The favicon: one ICO, two byte copies (rule 36). The largest frame is 48 px.
    $ico = New-Ico @(16, 32, 48)
    foreach ($rel in 'site/assets/favicon.ico', 'phone/src/main/assets/help/favicon.ico') {
        $generated[$rel] = $ico
    }
    # The SVG favicon (rule 37): the master itself, a vector rendition of the master and never of the mono form.
    $faviconSvgRel = 'site/assets/favicon.svg'
    $generated[$faviconSvgRel] = $masterBytes

    # The head pictures, cut from the master.
    $helpHeadRel = 'phone/src/main/assets/help/img/product-48.png'
    $generated[$helpHeadRel] = New-Cut 48
    $head256Rel = 'docs/brand/streamsplayer-icon-256.png'
    $generated[$head256Rel] = New-Cut 256

    # The vendored glyphs, copied byte for byte into the help image folder (vocabulary artwork, no manifest row).
    foreach ($name in $glyphSha256.Keys) {
        $bytes = [System.IO.File]::ReadAllBytes((Get-Full "assets/identity/glyphs/$name"))
        $generated["phone/src/main/assets/help/img/$name"] = $bytes
    }

    foreach ($item in $composerPng) {
        $full = Get-Full $item.Path
        if (-not (Test-Path -LiteralPath $full -PathType Leaf)) {
            $composed.Add("$($item.Path) - composer output is missing; run tools/identity/build-identity.ps1 without -Check")
            continue
        }
        $bytes = [System.IO.File]::ReadAllBytes($full)
        $size = if ($item['Size']) { , @([int]$item['Size'], [int]$item['Size']) } else { Get-PngSize $bytes }
        $row = [ordered]@{
            surface = $item.Surface
            path    = $item.Path
            format  = 'png'
            width   = $size[0]
            height  = $size[1]
            sha256  = (Get-Sha $bytes)
        }
        if ($otherSource.ContainsKey($item.Surface)) {
            $row['source'] = $otherSource[$item.Surface]
            $row['licence'] = $licence
        }
        $rows.Add($row)
    }

    # The generated renditions, hashed from the bytes above.
    foreach ($row in @(
        [ordered]@{ surface = 'app.about'; path = $phoneNotifRel; format = 'xml' }
        [ordered]@{ surface = 'app.notification'; path = $phoneNotifRel; format = 'xml' }
        [ordered]@{ surface = 'app.notification'; path = $wearNotifRel; format = 'xml' }
        [ordered]@{ surface = 'web.favicon-ico'; path = 'site/assets/favicon.ico'; format = 'ico'; width = 48; height = 48 }
        [ordered]@{ surface = 'web.favicon-ico'; path = 'phone/src/main/assets/help/favicon.ico'; format = 'ico'; width = 48; height = 48 }
        [ordered]@{ surface = 'web.favicon-svg'; path = $faviconSvgRel; format = 'svg' }
        [ordered]@{ surface = 'help.head'; path = $helpHeadRel; format = 'png'; width = 48; height = 48 }
        [ordered]@{ surface = 'readme.head'; path = $head256Rel; format = 'png'; width = 256; height = 256 }
        [ordered]@{ surface = 'hub.card'; path = $head256Rel; format = 'png'; width = 256; height = 256 }
    )) {
        $row['sha256'] = Get-Sha ([byte[]] $generated[$row['path']])
        if ($otherSource.ContainsKey($row['surface'])) {
            $row['source'] = $otherSource[$row['surface']]
            $row['licence'] = $licence
        }
        $rows.Add($row)
    }

    $manifest = [ordered]@{
        schemaVersion = 1
        product       = $product
        family        = $null
        master        = [ordered]@{ svg = $masterRel; mono = $monoRel; background = $fieldHex; sha256 = (Get-Sha $masterBytes) }
        generator     = $generator
        renditions    = $rows
    }
    $json = ($manifest | ConvertTo-Json -Depth 6) -replace "`r`n", "`n"
    $generated[$manifestRel] = $utf8.GetBytes($json + "`n")
} finally {
    $script:brand.Dispose()
}

$findings = [System.Collections.Generic.List[string]]::new()
$findings.AddRange($composed)
foreach ($rel in $generated.Keys) {
    $full = Get-Full $rel
    $current = if (Test-Path -LiteralPath $full -PathType Leaf) { [System.IO.File]::ReadAllBytes($full) } else { $null }
    if ($null -ne $current -and (Get-Sha $current) -eq (Get-Sha ([byte[]] $generated[$rel]))) { continue }
    if ($Check) {
        $findings.Add("$rel - $(if ($null -eq $current) { 'missing' } else { 'differs from what the master generates' })")
        continue
    }
    New-Item -ItemType Directory -Path (Split-Path -Parent $full) -Force | Out-Null
    [System.IO.File]::WriteAllBytes($full, [byte[]] $generated[$rel])
    Write-Output "wrote $rel"
}

if ($findings.Count -gt 0) {
    foreach ($finding in $findings) { Write-Output "  FAIL $finding" }
    Out-Verdict 1 "FAIL ($($findings.Count) finding(s))"
}
$wrote = if ($Check) { 'checked' } else { 'wrote' }
Out-Verdict 0 "PASS ($($generated.Count) file(s) $wrote, $($rows.Count) rendition row(s))"
