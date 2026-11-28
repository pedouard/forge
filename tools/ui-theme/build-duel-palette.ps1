<#
.SYNOPSIS
  Repaints the Adventure duel / deck-editor palette (FSkin "ADV_*" assets) in the Lamplight theme.

.DESCRIPTION
  Inputs (never modified):
    tools/ui-theme/lamplight.json                 colour tokens (single source of truth)
    tools/ui-theme/orig/sprite_adv_buttons.png    pristine original sheet (seeded on first run)
    tools/ui-theme/orig/adv_bg_texture.jpg        pristine original tile  (seeded on first run)
    forge-gui/src/main/java/forge/localinstance/skin/FSkinProp.java   ADV_CLR_* / IMG_ADV_BTN_* coordinates

  Outputs (overwritten every run, so reruns are idempotent):
    forge-gui/res/skins/default/sprite_adv_buttons.png
    forge-gui/res/skins/default/adv_bg_texture.jpg
    optional before/after preview PNG (-PreviewPath)

  Sheet layout (from FSkinProp / FButton):
    * Six button states, one 80px row each: UP, OVER, DOWN, FOCUS, TOGGLE, DISABLED.
      Each state is three regions: LEFT cap (80x80), CENTER (60x80, stretched horizontally),
      RIGHT cap (80x80). FButton draws the caps h x h (or w/2 x h for short buttons) and stretches
      the center, so every interior column is identical and only the outer cap edges differ.
      The bounding box of the three regions (240x80, including the unsampled 20px gap between
      CENTER and RIGHT) is painted as one continuous button so linear-filter bleed at the region
      edges never picks up stale steel pixels.
    * ADV_CLR_* swatches: FSkin.loadFull reads ONE pixel per colour (x=250, y=10..310 step 20).
      The whole 18x18 swatch block around each sample point is repainted (transparent pixels kept),
      using the alpha of the original sample pixel (theme/overlay/arrow colours are translucent on
      purpose).
  Every other pixel of the sheet is copied from the original untouched.
