# Repaints forge-gui/res/adventure/common/skin/ui_skin.png from lamplight.json.
# Every atlas region keeps its exact position and size, so ui_skin.atlas and the
# TenPatch stretch areas in ui_skin.json stay valid. Stretch areas are painted flat
# so tiling never shows seams; detail lives only in the fixed border pixels.
# Starts from tools/ui-theme/orig/ui_skin.png every run (idempotent).
param([string]$Repo = (Resolve-Path "$PSScriptRoot\..\..").Path)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$skinDir = Join-Path $Repo 'forge-gui\res\adventure\common\skin'
$origDir = Join-Path $PSScriptRoot 'orig'
New-Item -ItemType Directory -Force $origDir | Out-Null
$orig = Join-Path $origDir 'ui_skin.png'
if (-not (Test-Path $orig)) { Copy-Item (Join-Path $skinDir 'ui_skin.png') $orig }

$tok = Get-Content (Join-Path $PSScriptRoot 'lamplight.json') -Raw | ConvertFrom-Json
function C([string]$name, [int]$a = 255) {
  $h = $tok.color.$name; if (-not $h) { throw "missing token $name" }
  $h = $h.TrimStart('#')
  [System.Drawing.Color]::FromArgb($a, [Convert]::ToInt32($h.Substring(0,2),16), [Convert]::ToInt32($h.Substring(2,2),16), [Convert]::ToInt32($h.Substring(4,2),16))
}
function Mix($c1, $c2, [double]$t) {
  [System.Drawing.Color]::FromArgb([int]($c1.A + ($c2.A-$c1.A)*$t), [int]($c1.R + ($c2.R-$c1.R)*$t), [int]($c1.G + ($c2.G-$c1.G)*$t), [int]($c1.B + ($c2.B-$c1.B)*$t))
}
$CLEAR = [System.Drawing.Color]::FromArgb(0,0,0,0)

# ---- atlas regions ----
$regions = @{}; $cur = $null
foreach ($l in Get-Content (Join-Path $skinDir 'ui_skin.atlas')) {
  if ($l -match '^\S' -and $l -notmatch ':' -and $l -notmatch '\.png$') { $cur = $l.Trim(); $regions[$cur] = @{} }
  elseif ($cur -and $l -match 'xy:\s*(\d+),\s*(\d+)') { $regions[$cur].x = [int]$matches[1]; $regions[$cur].y = [int]$matches[2] }
  elseif ($cur -and $l -match 'size:\s*(\d+),\s*(\d+)') { $regions[$cur].w = [int]$matches[1]; $regions[$cur].h = [int]$matches[2] }
}

