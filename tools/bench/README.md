# bench: AI vs AI games, one way to play them

All AI vs AI tools play their games through one runner: the desktop jar's `bench play` mode (`forge.bench`).
It replaces `simbatch` (deck ratings) and `aiab` (AI A/B tests), which set games up differently from each other
and from the real game.

## Pieces
- `forge-gui-desktop/src/main/java/forge/bench/`
  - `BenchJob`: one game to play, one JSON line.
  - `GameRunner`: sets the game up like a real duel, plays it on its own thread with a timeout, and describes it.
  - `Bench`: the command line (`bench play`, `bench hash`). New tools become subcommands here, not new modes in `Main`.
- `tools/bench/bench-jobs.ps1`: writes a jobs file. Use `-Mode decks` to rate decks, `-Mode ab` to compare two AI configs.
- `tools/bench/bench.ps1`: plays a jobs file with up to 8 worker JVMs. It is resumable and restarts stuck workers.
  It copies the jar into the run folder and records the build.
- `tools/bench/bench-summary.ps1`: a quick look at a run (speed, think time, score per deck or per label).

## A job
```json
{"id":"r1-3-0","seed":1000006,"type":"Constructed","life":20,"timeout":300,
 "seats":[{"deck":"a.dck","ai":"Hard","mc":"max","work":"fixed","label":"A"},
          {"deck":"b.dck","ai":"Hard","mc":"max","work":"fixed","label":"B"}]}
```
- `ai`: an AI profile from `res/ai` (or from `--profiles DIR`).
- `mc`: Monte Carlo `off`, `on` (profile strength) or `max` (desktop strength, what the PC game uses).
- `work`:
  - `fixed`: Monte Carlo runs exactly the rollouts its settings allow, ignoring the clock. This is the default.
  - `time`: the game's own time budgets.
- The defaults (Hard, max, fixed, Constructed, 20 life) are what an Adventure enemy plays, minus the clock.

## A result (one JSON line per game)
`id, seed, build, type, life, seats[] (deck, deckName, deckHash, ai, mc, work, label, lifeEnd, thinkMs, decisions,
maxMs, slow), ms, rollouts, result (win | draw | timeout | error), winner (seat index), end, turns, first`.
- `deckHash` identifies a deck by its card names and counts, whatever the file name or editions (`bench hash` prints it).
- Seat indexes are stable. `first` says who took the first turn: the coin flip, decided by the seed.

## Guarantees (checked 2026-12-04)
- **Same job, same game.** The seed decides shuffles and coin flips. With `work: fixed`, Monte Carlo no longer looks at the clock,
  so a game replays identically whatever the load (8 Monte Carlo games run on 8 workers and on 2: identical winners, turns,
  life totals and rollout counts). Plain AI games (`mc: off`) also replay identically.
- With `work: time` (the game's budgets) results depend on machine load, as in the old tools.
- Real duels are unchanged. The fixed-work switch is only set by the runner. The skipped mulligan pause and per-game
  garbage collection only apply to games nobody watches (`Game.isNoGUIUser`).

## Example
```powershell
tools\bench\bench-jobs.ps1 -Pairs pairs.txt -Out jobs.jsonl -Games 4 -Seat '{"ai":"Hard","mc":"max"}'
tools\bench\bench.ps1 -Repo . -Run ..\test-data\bench\run1 -Jobs jobs.jsonl -Decks ..\test-data\sim\pool -Workers 8
tools\bench\bench-summary.ps1 -Run ..\test-data\bench\run1
```
Worker JVMs run from `<repo>\forge-gui`, so they read `res/` and `forge.profile.properties` there (point it at a test
user folder, never the real `%APPDATA%\Forge`).