#>
[CmdletBinding()]
param(
    [string]$PreviewPath = '',
    # Border thickness in SOURCE pixels. Buttons are 80px tall in the sheet and usually drawn
    # 30-50px tall, so 2 source px renders as a crisp ~1px line in game.
    [int]$BorderPx = 2,
    [int]$CornerPx = 4
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$root     = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$themeDir = $PSScriptRoot
$origDir  = Join-Path $themeDir 'orig'
$skinDir  = Join-Path $root 'forge-gui\res\skins\default'
$propFile = Join-Path $root 'forge-gui\src\main\java\forge\localinstance\skin\FSkinProp.java'
$sheetOut = Join-Path $skinDir 'sprite_adv_buttons.png'
$texOut   = Join-Path $skinDir 'adv_bg_texture.jpg'
$sheetOrig = Join-Path $origDir 'sprite_adv_buttons.png'
$texOrig   = Join-Path $origDir 'adv_bg_texture.jpg'

# ---------------------------------------------------------------- pixel helpers (C#, for speed)
if (-not ('LampPaint' -as [type])) {
Add-Type -ReferencedAssemblies System.Drawing -TypeDefinition @'
using System;
using System.Drawing;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;

public class LampButtonStyle {
    public int Top, Bottom;            // vertical fill gradient (ARGB)
    public int Outline, Inner;         // outer 1-line outline, inner border line
    public int Hi; public double HiAlpha; public bool HiAtBottom;   // faint highlight band
    public int Shade; public double ShadeAlpha;                     // inner shadow on the side opposite the highlight
    public int EdgeDark; public double EdgeDarkAlpha; public int EdgeDarkWidth; // darkening just inside the border
    public int BorderPx = 2, CornerPx = 4;
}

public static class LampPaint {
    public static int[] Read(Bitmap b) {
        var d = b.LockBits(new Rectangle(0, 0, b.Width, b.Height), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
        var a = new int[b.Width * b.Height];
        Marshal.Copy(d.Scan0, a, 0, a.Length); b.UnlockBits(d); return a;
    }
    public static void Write(Bitmap b, int[] a) {
        var d = b.LockBits(new Rectangle(0, 0, b.Width, b.Height), ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
        Marshal.Copy(a, 0, d.Scan0, a.Length); b.UnlockBits(d);
    }
    static int Ch(int c, int s) { return (c >> s) & 255; }
    static int Pack(double a, double r, double g, double b) {
        Func<double, int> k = v => (int)Math.Max(0, Math.Min(255, Math.Round(v)));
        return (k(a) << 24) | (k(r) << 16) | (k(g) << 8) | k(b);
    }
    public static int Lerp(int c1, int c2, double t) {
        return Pack(Ch(c1,24) + (Ch(c2,24) - Ch(c1,24)) * t, Ch(c1,16) + (Ch(c2,16) - Ch(c1,16)) * t,
                    Ch(c1,8) + (Ch(c2,8) - Ch(c1,8)) * t, Ch(c1,0) + (Ch(c2,0) - Ch(c1,0)) * t);
    }
    // blend src RGB over dst RGB by alpha, keep dst alpha
    static int Over(int dst, int src, double alpha) {
        if (alpha <= 0) return dst;
        return Pack(Ch(dst,24), Ch(dst,16) + (Ch(src,16) - Ch(dst,16)) * alpha,
                    Ch(dst,8) + (Ch(src,8) - Ch(dst,8)) * alpha, Ch(dst,0) + (Ch(src,0) - Ch(dst,0)) * alpha);
    }

    // One pixel of a flat, crisp, chamfered button of size W x H at local (x, y).
    public static int ButtonPixel(int x, int y, int W, int H, LampButtonStyle s) {
        int B = s.BorderPx;
        int dx = Math.Min(x, W - 1 - x), dy = Math.Min(y, H - 1 - y);
        int d = Math.Min(Math.Min(dx, dy), dx + dy - s.CornerPx);   // distance to the chamfered edge
        if (d < 0) return 0;                                          // transparent corner
        if (d < B) return s.Outline;
        if (d < 2 * B) return s.Inner;
        int iTop = 2 * B, iBot = H - 1 - 2 * B;
        double t = Math.Max(0, Math.Min(1, (y - iTop) / (double)(iBot - iTop)));
        int c = Lerp(s.Top, s.Bottom, t);
        int fromTop = y - iTop, fromBot = iBot - y;
        int hiDist = s.HiAtBottom ? fromBot : fromTop, shDist = s.HiAtBottom ? fromTop : fromBot;
        if (hiDist < B) c = Over(c, s.Hi, s.HiAlpha); else if (hiDist < 2 * B) c = Over(c, s.Hi, s.HiAlpha * 0.4);
        if (shDist < B) c = Over(c, s.Shade, s.ShadeAlpha); else if (shDist < 2 * B) c = Over(c, s.Shade, s.ShadeAlpha * 0.5);
        if (s.EdgeDarkWidth > 0) {
            int e = d - 2 * B;
            if (e < s.EdgeDarkWidth) c = Over(c, s.EdgeDark, s.EdgeDarkAlpha * (1.0 - e / (double)s.EdgeDarkWidth));
        }
        return c;
    }

    public static void PaintButton(int[] px, int stride, int x0, int y0, int W, int H, LampButtonStyle s) {
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++)
                px[(y0 + y) * stride + x0 + x] = ButtonPixel(x, y, W, H, s);
    }

    // Repaint every non-transparent pixel of a swatch block with rgb, using a fixed alpha.
    public static int PaintSwatch(int[] px, int stride, int x0, int y0, int w, int h, int rgb, int alpha) {
        int n = 0;
        for (int y = y0; y < y0 + h; y++)
            for (int x = x0; x < x0 + w; x++) {
                int i = y * stride + x;
                if (((px[i] >> 24) & 255) == 0) continue;
                px[i] = (alpha << 24) | (rgb & 0xFFFFFF); n++;
            }
        return n;
    }

    // Seamlessly tileable, very low contrast walnut grain around base (ARGB). All periodic terms use
    // integer frequencies over the tile size and the per-pixel noise is independent, so the tile wraps.
    public static void Walnut(int[] px, int W, int H, int baseColor, double grainAmp, double noiseAmp, int seed) {
        var rnd = new Random(seed);
        double br = Ch(baseColor,16), bg = Ch(baseColor,8), bb = Ch(baseColor,0);
        double lum = Math.Max(1, (br + bg + bb) / 3.0);
        double p1 = rnd.NextDouble(), p2 = rnd.NextDouble(), p3 = rnd.NextDouble(), p4 = rnd.NextDouble();
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                double u = x / (double)W, v = y / (double)H;
                double warp = 0.8 * Math.Sin(2 * Math.PI * (u + p1)) + 0.45 * Math.Sin(2 * Math.PI * (3 * u + p2))
                            + 0.25 * Math.Sin(2 * Math.PI * (2 * u + 1 * v + p3));
                double g = 0.6 * Math.Sin(2 * Math.PI * (6 * v + 0.30 * warp))
                         + 0.4 * Math.Sin(2 * Math.PI * (15 * v + 0.18 * warp + p4));
                double n = rnd.NextDouble() * 2 - 1;
                double delta = g * grainAmp + n * noiseAmp;            // in 0..255 luminance units
                double k = 1 + delta / lum;                            // scale channels => keeps the hue
                px[y * W + x] = Pack(255, br * k, bg * k, bb * k);
            }
        }
    }
}
'@
}

