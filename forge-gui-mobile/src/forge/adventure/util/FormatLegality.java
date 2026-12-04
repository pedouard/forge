package forge.adventure.util;

import forge.StaticData;
import forge.card.CardDb;
import forge.deck.CardPool;
import forge.deck.Deck;
import forge.deck.DeckFormat;
import forge.game.GameFormat;
import forge.item.PaperCard;
import forge.model.FModel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Custom: checks an adventure deck against a constructed format for the format events (ArenaScene) and the deck
 * editor. Only the main deck counts (adventure duels have no sideboarding): at least 60 cards, at most 4 copies of a
 * card (by name, basic lands and "any number" cards excepted), every card legal in the format and restricted cards
 * at most once. Each problem is one readable line naming the card and the reason.
 */
public final class FormatLegality {
    /** The formats with events, from the cheapest card pool to the most powerful one. */
    public static final String[] EVENT_FORMATS = {"Pauper", "Pioneer", "Modern", "Legacy", "Vintage"};
    public static final int MIN_MAIN = 60;
    public static final int MAX_COPIES = 4;

    private FormatLegality() { }

    public static GameFormat format(String name) {
        return FModel.getFormats().getFormat(name);
    }

    /** The reasons the deck cannot enter an event of the format; empty when it is legal. */
    public static List<String> problems(Deck deck, GameFormat format) {
        List<String> out = new ArrayList<>();
        if (format == null) {
            out.add("Unknown format");
            return out;
        }
        CardPool main = deck == null ? null : deck.getMain();
        int size = main == null ? 0 : main.countAll();
        if (size < MIN_MAIN)
            out.add("Main deck has " + size + " cards, needs at least " + MIN_MAIN);
        if (main == null)
            return out;

        //copies by name, so different printings of a card add up
        CardDb db = StaticData.instance().getCommonCards();
        Map<String, Integer> copies = new LinkedHashMap<>();
        Map<String, PaperCard> sample = new LinkedHashMap<>();
        for (Map.Entry<PaperCard, Integer> e : main) {
            String name = db.getNormalizedName(e.getKey().getName());
            copies.merge(name, e.getValue(), Integer::sum);
            sample.putIfAbsent(name, e.getKey());
        }
        List<String> banned = format.getBannedCardNames();
        List<String> restricted = format.getRestrictedCards();
        for (Map.Entry<String, Integer> e : copies.entrySet()) {
            String name = e.getKey();
            int n = e.getValue();
            PaperCard card = sample.get(name);
            if (banned.contains(card.getName()) || banned.contains(name)) {
                out.add(name + ": banned in " + format.getName());
                continue;
            }
            if (!format.getFilterRules().test(card)) {
                out.add(name + ": " + notLegalReason(format));
                continue;
            }
            if (n > 1 && (restricted.contains(card.getName()) || restricted.contains(name))) {
                out.add(name + ": restricted, " + n + " copies (1 allowed)");
                continue;
            }
            if (n > MAX_COPIES && !DeckFormat.canHaveAnyNumberOf(card)) {
                Integer limit = DeckFormat.canHaveSpecificNumberInDeck(card);
                if (limit == null || n > limit)
                    out.add(name + ": " + n + " copies (" + (limit == null ? MAX_COPIES : limit) + " allowed)");
            }
        }
        return out;
    }

    private static String notLegalReason(GameFormat format) {
        if (format.getAllowedSetCodes().isEmpty() && !format.getAllowedRarities().isEmpty())
            return "never printed at common"; //Pauper
        if (!format.getAllowedSetCodes().isEmpty())
            return "not printed in a " + format.getName() + " set";
        return "not legal in " + format.getName();
    }

    public static boolean isLegal(Deck deck, String formatName) {
        return problems(deck, format(formatName)).isEmpty();
    }

    /** The event formats the deck is legal in, in EVENT_FORMATS order. */
    public static List<String> legalEventFormats(Deck deck) {
        List<String> out = new ArrayList<>();
        if (deck == null || deck.getMain().countAll() < MIN_MAIN)
            return out;
        for (String f : EVENT_FORMATS)
            if (isLegal(deck, f))
                out.add(f);
        return out;
    }

    /**
     * Cached legalEventFormats for screens that draw every frame (the deck editor header): recomputed only when the
     * main deck changes (a cheap signature of its cards and counts).
     */
    public static final class Cache {
        private Deck deck;
        private long signature = Long.MIN_VALUE;
        private List<String> legal = new ArrayList<>();

        public List<String> get(Deck d) {
            long sig = signature(d);
            if (d != deck || sig != signature) {
                deck = d;
                signature = sig;
                try {
                    legal = legalEventFormats(d);
                } catch (Exception e) {
                    legal = new ArrayList<>();
                }
            }
            return legal;
        }

        private static long signature(Deck d) {
            if (d == null)
                return 0;
            long sig = 17;
            for (Map.Entry<PaperCard, Integer> e : d.getMain())
                sig += (long) e.getKey().hashCode() * 31 + e.getValue() * 1_000_003L;
            return sig;
        }
    }
}
