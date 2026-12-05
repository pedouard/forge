# Card catalog data

Data the card catalog attaches to cards (see `docs/custom/catalog.md`). Regenerate with the desktop jar, from the
`forge-gui` folder:

    java -jar forge-gui-desktop-...-jar-with-dependencies.jar bench scryfall-import --out res/catalog

Add `--skip-tags yes` to refresh only the oracle ids (one request; the tag searches take ~15 minutes because Scryfall
rate-limits them).

- `oracle-ids.csv` (`oracle_id,name,scryfall_id`): Scryfall's permanent id for each card, and the id of the printing
  Scryfall shows for it (the web explorer loads that picture when the local image cache has none).
- `tags.csv` (`oracle_id,tag`): Scryfall Tagger community tags ("removal", "ramp"...), for the tags listed in
  `forge.bench.CatalogTools.TAGS`.

Card data from [Scryfall](https://scryfall.com), used under its terms: free to use, not to be sold or paywalled.
Tags are community data from Scryfall's Tagger project.

`explorer/` is the page of the web explorer (`tools/dev/catalog-explorer.ps1`).