# ---------------------------------------------------------------- theme
$theme = Get-Content (Join-Path $themeDir 'lamplight.json') -Raw | ConvertFrom-Json
function Get-Tok([string]$name) {
    $hex = $theme.color.$name
    if (-not $hex) { throw "lamplight.json: missing color '$name'" }
    $hex = $hex.TrimStart('#')
    return [int](0xFF000000 -bor [Convert]::ToInt32($hex, 16))
}
function Mix([int]$a, [int]$b, [double]$t) { [LampPaint]::Lerp($a, $b, $t) }
function Hex([int]$c) { '#{0:X6}' -f ($c -band 0xFFFFFF) }

$T = @{}
foreach ($n in $theme.color.PSObject.Properties.Name) {
    if ($theme.color.$n -is [string] -and $theme.color.$n.StartsWith('#')) { $T[$n] = Get-Tok $n }
}

# ---------------------------------------------------------------- originals (pristine copies)
New-Item -ItemType Directory -Force $origDir | Out-Null
if (-not (Test-Path $sheetOrig)) {
    # Seed from the repo copy, but refuse if it already looks repainted (TEXT swatch must be white).
    $probe = New-Object System.Drawing.Bitmap $sheetOut
    $p = $probe.GetPixel(250, 130); $probe.Dispose()
    if ($p.ToArgb() -ne -1) { throw "orig/sprite_adv_buttons.png missing and $sheetOut is not pristine; restore it from git first." }
    Copy-Item $sheetOut $sheetOrig
    Write-Host "Seeded $sheetOrig"
}
if (-not (Test-Path $texOrig)) { Copy-Item $texOut $texOrig; Write-Host "Seeded $texOrig" }

# ---------------------------------------------------------------- coordinates from FSkinProp.java
$propSrc = Get-Content $propFile -Raw
$clr = [ordered]@{}
foreach ($m in [regex]::Matches($propSrc, '(?m)^\s*(ADV_CLR_\w+)\s*\(new int\[\]\s*\{\s*(\d+)\s*,\s*(\d+)\s*\}')) {
    $clr[$m.Groups[1].Value] = @([int]$m.Groups[2].Value, [int]$m.Groups[3].Value)
}
$btn = @{}
foreach ($m in [regex]::Matches($propSrc, '(?m)^\s*IMG_ADV_BTN_(\w+?)_(LEFT|CENTER|RIGHT)\s*\(new int\[\]\s*\{\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*\}')) {
    $state = $m.Groups[1].Value
    if (-not $btn.ContainsKey($state)) { $btn[$state] = @() }
    $btn[$state] += ,@($m.Groups[2].Value, [int]$m.Groups[3].Value, [int]$m.Groups[4].Value, [int]$m.Groups[5].Value, [int]$m.Groups[6].Value)
}
if ($clr.Count -ne 16) { throw "Expected 16 ADV_CLR_* entries in FSkinProp.java, found $($clr.Count)" }
if ($btn.Count -ne 6)  { throw "Expected 6 IMG_ADV_BTN_* states in FSkinProp.java, found $($btn.Count)" }

