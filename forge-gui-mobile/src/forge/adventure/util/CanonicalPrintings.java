package forge.adventure.util;

import forge.adventure.data.ConfigData;
import forge.card.CardDb;
import forge.card.CardEdition;
import forge.deck.CardPool;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.item.IPaperCard;
import forge.item.PaperCard;
import forge.model.FModel;
import forge.util.ItemPool;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Adventure keeps one printing per card name: rules are per name, so every copy the player owns is stored as the same
 * canonical printing and the collection and decks show one entry per card. Foil status and card flags (no sell value,
 * marked colors) are kept. Basic lands, functional variants (flavor names, attraction variants) and cards with a single
 * printing are left as they are.
 */
public final class CanonicalPrintings {
    private CanonicalPrintings() {
    }

    /** Set types whose printings make a good default art: regular paper releases. */
    private static final Set<CardEdition.Type> REGULAR_SET_TYPES = EnumSet.of(CardEdition.Type.CORE,
            CardEdition.Type.EXPANSION, CardEdition.Type.REPRINT, CardEdition.Type.COMMANDER,
            CardEdition.Type.STARTER, CardEdition.Type.DUEL_DECK);

    /** Unfoiled, flagless canonical printing per card name. */
    private static final Map<String, PaperCard> cache = new ConcurrentHashMap<>();

    public static void invalidate(String cardName) {
        if (cardName != null)
            cache.remove(cardName);
    }

    public static void invalidateAll() {
        cache.clear();
    }

    /** Whether the card's copies are merged into one printing. */
    public static boolean isMerged(PaperCard card) {
        if (card == null || card.getRules() == null || card.getRules().isUnsupported())
            return false;
        if (card.getRules().getType().isBasicLand())
            return false;  // the basic land art is chosen through the landscape sketchbooks
        return IPaperCard.NO_FUNCTIONAL_VARIANT.equals(card.getFunctionalVariant());
    }

    /** The printings the player can choose from for the card's name. */
    public static List<PaperCard> printings(PaperCard card) {
        if (!isMerged(card))
            return new ArrayList<>();
        return FModel.getMagicDb().getCommonCards().getAllCardsNoAlt(card.getName(),
                p -> IPaperCard.NO_FUNCTIONAL_VARIANT.equals(p.getFunctionalVariant()));
    }

    /** The canonical printing of the card, with the card's foil status and flags. The card itself on any failure. */
    public static PaperCard canonical(PaperCard card) {
        if (!isMerged(card))
            return card;
        try {
            PaperCard base = cache.get(card.getName());
            if (base == null) {
                base = lookup(card);
                if (base == null)
                    return card;
                cache.put(card.getName(), base);
            }
            PaperCard result = card.isFoil() ? base.getFoiled() : base;
            if (card.copyWithoutFlags() != card)
                result = new PaperCard(result, card.getMarkedFlags());
            return result.equals(card) ? card : result;
        } catch (Exception e) {
            e.printStackTrace();
            return card;
        }
    }

