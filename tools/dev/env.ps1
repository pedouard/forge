# Dot-source this from the other dev tools (or by hand) for the build toolchain and the folder layout.
#   $ForgeRepo      this checkout (two levels above this script)
#   $ForgeWork      the workspace around it: $env:FORGE_WORKSPACE, else the checkout's parent folder
#   $ForgeTestData  test user data and scratch output: $env:FORGE_TEST_DATA, else <workspace>\test-data
# The dev game always runs against $ForgeTestData\Forge, never the real %APPDATA%\Forge.
$ForgeRepo = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$ForgeWork = if ($env:FORGE_WORKSPACE) { $env:FORGE_WORKSPACE } else { Split-Path $ForgeRepo -Parent }
$ForgeTestData = if ($env:FORGE_TEST_DATA) { $env:FORGE_TEST_DATA } else { Join-Path $ForgeWork 'test-data' }

# JDK 17 and Maven, unless they are already set up
if (-not $env:JAVA_HOME -or -not (Test-Path $env:JAVA_HOME)) {
    $jdk = Get-ChildItem 'C:\Program Files\Eclipse Adoptium' -Directory -Filter 'jdk-17*' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($jdk) { $env:JAVA_HOME = $jdk.FullName; $env:PATH = "$($jdk.FullName)\bin;$env:PATH" }
}
if (-not (Get-Command mvn -ErrorAction SilentlyContinue)) {
    $mvn = Get-ChildItem (Join-Path $ForgeWork 'tools') -Directory -Filter 'apache-maven-*' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($mvn) { $env:MAVEN_HOME = $mvn.FullName; $env:PATH = "$($mvn.FullName)\bin;$env:PATH" }
}

# Stops only the game processes started from one checkout: other checkouts' games and the user's own game keep running.
function Stop-ForgeDevGame([string]$Repo) {
    Get-CimInstance Win32_Process -Filter "Name='java.exe' or Name='javaw.exe'" |
        Where-Object { $_.CommandLine -and $_.CommandLine.Contains($Repo) } |
        ForEach-Object { Stop-Process -Id $_.ProcessId -Force }
}

# Replaces the test copy of the adventure saves and preferences with a fresh read-only copy from $From.
function Copy-ForgeSaves([string]$From) {
    $td = Join-Path $ForgeTestData 'Forge'
    New-Item -ItemType Directory -Force $td | Out-Null
    Remove-Item -Recurse -Force "$td\adventure", "$td\preferences" -ErrorAction SilentlyContinue
    foreach ($sub in 'adventure', 'preferences') { if (Test-Path "$From\$sub") { Copy-Item -Recurse "$From\$sub" "$td\$sub" } }
}

# A folder under $ForgeTestData to run the desktop jar from without touching the checkout or the real user data:
# a copy of the jar (rebuilding stays possible while it runs), a forge.profile.properties pointing at
# $ForgeTestData\Forge-catalog, and a junction `res` to the checkout's forge-gui\res (writes to res\catalog land in
# the checkout). Returns the folder; the jar copy is <folder>\<JarName>.
function Initialize-CatalogRunDir([string]$Repo, [string]$Name, [string]$JarName = 'forge-desktop.jar') {
    $run = Join-Path $ForgeTestData $Name
    $userDir = Join-Path $ForgeTestData 'Forge-catalog'
    New-Item -ItemType Directory -Force $run, $userDir | Out-Null
    $jar = Get-ChildItem (Join-Path $Repo 'forge-gui-desktop\target') -Filter '*jar-with-dependencies.jar' -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $jar) { throw "no desktop jar in $Repo\forge-gui-desktop\target: build it first (docs/custom/building.md)" }
    Copy-Item $jar.FullName (Join-Path $run $JarName) -Force
    $res = Join-Path $run 'res'
    $target = Join-Path $Repo 'forge-gui\res'
    if (-not (Test-Path $res)) { New-Item -ItemType Junction -Path $res -Target $target | Out-Null }
    elseif (@((Get-Item $res).Target) -notcontains $target) { throw "$res links to $((Get-Item $res).Target), not $target; remove the link (rmdir) to switch checkouts" }
    # image cache left at the default (the shared %LOCALAPPDATA%\Forge\Cache), only read
    "userDir=$($userDir.Replace('\', '/'))/`ncacheDir=`ncardPicsDir=`n" | Set-Content -Encoding ascii (Join-Path $run 'forge.profile.properties')
    return $run
}
