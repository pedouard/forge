# Launches a dev build off-screen, visits the overworld and a duel with a busy board (states\busy.txt), and
# reports frame timing (from DevAutoShot's timing.txt) per screen. The test copy of the saves is refreshed
# from -SaveFrom before and after (a read-only copy). Output: <workspace>\screenshots\measure-<label>.png, timing-<label>.txt.
# Usage: measure.ps1 [-Repo <checkout>] [-Label run] [-Env NAME=value,...] [-Width 3840 -Height 2160] [-SaveFrom dir]
param(
  [string]$Repo = '', [string]$Label = "run", [string[]]$Env = @(), [int]$Width = 3840, [int]$Height = 2160,
  [string]$SaveFrom = "$env:APPDATA\Forge"
)
. "$PSScriptRoot\env.ps1"
if (-not $Repo) { $Repo = $ForgeRepo }
$Repo = (Resolve-Path $Repo).Path
$d = Join-Path $ForgeTestData 'autoshots'; $g = "$PSScriptRoot\game-cmd.ps1"
$outDir = Join-Path $ForgeWork 'screenshots'
New-Item -ItemType Directory -Force $outDir | Out-Null
Copy-ForgeSaves $SaveFrom
$envArg = ($Env | ForEach-Object { "'$_'" }) -join ','
$cmd = "& '$PSScriptRoot\run-dev.ps1' -Repo '$Repo' -Width $Width -Height $Height" + $(if ($envArg) { " -Env $envArg" } else { "" })
Start-Process powershell -ArgumentList "-NoProfile","-ExecutionPolicy","Bypass","-File","$PSScriptRoot\focus-keeper.ps1","-Seconds","70" -WindowStyle Hidden | Out-Null
Start-Process powershell -ArgumentList "-NoProfile","-ExecutionPolicy","Bypass","-Command",$cmd -WindowStyle Hidden | Out-Null
for ($i = 0; $i -lt 60; $i++) { Start-Sleep 2; if ((Test-Path "$d\latest.txt") -and ((Get-Content "$d\latest.txt").Count -ge 6)) { break } }
try {
  & $g -Cmd "click 960 930" -Wait 14 | Out-Null
  & $g -Cmd "click 958 605" -Wait 4 | Out-Null
  Add-Content "$d\timing.txt" "--- start menu"
  & $g -Cmd "click 340 220" -Wait 12 | Out-Null
  Add-Content "$d\timing.txt" "--- overworld"
  & $g -Cmd "press 900 540 6000" -Wait 8 | Out-Null
  Add-Content "$d\timing.txt" "--- duel"
  & $g -Cmd "console duel Goblin" -Wait 2 | Out-Null
  & $g -Cmd "press 1150 510 700" -Wait 12 | Out-Null
  & $g -Cmd "click 1843 1035" -Wait 6 | Out-Null
  & $g -Cmd "gamestate $PSScriptRoot\states\busy.txt" -Wait 6 | Out-Null
  Add-Content "$d\timing.txt" "--- duel busy"
  for ($i = 0; $i -lt 6; $i++) { & $g -Cmd "click 900 400" -Wait 2 | Out-Null }
  & $g -Wait 1 -Save "$outDir\measure-$Label.png" | Out-Null
} finally {
  Stop-ForgeDevGame $Repo
  Start-Sleep 2
  Copy-Item "$d\timing.txt" "$outDir\timing-$Label.txt" -Force -ErrorAction SilentlyContinue
  Copy-ForgeSaves $SaveFrom
}
# summary per section
$section = "?"; $stats = [ordered]@{}
foreach ($l in Get-Content "$outDir\timing-$Label.txt") {
  if ($l -like '---*') { $section = $l.Substring(4); continue }
  if ($l -match 'frames=(\d+) avgMs=([\d.]+) maxMs=([\d.]+)') {
    if (-not $stats.Contains($section)) { $stats[$section] = @() }
    $stats[$section] += ,@([int]$matches[1], [double]$matches[2], [double]$matches[3])
  }
}
foreach ($k in $stats.Keys) {
  $v = $stats[$k]; $avg = ($v | ForEach-Object { $_[1] } | Measure-Object -Average).Average; $max = ($v | ForEach-Object { $_[2] } | Measure-Object -Maximum).Maximum
  "{0,-12} {1,-14} avg {2,6:N2} ms   worst {3,7:N2} ms   ({4} samples)" -f $Label, $k, $avg, $max, $v.Count
}
