# Refreshes the card catalog data in forge-gui\res\catalog (docs/custom/catalog.md, "Maintenance"):
#   1. oracle ids and Scryfall ids from Scryfall's bulk file (one request);
#   2. Scryfall Tagger tags (all function tags by default; ~1 hour, resumable: rerun with -Resume after a stop);
#   3. tag vectors (bench catalog-embed, seconds);
#   4. size policy: a data file over -MaxMB is gzipped (the loader reads .gz);
#   5. CatalogTest on the new data, then a summary of what changed (git diff --stat).
# Commits nothing: review the summary and the explorer (tools\dev\catalog-explorer.ps1), then commit the data alone.
# Needs a built desktop jar (docs/custom/building.md). Runs from <test-data>\catalog-refresh, never the real user data.
param(
    [string]$Repo,
    [string]$Tags = 'all',     # 'all', a comma list, or 'default' for the short list in CatalogTools.TAGS
    [switch]$SkipTags,         # only oracle ids (and tag vectors from the tags already there)
    [switch]$Resume,           # continue a stopped tag import (keeps tags.partial.txt, skips the bulk download)
    [switch]$SkipTests,
    [int]$MaxMB = 25
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'env.ps1')
if (-not $Repo) { $Repo = $ForgeRepo }
$run = Initialize-CatalogRunDir $Repo 'catalog-refresh' 'forge-refresh.jar'
$data = Join-Path $Repo 'forge-gui\res\catalog'
$log = Join-Path $run ("refresh-{0:yyyyMMdd-HHmm}.log" -f (Get-Date))
Set-Location $run

function Invoke-Bench([string[]]$BenchArgs) {
    $ErrorActionPreference = 'Continue' # the jar logs to stderr; Windows PowerShell would stop on it
    & java "-Djava.awt.headless=true" -Xmx3g -jar forge-refresh.jar bench @BenchArgs 2>&1 | Tee-Object -Append $log |
        Where-Object { $_ -match '^(\[|Wrote|Tag|Catalog|Downloading|Rate|  |\d+ tags)' }
    if ($LASTEXITCODE -ne 0) { throw "bench $($BenchArgs[0]) failed ($LASTEXITCODE), see $log" }
}

# a plain file and a stale .gz must not both exist: the loader prefers the plain one
foreach ($f in 'tags.csv', 'oracle-ids.csv') {
    if ((Test-Path "$data\$f.gz") -and -not $Resume) { Remove-Item "$data\$f.gz" }
}

Write-Host "== 1-2. Scryfall import (log: $log)"
$import = @('scryfall-import', '--out', 'res/catalog')
if ($SkipTags) { $import += @('--skip-tags', 'yes') }
elseif ($Tags -ne 'default') { $import += @('--tags', $Tags) }
if ($Resume) { $import += @('--skip-oracle', 'yes') }
elseif (Test-Path "$data\tags.partial.txt") { Remove-Item "$data\tags.partial.txt" }
Invoke-Bench $import

Write-Host '== 3. Tag vectors'
Invoke-Bench @('catalog-embed', '--out', 'res/catalog')

Write-Host "== 4. Sizes (gzip over $MaxMB MB)"
foreach ($f in Get-ChildItem $data -Filter '*.csv') {
    $mb = [math]::Round($f.Length / 1MB, 1)
    if ($mb -gt $MaxMB) {
        $in = [IO.File]::OpenRead($f.FullName)
        $out = [IO.File]::Create("$($f.FullName).gz")
        $gz = New-Object IO.Compression.GZipStream($out, [IO.Compression.CompressionLevel]::Optimal)
        $in.CopyTo($gz); $gz.Dispose(); $out.Dispose(); $in.Dispose()
        Remove-Item $f.FullName
        $gzmb = [math]::Round((Get-Item "$($f.FullName).gz").Length / 1MB, 1)
        Write-Host "  $($f.Name): $mb MB -> $($f.Name).gz $gzmb MB"
    } else {
        Write-Host "  $($f.Name): $mb MB"
    }
}

if (-not $SkipTests) {
    Write-Host '== 5. CatalogTest'
    Push-Location $Repo
    try {
        $ErrorActionPreference = 'Continue'
        if (Test-Path 'forge-gui\forge.profile.properties') { throw 'forge-gui\forge.profile.properties exists: tests would read it; remove it first' }
        mvn -B -pl forge-gui-desktop -am test '-Dtest=CatalogTest' '-Dsurefire.failIfNoSpecifiedTests=false' 2>&1 | Tee-Object -Append $log |
            Select-String 'Tests run:|FAIL|expected' | Select-Object -Last 8
        if ($LASTEXITCODE -ne 0) { throw "CatalogTest failed, see $log" }
    } finally { Pop-Location }
}

Write-Host '== Changes'
git -C $Repo diff --stat -- forge-gui/res/catalog
git -C $Repo status --short -- forge-gui/res/catalog
Write-Host "Next: check the explorer (tools\dev\catalog-explorer.ps1), then commit forge-gui/res/catalog alone as 'Catalog data refresh $(Get-Date -Format yyyy-MM-dd)'."
