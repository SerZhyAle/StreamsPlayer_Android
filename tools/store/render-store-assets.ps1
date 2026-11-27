<#
.SYNOPSIS
    Renders the Google Play listing graphics and the GitHub social preview of StreamsPlayer from the brand mark, and those of
    the watch face from the capture of the face.

.DESCRIPTION
    docs/play/icon-512.png                    512 x 512 listing icon (Play applies its own mask, so the square is full bleed)
    docs/play/feature-graphic-1024x500.png    1024 x 500 feature graphic
    docs/github/social-preview-1280x640.png   1280 x 640 repository social preview (S0046 A6, uploaded in the repository
                                              settings by the owner)
    docs/site/social-card-1200x630.png        1200 x 630 Open Graph card of the product landing (S0045 D4 a), drawn by
                                              the same banner as the social preview; tools/site/build-site.ps1 copies it
                                              into the site
    docs/play/icon-watchface-512.png                    512 x 512 listing icon of the watch face package
    docs/play/feature-graphic-watchface-1024x500.png    1024 x 500 feature graphic of the watch face package (S0072 step 4);
                                              both are renders of the face capture docs/play/face-capture-480.png (S0099,
                                              written by tools/store/derive-watchface-icons.ps1), never a drawing of the face

    The symbol is the brand mark of brand-mark.ps1 - the white play triangle on the mint sound wave, drawn from the vector
    master assets/identity/master/mark.svg (a pinned copy of the StreamsPlayer for Windows master; owner, 2026-11-19,
    STRMOB-0193) over the plate colour that master declares, the same source derive-launcher-icons.ps1 turns into the
    launcher icons. The launcher shows the mark 66 of 108 units wide; the listing icon shows the whole square under Play's
    own mask, so the mark is drawn at 80 % of its width. The pictures carry the product name only, so one file serves every
    listing language (Play falls back to the default language's graphics).
    Needs Windows (System.Drawing). The identity generator tools/identity/build-identity.ps1 runs it; re-run that after
    replacing the master or re-capturing the watch face. The PNGs are render targets, never edited.
    S0047 quiz decision of 2026-11-13; the shape of DeviceInfo's renderer.

.PARAMETER Root
    Repository root. Defaults to two levels above this script.
#>
[CmdletBinding()]
param(
    [string]$Root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

. (Join-Path $PSScriptRoot 'brand-mark.ps1')
$name = 'StreamsPlayer'
$playDir = Join-Path $Root 'docs\play'
$githubDir = Join-Path $Root 'docs\github'
$siteDir = Join-Path $Root 'docs\site'
New-Item -ItemType Directory -Force $playDir, $githubDir, $siteDir | Out-Null
$brandSource = Get-BrandMarkSource -Root $Root
# The plate colour of the master is the background of every composed graphic (PRODUCT-IDENTITY rule 6).
$background = [System.Drawing.ColorTranslator]::FromHtml($brandSource.FieldHex)

function New-Canvas {
    param([int]$Width, [int]$Height)
    $bmp = New-Object System.Drawing.Bitmap($Width, $Height, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAliasGridFit
    $g.Clear($background)
    [pscustomobject]@{ Bitmap = $bmp; Graphics = $g }
}

# The mark on the left, centred at ($MarkX, height / 2) and $MarkWidth px wide, the name on the right, the name's size
# fitted to the box it has.
function Save-Banner {
    param([int]$Width, [int]$Height, [single]$MarkX, [single]$MarkWidth, [single]$TextX, [single]$MaxFont, [string]$Path)
    $c = New-Canvas -Width $Width -Height $Height
    Add-BrandMark -G $c.Graphics -Source $brandSource -Cx $MarkX -Cy ($Height / 2) -MarkWidth $MarkWidth
    $box = $Width - $TextX - ($Width * 0.04)
    $size = $MaxFont
    while ($true) {
        $font = New-Object System.Drawing.Font('Segoe UI Semibold', $size, [System.Drawing.FontStyle]::Regular, [System.Drawing.GraphicsUnit]::Pixel)
        if ($c.Graphics.MeasureString($name, $font).Width -le $box -or $size -le 24) { break }
        $font.Dispose()
        $size -= 2
    }
    try {
        $format = New-Object System.Drawing.StringFormat
        $format.LineAlignment = [System.Drawing.StringAlignment]::Center
        $c.Graphics.DrawString($name, $font, [System.Drawing.Brushes]::White, (New-Object System.Drawing.RectangleF($TextX, 0, $box, $Height)), $format)
    }
    finally { $font.Dispose() }
    $c.Graphics.Dispose()
    $c.Bitmap.Save($Path, [System.Drawing.Imaging.ImageFormat]::Png)
    $c.Bitmap.Dispose()
}

# Listing icon.
$icon = New-Canvas -Width 512 -Height 512
Add-BrandMark -G $icon.Graphics -Source $brandSource -Cx 256 -Cy 256 -MarkWidth (512 * 0.8)
$icon.Graphics.Dispose()
$iconPath = Join-Path $playDir 'icon-512.png'
$icon.Bitmap.Save($iconPath, [System.Drawing.Imaging.ImageFormat]::Png)
$icon.Bitmap.Dispose()

$featurePath = Join-Path $playDir 'feature-graphic-1024x500.png'
Save-Banner -Width 1024 -Height 500 -MarkX 200 -MarkWidth 310 -TextX 385 -MaxFont 96 -Path $featurePath

$socialPath = Join-Path $githubDir 'social-preview-1280x640.png'
Save-Banner -Width 1280 -Height 640 -MarkX 250 -MarkWidth 390 -TextX 480 -MaxFont 120 -Path $socialPath

$cardPath = Join-Path $siteDir 'social-card-1200x630.png'
Save-Banner -Width 1200 -Height 630 -MarkX 240 -MarkWidth 375 -TextX 455 -MaxFont 116 -Path $cardPath
$brandSource.Dispose()

# ---- the watch face (S0072 step 4, S0099) ----------------------------------------------------------------------------------
# Never a drawing of the face: Play rejects a watch face icon that does not accurately represent the face (WO-G4, GOOGLE-PLAY
# rule 25). Both pictures render docs/play/face-capture-480.png, the one capture of the real face on the Wear_OS_XL_Round
# emulator that tools/store/derive-watchface-icons.ps1 also turns into the launcher icons and the picker preview. The face is
# its inscribed circle: a centred round face touching the edges, the corners outside it transparent on the icon and the dial
# colour #05070C on the feature graphic.
$faceBackground = [System.Drawing.ColorTranslator]::FromHtml('#05070C')
$faceCapturePath = Join-Path $playDir 'face-capture-480.png'
if (-not (Test-Path -LiteralPath $faceCapturePath -PathType Leaf)) {
    throw "The watch face capture $faceCapturePath is missing: capture the face first (S0099, tools/store/derive-watchface-icons.ps1)."
}
$faceCapture = [System.Drawing.Bitmap]::FromFile($faceCapturePath)
if ($faceCapture.Width -ne 480 -or $faceCapture.Height -ne 480) {
    throw ("The watch face capture is {0} x {1}, expected 480 x 480." -f $faceCapture.Width, $faceCapture.Height)
}

# The capture scaled to $Diameter and painted through an ellipse of that size at ($X, $Y), so only the round face is drawn. Half a
# pixel wider on every side, as in derive-watchface-icons.ps1: the coarse anti-aliasing of GDI+ would otherwise leave the four
# tangent pixels translucent.
function Add-FaceCapture {
    param([System.Drawing.Graphics]$G, [single]$X, [single]$Y, [int]$Diameter)
    $scaled = New-Object System.Drawing.Bitmap($Diameter, $Diameter, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $sg = [System.Drawing.Graphics]::FromImage($scaled)
    $sg.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $sg.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $sg.DrawImage($faceCapture, (New-Object System.Drawing.Rectangle(0, 0, $Diameter, $Diameter)))
    $sg.Dispose()
    $brush = New-Object System.Drawing.TextureBrush($scaled, [System.Drawing.Drawing2D.WrapMode]::Clamp)
    $brush.TranslateTransform($X, $Y)
    $previousOffset = $G.PixelOffsetMode
    $G.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::Half
    $G.FillEllipse($brush, [single]($X - 0.5), [single]($Y - 0.5), [single]($Diameter + 1), [single]($Diameter + 1))
    $G.PixelOffsetMode = $previousOffset
    $brush.Dispose()
    $scaled.Dispose()
}

function New-FaceCanvas {
    param([int]$Width, [int]$Height, [System.Drawing.Color]$Fill)
    $bmp = New-Object System.Drawing.Bitmap($Width, $Height, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAliasGridFit
    $g.Clear($Fill)
    [pscustomobject]@{ Bitmap = $bmp; Graphics = $g }
}

# Listing icon: the round face filling the 512 px square, transparent corners (the same picture as the launcher icons).
$faceIcon = New-FaceCanvas -Width 512 -Height 512 -Fill ([System.Drawing.Color]::Transparent)
Add-FaceCapture -G $faceIcon.Graphics -X 0 -Y 0 -Diameter 512
$faceIcon.Graphics.Dispose()
$faceIconPath = Join-Path $playDir 'icon-watchface-512.png'
$faceIcon.Bitmap.Save($faceIconPath, [System.Drawing.Imaging.ImageFormat]::Png)
$faceIcon.Bitmap.Dispose()

# Feature graphic: the captured face on the left, the product name over the words "Watch Face" on the right (one picture for
# every listing language, like the others), the name's size fitted to the box it has.
$faceBanner = New-FaceCanvas -Width 1024 -Height 500 -Fill $faceBackground
Add-FaceCapture -G $faceBanner.Graphics -X 35 -Y 60 -Diameter 380
$faceCapture.Dispose()
$faceBox = 1024 - 430 - (1024 * 0.04)
$faceSize = 96
while ($true) {
    $faceFont = New-Object System.Drawing.Font('Segoe UI Semibold', $faceSize, [System.Drawing.FontStyle]::Regular, [System.Drawing.GraphicsUnit]::Pixel)
    if ($faceBanner.Graphics.MeasureString($name, $faceFont).Width -le $faceBox -or $faceSize -le 24) { break }
    $faceFont.Dispose()
    $faceSize -= 2
}
try {
    $faceSubFont = New-Object System.Drawing.Font('Segoe UI', [single]($faceSize * 0.62), [System.Drawing.FontStyle]::Regular, [System.Drawing.GraphicsUnit]::Pixel)
    try {
        $faceSubBrush = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml('#98CFF1'))
        $faceBanner.Graphics.DrawString($name, $faceFont, [System.Drawing.Brushes]::White, [single]430, [single](250 - $faceSize * 1.05))
        $faceBanner.Graphics.DrawString('Watch Face', $faceSubFont, $faceSubBrush, [single]432, [single](250 + $faceSize * 0.12))
        $faceSubBrush.Dispose()
    }
    finally { $faceSubFont.Dispose() }
}
finally { $faceFont.Dispose() }
$faceBanner.Graphics.Dispose()
$faceFeaturePath = Join-Path $playDir 'feature-graphic-watchface-1024x500.png'
$faceBanner.Bitmap.Save($faceFeaturePath, [System.Drawing.Imaging.ImageFormat]::Png)
$faceBanner.Bitmap.Dispose()

foreach ($path in $iconPath, $featurePath, $socialPath, $cardPath, $faceIconPath, $faceFeaturePath) {
    $img = [System.Drawing.Image]::FromFile($path)
    Write-Host ("{0}: {1} x {2}, {3} bytes" -f (Split-Path $path -Leaf), $img.Width, $img.Height, (Get-Item $path).Length)
    $img.Dispose()
}