# ---------------------------------------------------------------- palette mapping (role -> token)
# ACTIVE is the selected-row / pressed-item / selected-tab FILL that ADV_CLR_TEXT (ink) is drawn on,
# so pure gold would leave ink text at ~1.7:1. It is the selection gold pulled halfway to the panel
# (~4.7:1 with ink) - still unmistakably amber.
$activeMix = 0.5
$phaseDim  = 0.35   # how far the "not current phase" green/red are pulled toward the panel
$swatchMap = [ordered]@{
    ADV_CLR_THEME                   = @{ c = $T.panel;                                  role = 'screen/header background, progress fore'; src = 'panel' }
    ADV_CLR_BORDERS                 = @{ c = $T.brass;                                  role = 'dialog/dropdown/match borders, progress back'; src = 'brass' }
    ADV_CLR_ZEBRA                   = @{ c = $T.panel2;                                 role = 'alternate list/log row'; src = 'panel2' }
    ADV_CLR_HOVER                   = @{ c = $T.gold;                                   role = 'hover highlight (no current mobile usage)'; src = 'gold' }
    ADV_CLR_ACTIVE                  = @{ c = (Mix $T.selection $T.panel $activeMix);    role = 'selected row/tab, pressed item, text selection, toggle-on (ink text on it)'; src = "selection~panel $activeMix" }
    ADV_CLR_INACTIVE                = @{ c = $T.panel2;                                 role = 'label-button fill, toggle-off track, prompt button, display area'; src = 'panel2' }
    ADV_CLR_TEXT                    = @{ c = $T.ink;                                    role = 'all text'; src = 'ink' }
    ADV_CLR_PHASE_INACTIVE_ENABLED  = @{ c = (Mix $T.good $T.panel $phaseDim);          role = 'phase stop ON, not current (black text)'; src = "good~panel $phaseDim" }
    ADV_CLR_PHASE_INACTIVE_DISABLED = @{ c = (Mix $T.bad  $T.panel $phaseDim);          role = 'phase stop OFF, not current (black text)'; src = "bad~panel $phaseDim" }
    ADV_CLR_PHASE_ACTIVE_ENABLED    = @{ c = $T.good;                                   role = 'current phase, stop ON; delirium highlight'; src = 'good' }
    ADV_CLR_PHASE_ACTIVE_DISABLED   = @{ c = $T.bad;                                    role = 'current phase, stop OFF'; src = 'bad' }
    ADV_CLR_THEME2                  = @{ c = $T.panelHi;                                role = 'text-field / prompt / info-tab background (raised surface)'; src = 'panelHi' }
    ADV_CLR_OVERLAY                 = @{ c = $T.outline;                                role = 'modal overlay scrim'; src = 'outline' }
    ADV_CLR_COMBAT_TARGETING_ARROW  = @{ c = $T.bad;                                    role = 'combat (attack/block) arrow'; src = 'bad' }
    ADV_CLR_NORMAL_TARGETING_ARROW  = @{ c = $T.shard;                                  role = 'friendly targeting arrow (kept cool for contrast vs red/amber)'; src = 'shard' }
    ADV_CLR_PWATTK_TARGETING_ARROW  = @{ c = $T.gold;                                   role = 'planeswalker/battle attack arrow'; src = 'gold' }
}

