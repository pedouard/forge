# Launches a dev build off-screen at 1920x1080, runs a list of steps and saves named screenshots.
# Step syntax: "cmd|wait|savename", e.g. "key E|6|decks" (savename optional; several commands: "cmd1;cmd2|wait").
# The test copy of the saves is refreshed from -SaveFrom before and after (a read-only copy).
# Usage: tour.ps1 -Steps <steps> [-Repo <checkout>] [-Out dir] [-SaveFrom dir]
param(
  [Parameter(Mandatory=$true)][string[]]$Steps,
  [string]$Repo = '',
  [string]$Out = '',
  [string]$SaveFrom = "$env:APPDATA\Forge"
)
. "$PSScriptRoot\env.ps1"
if (-not $Repo) { $Repo = $ForgeRepo }
$Repo = (Resolve-Path $Repo).Path
if (-not $Out) { $Out = Join-Path $ForgeWork 'screenshots\tour' }
$d = Join-Path $ForgeTestData 'autoshots'; $g = "$PSScriptRoot\game-cmd.ps1"
New-Item -ItemType Directory -Force $Out | Out-Null
Copy-ForgeSaves $SaveFrom
Start-Process powershell -ArgumentList "-NoProfile","-ExecutionPolicy","Bypass","-File","$PSScriptRoot\focus-keeper.ps1","-Seconds","70" -WindowStyle Hidden | Out-Null
Start-Process powershell -ArgumentList "-NoProfile","-ExecutionPolicy","Bypass","-File","$PSScriptRoot\run-dev.ps1","-Repo",$Repo -WindowStyle Hidden | Out-Null
for ($i = 0; $i -lt 60; $i++) { Start-Sleep 2; if ((Test-Path "$d\latest.txt") -and ((Get-Content "$d\latest.txt").Count -ge 6)) { break } }
try {
  foreach ($s in $Steps) {
    $p = $s.Split('|'); $wait = if ($p.Count -gt 1) { [int]$p[1] } else { 3 }
    $save = if ($p.Count -gt 2 -and $p[2]) { "$Out\$($p[2]).png" } else { "" }
    if ($p[0]) { & $g -Cmd $p[0].Split(';') -Wait $wait -Save $save | Out-Null } else { & $g -Wait $wait -Save $save | Out-Null }
    if ($save) { "saved $save" }
  }
} finally {
  Stop-ForgeDevGame $Repo
  Start-Sleep 2
  Copy-ForgeSaves $SaveFrom
}
