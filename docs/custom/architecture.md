# Architecture: Forge's modules and where our changes live

## Modules

| Module | Owns | Depends on |
|---|---|---|
| forge-core | Card database (`StaticData`, `CardDb`, `CardRules`), decks (`Deck`, `CardPool`), `.dck` read/write (`DeckSerializer`) | nothing |
| forge-game | Rules engine: `Game`, `Match`, `PhaseHandler`, stack, triggers, replacement and static effects, `GameFormat` legality, `GameState` text boards | core |
| forge-ai | AI: `AiController`, `PlayerControllerAi`, one `SpellAbilityAi` class per effect type (`ai/ability`), combat, `ai/simulation` (Flat Monte Carlo, game copies) | core, game |
| forge-gui | App layer without a UI: `FModel` (loads everything), preferences, AI profiles, deck generators, `res/` (card scripts, AI profiles, Adventure data) | core, game, ai |
| forge-gui-mobile | libGDX client and all of Adventure mode | + gui |
| forge-gui-desktop | Swing client and the command-line modes (`sim`, `bench`, ...) | + gui |

- The engine never imports the AI or the UI; the AI never imports the UI.
- Cards are text scripts (`res/cardsfolder`) parsed into abilities, triggers, replacement and static effects with string
  parameters. The engine interprets them at runtime, which makes it flexible and slow.
- The engine asks the `PlayerController` for every decision, synchronously, from its priority loop. The human and the AI
  are just two controller implementations.
- A headless game still goes through `FModel.initialize` (about 9 s per JVM). Much state is static (ID counters,
  Monte Carlo statistics, the random generator), so run one game per JVM at a time.

## Our changes

| Area | Where |
|---|---|
| Duel UI (table layout, tiles, effects, log, phase bar) | mostly new files in `forge-gui-mobile/src/forge/screens/match/views` and `match/fx`, plus `forge/toolbox` |
| Lamplight theme, fonts | `forge-gui-mobile` skin code, `tools/ui-theme` (token files and skin builders) |
| Adventure (rewards, shops, items, world progression, events, arena) | `forge-gui-mobile/src/forge/adventure`, data in `forge-gui/res/adventure` |
| Elo ratings | `EloRatings` (mobile), data in `res/adventure/common/decks/elo.json` |
| AI | Flat Monte Carlo options and the Boss profile (`forge-ai`, `res/ai/Boss.ai`), auto mana payment, `DecisionClock` timing |
| Benchmarks | `forge-gui-desktop/src/main/java/forge/bench`, `tools/bench` |
| Dev aids | `DevAutoShot` (mobile), `tools/dev` |

Edits to upstream files carry `//custom:` markers. Merge risk with upstream is concentrated in a few heavily edited files
(`VPlayerPanel`, `AdventureDeckEditor`, `AdventurePlayer`, `DuelScene`) and in the Adventure data files (`enemies.json`).
