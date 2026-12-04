# Pre-deploy smoke test: runs a checkout's built mobile-dev game against a FRESH copy of the test data
# (<test-data>\Forge), goes to the world map, starts a duel, passes a few turns, then scans the game log
# for exceptions. Known harmless log lines are listed in smoke-allow.txt.
# Usage: smoke-test.ps1 [-Repo <checkout>] [-Enemy Goblin] [-Turns 8]
# Exit code 0 = PASS. Screenshots and the log are kept in <test-data>\smoke\<timestamp>.
# The checkout's forge.profile.properties is swapped for the run and restored afterwards.
param(
    [string]$Repo = '',
    [string]$Enemy = 'Goblin',
    [int]$Turns = 8
)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\env.ps1"
if (-not $Repo) { $Repo = $ForgeRepo }
$Repo = (Resolve-Path $Repo).Path
$repoName = Split-Path $Repo -Leaf
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$out = Join-Path $ForgeTestData "smoke\$stamp"
$shots = Join-Path $ForgeTestData 'autoshots-smoke'
$data = Join-Path $ForgeTestData 'Forge-smoke'
$cmd = Join-Path $PSScriptRoot 'game-cmd.ps1'
New-Item -ItemType Directory -Force $out | Out-Null

function Stop-SmokeGame { Stop-ForgeDevGame $Repo }
function Save-Shot([string]$name) {
    & $cmd -Shots $shots -Cmd 'shot' -Wait 3 -Save (Join-Path $out "$name.png") | Out-Null
}

if (Get-CimInstance Win32_Process -Filter "Name='java.exe' or Name='javaw.exe'" | Where-Object { $_.CommandLine -and $_.CommandLine.Contains($Repo) }) {
    Write-Error "A game from $repoName is already running; close it first"
}

# fresh data: a mirror of <test-data>\Forge (never the real %APPDATA%\Forge), sound kept low
robocopy (Join-Path $ForgeTestData 'Forge') $data /MIR /NFL /NDL /NJH /NJS /R:1 /W:1 | Out-Null
if ($LASTEXITCODE -ge 8) { Write-Error "robocopy failed ($LASTEXITCODE)" }
$prefs = Join-Path $data 'preferences\forge.preferences'
if (Test-Path $prefs) {
    (Get-Content $prefs) -replace '^UI_VOL_SOUNDS=.*', 'UI_VOL_SOUNDS=8' | Set-Content $prefs -Encoding ascii
}

$profileFile = Join-Path $Repo 'forge-gui\forge.profile.properties'
$profileFileBackup = "$profileFile.smoke-backup"
if (Test-Path $profileFile) { Copy-Item $profileFile $profileFileBackup -Force }
$fail = @()
$keeper = $null
try {
    Set-Content $profileFile "# smoke test (tools\dev\smoke-test.ps1), restored after the run`nuserDir=$($data.Replace('\','/'))/`ncacheDir=`ncardPicsDir=" -Encoding ascii
    $logFile = Join-Path $data 'forge.log'
    if (Test-Path $logFile) { Remove-Item $logFile -Force }

    Start-Process powershell -WindowStyle Hidden -ArgumentList '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $PSScriptRoot 'run-dev.ps1'), '-Repo', $Repo, '-Shots', $shots
    $keeper = Start-Process powershell -WindowStyle Hidden -PassThru -ArgumentList '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $PSScriptRoot 'focus-keeper.ps1')

    # start screen -> world map
    for ($i = 0; $i -lt 60; $i++) { Start-Sleep 2; if ((Test-Path "$shots\latest.txt") -and ((Get-Content "$shots\latest.txt").Count -ge 6)) { break } }
    if (-not (Test-Path "$shots\latest.txt")) { $fail += 'game never produced a screenshot' }
    else {
        Save-Shot '1-start'
        & $cmd -Shots $shots -Cmd 'click 960 930' -Wait 14 | Out-Null
        & $cmd -Shots $shots -Cmd 'click 958 605' -Wait 3 | Out-Null
        & $cmd -Shots $shots -Cmd 'click 360 212' -Wait 18 | Out-Null
        Save-Shot '2-world'
        if ((Get-Content "$shots\latest.txt" -Tail 1) -notmatch 'Adventure') { $fail += 'world map not reached' }

        # duel, then pass priority for a few turns
        & $cmd -Shots $shots -Cmd "console duel $Enemy" -Wait 2 | Out-Null
        & $cmd -Shots $shots -Cmd 'press 1150 510 700' -Wait 14 | Out-Null
        if ((Get-Content "$shots\latest.txt" -Tail 1) -notmatch 'MatchScreen') { $fail += 'duel not reached' }
        else {
            Start-Sleep 8                                                     # the keep/mulligan prompt comes a bit later
            & $cmd -Shots $shots -Cmd 'click 194 865' -Wait 6 | Out-Null      # play first (coin toss), table layout
            & $cmd -Shots $shots -Cmd 'click 194 865' -Wait 6 | Out-Null      # keep hand
            Save-Shot '3-duel'
            for ($t = 0; $t -lt $Turns; $t++) { & $cmd -Shots $shots -Cmd 'click 194 865' -Wait 4 | Out-Null }   # OK button: pass priority
            Save-Shot '4-duel-later'
        }
    }
}
finally {
    Stop-SmokeGame
    if ($keeper) { Stop-Process -Id $keeper.Id -Force -ErrorAction SilentlyContinue }
    Start-Sleep 2
    if (Test-Path $profileFileBackup) { Move-Item $profileFileBackup $profileFile -Force } else { Remove-Item $profileFile -Force -ErrorAction SilentlyContinue }
}

# log scan: exception headers, minus the known harmless ones in smoke-allow.txt (one regex per line)
$logFile = Join-Path $data 'forge.log'
if (Test-Path $logFile) {
    Copy-Item $logFile (Join-Path $out 'forge.log')
    $allow = @(Get-Content (Join-Path $PSScriptRoot 'smoke-allow.txt') -ErrorAction SilentlyContinue | Where-Object { $_ -and -not $_.StartsWith('#') })
    $errors = Select-String -Path $logFile -Pattern '(Exception|Error)(:|$)|INVALID PROPERTY' |
        Where-Object { $_.Line -notmatch '^\s+at ' } |
        Where-Object { $line = $_.Line; -not ($allow | Where-Object { $line -match $_ }) }
    foreach ($e in $errors | Group-Object Line) { $fail += "log: $($e.Count)x $($e.Name.Trim())" }
} else { $fail += 'no forge.log written' }

if ($fail) {
    "SMOKE FAIL ($repoName) - details in $out"
    $fail | ForEach-Object { "  $_" }
    exit 1
}
"SMOKE PASS ($repoName) - screenshots in $out"
exit 0
