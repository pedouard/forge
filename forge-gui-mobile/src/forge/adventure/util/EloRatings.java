package forge.adventure.util;

import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import forge.Forge;
import forge.adventure.data.EnemyData;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Custom: Elo ratings. Enemy decks are rated by AI vs AI tournaments ({@code decks/elo.json}, written by
 * tools/elo-export.ps1: deck path as used in enemies.json -> Elo, pool median 1500; unrated decks have no entry;
 * also "genetic:<deck name>" for Genetic AI decks and template paths (.json) for the mean of generated samples).
 * The player's adventure decks start at {@link #START} and move after every adventure duel (standard Elo, K = 32).
 */
public final class EloRatings {
    public static final int START = 1500;
    public static final int K = 32;
    public static final String FILE = "decks/elo.json";

    private static Map<String, Integer> ratings;

    private EloRatings() { }

    private static synchronized Map<String, Integer> ratings() {
        if (ratings == null) {
            Map<String, Integer> map = new HashMap<>();
            try {
                FileHandle file = Config.instance().getFile(FILE);
                if (file != null && file.exists()) {
                    for (JsonValue v = new JsonReader().parse(file).child; v != null; v = v.next)
                        if (v.isNumber())
                            map.put(v.name, v.asInt());
                }
            } catch (Exception e) {
                System.err.println("EloRatings: could not read " + FILE + ": " + e);
            }
            ratings = map;
        }
        return ratings;
    }

    /**
     * The Elo of a deck key, or null when it is not rated. Keys: a deck file as used in enemies.json (e.g.
     * "decks/arena/x.dck"), a generated deck template ("decks/standard/angel.json": the mean of sample decks built
     * from it, see {@link #isAverage}) or a Genetic AI deck ({@link #geneticKey}).
     */
    public static Integer of(String deckPath) {
        return deckPath == null ? null : ratings().get(deckPath);
    }

    /** The elo.json key of a Genetic AI deck: "genetic:" + its name. */
    public static String geneticKey(forge.deck.Deck deck) {
        return deck == null ? null : "genetic:" + deck.getName();
    }

    /** True for a generated deck template: the deck differs every duel, its Elo is the average of sample decks. */
    public static boolean isAverage(String key) {
        return key != null && key.endsWith(".json");
    }

    /** The Elo shown for a deck key: "1532", "~1480" for a template average, null when it is not rated. */
    public static String shortText(String key) {
        Integer elo = of(key);
        if (elo == null)
            return null;
        return (isAverage(key) ? "~" : "") + elo;
    }

    /**
     * Estimate for an opponent deck without a rating (generated, genetic, unrated file): the median Elo of the
     * enemy's own rated decks (similar decks for that enemy), else the pool median of 1500.
     */
    public static int estimate(EnemyData enemy) {
        List<Integer> own = new ArrayList<>();
        if (enemy != null && enemy.deck != null)
            for (String path : enemy.deck) {
                Integer elo = of(path);
                if (elo != null) own.add(elo);
            }
        if (own.isEmpty())
            return START;
        Collections.sort(own);
        return own.get(own.size() / 2);
    }

    /** Expected score of a player rated {@code rating} against {@code opponent}. */
    public static double expected(double rating, double opponent) {
        return 1.0 / (1.0 + Math.pow(10.0, (opponent - rating) / 400.0));
    }

    /** The new rating after one result: score 1 for a win, 0 for a loss. */
    public static int updated(int rating, int opponent, double score) {
        return (int) Math.round(rating + K * (score - expected(rating, opponent)));
    }

    /** Reward factor for beating a deck rated elo: x1 up to 1400, then +1 every 300 points (x2 at 1700), at most x3. */
    public static double rewardMultiplier(int elo) {
        //custom: no reduction below the enemy's own reward table, only bonuses for strong decks
        return Math.max(1.0, Math.min(3.0, 1.0 + (elo - 1400) / 300.0));
    }

    /** The fewest cards a win against a deck rated elo gives: 2 up to 1300, one more every 100 points (6 at 1700), at most 10. */
    public static int minCardRewards(int elo) {
        return Math.max(2, Math.min(10, Math.round((elo - 1100) / 100f)));
    }

    /**
     * An enemy reward line with its amounts scaled by the reward multiplier: the count and addMaxCount of random card,
     * deck card and gold lines (rounded, never below 1 when it was at least 1). Named cards, items and every other
     * line, and probabilities, stay as they are. Returns the line itself when nothing changes.
     */
    public static forge.adventure.data.RewardData scaledReward(forge.adventure.data.RewardData line, double multiplier) {
        if (line == null || Math.abs(multiplier - 1.0) < 1e-6)
            return line;
        String type = line.type == null || line.type.isEmpty() ? "randomCard" : line.type;
        boolean scales = switch (type) {
            case "card", "randomCard" -> line.cardName == null || line.cardName.isEmpty();
            case "deckCard", "gold" -> true;
            default -> false;
        };
        if (!scales)
            return line;
        forge.adventure.data.RewardData scaled = new forge.adventure.data.RewardData(line);
        scaled.count = scale(line.count, multiplier);
        scaled.addMaxCount = scale(line.addMaxCount, multiplier);
        return scaled;
    }

    private static int scale(int amount, double multiplier) {
        return amount < 1 ? amount : Math.max(1, (int) Math.round(amount * multiplier));
    }

    /** "Elo 1532" (enemy and duel labels). */
    public static String label(int elo) {
        return label(String.valueOf(elo));
    }

    /** "Elo ~1480" for an average or estimate. */
    public static String label(String elo) {
        return text("lblEloValue", "Elo {0}", elo);
    }

    /** "Elo 1532 · 12 games" (the player's decks; 0 games marks the 1500 start as provisional). */
    public static String deckLabel(int elo, int games) {
        return games == 1 ? text("lblDeckEloOneGame", "Elo {0} · 1 game", String.valueOf(elo))
                : text("lblDeckEloGames", "Elo {0} · {1} games", String.valueOf(elo), String.valueOf(games));
    }

    private static String text(String key, String fallback, Object... args) {
        String value = Forge.getLocalizer().getMessageorUseDefault(key, null, args);
        return value != null ? value : MessageFormat.format(fallback, args);
    }
}
