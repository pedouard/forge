# Card catalog

A clean, read-only model of every card, its printings and its legality, built in memory from the data Forge already
loads, plus data attached to cards from outside (Scryfall ids and tags) and card *embeddings*. It sits **next to** the
existing card database (`CardDb`) instead of replacing it, so existing code keeps working and upstream syncs stay
easy. New features use the catalog; old code can move over later, one caller at a time.

Terms in *italics* are explained in the [glossary](#glossary) at the end.

Contents: [Status](#status) · [Why](#why) · [Architecture](#architecture) · [The model](#the-model) ·
[Queries and legality](#queries-and-legality) · [Attributes and Scryfall data](#attributes-and-scryfall-data) ·
[Embeddings](#embeddings) · [Tools](#tools) · [Maintenance](#maintenance) · [Testing](#testing) ·
[History and next steps](#history-and-next-steps) · [Decisions](#decisions) · [Glossary](#glossary)

## Status

As of 2026-12-05, branch `feat/catalog` (pushed to the fork, not merged into `custom`, not deployed).

- 33,960 cards, 98,595 printings, 689 sets.
- Legality: Standard 5,459 cards, Pioneer 15,375, Modern 23,005, Legacy 32,468, Vintage 32,538, Pauper 11,172.
- Scryfall: 33,689 cards (99.2%) have an oracle id; the 2,126 Scryfall names without a match are cards Forge doesn't
  have (mostly Un-sets).
- Tags: all 3,684 Scryfall Tagger function tags except `cycle-*`; 3,561 have cards, 548,782 card-tag pairs on
  33,863 Scryfall cards (538,086 land on Forge cards). The 2,474 tags on 5+ cards have 64-number vectors
  (`tag-vectors.csv`, built in about 2 s).
- Uses: the Adventure deck editor's "Format" chip (checked in game), the web explorer, the CSV export.

## Why

Forge's card data is built for what Forge has always done: load card *scripts*, pick a *printing* to show, check a
deck against a *format*. It gets awkward for anything where the card itself is the unit:

- **No stable card identity.** Cards are found by name, as case-insensitive strings, and names are slippery: split
  cards ("Fire // Ice"), the faces of double-faced cards, flavor names, Alchemy "A-" cards. Forge stores no
  *oracle id*, so data from other sites has to be matched by name every time.
- **No place to attach data to a card.** Tags, ratings or embeddings each need their own side map keyed by name.
- **`PaperCard` does three jobs.** It is the printing, the item you own (foil and flags are part of its identity),
  and the type every filter takes. That is why Adventure needed its own "merge printings" helper.
- **Legality is never stored.** "Is this card legal in Modern" is recomputed by a *predicate* on every call, scanning
  every printing of the card.

## Architecture

### Big picture

```
                 Scryfall (bulk file + tag searches)                         Forge's own data
                              |                                       res/cardsfolder, res/editions
                 bench scryfall-import  (maintenance)                              |
                              v                                                    v
      res/catalog/oracle-ids.csv, tags.csv  --bench catalog-embed-->  tag-vectors.csv      CardDb, CardEdition
                              |                                                    |            (forge-core)
                              +-------------------+   +----------------------------+
                                                  v   v
                          StaticData.catalog():  CatalogBuilder.build  ->  Catalog (cards, printings, sets, names)
                                                 CatalogData.load      ->  + attributes (oracle ids, tags) + tag vectors
                                                                    |
                         derived on first use (memoized per catalog build):
                           legal:<format> bitsets  (forge-game CatalogFormats)
                           embedding:heuristic     (HeuristicEmbedding, uses the tag vectors)
                                                                    |
            +------------------------+--------------------+--------+-----------------+
            v                        v                    v                          v
   Adventure deck editor      web explorer          CSV export                 CatalogTest
   "Format" chip              bench catalog-serve   bench catalog-export       (consistency checks)
   (forge-gui-mobile)         (forge-gui-desktop)   (forge-gui-desktop)        (forge-gui-desktop)
```

Two loops: the **game loop** (left to right at every start: build the catalog from the loaded cards, read the files
in `res/catalog`) needs no network; the **maintenance loop** (top: refresh the files from Scryfall, rebuild the tag
vectors) runs by hand now and then, see [Maintenance](#maintenance).

### Modules and classes

| Class | Module | Role |
|---|---|---|
| `forge.catalog.Catalog` | forge-core | The catalog: cards, printings, sets, name index, `PaperCard` bridge, `derived`/`bitset` memo, `attributes()`, `query()` |
| `CatalogCard`, `Printing`, `CatalogSet` | forge-core | The model, immutable, with *dense ids* |
| `CatalogBuilder` | forge-core | Builds a `Catalog` from `CardDb` and the editions |
| `CardQuery` | forge-core | Bitset queries: `and`, `tagged`, `identityWithin`, `manaValue`, `printedIn`... |
| `CardAttributes` | forge-core | Data attached to cards by id: text, tags, numbers, vectors (`Vectors` with `nearest`) |
| `CatalogData` | forge-core | Reads `res/catalog` (oracle ids, Scryfall ids, tags, tag vectors) into the attributes |
| `TagEmbedding` | forge-core | Tag vectors: built from tag co-occurrence (maintenance), loaded from `tag-vectors.csv`, card tag vectors |
| `HeuristicEmbedding` | forge-core | Card vectors from card features plus the tag vectors; similarity and explanations |
| `StaticData.catalog()` | forge-core | The hook: builds the catalog on first use, rebuilds it when the printings change, loads the data |
| `CardDb.getPrintingCount()` | forge-core | Lets `StaticData` notice that cards were added |
| `forge.game.CatalogFormats` | forge-game | Legality bitsets per format (formats live in forge-game) |
| `EventFormatFilter`, `ChipFilter` | forge-gui-mobile | The Adventure deck editor's format filter, as a Lamplight chip |
| `forge.bench.CatalogTools` | forge-gui-desktop | `bench scryfall-import`, `catalog-embed`, `catalog-export` |
| `forge.bench.CatalogServer` | forge-gui-desktop | `bench catalog-serve`: the explorer's JSON API and page server |
| `CatalogTest` | forge-gui-desktop (tests) | Consistency and quality checks on the real data |

Core holds everything that is about cards; modules above it add what needs their own concepts (formats in
forge-game, UI in the GUI modules, tools and network in desktop). Core needs no network and no new library.

### Data files (`forge-gui/res/catalog`)

| File | Format | Made by | Read by |
|---|---|---|---|
| `oracle-ids.csv` | `oracle_id,name,scryfall_id`, one line per Scryfall card | `bench scryfall-import` | `CatalogData` (matched to Forge cards by name) |
| `tags.csv` (or `.gz`) | `oracle_id,tags`: one line per card, tags separated by spaces | `bench scryfall-import` | `CatalogData` |
| `tag-vectors.csv` | `tag,vector`: one line per tag, the vector's numbers separated by spaces | `bench catalog-embed` | `CatalogData` → `TagEmbedding` |
| `explorer/index.html` | the web explorer's page | by hand | `CatalogServer` (from disk, every request) |
| `README.md` | how to regenerate, Scryfall credit | by hand | people |

The game reads these at catalog build; a missing file just means no such data (no tags, no tag vectors), never an
error. `tags.partial.txt` exists only while a tag import runs (it is how a stopped run resumes).

### Derived data

Values computed from the catalog on first use and kept until the catalog is rebuilt (`Catalog.derived(key, builder)`).

| Key | Owner | What | Cost |
|---|---|---|---|
| `legal:<format name>` | `CatalogFormats` | bitset of the cards legal in the format | one format check per card, once |
| `embedding:tags` | `CatalogData` / `TagEmbedding` | the tag vectors read from `tag-vectors.csv` | file read |
| `embedding:heuristic` | `HeuristicEmbedding` | a vector per card, stored in `attributes().vectors(...)` | one pass over the cards (rules-text patterns) |

### Build and lifecycle

1. `StaticData.catalog()` is called (the first caller pays). With lazy script loading on (`LOAD_CARD_SCRIPTS_LAZILY`,
   off by default) it first loads every card (`ensureAllCardsLoaded`).
2. `CatalogBuilder.build(CardDb, editions, version)`: sets sorted by date; every card's rules (with the player's print
   exclusions lifted) sorted by name get dense ids; their printings from `CardDb`; the name index (own name,
   normalized name, faces, flavor names, display names of variants and printings).
3. `CatalogData.load(catalog, res/catalog)`: oracle ids and Scryfall ids by name match, tags by oracle id, tag vectors.
   Counts and unmatched names go to the log ("Catalog: 33689 oracle ids, ...").
4. Later calls return the same catalog until `CardDb.getPrintingCount()` changes (custom cards reloaded, lazy loading
   completed); then a new catalog with a higher version is built, and with it new derived data.
5. **Views stay outside**: the player's hidden cards and print exclusions, and the preferred art, are choices about
   how to *show* the data. They stay in `CardDb`, so changing them doesn't rebuild the catalog.

The data folder defaults to `res/catalog` next to the editions folder (`StaticData.setCatalogDataFolder` changes it).

## The model

Everything is immutable and built once.

| Type | One per | Holds |
|---|---|---|
| `CatalogCard` | card name (one set of rules) | a dense id, the name, the `CardRules`, its faces, and basics computed once: colors, color identity, mana value, types, its printings, a *representative printing* |
| `Printing` | printing | a dense id, its card, set, collector number, art index, rarity, artist, *functional variant*, display name, and the `PaperCard` it came from (unfoiled, no flags) |
| `CatalogSet` | set (edition) | the `CardEdition`, code, name, type, release date, its printings |
| `Catalog` | the whole thing | the lists above, the indexes below, the attributes, the derived data |

**Indexes**, built once:

- name → cards: case and accent insensitive; primary names, face names, flavor names and "A-" names, so name matching
  is solved in one place. Names that belong to several cards ("Fire" is a face of "Fire // Ice" and of
  "Start // Fire") list them all (`findCards`; `findCard` prefers the card whose own name it is).
- card → printings, set → printings.
- `PaperCard` → printing and card, ignoring foil and flags (`getPrinting(PaperCard)`, `getCard(PaperCard)`): the
  bridge from existing code; anything holding a `PaperCard` can ask the catalog about it.

## Queries and legality

Each condition is a *bitset* over card ids; conditions combine with AND:

    catalog.query()
        .and(CatalogFormats.legal(catalog, pauper))
        .tagged("removal")
        .identityWithin("UB")
        .manaValue(0, 2)
        .cards();

Other conditions: `andNot`, `where(predicate)`, `colorsWithin`, `type`, `printedIn`, `printedAt`. Results: `count()`,
`bits()`, `cards()`, `printings()`.

**Legality** (`forge.game.CatalogFormats`): one bitset per format, computed by running the existing format check
(`GameFormat.getFilterRules()`) on each card's representative printing. It means exactly what the deck legality check
means, because it *is* that check, run once. `legal(format)` gives the bitset, `isLegal(format, paperCard)` one card,
`predicate(format)` a drop-in `Predicate<PaperCard>` for existing filters. Formats without a name get a key from their
content. "Obtainable on this Adventure plane" would fit the same pattern (planes live in forge-gui-mobile); not built.

## Attributes and Scryfall data

**Attributes** (`catalog.attributes()`, `CardAttributes`) hold data attached to cards by id, under a name:

- text (`setText`/`getText`): `oracle_id`, `scryfall_id`;
- tags (a set of words per card) with a reverse index tag → bitset, so "tagged removal" is a query condition;
- numbers (a rating, a statistic; none yet);
- vectors: one flat `float[]` per attribute with `nearest(card, k, among)` by *cosine similarity*; at ~34,000 cards a
  scan takes milliseconds.

**Scryfall import** (`bench scryfall-import`, normally through `tools/dev/catalog-refresh.ps1`):

- downloads Scryfall's `oracle_cards` bulk file (one entry per card, gzipped *JSON lines*; the older JSON array form is
  read too) and writes each card's oracle id and the id of the printing Scryfall shows for it; tokens, emblems and art
  cards are skipped;
- fetches tags through Scryfall's search (`otag:<tag>`, every result page). `--tags all` takes every function tag
  on Scryfall's list (https://scryfall.com/docs/tagger-tags) except the `cycle-*` ones, which only group the cards
  of a cycle; without it, the short list in `CatalogTools.TAGS`. Each finished tag is appended to `tags.partial.txt`,
  so a stopped run resumes (`--skip-oracle yes` skips the bulk download);
- follows Scryfall's API rules: a descriptive User-Agent, at most one request per 600 ms, waiting as long as a 429
  answer's `Retry-After` says. Scryfall's search answers 429 well before its documented 10 requests a second.

**Loading** matches Scryfall names through the catalog's name index (full name, then the front face of "A // B"
names) and logs the unmatched ones; tags are then joined by oracle id.

## Embeddings

An *embedding* gives each card (or tag) a list of numbers so that similar things get similar lists; "cards like this
one" is then a *nearest neighbor* search. Both embeddings here are built by simple, explainable rules, without training.

### Tag embedding (`TagEmbedding`)

Thousands of Scryfall tags are too many to use one by one (a card vector with a slot per tag would be thousands of
numbers, almost all zero), and many tags overlap ("removal", "creature-removal", "removal-destroy"). The tag
embedding compresses them, using the cards to tell which tags go together:

1. **Tag similarity from cards.** For tags *a* and *b*: `cards with both / sqrt(cards with a × cards with b)`, the
   cosine of their card sets: 1 when the tags are always on the same cards, 0 when never. Tags on fewer than 5 cards
   are left out (too little evidence).
2. **Compression.** That tags × tags similarity matrix is reduced to its 64 strongest directions (a truncated
   *eigendecomposition*, computed by *subspace iteration* and a small Jacobi solve; plain Java). Each tag gets 64
   numbers whose dot products approximate the similarity of step 1, so tags used on the same kind of cards end up
   close even when they never share a card exactly.
3. **Card tag vector.** A card's tag vector is the average of its tags' vectors, rare tags weighted up (*IDF*: a
   tag on few cards says more than "removal"), scaled to unit length.

Built by `bench catalog-embed` (seconds) into `tag-vectors.csv`, deterministic for a given seed. The explorer shows the
nearest tags of the last picked tag ("Related to ..."), and `TagEmbedding.nearest(tag, k)` gives them in code.

### Card embedding (`HeuristicEmbedding`)

One vector per card, in weighted blocks of what can be read off the card:

| Block | Dimensions | Weight |
|---|---|---|
| colors | W, U, B, R, G, colorless, multicolor | 0.55 |
| mana value | buckets 0–7+ (neighbours 0.4), a linear scale; empty for lands | 0.5 |
| types | creature, instant, ..., legendary, equipment, aura, vehicle, saga, basic | 0.8 |
| keywords | flying, trample, ..., kicker, flashback, cycling, equip (from the card script) | 0.6 |
| stats | power, toughness, stats per mana, variable P/T | 0.35 |
| effects | 60 rules-text patterns: destroy creature, counter spell, draw cards, mana, token, bounce, enter trigger... | 1.0 |
| tags | the card's tag vector (64), or without `tag-vectors.csv` one slot per common tag (top 400 with 20+ cards) | 0.8 |

That is 125 named dimensions plus the tag block. Each block is scaled to unit length before its weight, so the big
effects block can't drown the small color block. Similarity is the cosine of two vectors (`Vectors.nearest`,
`similarity`). `explain(a, b, n)` lists the named features two cards share most, then up to three tags both carry
(rarest first), since the tag vector's axes have no names.

Limits: the patterns read English rules text, so odd templating is missed; cards with identical vectors (plain
counterspells) tie and come out in name order. A trained embedding (from decklists or game logs) can sit next to it
in the same `Vectors` store.

## Tools

All run the desktop jar (`bench <command>`) from a folder under `test-data` made by `Initialize-CatalogRunDir` in
`tools/dev/env.ps1`: a copy of the jar (rebuilding stays possible), a test profile (`test-data\Forge-catalog`, never the
real `%APPDATA%\Forge`) and a link `res` to the checkout's `forge-gui\res`.

| Command | Script | What |
|---|---|---|
| `bench catalog-serve [--port N] [--web DIR]` | `tools/dev/catalog-explorer.ps1` (port 8766; workspace launch config "catalog-explorer") | The web explorer |
| `bench scryfall-import [--tags all\|a,b] [--skip-tags yes] [--skip-oracle yes]` | `tools/dev/catalog-refresh.ps1` | Oracle ids, Scryfall ids, tags |
| `bench catalog-embed [--dim 64] [--min-cards 5]` | `tools/dev/catalog-refresh.ps1` | Tag vectors |
| `bench catalog-export --out DIR` | by hand | `cards.csv`, `printings.csv`, `sets.csv`, `legality.csv`, `tags.csv` for any *CSV* tool |

**Web explorer** (http://localhost:8766/): a JSON API over the live catalog (`/api/meta`, `/api/search`,
`/api/card/{id}`, `/api/tags/near`, `/img/card/{id}`, `/img/{printing}`) and one page read from disk on each request
(edit, reload):

- search names and rules text (all words must match; name matches first); filters for format, colors (identity or
  card colors within), type, mana value, set, rarity and tags (all must match; a search box reaches every tag, related
  tags are suggested); queries take a few milliseconds;
- facets of the result: mana curve, colors, top tags (click to filter);
- card detail: faces and rules text, legal formats, tags, printings (click to switch picture), similar cards
  (optionally only those legal in the chosen format) with what they share, and "what the embedding sees";
- the URL keeps the query and the open card; `/` focuses search, arrow keys step through results, Esc closes;
- pictures: any printing in the local Forge image cache, else Scryfall's image server (`cards.scryfall.io`, by the
  stored Scryfall id; not rate-limited, unlike the API).

**CSV export**, e.g. with DuckDB:

    SELECT c.name FROM 'cards.csv' c
      JOIN 'legality.csv' l USING (card_id)
      JOIN 'tags.csv' t USING (card_id)
     WHERE l.format = 'Pauper' AND t.tag = 'removal';

## Maintenance

The catalog itself needs no upkeep: it is rebuilt from Forge's cards at every start, so new cards from an upstream sync
appear automatically. What ages is the **Scryfall data** in `res/catalog`: new cards get no oracle id or tags until the
next refresh, and the community keeps editing tags.

**When to refresh**

- after an upstream sync that brings a new set (the explorer's unmatched count and untagged new cards show it);
- or monthly, for tag edits;
- or when a check below fails.

**How** (one command; nothing is committed by it):

    tools\dev\catalog-refresh.ps1              # build the desktop jar first (docs/custom/building.md)
    tools\dev\catalog-refresh.ps1 -Resume      # after a stop: continues the tag import where it was
    tools\dev\catalog-refresh.ps1 -SkipTags    # quick: oracle ids only (one request), tag vectors rebuilt

It runs, from `test-data\catalog-refresh`, logging to `refresh-<date>.log` there:

1. the oracle ids and Scryfall ids (one request and a ~25 MB download);
2. every Tagger function tag (`--tags all`; about an hour at Scryfall's pace, resumable);
3. the tag vectors (`bench catalog-embed`, seconds);
4. the size policy: a data file over 25 MB is gzipped (the loader reads `.gz`);
5. `CatalogTest` on the new data;
6. a summary: `git diff --stat` of `res/catalog`.

**Checks before committing**

- `CatalogTest` passes. It fails when fewer than 95% of the cards get an oracle id, when tag loading breaks, or when
  the embeddings stop finding the obvious neighbours (Bolt → burn, Llanowar Elves → mana creatures, Counterspell,
  Wrath of God; `counterspell` → counter tags).
- The log's unmatched-names line: a jump in the count means a matching problem (e.g. a new name format), not just new
  Un-cards.
- The tag count and card-tag pairs are in the same range as before (a big drop means searches failed silently).
- A look at the explorer (`tools\dev\catalog-explorer.ps1`): a few cards' tags and similar cards.

**Commit**: `forge-gui/res/catalog` alone, as "Catalog data refresh YYYY-MM-DD", separate from code changes, so a bad
refresh is reverted with one `git revert` without touching code.

**When the import breaks**: Scryfall's API changes now and then. Seen so far: the bulk entry moved from
`download_uri` (JSON array) to `jsonl_download_uri` (gzipped JSON lines), and searches got rate limits stricter than
documented. The import prints Scryfall's answer when it can't find what it expects; fix `CatalogTools`, rebuild, rerun
with `-Resume`. The game is never affected: it only reads the committed files.

**Code changes** that touch the data need the same care: changing the tags file format means the loader reads both
formats until the data is regenerated; changing the embedding means rerunning `catalog-embed` and the tests.

## Testing

`CatalogTest` (forge-gui-desktop, runs with the normal suite on the real card data):

- every printing in `CardDb` maps to exactly one printing and card of the catalog;
- names, faces, flavor names and accents resolve;
- the legality bitsets equal `getFilterRules()` for Standard, Pioneer, Modern, Legacy, Vintage and Pauper;
- queries combine conditions; attributes hold tags, numbers and vectors;
- Scryfall name matching and CSV parsing; the shipped Scryfall data loads (Lightning Bolt's oracle id, 95%+ coverage,
  Counterspell tagged "counterspell");
- the tag embedding keeps tag similarity (removal / creature-removal), saves and loads, and with the full tag set puts
  counter tags near `counterspell`;
- the card embedding finds cards that play alike (the four neighbour checks above);
- the catalog isn't rebuilt when nothing changed.

## History and next steps

Built on 2026-12-05 in phases agreed with the user:

1. Catalog core: model, builder, indexes, `PaperCard` bridge, tests.
2. Derived indexes and queries: memoized bitsets, legality per format, `CardQuery`.
3. Attribute store and Scryfall data: oracle ids, tags.
4. First uses: Adventure format chip, CSV export.
5. Then, at the user's request: the web explorer, the heuristic card embedding, all Tagger tags, the tag embedding,
   the maintenance script.

Later, once these have proved useful:

- a trained embedding (from decklists or game logs) next to the heuristic one;
- card features for a machine-learning AI;
- tokens and variant cards (planes, schemes, vanguards) in the catalog;
- moving older code to the catalog where it makes things simpler;
- proposing the catalog upstream: a new package plus one hook, with tests (one goal per pull request: the core first).

## Decisions

- The catalog lives in forge-core and adds no libraries.
- Common cards first; tokens and variant cards later.
- Hidden cards, print exclusions and preferred art stay in `CardDb` as views.
- No database inside the game; CSV export for tools.
- Data files stay CSV, gzipped if they get big (the JDK reads gzip). Parquet would be smaller and typed, but writing it
  from Java needs parquet-java and its Hadoop dependencies; tools can convert the CSV export instead (DuckDB:
  `COPY (SELECT * FROM 'cards.csv') TO 'cards.parquet'`).
- Expensive derived data that doesn't depend on the player (tag vectors) is computed by maintenance and committed;
  cheap derived data (legality, card vectors) is computed at runtime.
- Scryfall data: approved by the user (2026-12-05). Scryfall allows free use of its data with credit; it must not be
  sold or put behind a paywall.

## Glossary

**Attribute store**: the part of the catalog that holds extra data per card (text, tags, numbers, vectors), filled
from files rather than from card scripts.

**Bitset**: a row of bits, one per card id; bit 7 set means "card 7 is in". Checking a card is one memory read, and
combining two conditions is a bitwise AND over the rows, which takes microseconds for 34,000 cards.

**Card (as opposed to printing)**: the game object defined by its rules. "Lightning Bolt" is one card, whatever set
it was printed in.

**`CardDb`**: Forge's existing card database in forge-core: rules by name, printings by name, art preferences.

**`CardRules`**: Forge's parsed card script: name, cost, types, abilities as text. One per card.

**Card script**: a text file in `res/cardsfolder` describing a card's rules in Forge's own format.

**Co-occurrence**: two tags being on the same card. Counting it over all cards says which tags go together.

**Consistency test**: a test that checks two ways of computing something give the same answer, here the catalog and
the existing code.

**Cosine similarity**: how alike two vectors are by direction, from 1 (same direction) down; it ignores length, so a
card with many features isn't "more similar" to everything.

**CSV**: comma-separated values, plain text tables that spreadsheets and database tools read directly.

**Dense id**: numbers 0, 1, 2... with no gaps, one per card. They make arrays and bitsets possible, and machine
learning libraries expect them.

**Derived data**: values computed from the catalog (legality bitsets, embeddings) and kept until it is rebuilt.

**DuckDB**: a small database program that can run SQL queries directly on CSV files, with nothing to install
besides one executable.

**Eigendecomposition (truncated)**: rewriting a similarity matrix as a sum of independent directions, strongest first,
and keeping only the strongest few. The kept directions give each item a short vector that preserves most of the
similarities.

**Embedding**: a list of numbers (a vector) that represents a card or a tag, computed so that similar ones get
similar vectors. Used for "cards like this one" and as input to machine learning.

**Face**: one side or half of a card. Split, adventure, double-faced and meld cards have several faces with their own
names.

**Flavor name**: an alternative name some printings carry (Secret Lair crossovers, Godzilla cards) for the same card.

**Format**: a set of deckbuilding rules: which sets are allowed, banned and restricted cards, deck size.

**Functional variant**: printings of one card that play differently (Unfinity attractions, some flavor-name
printings). Forge keeps them apart.

**IDF (inverse document frequency)**: a weight `log(cards / cards with the tag)`: high for rare tags, low for common
ones, so "force-draw" counts more than "removal" in a card's tag vector.

**Index**: a lookup structure built ahead of time so a question is answered without scanning everything.

**JSON lines**: one JSON object per line of a file, readable one line at a time.

**Junction**: a Windows folder link; the tool folders under `test-data` link `res` to the checkout's.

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

**Rate limit**: the most requests a server accepts in a time window; over it, it answers 429 "too many requests".

**Representative printing**: the one printing `CardDb` uses to stand for a card when any printing will do.

**Scryfall**: a Magic card search site with a public API and free bulk data files; the source of oracle ids, Scryfall
ids and community tags ("Tagger" tags).

**Subspace iteration**: finding the strongest directions of a big matrix by multiplying a few random vectors by it
over and over, keeping them independent; they settle on the strongest directions.

**Tag (Tagger)**: a community label on a card's function ("removal", "force-draw", "ramp"), from Scryfall's Tagger
project; thousands exist.

**View**: a way of looking at the data that depends on the player's settings (hidden cards, preferred art), as
opposed to the data itself.
