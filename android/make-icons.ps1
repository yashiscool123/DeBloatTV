param([string]$Source = "")

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Drawing

$Proj = $PSScriptRoot
if ([string]::IsNullOrEmpty($Source)) { $Source = Join-Path $Proj "art\icon-source.png" }
if (-not (Test-Path $Source)) { throw "icon source missing: $Source" }

$res = Join-Path $Proj "res"
$img = [System.Drawing.Image]::FromFile($Source)

# Sample the artwork's own background so the adaptive layer blends seamlessly.
$probe = New-Object System.Drawing.Bitmap(1, 1)
$pg = [System.Drawing.Graphics]::FromImage($probe)
$pg.DrawImage($img, (New-Object System.Drawing.Rectangle(0, 0, 1, 1)),
    (New-Object System.Drawing.Rectangle([int]($img.Width / 2), [int]($img.Height * 0.05), 1, 1)),
    [System.Drawing.GraphicsUnit]::Pixel)
$bg = $probe.GetPixel(0, 0)
$bgHex = "#FF{0:X2}{1:X2}{2:X2}" -f $bg.R, $bg.G, $bg.B
$pg.Dispose(); $probe.Dispose()

function New-Square([System.Drawing.Image]$source, [int]$size, [string]$path, [bool]$opaque) {
    $dir = Split-Path $path -Parent
    if (-not (Test-Path $dir)) { New-Item -ItemType Directory $dir | Out-Null }
    $bmp = New-Object System.Drawing.Bitmap($size, $size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    if ($opaque) { $g.Clear($bg) } else { $g.Clear([System.Drawing.Color]::Transparent) }
    $g.DrawImage($source, 0, 0, $size, $size)
    $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
    $g.Dispose(); $bmp.Dispose()
}

# Legacy launcher icons.
$sizes = @{ "mdpi" = 48; "hdpi" = 72; "xhdpi" = 96; "xxhdpi" = 144; "xxxhdpi" = 192 }
foreach ($density in $sizes.Keys) {
    New-Square $img $sizes[$density] (Join-Path $res "mipmap-$density\ic_launcher.png") $false
}

# Adaptive icon (API 26+): solid sampled background + full-bleed foreground.
New-Square $img 432 (Join-Path $res "drawable\ic_launcher_foreground.png") $false
$anydpi = Join-Path $res "mipmap-anydpi-v26"
if (-not (Test-Path $anydpi)) { New-Item -ItemType Directory $anydpi | Out-Null }
$adaptive = @"
<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/icon_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
"@
[System.IO.File]::WriteAllText((Join-Path $anydpi "ic_launcher.xml"), $adaptive)
[System.IO.File]::WriteAllText((Join-Path $anydpi "ic_launcher_round.xml"), $adaptive)

$values = Join-Path $res "values"
if (-not (Test-Path $values)) { New-Item -ItemType Directory $values | Out-Null }
$colors = @"
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="icon_background">$bgHex</color>
</resources>
"@
[System.IO.File]::WriteAllText((Join-Path $values "colors.xml"), $colors)

# Fire TV / Android TV banner: 1280x720 (TV launchers scale it down to 320x180).
$bw = 1280; $bh = 720
$banner = New-Object System.Drawing.Bitmap($bw, $bh, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
$g = [System.Drawing.Graphics]::FromImage($banner)
$g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
$g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
$g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAliasGridFit
$rect = New-Object System.Drawing.Rectangle(0, 0, $bw, $bh)
$brush = New-Object System.Drawing.Drawing2D.LinearGradientBrush($rect,
    [System.Drawing.Color]::FromArgb(255, 32, 34, 40), [System.Drawing.Color]::FromArgb(255, 13, 14, 18), 20)
$g.FillRectangle($brush, $rect)

$iconSize = 400
$g.DrawImage($img, (New-Object System.Drawing.Rectangle(96, [int](($bh - $iconSize) / 2), $iconSize, $iconSize)))

$title = New-Object System.Drawing.Font("Segoe UI", 132, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)
$tagline = New-Object System.Drawing.Font("Segoe UI", 40, [System.Drawing.FontStyle]::Regular, [System.Drawing.GraphicsUnit]::Pixel)
$white = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(255, 237, 238, 242))
$orange = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(255, 255, 106, 61))
$g.DrawString("DebloatTV", $title, $white, [float]560, [float]248)
$g.DrawString("debloat  ·  de-telemetry  ·  speedup", $tagline, $orange, [float]566, [float]400)

$drawable = Join-Path $res "drawable"
if (-not (Test-Path $drawable)) { New-Item -ItemType Directory $drawable | Out-Null }
$banner.Save((Join-Path $drawable "banner.png"), [System.Drawing.Imaging.ImageFormat]::Png)

$g.Dispose(); $banner.Dispose(); $brush.Dispose(); $title.Dispose(); $tagline.Dispose()
$img.Dispose()

Write-Host "icons: launcher mipmaps, adaptive icon, banner (background $bgHex)"
