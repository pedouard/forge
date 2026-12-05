package forge.game;

import forge.StaticData;
import forge.catalog.Catalog;
import forge.catalog.CatalogCard;
import forge.item.PaperCard;

import java.util.BitSet;
import java.util.function.Predicate;

/**
 * custom: format legality as catalog bitsets (docs/custom/catalog.md). A card's bit is the format's own deck check
 * ({@link GameFormat#getFilterRules()}) on the card's representative printing, computed once per format: the check is
 * by card name, so every printing of a card gets the same answer.
 */
public final class CatalogFormats {
    private CatalogFormats() {
    }

    /** The cards legal in the format, in the current catalog. */
    public static BitSet legal(GameFormat format) {
        return legal(StaticData.instance().catalog(), format);
    }

    /** The cards legal in the format, as a copy the caller may change. */
    public static BitSet legal(Catalog catalog, GameFormat format) {
        return (BitSet) kept(catalog, format).clone();
    }

    /** Whether the card is legal in the format: the same answer as the format's deck check, from the bitset. */
    public static boolean isLegal(GameFormat format, PaperCard card) {
        Catalog catalog = StaticData.instance().catalog();
        CatalogCard c = catalog.getCard(card);
        if (c == null)
            return format.getFilterRules().test(card);
        return kept(catalog, format).get(c.getId());
    }

    /** A test on PaperCards backed by the bitset, for filters that take a predicate. */
    public static Predicate<PaperCard> predicate(GameFormat format) {
        Catalog catalog = StaticData.instance().catalog();
        BitSet bits = kept(catalog, format);
        Predicate<PaperCard> fallback = format.getFilterRules();
        return card -> {
            CatalogCard c = catalog.getCard(card);
            return c == null ? fallback.test(card) : bits.get(c.getId());
        };
    }

    /** The bitset kept in the catalog; never handed out, callers get copies. */
    private static BitSet kept(Catalog catalog, GameFormat format) {
        return catalog.derived(key(format), cat -> {
            Predicate<PaperCard> rules = format.getFilterRules();
            return cat.select(card -> card.getRepresentative() != null && rules.test(card.getRepresentative().getPaperCard()));
        });
    }

    /** Formats can be made on the fly (a set selection has no name), so the key names the format's content. */
    private static String key(GameFormat format) {
        if (format.getName() != null)
            return "legal:" + format.getName();
        return "legal:sets=" + format.getAllowedSetCodes() + ";banned=" + format.getBannedCardNames()
                + ";rarities=" + format.getAllowedRarities() + ";extra=" + format.getAdditionalCards();
    }
}