# ---------------------------------------------------------------- button styles
function New-Style { $s = New-Object LampButtonStyle; $s.BorderPx = $BorderPx; $s.CornerPx = $CornerPx; $s.Outline = $T.outline; $s.Hi = $T.brassHi; $s.Shade = $T.outline; $s }
$styles = @{}
$s = New-Style; $s.Top = $T.panelHi; $s.Bottom = $T.panelLo; $s.Inner = $T.brassDim; $s.HiAlpha = 0.22
$styles.UP = $s
$s = New-Style; $s.Top = (Mix $T.panelHi $T.brass 0.07); $s.Bottom = (Mix $T.panelLo $T.brass 0.04); $s.Inner = $T.brass; $s.HiAlpha = 0.28
$styles.OVER = $s
$s = New-Style; $s.Top = (Mix $T.panelLo $T.outline 0.5); $s.Bottom = (Mix $T.panelLo $T.outline 0.15); $s.Inner = $T.brassDim
$s.HiAtBottom = $true; $s.HiAlpha = 0.10; $s.ShadeAlpha = 0.45
$styles.DOWN = $s
$s = New-Style; $s.Top = $T.panelHi; $s.Bottom = $T.panelLo; $s.Inner = $T.gold; $s.HiAlpha = 0.22
$styles.FOCUS = $s
$s = New-Style; $s.Top = $T.goldHi; $s.Bottom = $T.goldLo; $s.Inner = (Mix $T.goldLo $T.goldInk 0.55); $s.Hi = $T.vellum; $s.HiAlpha = 0.35
$s.EdgeDark = $T.goldInk; $s.EdgeDarkAlpha = 0.28; $s.EdgeDarkWidth = 3 * $BorderPx
$styles.TOGGLE = $s
$flat = Mix $T.panelLo $T.panel 0.4
$s = New-Style; $s.Top = $flat; $s.Bottom = $flat; $s.Inner = (Mix $T.brassDim $T.panel2 0.6); $s.Outline = (Mix $T.outline $T.panel 0.3); $s.HiAlpha = 0
$styles.DISABLED = $s

