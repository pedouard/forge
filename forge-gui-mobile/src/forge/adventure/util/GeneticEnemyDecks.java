package forge.adventure.util;

import forge.card.ColorSet;
import forge.deck.Deck;
import forge.deck.DeckProxy;
import forge.util.Aggregates;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Custom: picks one of Forge's AI-tested ("Genetic AI") decks for an adventure enemy, matching the enemy's colors.
 * <p>
 * Each deck's colors are its casting colors ({@link DeckProxy#getColor()}: the colored mana symbols of its
 * nonland cards). The enemy's {@code colors} field is read letter by letter (W, U, B, R, G, any case; anything
 * else such as "C" is ignored, so "C" or "" means colorless). Tiers, best first, a random deck of the first
 * non empty tier is returned:
 * <ol>
 *     <li>exact color match; when fewer than {@link #MIN_EXACT} exact decks exist, decks whose colors are a
 *     non empty subset of the enemy's colors join this tier</li>
 *     <li>colors are a non empty subset of the enemy's colors</li>
 *     <li>shares at least one color with the enemy</li>
 *     <li>any genetic deck</li>
 * </ol>
 * Colorless enemies take any genetic deck. The parsed list is built once and cached.
 */
public final class GeneticEnemyDecks {
    private static final int MIN_EXACT = 3;

    private static final class Entry {
        final Deck deck;
        final int mask;

        Entry(Deck deck, int mask) {
            this.deck = deck;
            this.mask = mask;
        }
    }

    private static volatile List<Entry> cache;

    private GeneticEnemyDecks() {
    }

    private static synchronized List<Entry> all() {
        if (cache == null) {
            List<Entry> list = new ArrayList<>();
            try {
                for (DeckProxy proxy : DeckProxy.getAllGeneticAIDecks()) {
                    Deck deck = proxy.getDeck();
                    if (deck == null || deck.getMain().isEmpty())
                        continue;
                    ColorSet color = proxy.getColor();
                    list.add(new Entry(deck, color == null ? 0 : color.getColor()));
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
            cache = Collections.unmodifiableList(list);
        }
        return cache;
    }

    private static volatile boolean loading;

    /** True once the deck list is parsed, so picking a deck does not read ~800 files. */
    public static boolean isLoaded() {
        return cache != null;
    }

    /** Parses the deck list now unless it is parsed already. */
    public static void load() {
        all();
    }

    /** Parses the deck list on a background thread (the map shows a pinned deck's Elo once it is ready). */
    public static void loadInBackground() {
        if (cache != null || loading)
            return;
        loading = true;
        Thread t = new Thread(GeneticEnemyDecks::all, "GeneticDeckLoad");
        t.setDaemon(true);
        t.start();
    }

    /** A copy of any genetic deck (hard arena duels), or null when none is available. */
    public static Deck pickAny() {
        Entry entry = Aggregates.random(all());
        return entry == null ? null : (Deck) entry.deck.copyTo(entry.deck.getName());
    }

    /** Parses an enemy colors string such as "UB" into a color mask (0 for colorless). */
    public static int parseColors(String colors) {
        if (colors == null || colors.isEmpty())
            return 0;
        return ColorSet.fromNames(colors.toCharArray()).getColor();
    }

    /**
     * A copy of a genetic deck fitting the given enemy colors, or null when no genetic deck is available.
     */
    public static Deck pick(String colors) {
        List<Entry> decks = all();
        if (decks.isEmpty())
            return null;
        int enemy = parseColors(colors);
        List<Entry> chosen = decks;
        if (enemy != 0) {
            List<Entry> exact = new ArrayList<>();
            List<Entry> subset = new ArrayList<>();
            List<Entry> sharing = new ArrayList<>();
            for (Entry e : decks) {
                if (e.mask == 0 || (e.mask & enemy) == 0)
                    continue;
                if (e.mask == enemy)
                    exact.add(e);
                else if ((e.mask & ~enemy) == 0)
                    subset.add(e);
                else
                    sharing.add(e);
            }
            if (exact.size() < MIN_EXACT)
                exact.addAll(subset);
            if (!exact.isEmpty())
                chosen = exact;
            else if (!sharing.isEmpty())
                chosen = sharing;
        }
        Entry entry = Aggregates.random(chosen);
        return entry == null ? null : (Deck) entry.deck.copyTo(entry.deck.getName());
    }
}
