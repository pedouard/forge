# Runs the card catalog web explorer (bench catalog-serve) on http://localhost:<Port>/ (docs/custom/catalog.md).
# Runs from its own folder <test-data>\catalog-explorer: a copy of the desktop jar (so rebuilding isn't blocked), a
# forge.profile.properties pointing at <test-data>\Forge-catalog, and a link to this checkout's forge-gui\res. The
# page (res\catalog\explorer\index.html) is read from disk on each request: edit it and reload.
param(
    [string]$Repo,
    [int]$Port = 8765
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'env.ps1')
if (-not $Repo) { $Repo = $ForgeRepo }

$run = Join-Path $ForgeTestData 'catalog-explorer'
$userDir = Join-Path $ForgeTestData 'Forge-catalog'
New-Item -ItemType Directory -Force $run, $userDir | Out-Null

$jar = Get-ChildItem (Join-Path $Repo 'forge-gui-desktop\target') -Filter '*jar-with-dependencies.jar' | Select-Object -First 1
if (-not $jar) { throw "no desktop jar in $Repo\forge-gui-desktop\target: build it first (see docs/custom/building.md)" }
Copy-Item $jar.FullName (Join-Path $run 'forge-desktop.jar') -Force

$res = Join-Path $run 'res'
$target = Join-Path $Repo 'forge-gui\res'
if (-not (Test-Path $res)) { New-Item -ItemType Junction -Path $res -Target $target | Out-Null }
elseif (@((Get-Item $res).Target) -notcontains $target) { throw "$res links to $((Get-Item $res).Target), not $target; remove the link (rmdir) to switch checkouts" }

# image cache left at the default (the shared %LOCALAPPDATA%\Forge\Cache), only read
"userDir=$($userDir.Replace('\', '/'))/`ncacheDir=`ncardPicsDir=`n" | Set-Content -Encoding ascii (Join-Path $run 'forge.profile.properties')

Set-Location $run
& java "-Djava.awt.headless=true" -Xmx3g -jar forge-desktop.jar bench catalog-serve --port $Port
