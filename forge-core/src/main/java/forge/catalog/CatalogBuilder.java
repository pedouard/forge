package forge.catalog;

import forge.card.CardDb;
import forge.card.CardEdition;
import forge.card.CardRules;
import forge.card.ICardFace;
import forge.item.PaperCard;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Builds a {@link Catalog} from the card database and the editions. */
public final class CatalogBuilder {
    private CatalogBuilder() {
    }

    /**
     * Builds the catalog from every card of the database, including the cards the player hid: hiding is a view kept
     * in {@code CardDb}, not catalog data.
     */
    public static Catalog build(CardDb db, Iterable<CardEdition> editions, int version) {
        // sets, oldest first
        List<CardEdition> sortedEditions = new ArrayList<>();
        editions.forEach(sortedEditions::add);
        sortedEditions.sort(Comparator.comparing((CardEdition e) -> e.getDate() == null ? new Date(0) : e.getDate())
                .thenComparing(CardEdition::getCode));
        Map<String, CatalogSet> sets = new LinkedHashMap<>();
        for (CardEdition e : sortedEditions)
            sets.putIfAbsent(e.getCode(), new CatalogSet(e));

        // cards sorted by name, so ids are stable for the same data
        List<PaperCard> uniques = CardDb.withExclusionsLifted(() -> new ArrayList<>(db.getUniqueCards()));
        uniques.sort(Comparator.comparing(PaperCard::getName, String.CASE_INSENSITIVE_ORDER).thenComparing(PaperCard::getName));

        List<CatalogCard> cards = new ArrayList<>(uniques.size());
        List<Printing> printings = new ArrayList<>();
        Map<Catalog.PrintKey, Printing> printingsByKey = new HashMap<>();
        Map<String, List<Printing>> printingsBySet = new HashMap<>();
        Map<String, Set<Integer>> names = new HashMap<>();

        for (PaperCard unique : uniques) {
            CardRules rules = unique.getRules();
            CatalogCard card = new CatalogCard(cards.size(), rules);
            cards.add(card);

            List<Printing> own = new ArrayList<>();
            Printing representative = null;
            Catalog.PrintKey uniqueKey = Catalog.PrintKey.of(unique);
            for (PaperCard pc : db.getAllCards(rules)) {
                Catalog.PrintKey key = Catalog.PrintKey.of(pc);
                if (printingsByKey.containsKey(key))
                    continue;
                PaperCard base = pc.getUnFoiled().copyWithoutFlags();
                Printing p = new Printing(printings.size(), card, sets.get(pc.getEdition()), base);
                printings.add(p);
                printingsByKey.put(key, p);
                printingsBySet.computeIfAbsent(pc.getEdition(), k -> new ArrayList<>()).add(p);
                own.add(p);
                if (key.equals(uniqueKey))
                    representative = p;
                addName(names, pc.getDisplayName(), card);
            }
            if (representative == null && !own.isEmpty())
                representative = own.get(0);
            card.setPrintings(own, representative);

            addName(names, rules.getName(), card);
            addName(names, rules.getNormalizedName(), card);
            for (ICardFace face : rules.getAllFaces()) {
                if (face == null)
                    continue;
                addName(names, face.getName(), card);
                addName(names, face.getFlavorName(), card);
                if (face.hasFunctionalVariants())
                    for (ICardFace variant : face.getFunctionalVariants().values())
                        addName(names, variant.getFlavorName(), card);
            }
            if (rules.hasFunctionalVariants())
                for (String variant : rules.getSupportedFunctionalVariants())
                    addName(names, rules.getDisplayNameForVariant(variant), card);
        }

        for (Map.Entry<String, List<Printing>> e : printingsBySet.entrySet()) {
            CatalogSet set = sets.get(e.getKey());
            if (set != null)
                set.setPrintings(e.getValue());
        }

        Map<String, int[]> cardsByName = new HashMap<>(names.size() * 2);
        names.forEach((name, ids) -> cardsByName.put(name, ids.stream().mapToInt(Integer::intValue).toArray()));
        return new Catalog(version, cards, printings, sets, cardsByName, printingsByKey);
    }

    private static void addName(Map<String, Set<Integer>> names, String name, CatalogCard card) {
        if (name == null || name.isEmpty())
            return;
        names.computeIfAbsent(Catalog.nameKey(name), k -> new LinkedHashSet<>()).add(card.getId());
    }
}
