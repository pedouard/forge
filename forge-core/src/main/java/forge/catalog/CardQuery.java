package forge.catalog;

import forge.card.CardRarity;
import forge.card.CardType;
import forge.card.ColorSet;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.function.Predicate;

/**
 * A set of catalog cards narrowed down by conditions, each one a bitset combined with AND:
 * {@code catalog.query().and(legal).tagged("removal").colorsWithin("UB").cards()}.
 */
public final class CardQuery {
    private final Catalog catalog;
    private final BitSet bits;

    CardQuery(Catalog catalog) {
        this.catalog = catalog;
        this.bits = new BitSet(catalog.getCardCount());
        bits.set(0, catalog.getCardCount());
    }

    /** Keeps the cards in the bitset. */
    public CardQuery and(BitSet cards) {
        bits.and(cards);
        return this;
    }

    /** Removes the cards in the bitset. */
    public CardQuery andNot(BitSet cards) {
        bits.andNot(cards);
        return this;
    }

    /** Keeps the cards passing the test. */
    public CardQuery where(Predicate<CatalogCard> test) {
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1))
            if (!test.test(catalog.getCard(i)))
                bits.clear(i);
        return this;
    }

    public CardQuery tagged(String tag) {
        return and(catalog.attributes().getTagged(tag));
    }

    /** Keeps the cards whose color identity fits in the colors, given as letters ("UB"; "" for colorless). */
    public CardQuery identityWithin(String colors) {
        byte mask = ColorSet.fromNames(colors.toCharArray()).getColor();
        return where(c -> (c.getColorIdentity().getColor() & ~mask) == 0);
    }

    /** Keeps the cards whose colors fit in the colors, given as letters ("UB"; "" for colorless). */
    public CardQuery colorsWithin(String colors) {
        byte mask = ColorSet.fromNames(colors.toCharArray()).getColor();
        return where(c -> (c.getColor().getColor() & ~mask) == 0);
    }

    public CardQuery type(CardType.CoreType type) {
        return where(c -> c.getType().hasType(type));
    }

    public CardQuery manaValue(int min, int max) {
        return where(c -> c.getManaValue() >= min && c.getManaValue() <= max);
    }

    /** Keeps the cards with a printing in the set. */
    public CardQuery printedIn(String setCode) {
        return and(catalog.bitset("printedIn:" + setCode, cat -> {
            BitSet b = new BitSet(cat.getCardCount());
            CatalogSet set = cat.getSet(setCode);
            if (set != null)
                for (Printing p : set.getPrintings())
                    b.set(p.getCard().getId());
            return b;
        }));
    }

    /** Keeps the cards with a printing at the rarity. */
    public CardQuery printedAt(CardRarity rarity) {
        return and(catalog.bitset("printedAt:" + rarity, cat -> {
            BitSet b = new BitSet(cat.getCardCount());
            for (Printing p : cat.getPrintings())
                if (p.getRarity() == rarity)
                    b.set(p.getCard().getId());
            return b;
        }));
    }

    public int count() {
        return bits.cardinality();
    }

    /** The matching card ids, as a copy. */
    public BitSet bits() {
        return (BitSet) bits.clone();
    }

    public List<CatalogCard> cards() {
        List<CatalogCard> result = new ArrayList<>(bits.cardinality());
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1))
            result.add(catalog.getCard(i));
        return result;
    }

    /** Every printing of the matching cards. */
    public List<Printing> printings() {
        List<Printing> result = new ArrayList<>();
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1))
            result.addAll(catalog.getCard(i).getPrintings());
        return result;
    }
}
