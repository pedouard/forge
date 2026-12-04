# Plays a jobs file (one BenchJob JSON per line, see forge.bench.BenchJob) with the desktop jar's "bench play" mode.
# Workers are separate JVMs that share the jobs file through claim files; each writes its own results-wN.jsonl.
# Resumable: rerun with the same -Run and only jobs without a result are played. A worker that exits with code 3
# (a timed-out game would not stop) or crashes is restarted while jobs are left.
# The jar is copied into the run folder, so rebuilding the repo during a run changes nothing; the build (commit, +dirty)
# goes into every result line.
# Usage: bench.ps1 -Repo <worktree> -Run <dir> -Jobs <jobs.jsonl> [-Decks <dir>] [-Profiles <dir>] [-Workers 8] [-Xmx 2g]
param(
    [Parameter(Mandatory)] [string]$Repo,
    [Parameter(Mandatory)] [string]$Run,
    [Parameter(Mandatory)] [string]$Jobs,
    [string]$Decks = '',
    [string]$Profiles = '',
    [ValidateRange(1, 8)] [int]$Workers = 8,
    [string]$Xmx = '2g',
    [string]$JvmArgs = ''   # extra JVM options, space separated (e.g. '-XX:+UseSerialGC')
)
$ErrorActionPreference = 'Stop'
$Repo = (Resolve-Path $Repo).Path
New-Item -ItemType Directory -Force $Run, (Join-Path $Run 'logs') | Out-Null
$Run = (Resolve-Path $Run).Path

# --- private jar copy and build id (first run only, so a resumed run keeps its build) ---
$jar = Join-Path $Run 'forge-bench.jar'
$buildFile = Join-Path $Run 'build.txt'
if (-not (Test-Path $jar)) {
    $src = Get-ChildItem (Join-Path $Repo 'forge-gui-desktop\target') -Filter 'forge-gui-desktop-*-jar-with-dependencies.jar' |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $src) { throw "no desktop jar in $Repo\forge-gui-desktop\target: build it first" }
    Copy-Item $src.FullName $jar
    $commit = (git -C $Repo rev-parse --short=10 HEAD).Trim()
    $dirty = if (git -C $Repo status --porcelain -- . ':!tools') { '+dirty' } else { '' }
    "$commit$dirty" | Set-Content $buildFile
}
$build = (Get-Content $buildFile -TotalCount 1).Trim()

# --- pending jobs: every job whose id has no result yet ---
$done = @{}
foreach ($f in Get-ChildItem $Run -Filter 'results-w*.jsonl') {
    foreach ($l in [IO.File]::ReadLines($f.FullName)) {
        if ($l -match '"id":"([^"]+)"') { $done[$Matches[1]] = 1 }
    }
}
$all = @([IO.File]::ReadAllLines((Resolve-Path $Jobs).Path) | Where-Object { $_.Trim() -and -not $_.StartsWith('#') })
$pending = @($all | Where-Object { -not ($_ -match '"id":"([^"]+)"' -and $done[$Matches[1]]) })
$pendingFile = Join-Path $Run 'pending.jsonl'
[IO.File]::WriteAllLines($pendingFile, [string[]]$pending)
$claims = Join-Path $Run 'claims'
if (Test-Path $claims) { Remove-Item -Recurse -Force $claims }
New-Item -ItemType Directory $claims | Out-Null
"$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') build ${build}: $($all.Count) jobs, $($done.Count) done, $($pending.Count) to play, $Workers workers" |
    Tee-Object -Append (Join-Path $Run 'progress.txt')
if ($pending.Count -eq 0) { return }

# --- workers ---
$workDir = Join-Path $Repo 'forge-gui'   # res/ and forge.profile.properties are read from here
function Start-Worker([int]$k) {
    $a = @("-Xmx$Xmx") + @($JvmArgs -split ' ' | Where-Object { $_ }) + @('-Djava.awt.headless=true', "-Dbench.build=$build", "-Dbench.repo=`"$Repo`"", '-jar', "`"$jar`"",
        'bench', 'play', '--jobs', "`"$pendingFile`"", '--out', "`"$(Join-Path $Run "results-w$k.jsonl")`"", '--claims', "`"$claims`"")
    if ($Decks) { $a += @('--decks', "`"$((Resolve-Path $Decks).Path)`"") }
    if ($Profiles) { $a += @('--profiles', "`"$((Resolve-Path $Profiles).Path)`"") }
    Start-Process -FilePath java -ArgumentList $a -WorkingDirectory $workDir -NoNewWindow -PassThru `
        -RedirectStandardOutput (Join-Path $Run "logs\w$k.log") -RedirectStandardError (Join-Path $Run "logs\w$k.err")
}
$procs = @{}
for ($k = 0; $k -lt [math]::Min($Workers, $pending.Count); $k++) { $procs[$k] = Start-Worker $k }
($procs.Values | ForEach-Object { $_.Id }) -join ' ' | Set-Content (Join-Path $Run 'pids.txt')
$t0 = Get-Date
$lastReport = Get-Date
while ($procs.Count -gt 0) {
    Start-Sleep -Seconds 2
    foreach ($k in @($procs.Keys)) {
        $p = $procs[$k]
        if (-not $p.HasExited) { continue }
        $claimed = (Get-ChildItem $claims -File).Count
        if ($p.ExitCode -ne 0 -and $claimed -lt $pending.Count) {
            "$(Get-Date -Format HH:mm:ss) worker $k exited with code $($p.ExitCode), restarting" | Tee-Object -Append (Join-Path $Run 'progress.txt')
            Move-Item -Force (Join-Path $Run "logs\w$k.err") (Join-Path $Run "logs\w$k-$(Get-Date -Format HHmmss).err") -ErrorAction SilentlyContinue
            $procs[$k] = Start-Worker $k
        } else {
            $procs.Remove($k)
        }
    }
    if (((Get-Date) - $lastReport).TotalMinutes -ge 1) {
        $lastReport = Get-Date
        $n = 0; Get-ChildItem $Run -Filter 'results-w*.jsonl' | ForEach-Object { $n += ([IO.File]::ReadAllLines($_.FullName)).Count }
        "$(Get-Date -Format HH:mm:ss) $n of $($all.Count) games" | Tee-Object -Append (Join-Path $Run 'progress.txt') | Out-Null
    }
}
$n = 0; Get-ChildItem $Run -Filter 'results-w*.jsonl' | ForEach-Object { $n += ([IO.File]::ReadAllLines($_.FullName)).Count }
"$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') finished: $n of $($all.Count) games, $([math]::Round(((Get-Date) - $t0).TotalMinutes, 1)) min" |
    Tee-Object -Append (Join-Path $Run 'progress.txt')