    private static PaperCard lookup(PaperCard card) {
        String name = card.getName();
        CardDb db = FModel.getMagicDb().getCommonCards();
        List<PaperCard> prints = printings(card);
        if (prints.isEmpty())
            return null;
        if (prints.size() == 1)
            return prints.get(0).getUnFoiled();

        // a. the player's preferred art for the name
        if (db.hasPreferredArt(name)) {
            PaperCard preferred = db.getCard(name);
            if (preferred != null && prints.contains(preferred.getUnFoiled()))
                return preferred.getUnFoiled();
        }

        // b. the default printing by the Card Art Preference, among the printings the plane gives out when there are any
        Config config = Config.instance();
        ConfigData configData = config.getConfigData();
        Set<String> allowedEditions = configData.allowedEditions == null ? Set.of() : new HashSet<>(Arrays.asList(configData.allowedEditions));
        Set<String> restrictedEditions = configData.restrictedEditions == null ? Set.of() : new HashSet<>(Arrays.asList(configData.restrictedEditions));
        Predicate<PaperCard> planeEdition = p -> config.isPlaneEdition(p.getEdition())
                && (allowedEditions.isEmpty() ? !restrictedEditions.contains(p.getEdition()) : allowedEditions.contains(p.getEdition()));
        // the player's own print exclusions count too; neither check depends on where the player is
        Predicate<PaperCard> allowed = planeEdition.and(p -> !db.isPrintExcluded(p));

        // b1. custom: a nice-looking default. The latest released printing from a regular paper set (core, expansion,
        // reprint, commander, starter/duel decks), in that set's standard art. Promos, collector/Secret Lair style sets,
        // online-only and funny sets are skipped: they are often niche frames, and online-only ones often have no image.
        CardEdition.Collection editions = FModel.getMagicDb().getEditions();
        Date now = new Date();
        Predicate<PaperCard> regular = p -> {
            CardEdition e = editions.get(p.getEdition());
            return e != null && REGULAR_SET_TYPES.contains(e.getType()) && e.getDate() != null && !e.getDate().after(now);
        };
        List<PaperCard> nice = prints.stream().filter(allowed.and(regular)).collect(Collectors.toList());
        if (nice.isEmpty())
            nice = prints.stream().filter(planeEdition.and(regular)).collect(Collectors.toList());
        if (!nice.isEmpty()) {
            nice.sort(Comparator.comparing((PaperCard p) -> editions.get(p.getEdition()).getDate()).reversed()
                    .thenComparingInt(PaperCard::getArtIndex));
            return nice.get(0).getUnFoiled();
        }

        // b2. otherwise Forge's own pick by the Card Art Preference
        List<Predicate<PaperCard>> tiers = List.of(allowed, planeEdition, p -> true);
        for (Predicate<PaperCard> tier : tiers) {
            List<PaperCard> candidates = prints.stream().filter(tier).collect(Collectors.toList());
            if (candidates.isEmpty())
                continue;
            Set<PaperCard> candidateSet = new HashSet<>(candidates);
            PaperCard pick = db.getCardFromEditions(name, db.getCardArtPreference(), IPaperCard.DEFAULT_ART_INDEX, candidateSet::contains);
            if (pick == null || !candidateSet.contains(pick.getUnFoiled()))
                pick = candidates.get(0);
            return pick.getUnFoiled();
        }
        return null;
    }

    /**
     * Converts the pool's cards to their canonical printings, merging the counts.
     * @param names the card names to convert, or null for all of them
     * @return whether anything changed
     */
    public static boolean convert(ItemPool<PaperCard> pool, Set<String> names) {
        if (pool == null)
            return false;
        List<Map.Entry<PaperCard, Integer>> changes = new ArrayList<>();
        for (Map.Entry<PaperCard, Integer> entry : pool) {
            PaperCard card = entry.getKey();
            if (card == null || (names != null && !names.contains(card.getName())))
                continue;
            if (!canonical(card).equals(card))
                changes.add(Map.entry(card, entry.getValue()));
        }
        for (Map.Entry<PaperCard, Integer> change : changes) {
            pool.removeAll(change.getKey());
            pool.add(canonical(change.getKey()), change.getValue());
        }
        return !changes.isEmpty();
    }

    /** Converts every section of the deck. */
    public static boolean convert(Deck deck, Set<String> names) {
        if (deck == null)
            return false;
        boolean changed = false;
        for (Map.Entry<DeckSection, CardPool> section : deck)
            changed |= convert(section.getValue(), names);
        return changed;
    }

    /** Converts a set of cards, such as the favorites. */
    public static boolean convert(Set<PaperCard> cards, Set<String> names) {
        if (cards == null)
            return false;
        Set<PaperCard> converted = new HashSet<>();
        boolean changed = false;
        for (PaperCard card : cards) {
            PaperCard canonical = card == null || (names != null && !names.contains(card.getName())) ? card : canonical(card);
            changed |= canonical != card;
            converted.add(canonical);
        }
        if (changed) {
            cards.clear();
            cards.addAll(converted);
        }
        return changed;
    }
}