$src = [System.Drawing.Bitmap]::FromFile($orig)
$bmp = New-Object System.Drawing.Bitmap $src.Width, $src.Height, ([System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
$g = [System.Drawing.Graphics]::FromImage($bmp); $g.DrawImage($src, 0, 0, $src.Width, $src.Height); $g.Dispose(); $src.Dispose()

function Get-Rgn($name) { $r = $regions[$name]; if (-not $r) { throw "no region $name" }; $r }
function Px($r, $x, $y, $c) { if ($x -ge 0 -and $y -ge 0 -and $x -lt $r.w -and $y -lt $r.h) { $bmp.SetPixel($r.x + $x, $r.y + $y, $c) } }
function Clear-Region($r) { for ($y=0; $y -lt $r.h; $y++) { for ($x=0; $x -lt $r.w; $x++) { Px $r $x $y $CLEAR } } }

# Concentric frame: $rings is a list of colors from the outside in; everything inside gets $fill.
# $rowFill (optional scriptblock y -> color) lets fixed top/bottom rows differ from the flat middle.
function Frame($name, $rings, $fill, [scriptblock]$rowFill = $null, [switch]$Round) {
  $r = Get-Rgn $name; Clear-Region $r
  for ($y=0; $y -lt $r.h; $y++) { for ($x=0; $x -lt $r.w; $x++) {
    $d = [Math]::Min([Math]::Min($x, $y), [Math]::Min($r.w-1-$x, $r.h-1-$y))
    if ($d -lt $rings.Count) { $c = $rings[$d] }
    elseif ($rowFill) { $c = & $rowFill $y $r.h } else { $c = $fill }
    Px $r $x $y $c
  } }
  $W = $r.w - 1; $H = $r.h - 1
  if ($Round) { foreach ($p in @(@(0,0),@($W,0),@(0,$H),@($W,$H))) { Px $r $p[0] $p[1] $CLEAR } }
}
function Diamond($name, $cx, $cy, $c) { $r = Get-Rgn $name; foreach ($p in @(@(0,-1),@(-1,0),@(0,0),@(1,0),@(0,1))) { Px $r ($cx+$p[0]) ($cy+$p[1]) $c } }
function CornerDiamonds($name, $inset, $c) { $r = Get-Rgn $name; $X2 = $r.w - 1 - $inset; $Y2 = $r.h - 1 - $inset; foreach ($p in @(@($inset,$inset),@($X2,$inset),@($inset,$Y2),@($X2,$Y2))) { Diamond $name $p[0] $p[1] $c } }

$outline=C outline; $panel=C panel ([int]$tok.color.panelAlpha); $panelSolid=C panel; $panel2=C panel2; $hi=C panelHi; $lo=C panelLo
$brass=C brass; $brassDim=C brassDim; $brassHi=C brassHi; $gold=C gold; $goldHi=C goldHi; $goldLo=C goldLo; $goldInk=C goldInk
$ink=C ink; $inkDim=C inkDim; $vel=C vellum; $velLo=C vellumLo

# ---------- windows / panels ----------
# windowMain: stretch 6..41 -> 6px border. outline, brass, gap, dim brass, walnut.
Frame 'windowMain' @($outline,$brass,$panelSolid,$brassDim) $panel
CornerDiamonds 'windowMain' 1 $brassHi
# TenPatchGold (9patch4): stretch 7..40 -> heavier gilded frame for important dialogs.
Frame '9patch4' @($outline,$gold,$goldLo,$panelSolid,$brassDim) $panel
CornerDiamonds '9patch4' 1 $goldHi
# thin window (lists, text fields): stretch 2..13
Frame 'thinwindow' @($outline,$brassDim) $panel2
# translucent window
Frame 'transwindow' @((C brassDim 210),(C outline 120)) (C panel 170)
# paper -> vellum page (keeps the dark ink these screens already use). stretch 16..31 x 16..28
Frame 'map' @($outline,$brass,$velLo) $vel
CornerDiamonds 'map' 1 $brassHi
# paper_gold -> vellum page with gilded double frame
Frame 'paper_gold' @($outline,$gold,$goldLo,$velLo) $vel
CornerDiamonds 'paper_gold' 1 $goldHi

# ---------- buttons (14x16): top rows lighter, flat middle (tiled), bottom rows = depth ----------
$btnRows = { param($y,$h) if ($y -le 2) { Mix $hi $panel2 ($y/3.0) } elseif ($y -ge $h-3) { $lo } else { $panel2 } }
$btnRowsPressed = { param($y,$h) if ($y -le 2) { $outline } else { $lo } }
$btnRowsDisabled = { param($y,$h) $panelSolid }
Frame 'unpressed'       @($outline) $panel2 $btnRows -Round
Frame 'unpressed-hover' @($brass)   $panel2 $btnRows -Round
Frame 'unpressedFocus'  @($gold)    $panel2 $btnRows -Round
Frame 'pressed'         @($brassDim) $lo $btnRowsPressed -Round
Frame 'unpressed-disable' @($brassDim) $panelSolid $btnRowsDisabled -Round
# bottom depth line under normal buttons (gives the "raised" look pressedOffsetY expects)
foreach ($n in 'unpressed','unpressed-hover','unpressedFocus') { $r = Get-Rgn $n; for ($x=1; $x -lt $r.w-1; $x++) { Px $r $x ($r.h-2) $outline } }

# select boxes (22x16, arrow area on the right 10px)
function Arrow($name, $cx, $cy, $dir, $c) {
  $r = Get-Rgn $name
  for ($i=0; $i -lt 3; $i++) { for ($j=-$i; $j -le $i; $j++) {
    switch ($dir) { 'up' { Px $r ($cx+$j) ($cy+$i-1) $c } 'down' { Px $r ($cx+$j) ($cy-$i+1) $c } 'right' { Px $r ($cx-$i+1) ($cy+$j) $c } 'left' { Px $r ($cx+$i-1) ($cy+$j) $c } }
  } }
}
Frame 'unpressedselectbox'       @($outline) $panel2 $btnRows -Round
Frame 'unpressedselectbox-hover' @($brass)   $panel2 $btnRows -Round
Arrow 'unpressedselectbox' 16 7 'down' $brass
Arrow 'unpressedselectbox-hover' 16 7 'down' $gold
foreach ($n in 'unpressedselectbox','unpressedselectbox-hover') { $r = Get-Rgn $n; for ($y=3; $y -lt $r.h-4; $y++) { Px $r 11 $y $brassDim } }

# map-style buttons on vellum pages
Frame 'unpressedMap' @($brass) $velLo { param($y,$h) if ($y -ge $h-3) { Mix $velLo $brassDim 0.4 } else { $velLo } } -Round
Frame 'pressedMap'   @($brassDim) (Mix $velLo $brassDim 0.35) -Round
# small round hint buttons
Frame 'unpressedround' @($outline,$brass) $panel2 -Round
Frame 'pressedround'   @($outline,$brassDim) $lo -Round

# primary gold buttons (32x16)
$goldRows = { param($y,$h) if ($y -le 3) { Mix $goldHi $gold ($y/4.0) } elseif ($y -ge $h-4) { $goldLo } else { $gold } }
Frame 'BKey_3_9'  @($outline,$goldHi) $gold $goldRows -Round
Frame 'BKey_3_14' @($outline,$goldLo) $goldLo { param($y,$h) if ($y -le 3) { Mix $goldInk $goldLo 0.6 } else { $goldLo } } -Round

# big menu buttons (48x48, scaled not tiled)
$menuRows = { param($y,$h) if ($y -le 5) { Mix $hi $panel2 ($y/6.0) } elseif ($y -ge $h-6) { $lo } else { $panel2 } }
Frame '9patch17'      @($outline,$brassDim,(Mix $hi $panel2 0.3)) $panel2 $menuRows -Round
Frame '9patch17_h'    @($outline,$brass,(Mix $hi $panel2 0.1)) $panel2 $menuRows -Round
Frame '9patch17_down' @($outline,$brassDim) $lo { param($y,$h) if ($y -le 5) { $outline } else { $lo } } -Round
foreach ($n in '9patch17','9patch17_h') { $r = Get-Rgn $n; for ($x=3; $x -lt $r.w-3; $x++) { Px $r $x ($r.h-3) $outline } }

# inventory slots (20x20)
Frame 'item_frame'                @($brassDim) (C outline 150)
Frame 'item_frame_hover'          @($brass)    (C outline 150)
Frame 'item_frame_selected'       @($gold,$goldLo) (C outline 150)
Frame 'item_frame_selected_hover' @($goldHi,$gold) (C outline 150)

# checkbox (8x8)
Frame 'uncheck' @($brass,$outline) $panel2
Frame 'check'   @($brass,$outline) $gold

# scrollbar knobs and progress bar
Frame 'scroll'  @($outline) $brass -Round
Frame 'scroll2' @($outline) $brass -Round
Frame 'bar'     @($outline,$brassDim) $panelSolid
Frame 'barcontent' @() $gold { param($y,$h) if ($y -eq 0) { $goldHi } else { $gold } }

# arrows (16x16): plain triangles; _down = pressed (dim), _f = focused (gold)
foreach ($d in 'left','right','up','down') {
  foreach ($v in @(@('', $brass), @('_down', $brassDim), @('_f', $gold))) {
    $n = $d + $v[0]; if (-not $regions.ContainsKey($n)) { continue }
    $r = Get-Rgn $n; Clear-Region $r
    for ($i=0; $i -lt 6; $i++) { for ($j=-$i; $j -le $i; $j++) {
      switch ($d) { 'up' { Px $r (8+$j) (5+$i) $v[1] } 'down' { Px $r (8+$j) (10-$i) $v[1] } 'right' { Px $r (10-$i) (8+$j) $v[1] } 'left' { Px $r (5+$i) (8+$j) $v[1] } }
    } }
  }
}

# selection highlight and text cursor
Frame 'select' @() $brassDim
Frame 'cursor' @() $ink

$out = Join-Path $skinDir 'ui_skin.png'
$bmp.Save($out, [System.Drawing.Imaging.ImageFormat]::Png); $bmp.Dispose()
"wrote $out"