# ---------------------------------------------------------------- repaint the sheet
$src = New-Object System.Drawing.Bitmap $sheetOrig
$W = $src.Width; $H = $src.Height
$bmp = New-Object System.Drawing.Bitmap $W, $H, ([System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
$origPx = [LampPaint]::Read($src); $src.Dispose()
$px = [int[]]$origPx.Clone()   # raw copy: keeps the RGB of fully transparent pixels byte-identical

$btnReport = @()
foreach ($state in ($btn.Keys | Sort-Object { $btn[$_][0][2] })) {
    if (-not $styles.ContainsKey($state)) { throw "No Lamplight style for ADV_BTN state '$state'" }
    $rects = $btn[$state]
    $x0 = ($rects | ForEach-Object { $_[1] } | Measure-Object -Minimum).Minimum
    $y0 = ($rects | ForEach-Object { $_[2] } | Measure-Object -Minimum).Minimum
    $x1 = ($rects | ForEach-Object { $_[1] + $_[3] } | Measure-Object -Maximum).Maximum
    $y1 = ($rects | ForEach-Object { $_[2] + $_[4] } | Measure-Object -Maximum).Maximum
    [LampPaint]::PaintButton($px, $W, $x0, $y0, $x1 - $x0, $y1 - $y0, $styles[$state])
    $btnReport += [pscustomobject]@{ State = $state; Box = "$x0,$y0 $($x1-$x0)x$($y1-$y0)"; Regions = (($rects | Sort-Object { $_[1] } | ForEach-Object { "$($_[0]) $($_[1]),$($_[2]),$($_[3])x$($_[4])" }) -join '; ') }
}

$clrReport = @()
foreach ($name in $clr.Keys) {
    $sx, $sy = $clr[$name]
    if (-not $swatchMap.Contains($name)) { throw "No Lamplight mapping for $name" }
    $old = $origPx[$sy * $W + $sx]
    $alpha = ($old -shr 24) -band 255
    if ($alpha -eq 0) { throw "$name sample pixel ($sx,$sy) is transparent in the original sheet" }
    $new = $swatchMap[$name].c
    # swatch block = the 20x20 cell centred on the sample point (FSkinProp uses x=250, y=10+20k)
    $n = [LampPaint]::PaintSwatch($px, $W, $sx - 10, $sy - 10, 20, 20, $new, $alpha)
    $clrReport += [pscustomobject]@{ Name = $name; Y = $sy; Old = ('{0:X2}/{1}' -f $alpha, (Hex $old)); New = ('{0:X2}/{1}' -f $alpha, (Hex $new)); Token = $swatchMap[$name].src; Pixels = $n; Role = $swatchMap[$name].role }
}

[LampPaint]::Write($bmp, $px)
$bmp.Save($sheetOut, [System.Drawing.Imaging.ImageFormat]::Png)

# ---------------------------------------------------------------- walnut background tile
$texSrc = [System.Drawing.Image]::FromFile($texOrig); $tw = $texSrc.Width; $th = $texSrc.Height; $texSrc.Dispose()
$tex = New-Object System.Drawing.Bitmap $tw, $th, ([System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
$tpx = New-Object int[] ($tw * $th)
[LampPaint]::Walnut($tpx, $tw, $th, $T.panel, 1.6, 1.1, 1729)
[LampPaint]::Write($tex, $tpx)
$tex24 = New-Object System.Drawing.Bitmap $tw, $th, ([System.Drawing.Imaging.PixelFormat]::Format24bppRgb)
$g = [System.Drawing.Graphics]::FromImage($tex24); $g.DrawImage($tex, 0, 0, $tw, $th); $g.Dispose(); $tex.Dispose()
$jpg = [System.Drawing.Imaging.ImageCodecInfo]::GetImageEncoders() | Where-Object { $_.MimeType -eq 'image/jpeg' }
$ep = New-Object System.Drawing.Imaging.EncoderParameters 1
$ep.Param[0] = New-Object System.Drawing.Imaging.EncoderParameter ([System.Drawing.Imaging.Encoder]::Quality), ([long]95)
$tex24.Save($texOut, $jpg, $ep); $tex24.Dispose()

# ---------------------------------------------------------------- report
Write-Host "Wrote $sheetOut"
Write-Host "Wrote $texOut ($tw x $th)"
$btnReport | Format-Table -AutoSize | Out-String -Width 250 | Write-Host
$clrReport | Format-Table Name, Y, Old, New, Token, Pixels, Role -AutoSize | Out-String -Width 250 | Write-Host

# ---------------------------------------------------------------- optional before/after preview
if ($PreviewPath) {
    $oldSheet = New-Object System.Drawing.Bitmap $sheetOrig
    $newSheet = New-Object System.Drawing.Bitmap $sheetOut
    $oldTex = New-Object System.Drawing.Bitmap $texOrig
    $newTex = New-Object System.Drawing.Bitmap $texOut
    $order = 'UP', 'OVER', 'DOWN', 'FOCUS', 'TOGGLE', 'DISABLED'
    $rowH = 176; $pw = 1700; $ph = 60 + $order.Count * $rowH + 720
    $pv = New-Object System.Drawing.Bitmap $pw, $ph
    $g = [System.Drawing.Graphics]::FromImage($pv)
    $g.TextRenderingHint = 'AntiAliasGridFit'
    $g.Clear([System.Drawing.Color]::FromArgb(255, 40, 40, 44))
    $font = New-Object System.Drawing.Font 'Segoe UI', 11
    $fontB = New-Object System.Drawing.Font 'Segoe UI', 13, ([System.Drawing.FontStyle]::Bold)
    $white = [System.Drawing.Brushes]::Gainsboro
    $ink = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb($T.ink))
    $panelBrush = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb($T.panel))
    $sf = New-Object System.Drawing.StringFormat; $sf.Alignment = 'Center'; $sf.LineAlignment = 'Center'

    function Draw-Nearest($img, $sx, $sy, $sw, $sh, $dx, $dy, $scale) {
        $g.InterpolationMode = 'NearestNeighbor'; $g.PixelOffsetMode = 'Half'
        $g.DrawImage($img, (New-Object System.Drawing.Rectangle $dx, $dy, ($sw * $scale), ($sh * $scale)), $sx, $sy, $sw, $sh, [System.Drawing.GraphicsUnit]::Pixel)
    }
    # simulate FButton: caps h x h, stretched center (or two half caps when w <= 2h), bilinear
    function Draw-Button($img, $state, $dx, $dy, $w, $h, $text) {
        $r = @{}; foreach ($q in $btn[$state]) { $r[$q[0]] = $q }
        $g.InterpolationMode = 'Bilinear'; $g.PixelOffsetMode = 'Half'
        $blit = { param($q, $x, $y, $ww, $hh) $g.DrawImage($img, (New-Object System.Drawing.RectangleF $x, $y, $ww, $hh), (New-Object System.Drawing.RectangleF $q[1], $q[2], $q[3], $q[4]), [System.Drawing.GraphicsUnit]::Pixel) }
        if ($w -gt 2 * $h) {
            & $blit $r.LEFT $dx $dy $h $h; & $blit $r.CENTER ($dx + $h) $dy ($w - 2 * $h) $h; & $blit $r.RIGHT ($dx + $w - $h) $dy $h $h
        } else {
            & $blit $r.LEFT $dx $dy ($w / 2) $h; & $blit $r.RIGHT ($dx + $w / 2) $dy ($w / 2) $h
        }
        $g.DrawString($text, $fontB, $ink, (New-Object System.Drawing.RectangleF $dx, $dy, $w, $h), $sf)
    }

    $g.DrawString('ADV_BTN rows: original (2x nearest) | Lamplight (2x nearest) | Lamplight as FButton draws it (bilinear, ink text) on panel', $fontB, $white, 10, 14)
    $y = 50
    foreach ($state in $order) {
        $q = $btn[$state] | Sort-Object { $_[1] } | Select-Object -First 1
        $by = $q[2]
        $g.DrawString($state, $fontB, $white, 10, $y + 70)
        Draw-Nearest $oldSheet 0 $by 240 80 120 $y 2
        Draw-Nearest $newSheet 0 $by 240 80 610 $y 2
        $g.FillRectangle($panelBrush, 1100, $y, 450, 160)
        Draw-Button $newSheet $state 1115 ($y + 14) 300 44 'End Turn'
        Draw-Button $newSheet $state 1430 ($y + 14) 80 44 'OK'
        Draw-Button $newSheet $state 1115 ($y + 80) 420 66 'Keep Hand'
        $y += $rowH
    }

    # swatch table + enlarged swatch column
    $g.DrawString('ADV_CLR swatches (alpha/hex): old -> new', $fontB, $white, 10, $y + 4)
    Draw-Nearest $oldSheet 240 0 20 320 900 ($y + 30) 2
    Draw-Nearest $newSheet 240 0 20 320 960 ($y + 30) 2
    $g.DrawString('old', $font, $white, 900, $y + 672); $g.DrawString('new', $font, $white, 960, $y + 672)
    $ty = $y + 34
    foreach ($row in $clrReport) {
        $o = $origPx[$row.Y * $W + 250]
        $nn = $newSheet.GetPixel(250, $row.Y).ToArgb()
        $g.FillRectangle((New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb($o))), 10, $ty, 44, 30)
        $g.FillRectangle((New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb($nn))), 60, $ty, 44, 30)
        $g.DrawString(("{0}  y={1}  {2} -> {3}  [{4}]" -f $row.Name.Replace('ADV_CLR_', ''), $row.Y, $row.Old, $row.New, $row.Token), $font, $white, 112, $ty + 5)
        $ty += 38
    }

    # textures: 3x3 tiled old / new, and new with contrast x8 to expose seams
    $tx = 1060
    $g.DrawString('adv_bg_texture 3x3 tiled: old | new | new contrast x8 (seam check)', $font, $white, $tx, $y + 4)
    $ty2 = $y + 30
    $boost = New-Object System.Drawing.Bitmap $newTex.Width, $newTex.Height
    for ($yy = 0; $yy -lt $newTex.Height; $yy++) { for ($xx = 0; $xx -lt $newTex.Width; $xx++) {
        $c = $newTex.GetPixel($xx, $yy); $b0 = [System.Drawing.Color]::FromArgb($T.panel)
        $f = { param($v, $bv) [Math]::Max(0, [Math]::Min(255, 128 + ($v - $bv) * 8)) }
        $boost.SetPixel($xx, $yy, [System.Drawing.Color]::FromArgb((& $f $c.R $b0.R), (& $f $c.G $b0.G), (& $f $c.B $b0.B)))
    } }
    $i = 0
    foreach ($img in $oldTex, $newTex, $boost) {
        $ox = $tx + ($i % 2) * 310; $oy = $ty2 + [Math]::Floor($i / 2) * 320
        for ($a = 0; $a -lt 3; $a++) { for ($b = 0; $b -lt 3; $b++) {
            Draw-Nearest $img 0 0 $img.Width $img.Height ($ox + $a * $img.Width) ($oy + $b * $img.Height) 1
        } }
        $i++
    }
    $g.Dispose()
    $pv.Save($PreviewPath, [System.Drawing.Imaging.ImageFormat]::Png)
    $pv.Dispose(); $oldSheet.Dispose(); $newSheet.Dispose(); $oldTex.Dispose(); $newTex.Dispose(); $boost.Dispose()
    Write-Host "Preview: $PreviewPath"
}
