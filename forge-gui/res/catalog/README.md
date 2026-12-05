# Card catalog data

Data the card catalog attaches to cards (see `docs/custom/catalog.md`). Regenerate with the desktop jar, from the
`forge-gui` folder:

    java -jar forge-gui-desktop-...-jar-with-dependencies.jar bench scryfall-import --out res/catalog

- `oracle-ids.csv` (`oracle_id,name`): Scryfall's permanent id for each card.
- `tags.csv` (`oracle_id,tag`): Scryfall Tagger community tags ("removal", "ramp"...), for the tags listed in
  `forge.bench.CatalogTools.TAGS`.

Card data from [Scryfall](https://scryfall.com), used under its terms: free to use, not to be sold or paywalled.
Tags are community data from Scryfall's Tagger project.
