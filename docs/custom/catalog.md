# Card catalog: plan

A clean, read-only model of every card, its printings and its legality, built in memory from the data Forge already
loads. It sits **next to** the existing card database (`CardDb`) instead of replacing it, so existing code keeps
working and upstream syncs stay easy. New features use the catalog; old code can move over later, one caller at a time.

Terms in *italics* are explained in the [glossary](#glossary) at the end.

## Status (2026-12-05)

Phases 1–4 are built (branch `feat/catalog`), plus a web explorer and a heuristic embedding; phase 5 is for later.

- 33,960 cards, 98,595 printings, 689 sets, built in memory from `CardDb` after the cards load;
  `CatalogTest` checks it against `CardDb` and the format checks.
- Legality: Standard 5,459 cards, Pioneer 15,375, Modern 23,005, Legacy 32,468, Vintage 32,538, Pauper 11,172.
- Scryfall data in `res/catalog`: 33,689 cards (99.2%) have an oracle id (the 2,126 Scryfall names without a match are
  cards Forge doesn't have, mostly Un-sets); 32 tags on 55,513 card-tag pairs.
- Adventure deck editor: the "Format" chip filters the list (checked in game: Pauper leaves 26 of 60 cards in a
  Vintage deck).

## Why

Forge's card data is built for what Forge has always done: load card *scripts*, pick a *printing* to show, check a
deck against a *format*. It gets awkward for anything where the card itself is the unit:

- **No stable card identity.** Cards are found by name, as case-insensitive strings, and names are slippery: split
  cards ("Fire // Ice"), the faces of double-faced cards, flavor names, Alchemy "A-" cards. Forge stores no
  *oracle id*, so data from other sites has to be matched by name every time.
- **No place to attach data to a card.** Tags, ratings or *embeddings* each need their own side map keyed by name.
- **`PaperCard` does three jobs.** It is the printing, the item you own (foil and flags are part of its identity),
  and the type every filter takes. That is why Adventure needed its own "merge printings" helper.
- **Legality is never stored.** "Is this card legal in Modern" is recomputed by a *predicate* on every call, scanning
  every printing of the card.

## Design

### Where it lives

A new package `forge.catalog` in **forge-core**, the module every other module depends on. Core is plain Java with no
UI libraries, so the desktop game, the mobile/Adventure game, the AI and our tools can all use it. No new libraries.

Existing code changes by one method: `StaticData.catalog()`.

### The model

Everything is immutable and built once.

| Type | One per | Holds |
|---|---|---|
| `CatalogCard` | card name (one set of rules) | a *dense id*, the name, the `CardRules`, its faces, and basics computed once: colors, color identity, mana value, types |
| `Printing` | printing | a dense id, its card, set code, collector number, art index, rarity, artist, *functional variant*, and the `PaperCard` it came from |
| `CatalogSet` | set (edition) | code, name, type (core, expansion, promo...), release date, its printings |
| `Catalog` | the whole thing | the arrays above and the indexes below |

**Indexes**, built once:

- name → card. It knows primary names, face names, flavor names and "A-" names, so name matching is solved in one
  place. Names that belong to several cards ("Fire" is a face of "Fire // Ice" and of "Start // Fire") list them all.
- card → its printings, set → its printings.
- `PaperCard` → printing and card, ignoring foil and flags. This is the bridge from existing code: anything that holds
  a `PaperCard` can ask the catalog about it.

### Lifecycle

- `StaticData.catalog()` builds the catalog the first time it is asked for.
- It needs every card loaded. When lazy script loading is on (`LOAD_CARD_SCRIPTS_LAZILY`, off by default) it calls
  `ensureAllCardsLoaded` first.
- It carries a version number. It is rebuilt when the set of cards changes (custom cards reloaded, lazy loading
  completed). Code that keeps derived data checks the version.
- **Views stay outside**: the player's hidden cards and print exclusions, and the preferred art, are choices about
  how to *show* the data. They stay in `CardDb`, so changing them doesn't rebuild the catalog.

## Phases

### 1. Catalog core

- The builder: reads `CardDb` (every card's rules and printings, with player exclusions lifted) and the editions.
- The model and indexes above, and the `PaperCard` bridge.
- Common cards first. Tokens and variant cards (planes, schemes, vanguards) later.
- **Tests** (run with the existing test suite, on the real card data):
  - every `PaperCard` in `CardDb` maps to exactly one printing and one card;
  - every primary name, face name and flavor name resolves;
  - card and printing counts match `CardDb`.

### 2. Derived indexes and queries

- **Generic *memoized* indexes.** `catalog.derived(key, builder)` builds any value (a *bitset*, a *column*, a map) the
  first time it is asked for and keeps it until the catalog is rebuilt; `catalog.bitset(key, builder)` is the same
  for bitsets and hands out a copy. The module that owns a concept registers its index, so core doesn't need to know
  about formats or planes.
- **Legality**, in forge-game where formats live (`forge.game.CatalogFormats`): one bitset per format over card ids,
  computed by running the existing format check (`GameFormat.getFilterRules()`) on each card's representative
  printing. It means exactly what the deck legality check means, because it *is* that check, run once.
  - `CatalogFormats.legal(format)`: the bitset; `isLegal(format, paperCard)`: one card;
    `predicate(format)`: a drop-in `Predicate<PaperCard>` for existing filters.
- **Printed in set, printed at rarity**: bitsets built from the printings.
- **Queries**: each condition is a bitset, combined with AND:

      catalog.query()
          .and(CatalogFormats.legal(catalog, pauper))
          .tagged("removal")
          .identityWithin("UB")
          .manaValue(0, 2)
          .cards();

  Other conditions: `andNot`, `where(predicate)`, `colorsWithin`, `type`, `printedIn`, `printedAt`. Results:
  `count()`, `bits()`, `cards()`, `printings()`.
- **Consistency test**: for Standard, Pioneer, Modern, Legacy, Vintage and Pauper, the legality bitset agrees with
  `getFilterRules()` on every card.
- Deferred: Adventure "obtainable on this plane" (planes live in forge-gui-mobile; it fits the same `derived` hook).

### 3. Attribute store and Scryfall data

- **Attributes**: data attached to cards by id, registered by name. Three kinds:
  - tags (a set of words per card), with a reverse index tag → bitset, so "tagged removal" is a query condition;
  - numbers (a rating, a statistic);
  - vectors (*embeddings*), stored as one flat array, with a *nearest-neighbor* helper. At ~32,000 cards a simple
    scan is instant.
  All three live in `catalog.attributes()` (`forge.catalog.CardAttributes`).
- **Scryfall import** (`bench scryfall-import --out res/catalog`, run from `forge-gui`; see
  `forge-gui/res/catalog/README.md`):
  - downloads Scryfall's `oracle_cards` bulk file (one entry per card) and stores each card's *oracle id* in
    `res/catalog/oracle-ids.csv`; tokens, emblems and art cards are skipped;
  - fetches a list of community tags ("removal", "ramp", "draw"...) through Scryfall's search (`otag:`), into
    `res/catalog/tags.csv`; the tags are listed in `forge.bench.CatalogTools.TAGS`;
  - follows Scryfall's API rules: a descriptive User-Agent, a pause between requests (well under 10 a second),
    credit to Scryfall.
- **Loading**: `StaticData.catalog()` reads those files after each build. Matching goes through the catalog's name
  index (full name, then the front face of "A // B" names); unmatched names are logged with a count. The oracle id is
  then a text attribute (`CatalogData.ORACLE_ID`), so later imports can match on it instead of names.

### 4. First uses

- **Format filter in the Adventure deck editor**: a dropdown with the event formats (Pauper, Pioneer, Modern, Legacy,
  Vintage) that keeps only the cards legal in the chosen one. It uses the legality bitsets, so it's instant and agrees
  with the deck checks.
  - `forge.itemmanager.filters.EventFormatFilter`, added by `AdventureCardManager.addDefaultFilters`. It sits in the
    Lamplight control row as a chip ("Format: Pauper"), next to Sort/Groups/Piles; filters that want to be chips
    implement the small `ChipFilter` interface.
- **Catalog export**: `bench catalog-export --out <folder>` writes `cards.csv`, `printings.csv`, `sets.csv`,
  `legality.csv` (one row per card and legal format) and `tags.csv`, for research with any *CSV*-reading tool
  (DuckDB, sqlite3, a spreadsheet). Example with DuckDB:

      SELECT c.name FROM 'cards.csv' c
        JOIN 'legality.csv' l USING (card_id)
        JOIN 'tags.csv' t USING (card_id)
       WHERE l.format = 'Pauper' AND t.tag = 'removal';

- **Web explorer**: `tools/dev/catalog-explorer.ps1` runs `bench catalog-serve` on http://localhost:8766/ (the
  workspace launch config "catalog-explorer" starts it too). A JSON API over the live catalog
  (`forge.bench.CatalogServer`: `/api/meta`, `/api/search`, `/api/card/{id}`, `/img/...`) and one page,
  `res/catalog/explorer/index.html`, read from disk on each request (edit and reload, no rebuild):
  - search names and rules text (all words must match; name matches first), filters for format, colors (identity or
    card colors within), type, mana value, set, rarity and tags (all must match); every query takes a few ms;
  - facets of the result: mana curve, colors, top tags (click to filter);
  - card detail: faces and rules text, legal formats, tags, printings (click to switch picture), similar cards
    (optionally only those legal in the chosen format) with the features they share, and "what the embedding sees";
  - the URL keeps the query and the open card, so a link reopens the same view; `/` focuses search, arrow keys step
    through the results in the detail view, Esc closes it;
  - pictures: any printing in the local Forge image cache, else Scryfall's image server via the card's Scryfall id
    (stored with the oracle ids; images there don't count against the API rate limit).

### 4b. Heuristic embedding

`forge.catalog.HeuristicEmbedding.of(catalog)`: one vector per card (157 dimensions with the 32 tags), built without training
from what can be read off the card, in weighted blocks:

| Block | Dimensions | Weight |
|---|---|---|
| colors | W, U, B, R, G, colorless, multicolor | 0.55 |
| mana value | buckets 0–7+ (neighbours 0.4), a linear scale; empty for lands | 0.5 |
| types | creature, instant, ..., legendary, equipment, aura, vehicle, saga, basic | 0.8 |
| keywords | flying, trample, ..., kicker, flashback, cycling, equip (from the card script) | 0.6 |
| stats | power, toughness, stats per mana, variable P/T | 0.35 |
| effects | ~60 rules-text patterns: destroy creature, counter spell, draw cards, mana, token, bounce, enter trigger... | 1.0 |
| tags | the Scryfall tags | 0.8 |

Each block is scaled to unit length before its weight, so the big effects block can't drown the small color block.
Similarity is the cosine of two vectors (`Vectors.nearest`, `similarity`); every dimension has a name, so
`explain(a, b, n)` lists what two cards share most. Tested in `CatalogTest`: the 10 nearest cards to Lightning Bolt
are red damage spells (Shock, Galvanic Blast, Searing Touch...), to Llanowar Elves mana creatures (Elvish Mystic,
Fyndhorn Elves...), to Counterspell counterspells, to Wrath of God sweepers (Day of Judgment, Doomskar...).

Limits: patterns read English rules text, so odd templating is missed; cards with identical vectors (many vanilla
counterspells) tie and come out in name order. A trained embedding can replace it behind the same `Vectors` store.

### 5. Later, once 1–4 have proved useful

- A trained embedding (from decklists or game logs) next to the heuristic one.
- Card features for a machine-learning AI.
- Moving older code to the catalog where it makes things simpler.
- Proposing the catalog upstream: it is a new package plus one hook, with tests, so it's a reviewable pull request.

## Decisions

- The catalog lives in forge-core and adds no libraries.
- Common cards first; tokens and variant cards later.
- Hidden cards, print exclusions and preferred art stay in `CardDb` as views.
- No database inside the game; CSV export for tools.
- Scryfall data: approved by the user (2026-12-05). Scryfall allows free use of its data with credit; it must not be
  sold or put behind a paywall.

## Glossary

**Attribute store**: the part of the catalog that holds extra data per card (tags, numbers, vectors), filled from
files rather than from card scripts.

**Bitset**: a row of bits, one per card id; bit 7 set means "card 7 is in". Checking a card is one memory read, and
combining two conditions is a bitwise AND over the rows, which takes microseconds for 32,000 cards.

**Card (as opposed to printing)**: the game object defined by its rules. "Lightning Bolt" is one card, whatever set
it was printed in.

**`CardDb`**: Forge's existing card database in forge-core: rules by name, printings by name, art preferences.

**`CardRules`**: Forge's parsed card script: name, cost, types, abilities as text. One per card.

**Card script**: a text file in `res/cardsfolder` describing a card's rules in Forge's own format.

**Column**: one value per card id, stored as an array (for example the mana value of every card). Reading a card's
value is an array access.

**Consistency test**: a test that checks two ways of computing something give the same answer, here the catalog and
the existing code.

**Cosine similarity**: how alike two vectors are by direction, from 1 (same direction) down; it ignores length, so a
card with many features isn't "more similar" to everything.

**CSV**: comma-separated values, plain text tables that spreadsheets and database tools read directly.

**Dense id**: numbers 0, 1, 2... with no gaps, one per card. They make arrays and bitsets possible, and machine
learning libraries expect them.

**DuckDB**: a small database program that can run SQL queries directly on CSV files, with nothing to install
besides one executable.

**Embedding**: a list of numbers (a vector) that represents a card, computed so that similar cards get similar
vectors. Used for "cards like this one" and as input to machine learning.

**Face**: one side or half of a card. Split, adventure, double-faced and meld cards have several faces with their own
names.

**Facade**: a simpler interface in front of existing code. The catalog is one, over `CardDb`.

**Flavor name**: an alternative name some printings carry (Secret Lair crossovers, Godzilla cards) for the same card.

**Format**: a set of deckbuilding rules: which sets are allowed, banned and restricted cards, deck size.

**Functional variant**: printings of one card that play differently (Unfinity attractions, some flavor-name
printings). Forge keeps them apart.

**Index**: a lookup structure built ahead of time so a question is answered without scanning everything.

**Invalidation**: throwing away derived data when what it was built from changes, so it gets rebuilt.

**Lazy loading**: loading card scripts only when a card is first needed. Optional in Forge, off by default.

**Legality by rules / by printing**: Forge has two format checks. *By rules* (`getFilterRules`): the card is legal if
any of its printings is in an allowed set; this is the real deckbuilding rule. *By printing* (`getFilterPrinted`):
only printings from allowed sets count; used to generate boosters and random decks.

**Memoized**: computed on first request and kept for the next ones.

**Nearest neighbor**: the items whose vectors are closest to a given vector, here the cards most similar to a card.

**Oracle id**: Scryfall's permanent id for a card (not a printing). Other sites and datasets use it too, so storing
it lets later imports match cards without guessing from names.

**`PaperCard`**: Forge's object for one printing, also used for an owned copy (with foil and flags).

**Plane (Adventure)**: an Adventure world (Shandalar, Innistrad...). Each plane allows or restricts sets.

**Predicate**: a yes/no function on an item, like "is this card legal in Modern". Forge's filters are predicates
evaluated card by card.

**Print exclusion**: the player's choice to hide some sets or printings; Forge then avoids those printings.

**Printing**: a card as printed in one set, with its art, collector number and rarity. Lightning Bolt has dozens.

**Representative printing**: the one printing `CardDb` uses to stand for a card when any printing will do.

**Scryfall**: a Magic card search site with a public API and free bulk data files; the main source of oracle ids and
community tags ("Tagger" tags).

**View**: a way of looking at the data that depends on the player's settings (hidden cards, preferred art), as
opposed to the data itself.
