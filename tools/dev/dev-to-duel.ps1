# Drives a freshly launched dev game (run-dev.ps1) from the mode selector into an adventure duel:
# Adventure Mode -> dismiss notice -> Continue -> "duel <enemy>" console command -> keep hand.
# Coordinates are for the default 1920x1080 dev window.
param([string]$Enemy = "Goblin", [string]$Shots = "")
. "$PSScriptRoot\env.ps1"
$d = if ($Shots) { $Shots } else { Join-Path $ForgeTestData 'autoshots' }
$g = Join-Path $PSScriptRoot 'game-cmd.ps1'
for ($i = 0; $i -lt 60; $i++) { Start-Sleep 2; if ((Test-Path "$d\latest.txt") -and ((Get-Content "$d\latest.txt").Count -ge 6)) { break } }
& $g -Shots $Shots -Cmd "click 960 930" -Wait 14 | Out-Null    # Adventure Mode
& $g -Shots $Shots -Cmd "click 958 605" -Wait 3 | Out-Null     # dismiss "saves backed up" notice if shown
& $g -Shots $Shots -Cmd "click 360 212" -Wait 18 | Out-Null    # Continue (left column of the start menu)
& $g -Shots $Shots -Cmd "console duel $Enemy" -Wait 2 | Out-Null
& $g -Shots $Shots -Cmd "press 1150 510 700" -Wait 12 | Out-Null    # a short step triggers the collision
$last = Get-Content "$d\latest.txt" -Tail 1
if ($last -notmatch 'MatchScreen') { "not in a duel yet: $last"; exit 1 }
Start-Sleep 8                                                  # the keep/mulligan prompt shows up a few seconds after the match screen
& $g -Shots $Shots -Cmd "click 194 865" -Wait 6                # play first (coin toss): right button of the left column (table layout)
& $g -Shots $Shots -Cmd "click 194 865" -Wait 6                # keep hand
"in duel: " + (Get-Content "$d\latest.txt" -Tail 1)
