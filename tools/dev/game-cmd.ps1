# Sends commands to the dev game through <shots>\cmd.txt (read by DevAutoShot), waits, then reports the
# newest screenshot. Commands: "click X Y", "press X Y MS", "key NAME", "hold KEY MS", "type TEXT",
# "console CMD", "gamestate FILE", "shot". -Save copies the newest complete screenshot to a file.
param([string[]]$Cmd, [int]$Wait = 3, [string]$Save = "", [string]$Shots = "")
. "$PSScriptRoot\env.ps1"
$d = if ($Shots) { $Shots } else { Join-Path $ForgeTestData 'autoshots' }
if ($Cmd) {
  for ($i = 0; $i -lt 20 -and (Test-Path "$d\cmd.txt"); $i++) { Start-Sleep -Milliseconds 300 }
  Set-Content "$d\cmd.txt" ($Cmd -join "`r`n") -Encoding ascii
}
Start-Sleep -Seconds $Wait
if (Test-Path "$d\latest.txt") {
  $last = Get-Content "$d\latest.txt" -Tail 1
  $last
  if ($Save -and $last -match '(shot_\d{3})') {
    Start-Sleep -Milliseconds 700   # the shot listed in latest.txt is fully written before its line is appended
    Copy-Item (Join-Path $d "$($matches[1]).png") $Save -Force
  }
}
