param(
    [string]$ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$stringsPath = Join-Path $ProjectRoot 'app/src/main/res/values/strings.xml'
$colorsPath = Join-Path $ProjectRoot 'app/src/main/res/values/colors.xml'
$outputPath = Join-Path $ProjectRoot 'app/src/main/res/drawable-xxhdpi/vice_13th_labs_branding.png'

[xml]$strings = Get-Content -LiteralPath $stringsPath -Raw
[xml]$colors = Get-Content -LiteralPath $colorsPath -Raw
$brand = $strings.resources.string | Where-Object { $_.name -eq 'studio_name' } | Select-Object -First 1
$accent = $colors.resources.color | Where-Object { $_.name -eq 'horizon_observed' } | Select-Object -First 1
if (-not $brand -or $brand.InnerText -cne 'Vice 13th Labs') {
    throw 'The studio_name resource must equal the exact string "Vice 13th Labs".'
}
if (-not $accent -or $accent.InnerText -notmatch '^#[0-9A-Fa-f]{6}$') {
    throw 'The horizon_observed resource must be a six-digit RGB color.'
}
if (-not [System.Drawing.FontFamily]::Families.Name.Contains('Roboto')) {
    throw 'Roboto is not installed. Install the OFL-licensed Roboto family locally, then rerun this asset generator.'
}

$rgb = $accent.InnerText.Substring(1)
$color = [System.Drawing.Color]::FromArgb(
    255,
    [Convert]::ToInt32($rgb.Substring(0, 2), 16),
    [Convert]::ToInt32($rgb.Substring(2, 2), 16),
    [Convert]::ToInt32($rgb.Substring(4, 2), 16)
)
$bitmap = New-Object System.Drawing.Bitmap(600, 240, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
$graphics = [System.Drawing.Graphics]::FromImage($bitmap)
$font = New-Object System.Drawing.Font('Roboto', 42, [System.Drawing.FontStyle]::Regular, [System.Drawing.GraphicsUnit]::Pixel)
$brush = New-Object System.Drawing.SolidBrush($color)
$format = New-Object System.Drawing.StringFormat
$format.Alignment = [System.Drawing.StringAlignment]::Center
$format.LineAlignment = [System.Drawing.StringAlignment]::Center
$graphics.Clear([System.Drawing.Color]::Transparent)
$graphics.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAliasGridFit
$graphics.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
$graphics.DrawString($brand.InnerText, $font, $brush, [System.Drawing.RectangleF]::new(0, 0, 600, 240), $format)

try {
    $bitmap.Save($outputPath, [System.Drawing.Imaging.ImageFormat]::Png)
} finally {
    $format.Dispose()
    $brush.Dispose()
    $font.Dispose()
    $graphics.Dispose()
    $bitmap.Dispose()
}

Write-Output "Generated $outputPath using Roboto and @color/horizon_observed (600x240 px, xxhdpi)."
