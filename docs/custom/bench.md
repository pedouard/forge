# AI vs AI games: the bench runner

`bench` is the one way to play AI vs AI games: the desktop jar's `bench play` mode (`forge.bench`), driven by
`tools/bench/*.ps1`. Usage and the job/result formats are in [tools/bench/README.md](../../tools/bench/README.md).

- A job is one JSON line: two decks and, per seat, the AI profile, Monte Carlo (`off` / `on` / `max`), `fixed` or
  `time` work, plus a seed. A result is one JSON line per game.
- Games are set up like a real Adventure duel (AI timeout, Monte Carlo switches, 20 life).
- **Reproducible:** with `work: fixed`, Monte Carlo runs exactly the rollouts its settings allow and ignores the clock
  (`AiController.setFlatMonteCarloFixedWork`; the runner also lifts the AI timeout, since Monte Carlo caps itself at
  half of it). The same job replays the same game whatever the machine load. Real duels are unchanged.
- Older modes (`simbatch`, `aiab`, `themeopt`/`simserve`) set games up differently, and `simbatch` played with
  Monte Carlo off. They are to be ported onto `bench` and removed.

## Speed (12-core desktop)

| Games | Workers | Throughput |
|---|---|---|
| Monte Carlo off | 8 | ~95 games/min |
| Monte Carlo max, fixed work | 4 or 8 | ~6.5 games/min |
| Monte Carlo max, one game alone | 1 | ~19 s per game |

Monte Carlo games are bound by memory bandwidth, not CPU: each JVM uses about one core, and 4 workers are as fast as 8.
About 82% of a Monte Carlo game's time is rollouts, which are mostly the rules engine replaying the game.
