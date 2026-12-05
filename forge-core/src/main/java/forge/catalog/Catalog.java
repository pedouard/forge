package forge.catalog;

import forge.card.CardRules;
import forge.item.PaperCard;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * A read-only model of every card, its printings and the sets, built from {@code CardDb} (see docs/custom/catalog.md).
 * Cards and printings have dense ids, so data about them can live in bitsets and arrays: derived indexes
 * ({@link #derived}, {@link #bitset}) and attributes from files ({@link #attributes}).
 * Get it from {@code StaticData.instance().catalog()}.
 */
public final class Catalog {
    private final int version;
    private final List<CatalogCard> cards;
    private final List<Printing> printings;
    private final Map<String, CatalogSet> sets;
    private final Map<String, int[]> cardsByName;
    private final Map<CardRules, CatalogCard> cardsByRules;
    private final Map<PrintKey, Printing> printingsByKey;
    private final CardAttributes attributes;
    private final Map<String, Object> derived = new ConcurrentHashMap<>();

    Catalog(int version, List<CatalogCard> cards, List<Printing> printings, Map<String, CatalogSet> sets,
            Map<String, int[]> cardsByName, Map<PrintKey, Printing> printingsByKey) {
        this.version = version;
        this.cards = Collections.unmodifiableList(cards);
        this.printings = Collections.unmodifiableList(printings);
        this.sets = Collections.unmodifiableMap(sets);
        this.cardsByName = cardsByName;
        this.printingsByKey = printingsByKey;
        this.cardsByRules = new IdentityHashMap<>();
        for (CatalogCard c : cards)
            cardsByRules.put(c.getRules(), c);
        this.attributes = new CardAttributes(cards.size());
    }

    /** Increases each time the catalog is rebuilt; derived data kept outside can compare it. */
    public int getVersion() {
        return version;
    }

    public List<CatalogCard> getCards() {
        return cards;
    }

    public int getCardCount() {
        return cards.size();
    }

    public CatalogCard getCard(int id) {
        return cards.get(id);
    }

    public List<Printing> getPrintings() {
        return printings;
    }

    public Printing getPrinting(int id) {
        return printings.get(id);
    }

    public Collection<CatalogSet> getSets() {
        return sets.values();
    }

    public CatalogSet getSet(String code) {
        return code == null ? null : sets.get(code);
    }

    // --- names

    /** Lookup key for names: case and accents don't matter. */
    static String nameKey(String name) {
        return StringUtils.stripAccents(name).toLowerCase(Locale.ROOT);
    }

    /**
     * The cards that have the name: as their name, a face name, a flavor name or a printed name. Usually one; a face
     * name can belong to several cards ("Fire" is a face of "Fire // Ice" and of "Start // Fire").
     */
    public List<CatalogCard> findCards(String name) {
        int[] ids = name == null ? null : cardsByName.get(nameKey(name));
        if (ids == null)
            return Collections.emptyList();
        List<CatalogCard> result = new ArrayList<>(ids.length);
        for (int id : ids)
            result.add(cards.get(id));
        return result;
    }

    /** The card with the name (see {@link #findCards}); the one whose own name it is when several match; or null. */
    public CatalogCard findCard(String name) {
        List<CatalogCard> found = findCards(name);
        if (found.isEmpty())
            return null;
        for (CatalogCard c : found)
            if (c.getName().equalsIgnoreCase(name))
                return c;
        return found.get(0);
    }

    // --- bridge from existing code

    public CatalogCard getCard(CardRules rules) {
        return rules == null ? null : cardsByRules.get(rules);
    }

    /** The card of a PaperCard (any printing, foil or flags), or null when the catalog doesn't have it. */
    public CatalogCard getCard(PaperCard card) {
        if (card == null)
            return null;
        CatalogCard c = getCard(card.getRules());
        if (c != null)
            return c;
        Printing p = getPrinting(card);
        return p == null ? findCard(card.getName()) : p.getCard();
    }

    /** The printing of a PaperCard, ignoring foil and flags, or null when the catalog doesn't have it. */
    public Printing getPrinting(PaperCard card) {
        return card == null ? null : printingsByKey.get(PrintKey.of(card));
    }

    // --- derived data and attributes

    /**
     * Data computed from the catalog the first time it is asked for, and kept: an index, a column of values... The
     * builder must depend only on the catalog and on data that doesn't change while it lives (for example a format's
     * rules), and the key must name all of it.
     */
    @SuppressWarnings("unchecked")
    public <T> T derived(String key, Function<Catalog, T> builder) {
        Object value = derived.get(key);
        if (value == null) {
            value = builder.apply(this);
            Object previous = derived.putIfAbsent(key, value);
            if (previous != null)
                value = previous;
        }
        return (T) value;
    }

    /** A {@link #derived} set of card ids. The returned bitset is a copy, so callers may change it. */
    public BitSet bitset(String key, Function<Catalog, BitSet> builder) {
        return (BitSet) derived(key, builder).clone();
    }

    /** The cards matching a test on each card, as a bitset (not kept; use {@link #bitset} to keep it). */
    public BitSet select(java.util.function.Predicate<CatalogCard> test) {
        BitSet bits = new BitSet(cards.size());
        for (CatalogCard c : cards)
            if (test.test(c))
                bits.set(c.getId());
        return bits;
    }

    /** Tags, numbers, text values and vectors attached to cards. */
    public CardAttributes attributes() {
        return attributes;
    }

    /** A new query over every card. */
    public CardQuery query() {
        return new CardQuery(this);
    }

    /** Identity of a printing, without foil and flags. */
    record PrintKey(String name, String set, String collectorNumber, int artIndex) {
        static PrintKey of(PaperCard card) {
            return new PrintKey(card.getName(), card.getEdition(), card.getCollectorNumber(), card.getArtIndex());
        }
    }
}
