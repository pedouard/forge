# Launches a checkout's built mobile-dev jar against the test user data, in a plain window parked off-screen
# (FORGE_DEV_WINDOW) so it keeps rendering without covering the screen. DevAutoShot screenshots and the
# command file go to the -Shots folder (default <test-data>\autoshots; parallel runs each use their own).
# Usage: run-dev.ps1 [-Repo <checkout>] [-Width 1920 -Height 1080 -X -4000 -Y 0] [-Env NAME=value,...] [-Shots dir]
param(
  [string]$Repo = '',
  [int]$Width = 1920, [int]$Height = 1080, [int]$X = -4000, [int]$Y = 0,
  [string[]]$Env = @(),
  [string]$Shots = ''
)
. "$PSScriptRoot\env.ps1"
if (-not $Repo) { $Repo = $ForgeRepo }
$jar = Get-ChildItem "$Repo\forge-gui-mobile-dev\target\forge-gui-mobile-dev-*-jar-with-dependencies.jar" | Select-Object -First 1
if (-not $jar) { Write-Error "Jar not found in $Repo - build first"; exit 1 }
# forge.profile.properties is gitignored; without one the game would use the real %APPDATA%\Forge
$profileFile = "$Repo\forge-gui\forge.profile.properties"
if (-not (Test-Path $profileFile)) {
  $userDir = (Join-Path $ForgeTestData 'Forge').Replace('\', '/')
  Set-Content $profileFile "# Test profile written by tools\dev\run-dev.ps1: the dev build uses a copy of the user data.`nuserDir=$userDir/`ncacheDir=`ncardPicsDir=" -Encoding ascii
}

$env:FORGE_AUTOSHOT_DIR = if ($Shots) { $Shots } else { Join-Path $ForgeTestData 'autoshots' }
New-Item -ItemType Directory -Force $env:FORGE_AUTOSHOT_DIR | Out-Null
Remove-Item "$env:FORGE_AUTOSHOT_DIR\*" -Force -ErrorAction SilentlyContinue
$env:FORGE_DEV_WINDOW = "$Width,$Height,$X,$Y"
foreach ($kv in $Env) { $p = $kv.Split('=', 2); Set-Item "env:$($p[0])" $p[1] }

$opens = @(
  'java.desktop/java.beans','java.desktop/javax.swing.border','java.desktop/javax.swing.event','java.desktop/sun.swing',
  'java.desktop/java.awt.image','java.desktop/java.awt.color','java.desktop/sun.awt.image','java.desktop/javax.swing',
  'java.desktop/java.awt','java.base/java.util','java.base/java.lang','java.base/java.lang.reflect','java.base/java.text',
  'java.desktop/java.awt.font','java.base/jdk.internal.misc','java.base/sun.nio.ch','java.base/java.nio','java.base/java.math',
  'java.base/java.util.concurrent','java.base/java.net'
) | ForEach-Object { '--add-opens'; "$_=ALL-UNNAMED" }

Push-Location "$Repo\forge-gui-mobile-dev"
try {
  & java -Xmx4096m @opens '-Dio.netty.tryReflectionSetAccessible=true' '-Dfile.encoding=UTF-8' -jar $jar.FullName
} finally { Pop-Location }
