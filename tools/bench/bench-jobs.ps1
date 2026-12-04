# Writes a jobs file for bench.ps1. Two shapes:
#  -Mode decks : deck X vs deck Y with the same AI on both seats (-Seat), for rating decks. Each pairing gets -Games
#                games and the decks swap seats every game.
#  -Mode ab    : AI config A vs AI config B (-SeatA / -SeatB) on the same deck pairings, for rating AIs. Each pairing is a
#                block of 4 games: both decks played by each config, both seat orders (as the old aiab mode did).
# -Pairs: a text file with one "deckX.dck|deckY.dck" per line (paths relative to bench.ps1 -Decks, or absolute).
# Seats are JSON objects without "deck", e.g. '{"ai":"Hard","mc":"max","work":"fixed"}' (missing keys: BenchJob defaults).
# Every job gets a seed derived from -Seed and its index, so the same command writes the same file.
# Usage: bench-jobs.ps1 -Pairs pairs.txt -Out jobs.jsonl [-Mode decks] [-Games 4] [-Seat '{...}'] [-SeatA '{...}' -SeatB '{...}']
#        [-Seed 1] [-Prefix r1] [-Timeout 300] [-Type Constructed]
param(
    [Parameter(Mandatory)] [string]$Pairs,
    [Parameter(Mandatory)] [string]$Out,
    [ValidateSet('decks', 'ab')] [string]$Mode = 'decks',
    [int]$Games = 4,
    [string]$Seat = '{}',
    [string]$SeatA = '{"label":"A"}',
    [string]$SeatB = '{"label":"B"}',
    [long]$Seed = 1,
    [string]$Prefix = 'g',
    [int]$Timeout = 300,
    [string]$Type = 'Constructed'
)
$ErrorActionPreference = 'Stop'
function Merge-Seat([string]$json, [string]$deck) {
    $o = $json | ConvertFrom-Json
    $h = [ordered]@{ deck = $deck }
    foreach ($p in $o.PSObject.Properties) { if ($p.Name -ne 'deck') { $h[$p.Name] = $p.Value } }
    $h
}
$lines = New-Object System.Collections.Generic.List[string]
$k = 0
$pairList = @(Get-Content $Pairs | Where-Object { $_.Trim() -and -not $_.StartsWith('#') })
for ($i = 0; $i -lt $pairList.Count; $i++) {
    $xy = $pairList[$i].Trim() -split '\|'
    if ($xy.Count -ne 2) { throw "bad pair line: $($pairList[$i])" }
    $n = if ($Mode -eq 'ab') { 4 } else { $Games }
    for ($g = 0; $g -lt $n; $g++) {
        if ($Mode -eq 'ab') {
            # g0: A plays X in seat 0; g1: B in seat 0 (A still plays X); g2/g3: the decks swap
            $aDeck = if ($g -lt 2) { $xy[0] } else { $xy[1] }
            $bDeck = if ($g -lt 2) { $xy[1] } else { $xy[0] }
            $sa = Merge-Seat $SeatA $aDeck; $sb = Merge-Seat $SeatB $bDeck
            $seats = if ($g % 2 -eq 0) { @($sa, $sb) } else { @($sb, $sa) }
        } else {
            $s0 = Merge-Seat $Seat $xy[$g % 2]; $s1 = Merge-Seat $Seat $xy[1 - $g % 2]
            $seats = @($s0, $s1)
        }
        $job = [ordered]@{ id = "$Prefix-$i-$g"; seed = $Seed * 1000003 + $k; type = $Type; timeout = $Timeout; pair = $i; seats = $seats }
        $lines.Add(($job | ConvertTo-Json -Compress -Depth 5))
        $k++
    }
}
[IO.File]::WriteAllLines($Out, [string[]]$lines)
"$($lines.Count) jobs -> $Out"
