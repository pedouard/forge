# Quick look at a bench run: results, speed, think time, and the score per seat label (A/B runs) or per deck.
# Ratings with error bars come from the rating tool; this is only a sanity check.
# Usage: bench-summary.ps1 -Run <dir>
param([Parameter(Mandatory)] [string]$Run)
$rows = foreach ($f in Get-ChildItem $Run -Filter 'results-w*.jsonl') { foreach ($l in [IO.File]::ReadLines($f.FullName)) { if ($l.Trim()) { $l | ConvertFrom-Json } } }
$rows = @($rows)
if (-not $rows.Count) { "no results in $Run"; return }
$byResult = $rows | Group-Object result | ForEach-Object { "$($_.Name) $($_.Count)" }
$played = @($rows | Where-Object { $_.result -in 'win', 'draw', 'timeout' })
"games $($rows.Count): $($byResult -join ', ')   build $(($rows | Select-Object -First 1).build)"
if ($played.Count) {
    $ms = ($played | Measure-Object ms -Average).Average
    $turns = ($played | Where-Object turns | Measure-Object turns -Average).Average
    $roll = ($played | Measure-Object rollouts -Average).Average
    "per game: {0:N1} s wall, {1:N1} turns, {2:N0} Monte Carlo rollouts" -f ($ms / 1000), $turns, $roll
    $seats = @($played | ForEach-Object { $_.seats })
    "per seat: {0:N1} s thinking over {1:N0} decisions, slowest decision {2:N1} s" -f `
        (($seats | Measure-Object thinkMs -Average).Average / 1000), ($seats | Measure-Object decisions -Average).Average,
        (($seats | Measure-Object maxMs -Maximum).Maximum / 1000)
    $firstWins = @($played | Where-Object { $_.result -eq 'win' -and $null -ne $_.first -and $_.winner -eq $_.first }).Count
    $decided = @($played | Where-Object { $_.result -eq 'win' }).Count
    if ($decided) { "first player won {0} of {1} ({2:N0}%)" -f $firstWins, $decided, (100 * $firstWins / $decided) }
}
# score per label if seats are labelled, else per deck (wins + half draws/timeouts)
$score = @{}; $count = @{}
foreach ($r in $played) {
    for ($i = 0; $i -lt 2; $i++) {
        $s = $r.seats[$i]
        $key = if ($s.label) { "label $($s.label)" } else { $s.deckName }
        $pts = if ($r.result -eq 'win') { if ($r.winner -eq $i) { 1 } else { 0 } } else { 0.5 }
        $score[$key] = [double]$score[$key] + $pts; $count[$key] = [int]$count[$key] + 1
    }
}
$score.Keys | Sort-Object { - $score[$_] / $count[$_] } | Select-Object -First 40 | ForEach-Object {
    "{0,6:N1}%  {1,5} games  {2}" -f (100 * $score[$_] / $count[$_]), $count[$_], $_ }
