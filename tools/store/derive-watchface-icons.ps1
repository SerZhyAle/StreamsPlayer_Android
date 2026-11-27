<#
.SYNOPSIS
    Derives the watch face's picker preview and launcher icons from one capture of the real face (S0099).

.DESCRIPTION
    Play judges a single-face app's icons against the face itself: the icon must accurately represent the face, carry
    nothing the face does not draw, and be a centred round face touching the icon's edges. A drawn icon was rejected for
    that, so every picture of the face comes from one screenshot of the real face on a Wear OS emulator.

    Input:  a 480 x 480 PNG - the debug face on the Wear_OS_XL_Round emulator (the face's own canvas), selected with the
            DEBUG_SURFACE set-watchface broadcast, nothing bound in the editor, clock 10:08, notifications cleared.

    Output (under -Root):
      docs/play/face-capture-480.png                                          the capture, kept as the one source
      watchface/src/main/res/drawable/preview.png                             the picker preview: the capture itself
      watchface/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_watch_face_launcher.png
                                                                              the inscribed circle of the capture,
                                                                              transparent corners, 48/72/96/144/192 px

    The listing icon (512 px) and the feature graphic tile are rendered from docs/play/face-capture-480.png by
    tools/store/render-store-assets.ps1. Exit 0 when every file was written and read back at its size; 1 when the capture
    is not a 480 x 480 PNG; 2 when the script could not run.

    Needs Windows (System.Drawing). The outputs are render targets of the capture, never edited by hand.

.PARAMETER Capture
    Path of the 480 x 480 PNG capture.

.PARAMETER Root
    Repository root the outputs are written under. Defaults to two levels above this script.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Capture,
    [string]$Root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
)

$ErrorActionPreference = 'Stop'
try {
    Add-Type -AssemblyName System.Drawing
    $source = (Resolve-Path -LiteralPath $Capture).Path
    $image = [System.Drawing.Bitmap]::FromFile($source)
    try {
        if ($image.Width -ne 480 -or $image.Height -ne 480) {
            Write-Host ("derive-watchface-icons: FAIL ({0} is {1} x {2}, expected 480 x 480)" -f $source, $image.Width, $image.Height)
            exit 1
        }

        $playDir = Join-Path $Root 'docs\play'
        $resDir = Join-Path $Root 'watchface\src\main\res'
        $drawableDir = Join-Path $resDir 'drawable'
        New-Item -ItemType Directory -Force $playDir, $drawableDir | Out-Null

        # The capture and the preview are the same pixels, written through a bitmap so a capture with another colour
        # depth is stored as the 32-bit PNG the rest of the tree uses.
        $written = [System.Collections.Generic.List[object]]::new()
        foreach ($target in @(
                @{ Path = (Join-Path $playDir 'face-capture-480.png'); Size = 480 },
                @{ Path = (Join-Path $drawableDir 'preview.png'); Size = 480 })) {
            $copy = New-Object System.Drawing.Bitmap(480, 480, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
            $g = [System.Drawing.Graphics]::FromImage($copy)
            $g.DrawImageUnscaled($image, 0, 0)
            $g.Dispose()
            $copy.Save($target.Path, [System.Drawing.Imaging.ImageFormat]::Png)
            $copy.Dispose()
            $written.Add($target)
        }

        # The launcher icons: the capture scaled to the icon size, painted through an ellipse that fills the whole square,
        # so the face touches the edges and the four corners stay transparent.
        foreach ($density in @(@('mdpi', 48), @('hdpi', 72), @('xhdpi', 96), @('xxhdpi', 144), @('xxxhdpi', 192))) {
            $size = [int]$density[1]
            $dir = Join-Path $resDir ('mipmap-' + $density[0])
            New-Item -ItemType Directory -Force $dir | Out-Null

            $scaled = New-Object System.Drawing.Bitmap($size, $size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
            $g = [System.Drawing.Graphics]::FromImage($scaled)
            $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
            $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
            $g.DrawImage($image, (New-Object System.Drawing.Rectangle(0, 0, $size, $size)))
            $g.Dispose()

            $icon = New-Object System.Drawing.Bitmap($size, $size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
            $g = [System.Drawing.Graphics]::FromImage($icon)
            $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
            $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::Half
            $g.Clear([System.Drawing.Color]::Transparent)
            $brush = New-Object System.Drawing.TextureBrush($scaled, [System.Drawing.Drawing2D.WrapMode]::Clamp)
            # Half a pixel wider on every side: the coarse anti-aliasing of GDI+ would otherwise leave the four tangent
            # pixels translucent, and the face has to touch the edges. The corners stay transparent.
            $g.FillEllipse($brush, [single]-0.5, [single]-0.5, [single]($size + 1), [single]($size + 1))
            $brush.Dispose()
            $g.Dispose()
            $scaled.Dispose()

            $path = Join-Path $dir 'ic_watch_face_launcher.png'
            $icon.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
            $icon.Dispose()
            $written.Add(@{ Path = $path; Size = $size })
        }
    }
    finally { $image.Dispose() }

    foreach ($target in $written) {
        $check = [System.Drawing.Image]::FromFile($target.Path)
        try {
            if ($check.Width -ne $target.Size -or $check.Height -ne $target.Size) {
                Write-Host ("derive-watchface-icons: FAIL ({0} reads back {1} x {2}, expected {3})" -f $target.Path, $check.Width, $check.Height, $target.Size)
                exit 1
            }
            Write-Host ("{0}: {1} x {2}, {3} bytes" -f $target.Path.Substring($Root.Length).TrimStart('\'), $check.Width, $check.Height, (Get-Item $target.Path).Length)
        }
        finally { $check.Dispose() }
    }
    Write-Host ("derive-watchface-icons: PASS ({0} files)" -f $written.Count)
    exit 0
}
catch {
    Write-Host ("derive-watchface-icons: COULD NOT RUN ({0})" -f $_.Exception.Message)
    exit 2
}
