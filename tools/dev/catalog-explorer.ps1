# Runs the card catalog web explorer (bench catalog-serve) on http://localhost:<Port>/ (docs/custom/catalog.md).
# Runs from <test-data>\catalog-explorer (Initialize-CatalogRunDir in env.ps1: jar copy, test profile, link to this
# checkout's forge-gui\res). The page (res\catalog\explorer\index.html) is read from disk on each request: edit, reload.
param(
    [string]$Repo,
    [int]$Port = 8766
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'env.ps1')
if (-not $Repo) { $Repo = $ForgeRepo }
$run = Initialize-CatalogRunDir $Repo 'catalog-explorer'
Set-Location $run
& java "-Djava.awt.headless=true" -Xmx3g -jar forge-desktop.jar bench catalog-serve --port $Port
