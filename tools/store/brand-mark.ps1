<#
.SYNOPSIS
    The StreamsPlayer brand mark - the white play triangle on the mint sound wave over the navy rounded square - read from
    the vector master, as one source for every picture that shows it. Dot-sourced by derive-launcher-icons.ps1,
    render-store-assets.ps1 and tools/identity/build-identity.ps1.

.DESCRIPTION
    Source: assets/identity/master/mark.svg, the vector master of PRODUCT-IDENTITY (master.svg) - a byte-for-byte copy of
    assets/identity/master/mark.svg of StreamsPlayer for Windows (STRWIN-0301, 2026-11-23), pinned by $BrandMarkSha256.
    The Android family shows the same symbol as the Windows product; it is copied, never redrawn (owner, 2026-11-19), so
    the two cannot drift apart by hand. A new Windows master is taken by copying the file again and updating
    $BrandMarkSha256 - a deliberate act, never a silent change (STRMOB-0193).

    The master is flat vector geometry on a "0 0 W H" viewBox: the first <rect> is the plate (the navy rounded square;
    its fill is the background of every composed graphic and of the launcher icon), every <path> after it belongs to the
    mark (the mint wave and the white triangle). Only that subset is read - <rect> with x, y, width, height, rx, ry and
    fill; <path> with d (the commands M L H V C Z in either case, repeated parameter sets) and fill; fills written
    #RRGGBB; comments - and anything else (an element, an attribute, a path command, a fill form) stops the run with its
    name, so a master this reader would draw wrongly never becomes a wrong picture. Fill rule nonzero, as in SVG.

    Get-BrandMarkSource returns the parsed master (dispose it): Width, Height, Plate and Mark (shapes with Path, Color,
    Hex and, for a path, Data - the d attribute as written), PlateBounds, MarkBounds (the mark's shapes, flattened) and
    FieldHex (the plate colour). Add-BrandMark draws the mark alone at a width and a centre, Add-BrandEmblem the plate
    with the mark fitted into a square, Add-BrandMaster the whole viewBox scaled into a square.

    Needs Windows (System.Drawing).
#>

$BrandMarkSha256 = '7B7DA00654FB1259694F900FC42A853B56CA02C36DBF64BE6CA0F24B07959172'
$BrandMasterRel = 'assets/identity/master/mark.svg'

# The path data of one <path> as a GDI+ path (fill rule nonzero). $Where names the shape in an error.
function ConvertFrom-BrandPathData {
    param(
        [Parameter(Mandatory = $true)][string]$Data,
        [Parameter(Mandatory = $true)][string]$Where
    )
    $number = '[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?'
    $rest = [regex]::Replace($Data, "[A-Za-z]|$number|[\s,]+", '')
    if ($rest) { throw "$Where has path data this reader does not read: '$rest'." }
    $tokens = @([regex]::Matches($Data, "[A-Za-z]|$number") | ForEach-Object Value)
    $arity = @{ M = 2; L = 2; H = 1; V = 1; C = 6; Z = 0 }
    $invariant = [Globalization.CultureInfo]::InvariantCulture
    $path = New-Object System.Drawing.Drawing2D.GraphicsPath([System.Drawing.Drawing2D.FillMode]::Winding)
    $cmd = $null; $x = 0.0; $y = 0.0; $sx = 0.0; $sy = 0.0
    $i = 0
    while ($i -lt $tokens.Count) {
        $t = $tokens[$i]
        if ($t -match '^[A-Za-z]$') {
            if (-not $arity.ContainsKey($t.ToUpperInvariant())) {
                $path.Dispose()
                throw "$Where uses the path command '$t', outside the subset this reader draws (M L H V C Z)."
            }
            $cmd = $t
            $i++
            if ($cmd -ceq 'Z' -or $cmd -ceq 'z') { $path.CloseFigure(); $x = $sx; $y = $sy }
            continue
        }
        if ($null -eq $cmd -or $cmd -ceq 'Z' -or $cmd -ceq 'z') {
            $path.Dispose()
            throw "$Where has the number '$t' where a path command is expected."
        }
        $upper = $cmd.ToUpperInvariant()
        $n = $arity[$upper]
        if ($i + $n -gt $tokens.Count) { $path.Dispose(); throw "$Where ends inside the parameters of '$cmd'." }
        $v = [double[]]::new($n)
        for ($k = 0; $k -lt $n; $k++) {
            $token = $tokens[$i + $k]
            if ($token -match '^[A-Za-z]$') { $path.Dispose(); throw "$Where has '$token' where '$cmd' needs a number." }
            $v[$k] = [double]::Parse($token, $invariant)
        }
        $i += $n
        $rel = $cmd -cmatch '^[a-z]$'
        $ox = if ($rel) { $x } else { 0.0 }
        $oy = if ($rel) { $y } else { 0.0 }
        switch ($upper) {
            'M' {
                $path.StartFigure()
                $x = $ox + $v[0]; $y = $oy + $v[1]; $sx = $x; $sy = $y
                # Further coordinate pairs after a moveto are linetos (SVG 1.1, 8.3.2).
                $cmd = if ($rel) { 'l' } else { 'L' }
            }
            'L' {
                $nx = $ox + $v[0]; $ny = $oy + $v[1]
                $path.AddLine([single]$x, [single]$y, [single]$nx, [single]$ny)
                $x = $nx; $y = $ny
            }
            'H' {
                $nx = $ox + $v[0]
                $path.AddLine([single]$x, [single]$y, [single]$nx, [single]$y)
                $x = $nx
            }
            'V' {
                $ny = $oy + $v[0]
                $path.AddLine([single]$x, [single]$y, [single]$x, [single]$ny)
                $y = $ny
            }
            'C' {
                $c1x = $ox + $v[0]; $c1y = $oy + $v[1]; $c2x = $ox + $v[2]; $c2y = $oy + $v[3]
                $nx = $ox + $v[4]; $ny = $oy + $v[5]
                $path.AddBezier([single]$x, [single]$y, [single]$c1x, [single]$c1y, [single]$c2x, [single]$c2y, [single]$nx, [single]$ny)
                $x = $nx; $y = $ny
            }
        }
    }
    , $path
}

# Reads a master SVG of the subset above into shapes. Throws, naming the element, attribute or command, on anything else.
function Read-BrandSvg {
    param([Parameter(Mandatory = $true)][string]$Path)
    $svgNs = 'http://www.w3.org/2000/svg'
    $settings = New-Object System.Xml.XmlReaderSettings
    $settings.DtdProcessing = [System.Xml.DtdProcessing]::Prohibit
    $settings.XmlResolver = $null
    $reader = [System.Xml.XmlReader]::Create($Path, $settings)
    try {
        $xml = New-Object System.Xml.XmlDocument
        $xml.Load($reader)
    }
    finally { $reader.Dispose() }
    $root = $xml.DocumentElement
    if ($root.LocalName -ne 'svg' -or $root.NamespaceURI -ne $svgNs) { throw "$Path is not an SVG document (root <$($root.Name)>)." }
    foreach ($attr in $root.Attributes) {
        if ($attr.Name -notin 'xmlns', 'viewBox') { throw "$Path <svg> carries the attribute '$($attr.Name)', outside the subset this reader draws." }
    }
    $invariant = [Globalization.CultureInfo]::InvariantCulture
    $box = @(($root.GetAttribute('viewBox').Trim() -split '[\s,]+') | Where-Object { $_ } | ForEach-Object { [double]::Parse($_, $invariant) })
    if ($box.Count -ne 4 -or $box[0] -ne 0 -or $box[1] -ne 0 -or $box[2] -le 0 -or $box[3] -le 0) {
        throw "$Path needs a viewBox of the form '0 0 W H'."
    }
    $plate = $null
    $mark = [System.Collections.Generic.List[object]]::new()
    $index = 0
    try {
        foreach ($node in $root.ChildNodes) {
            if ($node.NodeType -in [System.Xml.XmlNodeType]::Comment, [System.Xml.XmlNodeType]::Whitespace, [System.Xml.XmlNodeType]::SignificantWhitespace) { continue }
            $index++
            if ($node.NodeType -ne [System.Xml.XmlNodeType]::Element -or $node.NamespaceURI -ne $svgNs -or $node.LocalName -notin 'rect', 'path') {
                throw "$Path holds <$($node.Name)> (child $index), outside the subset this reader draws (rect, path)."
            }
            $allowed = if ($node.LocalName -eq 'rect') { 'x', 'y', 'width', 'height', 'rx', 'ry', 'fill' } else { 'd', 'fill' }
            foreach ($attr in $node.Attributes) {
                if ($attr.Name -notin $allowed) { throw "$Path <$($node.LocalName)> (child $index) carries the attribute '$($attr.Name)', outside the subset this reader draws." }
            }
            $fill = $node.GetAttribute('fill')
            if ($fill -notmatch '^#[0-9A-Fa-f]{6}$') { throw "$Path <$($node.LocalName)> (child $index) needs a fill written #RRGGBB, found '$fill'." }
            $hex = $fill.ToUpperInvariant()
            $color = [System.Drawing.ColorTranslator]::FromHtml($hex)
            if ($node.LocalName -eq 'rect') {
                if ($index -ne 1) { throw "$Path has a <rect> as child $index; the plate is the first child and the only rect." }
                $num = @{}
                foreach ($name in 'x', 'y', 'width', 'height', 'rx', 'ry') {
                    $num[$name] = if ($node.HasAttribute($name)) { [double]::Parse($node.GetAttribute($name), $invariant) } else { $null }
                }
                foreach ($name in 'width', 'height') { if ($null -eq $num[$name] -or $num[$name] -le 0) { throw "$Path <rect> needs a positive $name." } }
                $rx = if ($null -ne $num['rx']) { $num['rx'] } elseif ($null -ne $num['ry']) { $num['ry'] } else { 0.0 }
                $ry = if ($null -ne $num['ry']) { $num['ry'] } else { $rx }
                $rx = [Math]::Min($rx, $num['width'] / 2); $ry = [Math]::Min($ry, $num['height'] / 2)
                $px = if ($null -ne $num['x']) { $num['x'] } else { 0.0 }
                $py = if ($null -ne $num['y']) { $num['y'] } else { 0.0 }
                $pw = $num['width']; $ph = $num['height']
                $rectPath = New-Object System.Drawing.Drawing2D.GraphicsPath([System.Drawing.Drawing2D.FillMode]::Winding)
                if ($rx -le 0 -or $ry -le 0) {
                    $rectPath.AddRectangle((New-Object System.Drawing.RectangleF([single]$px, [single]$py, [single]$pw, [single]$ph)))
                }
                else {
                    $dx = [single](2 * $rx); $dy = [single](2 * $ry)
                    $rectPath.AddArc([single]$px, [single]$py, $dx, $dy, 180, 90)
                    $rectPath.AddArc([single]($px + $pw - 2 * $rx), [single]$py, $dx, $dy, 270, 90)
                    $rectPath.AddArc([single]($px + $pw - 2 * $rx), [single]($py + $ph - 2 * $ry), $dx, $dy, 0, 90)
                    $rectPath.AddArc([single]$px, [single]($py + $ph - 2 * $ry), $dx, $dy, 90, 90)
                    $rectPath.CloseFigure()
                }
                $plate = [pscustomobject]@{ Path = $rectPath; Color = $color; Hex = $hex; Data = $null
                    Bounds = (New-Object System.Drawing.RectangleF([single]$px, [single]$py, [single]$pw, [single]$ph)) }
            }
            else {
                $data = $node.GetAttribute('d')
                $shapePath = ConvertFrom-BrandPathData -Data $data -Where "$Path <path> (child $index)"
                $mark.Add([pscustomobject]@{ Path = $shapePath; Color = $color; Hex = $hex; Data = $data })
            }
        }
        if ($null -eq $plate) { throw "$Path has no plate: the first child must be the <rect>." }
        if ($mark.Count -eq 0) { throw "$Path has no <path> after the plate: the mark is missing." }

        # The mark's bounds, read from its flattened outline (a curve's control points lie outside the curve).
        $identity = New-Object System.Drawing.Drawing2D.Matrix
        $markBounds = [System.Drawing.RectangleF]::Empty
        foreach ($shape in $mark) {
            $flat = $shape.Path.Clone()
            $flat.Flatten($identity, [single]0.05)
            $b = $flat.GetBounds()
            $flat.Dispose()
            $markBounds = if ($markBounds.IsEmpty) { $b } else { [System.Drawing.RectangleF]::Union($markBounds, $b) }
        }
        $identity.Dispose()
    }
    catch {
        if ($null -ne $plate) { $plate.Path.Dispose() }
        foreach ($shape in $mark) { $shape.Path.Dispose() }
        throw
    }
    $source = [pscustomobject]@{
        Width       = $box[2]
        Height      = $box[3]
        Plate       = $plate
        Mark        = $mark.ToArray()
        PlateBounds = $plate.Bounds
        MarkBounds  = $markBounds
        FieldHex    = $plate.Hex
    }
    Add-Member -InputObject $source -MemberType ScriptMethod -Name Dispose -Value {
        $this.Plate.Path.Dispose()
        foreach ($shape in $this.Mark) { $shape.Path.Dispose() }
    }
    $source
}

# Loads the master and refuses a file that is not the pinned copy of the Windows master.
function Get-BrandMarkSource {
    param([Parameter(Mandatory = $true)][string]$Root)
    $path = Join-Path $Root ($BrandMasterRel -replace '/', [System.IO.Path]::DirectorySeparatorChar)
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
        throw "The brand mark master $path is missing."
    }
    $hash = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash
    if ($hash -ne $BrandMarkSha256) {
        throw "The brand mark master $path has SHA-256 $hash, expected $BrandMarkSha256 (the copy of the Windows master)."
    }
    Read-BrandSvg -Path $path
}

