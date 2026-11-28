# Repaints the overworld HUD frame images (status panel, minimap ring, avatar ring)
# in forge-gui/res/adventure/common/ui/ from lamplight.json. Same pixel sizes as the
# originals; originals are kept in tools/ui-theme/orig/ui/.
param([string]$Repo = (Resolve-Path "$PSScriptRoot\..\..").Path)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$uiDir = Join-Path $Repo 'forge-gui\res\adventure\common\ui'
$origDir = Join-Path $PSScriptRoot 'orig\ui'
New-Item -ItemType Directory -Force $origDir | Out-Null
$tok = Get-Content (Join-Path $PSScriptRoot 'lamplight.json') -Raw | ConvertFrom-Json
function Get-Tok([string]$name, [int]$a = 255) {
  $h = $tok.color.$name.TrimStart('#')
  [System.Drawing.Color]::FromArgb($a, [Convert]::ToInt32($h.Substring(0,2),16), [Convert]::ToInt32($h.Substring(2,2),16), [Convert]::ToInt32($h.Substring(4,2),16))
}
$CLEAR = [System.Drawing.Color]::FromArgb(0,0,0,0)

function New-Frame([string]$file, $rings, $fill, [switch]$Cardinals, [switch]$Corners) {
  $path = Join-Path $uiDir $file
  $o = Join-Path $origDir $file
  if (-not (Test-Path $o)) { Copy-Item $path $o }
  $src = [System.Drawing.Image]::FromFile($o); $w = $src.Width; $h = $src.Height; $src.Dispose()
  $b = New-Object System.Drawing.Bitmap $w, $h, ([System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
  for ($y=0; $y -lt $h; $y++) { for ($x=0; $x -lt $w; $x++) {
    $d = [Math]::Min([Math]::Min($x,$y), [Math]::Min($w-1-$x, $h-1-$y))
    if ($d -lt $rings.Count) { $b.SetPixel($x,$y,$rings[$d]) } else { $b.SetPixel($x,$y,$fill) }
  } }
  foreach ($p in @(@(0,0),@(($w-1),0),@(0,($h-1)),@(($w-1),($h-1)))) { $b.SetPixel($p[0],$p[1],$CLEAR) }
  $hi = Get-Tok brassHi
  $dots = @()
  if ($Corners) { $dots += ,@(1,1); $dots += ,@(($w-2),1); $dots += ,@(1,($h-2)); $dots += ,@(($w-2),($h-2)) }
  if ($Cardinals) { $mx = [int](($w-1)/2); $my = [int](($h-1)/2); $dots += ,@($mx,1); $dots += ,@($mx,($h-2)); $dots += ,@(1,$my); $dots += ,@(($w-2),$my) }
  foreach ($c in $dots) { foreach ($q in @(@(0,-1),@(-1,0),@(0,0),@(1,0),@(0,1))) {
    $px = $c[0] + $q[0]; $py = $c[1] + $q[1]
    if ($px -ge 0 -and $py -ge 0 -and $px -lt $w -and $py -lt $h) { $b.SetPixel($px,$py,$hi) } } }
  $b.Save($path, [System.Drawing.Imaging.ImageFormat]::Png); $b.Dispose()
  "wrote $file ($w x $h)"
}

$outline = Get-Tok outline; $brass = Get-Tok brass; $brassDim = Get-Tok brassDim; $panel = Get-Tok panel
$fill = Get-Tok panel ([int]$tok.color.panelAlpha)
New-Frame 'hud_portrait.png' @($outline,$brass,$panel,$brassDim) $fill -Corners
New-Frame 'hud.png'          @($outline,$brass,$panel,$brassDim) $fill -Corners
New-Frame 'minimap.png'      @($outline,$brass,$panel,$panel,$brassDim,$outline) $CLEAR -Cardinals
New-Frame 'avatarhud.png'    @($outline,$brass,$brassDim) $CLEAR

# Inventory paper doll: Lamplight frame and walnut ground, the original silhouette kept as a warm grey
function New-Doll([string]$file) {
  $path = Join-Path $uiDir $file
  $o = Join-Path $origDir $file
  if (-not (Test-Path $o)) { Copy-Item $path $o }
  $src = [System.Drawing.Bitmap]::FromFile($o); $w = $src.Width; $h = $src.Height
  $b = New-Object System.Drawing.Bitmap $w, $h, ([System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
  $rings = @($outline, $brass, $panel, $brassDim)
  $doll = [System.Drawing.Color]::FromArgb(255, 122, 108, 90)
  $dollHi = [System.Drawing.Color]::FromArgb(255, 150, 134, 112)
  for ($y=0; $y -lt $h; $y++) { for ($x=0; $x -lt $w; $x++) {
    $d = [Math]::Min([Math]::Min($x,$y), [Math]::Min($w-1-$x, $h-1-$y))
    if ($d -lt $rings.Count) { $b.SetPixel($x,$y,$rings[$d]); continue }
    $c = $src.GetPixel($x,$y)
    $neutral = [Math]::Abs($c.R - $c.G) -lt 14 -and [Math]::Abs($c.G - $c.B) -lt 14 -and $c.R -gt 80
    if ($neutral) { $b.SetPixel($x,$y, $(if ($c.R -gt 140) { $dollHi } else { $doll })) } else { $b.SetPixel($x,$y,$panel) }
  } }
  $src.Dispose()
  $b.SetPixel(0,0,$CLEAR); $b.SetPixel($w-1,0,$CLEAR); $b.SetPixel(0,$h-1,$CLEAR); $b.SetPixel($w-1,$h-1,$CLEAR)
  $b.Save($path, [System.Drawing.Imaging.ImageFormat]::Png); $b.Dispose()
  "wrote $file ($w x $h)"
}
New-Doll 'equipment.png'
