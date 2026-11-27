<#
.SYNOPSIS
    Derives the adaptive launcher icon foregrounds of the phone and the watch app, and the watch face emblem, from the
    brand mark - the symbol of StreamsPlayer for Windows.

.DESCRIPTION
    Input:  assets/identity/master/mark.svg (see brand-mark.ps1: the vector master, a pinned byte copy of the Windows
            master).

    Output (under -Root), for both phone and wear:
      <module>/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher_foreground.png
                                     the 108 dp foreground layer at 108/162/216/324/432 px, transparent, holding the
                                     mark (the master without its plate) centred and 66 dp wide - the adaptive icon's
                                     safe zone, so no launcher mask (circle, squircle, the round watch) ever cuts the
                                     wave ends

      watchface/src/main/res/drawable/brand_emblem.png
                                     the watch face emblem: the plate with the mark (rounded navy square, transparent
                                     corners) at 128 px, which watchface.xml draws 64 px wide between the top slots

    The background layer is the colour ic_launcher_background = the plate colour of the master, written into
    <module>/src/main/res/values/ic_launcher_background.xml by tools/identity/build-identity.ps1, and
    <module>/src/main/res/mipmap-anydpi/ic_launcher.xml joins the two. The listing icon and the banners are rendered from
    the same source by tools/store/render-store-assets.ps1. Exit 0 when every file was written and read back at its size;
    2 when the script could not run.

    Needs Windows (System.Drawing). The outputs are render targets of the master, never edited by hand; the identity
    generator tools/identity/build-identity.ps1 runs this script.

.PARAMETER Root
    Repository root the outputs are written under. Defaults to two levels above this script.
#>
[CmdletBinding()]
param(
    [string]$Root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
)

$ErrorActionPreference = 'Stop'
try {
    Add-Type -AssemblyName System.Drawing
    . (Join-Path $PSScriptRoot 'brand-mark.ps1')

    $densities = [ordered]@{ mdpi = 1.0; hdpi = 1.5; xhdpi = 2.0; xxhdpi = 3.0; xxxhdpi = 4.0 }
    $source = Get-BrandMarkSource -Root $Root
    $written = @()
    try {
        foreach ($module in 'phone', 'wear') {
            foreach ($density in $densities.Keys) {
                $factor = $densities[$density]
                $size = [int](108 * $factor)
                $dir = Join-Path $Root "$module\src\main\res\mipmap-$density"
                New-Item -ItemType Directory -Force $dir | Out-Null
                $bmp = New-Object System.Drawing.Bitmap($size, $size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
                $g = [System.Drawing.Graphics]::FromImage($bmp)
                try {
                    $g.Clear([System.Drawing.Color]::Transparent)
                    Add-BrandMark -G $g -Source $source -Cx ($size / 2.0) -Cy ($size / 2.0) -MarkWidth (66 * $factor)
                }
                finally { $g.Dispose() }
                $path = Join-Path $dir 'ic_launcher_foreground.png'
                $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
                $bmp.Dispose()
                $written += [pscustomobject]@{ Path = $path; Size = $size }
            }
        }

        # The watch face emblem: the whole Windows icon at 128 px, drawn 64 px on the 480 px face (twice the face
        # pixels, so a dense round screen still draws it sharp; 64 KiB decoded against the 10 MB interactive budget).
        $emblemSize = 128
        $dir = Join-Path $Root 'watchface\src\main\res\drawable'
        New-Item -ItemType Directory -Force $dir | Out-Null
        $bmp = New-Object System.Drawing.Bitmap($emblemSize, $emblemSize, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
        $g = [System.Drawing.Graphics]::FromImage($bmp)
        try {
            $g.Clear([System.Drawing.Color]::Transparent)
            Add-BrandEmblem -G $g -Source $source -Size $emblemSize
        }
        finally { $g.Dispose() }
        $path = Join-Path $dir 'brand_emblem.png'
        $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
        $bmp.Dispose()
        $written += [pscustomobject]@{ Path = $path; Size = $emblemSize }
    }
    finally { $source.Dispose() }

    foreach ($file in $written) {
        $img = [System.Drawing.Image]::FromFile($file.Path)
        try {
            if ($img.Width -ne $file.Size -or $img.Height -ne $file.Size) {
                throw ("{0} reads back as {1} x {2}, expected {3}." -f $file.Path, $img.Width, $img.Height, $file.Size)
            }
        }
        finally { $img.Dispose() }
        $relative = $file.Path.Substring($Root.Length).TrimStart('\')
        Write-Host ("{0}: {1} x {1}, {2} bytes" -f $relative, $file.Size, (Get-Item $file.Path).Length)
    }
    exit 0
}
catch {
    Write-Error $_
    exit 2
}