# Fills $Shapes scaled by $Scale and moved by ($Dx, $Dy) on $G, anti-aliased.
function Add-BrandShapes {
    param(
        [Parameter(Mandatory = $true)][System.Drawing.Graphics]$G,
        [Parameter(Mandatory = $true)][object[]]$Shapes,
        [Parameter(Mandatory = $true)][double]$Scale,
        [Parameter(Mandatory = $true)][double]$Dx,
        [Parameter(Mandatory = $true)][double]$Dy
    )
    $G.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $G.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $G.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
    $matrix = New-Object System.Drawing.Drawing2D.Matrix([single]$Scale, [single]0, [single]0, [single]$Scale, [single]$Dx, [single]$Dy)
    try {
        foreach ($shape in $Shapes) {
            $placed = $shape.Path.Clone()
            $brush = New-Object System.Drawing.SolidBrush($shape.Color)
            try {
                $placed.Transform($matrix)
                $G.FillPath($brush, $placed)
            }
            finally { $brush.Dispose(); $placed.Dispose() }
        }
    }
    finally { $matrix.Dispose() }
}

# Draws the mark alone (the master without its plate) so that it is $MarkWidth px wide and its centre lands on
# ($Cx, $Cy). The caller has filled the canvas with the plate colour or left it transparent.
function Add-BrandMark {
    param(
        [Parameter(Mandatory = $true)][System.Drawing.Graphics]$G,
        [Parameter(Mandatory = $true)][object]$Source,
        [Parameter(Mandatory = $true)][double]$Cx,
        [Parameter(Mandatory = $true)][double]$Cy,
        [Parameter(Mandatory = $true)][double]$MarkWidth
    )
    $b = $Source.MarkBounds
    $scale = $MarkWidth / $b.Width
    Add-BrandShapes -G $G -Shapes $Source.Mark -Scale $scale `
        -Dx ($Cx - ($b.X + $b.Width / 2) * $scale) -Dy ($Cy - ($b.Y + $b.Height / 2) * $scale)
}

# Draws the plate with the mark - the Windows icon with transparent corners - fitted into a $Size px square canvas at
# (0, 0), centred, aspect kept.
function Add-BrandEmblem {
    param(
        [Parameter(Mandatory = $true)][System.Drawing.Graphics]$G,
        [Parameter(Mandatory = $true)][object]$Source,
        [Parameter(Mandatory = $true)][int]$Size
    )
    $b = $Source.PlateBounds
    $scale = $Size / [double][Math]::Max($b.Width, $b.Height)
    Add-BrandShapes -G $G -Shapes (@($Source.Plate) + @($Source.Mark)) -Scale $scale `
        -Dx (($Size - $b.Width * $scale) / 2 - $b.X * $scale) -Dy (($Size - $b.Height * $scale) / 2 - $b.Y * $scale)
}

# Draws the whole master - its viewBox, the transparent margin around the plate included - scaled into a $Size px square
# canvas at (0, 0): the framing of the favicon and the head pictures.
function Add-BrandMaster {
    param(
        [Parameter(Mandatory = $true)][System.Drawing.Graphics]$G,
        [Parameter(Mandatory = $true)][object]$Source,
        [Parameter(Mandatory = $true)][int]$Size
    )
    $scale = $Size / [double][Math]::Max($Source.Width, $Source.Height)
    Add-BrandShapes -G $G -Shapes (@($Source.Plate) + @($Source.Mark)) -Scale $scale `
        -Dx (($Size - $Source.Width * $scale) / 2) -Dy (($Size - $Source.Height * $scale) / 2)
}
