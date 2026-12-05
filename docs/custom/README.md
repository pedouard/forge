# Custom Forge Adventure: what this fork changes

This branch (`custom`) is upstream Forge plus a set of changes aimed at Adventure mode on desktop:
fairer and harder duels, a reworked duel and Adventure UI, deck strength ratings, world progression,
and tooling for AI vs AI games. Code changes are marked with `//custom:` comments where they touch upstream files.

- [building.md](building.md): build, run the dev build, and the dev tools in `tools/dev`
- [architecture.md](architecture.md): how Forge is structured and where our changes live
- [bench.md](bench.md): AI vs AI games and deck ratings
- [catalog.md](catalog.md): the card catalog: architecture (cards, printings, legality, Scryfall tags, embeddings), tools, maintenance

## Features

### Duels
- Table layout for two-player landscape duels: fanned hands (both players), art tiles for permanents, rows that
  shrink instead of scrolling, the stack as overlapping cards, prompt and menus in a left column.
- Phase bar between the battlefields: a shape per step; the turn player's portrait and colour.
- Duel effects layer (damage numbers, card trails, spells shown while cast), `UI_DUEL_EFFECTS` preference.
- Duel log: short lines grouped by turn, routine lines collapsed; a short summary at match end.
- Readable auto-pass: it pauses on opponent plays and combat. Auto-resolve applies to your spells and abilities, not your triggers.
- Auto mana payment keeps the colours of spells still castable this turn (upstream PR version).
- Fair duels: player items and blessings don't change the match.

### Opponents
- Enemies play the Hard AI profile; arena opponents play Hardest; bosses, their minions and the Power 9 vault
  guardians play the new **Boss** profile (Hardest plus a deeper Monte Carlo search).
- Flat Monte Carlo options: how much hidden information rollouts may use (`FLAT_MC_FULL_INFO`), opt-in
  opponent-reply and block-plan search.
- Deck progression: tougher enemies (arena, challenge, enemies you have beaten repeatedly) switch to AI-tested decks
  in their colours; 18 enemies have themed decks (`res/adventure/common/decks/themed`).
- Arena champions and a reworked arena reward table.

### Elo ratings
- Every enemy deck has an Elo (`res/adventure/common/decks/elo.json`), shown above enemies on the map; your deck has one too.
- Rewards scale up with the opponent deck's Elo.
- Caveat: the ratings in `elo.json` were measured with Monte Carlo off, while enemies play with it on. Re-rating with
  the `bench` runner is planned.

### Adventure
- Ringed world progression and nine Power 9 vaults with guardians.
- Format events in towns: Pauper, Pioneer, Modern, Legacy, Vintage.
- Card printings merged into one canonical printing per name; 4-copy cap with auto-sell of extras; auto-sell by card name.
- Card Duplicator replaces the Spell Smith; split shop buy button; reward Take all / Sell all.
- Deck editor: add copies by name, owned/sideboard/available counts; Lamplight landscape layout; 40 deck slots.
- No gold loss on defeat; boss losses no longer crack items; fixed 20 starting life; faster walking; old editions banned.
- Fair item effects (stealth, walk heal, sell bonus, gold per win, shop reroll, scouting, challenge) and 13 new items.
- Story quest stages complete when their flag was already set.

### Look
- Lamplight theme: tokens in `tools/ui-theme/*.json`, regenerated skin and HUD frames, neutral grey panels with gold accents.
- Sharp TrueType fonts (Alegreya Sans / Alegreya SC, OFL) rendered at screen resolution.
- Reworked start menu, action bar with icons, inventory, shop, rewards, quest log, dialogs.

### Tooling
- Desktop command-line modes: `bench` (AI vs AI runner, see [bench.md](bench.md)), plus the older `simbatch`, `aiab`,
  `themeopt` / `simserve`, which `bench` is meant to replace.
- Dev aids in the mobile-dev build: `FORGE_AUTOSHOT_DIR` screenshots and a command file, `FORGE_DEV_WINDOW`,
  console commands `duel`, `loot`, `shop`, `arena`, `gamestate FILE`.
