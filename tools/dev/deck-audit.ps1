# Audits .dck files against Forge's card scripts: cards the AI is told not to play (AI:RemoveDeck:All)
# and cards unknown to this Forge build. Writes a CSV and prints a summary.
# Usage: deck-audit.ps1 -Decks <dir> [-Repo <checkout>] [-Out file.csv]
param(
    [string]$Repo = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path,
    [Parameter(Mandatory)] [string]$Decks,
    [string]$Out = "$env:TEMP\deck-audit.csv"
)
$cache = Join-Path $env:TEMP 'forge-cardindex.clixml'
$cardsDir = Join-Path $Repo 'forge-gui\res\cardsfolder'
if ((Test-Path $cache) -and ((Get-Item $cache).LastWriteTime -gt (Get-ChildItem $cardsDir -Directory | Sort-Object LastWriteTime -Descending | Select-Object -First 1).LastWriteTime)) {
    $index = Import-Clixml $cache
} else {
    $index = @{}
    Get-ChildItem $cardsDir -Recurse -File -Filter *.txt | ForEach-Object {
        $t = [IO.File]::ReadAllText($_.FullName)
        $noAi = $t -match 'AI:RemoveDeck:All'
        foreach ($m in [regex]::Matches($t, '(?m)^Name:(.+)$')) { $index[$m.Groups[1].Value.Trim()] = $noAi }
    }
    $index | Export-Clixml $cache
}

$rows = foreach ($d in Get-ChildItem $Decks -Recurse -File -Filter *.dck) {
    $section = ''; $noAi = @(); $unknown = @(); $count = 0
    foreach ($l in [IO.File]::ReadAllLines($d.FullName)) {
        if ($l -match '^\[(.+)\]') { $section = $Matches[1].ToLower(); continue }
        if ($section -notin 'main', 'commander') { continue }
        if ($l -match '^\s*(\d+)\s+([^|]+)') {
            $n = [int]$Matches[1]; $name = $Matches[2].Trim(); $count += $n
            $key = $name
            if (-not $index.ContainsKey($key) -and $name -match ' // ') { $key = ($name -split ' // ')[0] }
            if (-not $index.ContainsKey($key)) { $unknown += "$n $name" }
            elseif ($index[$key]) { $noAi += "$n $name" }
        }
    }
    [pscustomobject]@{ Deck = $d.FullName; Cards = $count; NoAi = $noAi.Count; Unknown = $unknown.Count
        NoAiCards = ($noAi -join '; '); UnknownCards = ($unknown -join '; ') }
}
$rows | Export-Csv -NoTypeInformation -Encoding utf8 $Out
"decks: $($rows.Count)  clean: $(($rows | Where-Object { $_.NoAi -eq 0 -and $_.Unknown -eq 0 }).Count)  with unknown cards: $(($rows | Where-Object Unknown -gt 0).Count)  -> $Out"
