package forge.adventure.data;

import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.Json;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import forge.adventure.util.Config;

import java.util.ArrayList;
import java.util.List;

/**
 * Custom: a format event (constructed tournament in the capital arenas, see ArenaScene). Settings come from
 * world/format_events.json (hand written); the opponents, top rated real decks of the format, from
 * world/format_event_decks.json (tools/format-events-build.ps1).
 */
public class FormatEventData {
    public static final String FILE = "world/format_events.json";
    public static final String DECKS_FILE = "world/format_event_decks.json";

    /** Forge format name (res/formats), e.g. "Pauper". */
    public String format;
    public int entryFee;
    public int rounds = 3;
    /** Reward lines per round won, like ArenaData.rewards. "card" lines without editions get the format's sets. */
    public RewardData[][] rewards;

    /** One opponent deck: shown name, deck file, colours (for the sprite) and Elo from the ratings. */
    public static class Opponent {
        public String name;
        public String deck;
        public String colors = "";
        public String sprite;
        public int elo;
    }

    public transient List<Opponent> opponents = new ArrayList<>();

    private static List<FormatEventData> all;

    /** All events in format_events.json order, each with its opponents; empty if the files are missing. */
    public static synchronized List<FormatEventData> all() {
        if (all != null)
            return all;
        List<FormatEventData> list = new ArrayList<>();
        try {
            FileHandle handle = Config.instance().getFile(FILE);
            if (handle != null && handle.exists()) {
                Array<?> read = new Json().fromJson(Array.class, FormatEventData.class, handle);
                for (Object o : read)
                    list.add((FormatEventData) o);
            }
            FileHandle decks = Config.instance().getFile(DECKS_FILE);
            if (decks != null && decks.exists()) {
                JsonValue root = new JsonReader().parse(decks);
                for (FormatEventData event : list) {
                    JsonValue arr = root.get(event.format);
                    if (arr == null)
                        continue;
                    for (JsonValue v = arr.child; v != null; v = v.next) {
                        Opponent op = new Opponent();
                        op.name = v.getString("name", "?");
                        op.deck = v.getString("deck", null);
                        op.colors = v.getString("colors", "");
                        op.sprite = v.getString("sprite", null);
                        op.elo = v.getInt("elo", 1500);
                        if (op.deck != null && op.sprite != null)
                            event.opponents.add(op);
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("FormatEventData: could not read " + FILE + " / " + DECKS_FILE + ": " + e);
        }
        list.removeIf(e -> e.opponents.isEmpty() || e.rewards == null);
        all = list;
        return all;
    }

    /** The enemy that plays an opponent deck: an arena-only enemy, so it always brings this exact deck. */
    public EnemyData enemyFor(Opponent op) {
        EnemyData e = new EnemyData();
        e.name = format + " Event " + op.name; //stats key (wins against it), apart from world enemies
        e.nameOverride = op.name;
        e.sprite = op.sprite;
        e.deck = new String[]{op.deck};
        e.ai = "";
        e.arenaOnly = true;
        e.life = 20;
        e.difficulty = 4;
        e.speed = 28;
        e.colors = op.colors == null ? "" : op.colors;
        e.rewards = new RewardData[0];
        return e;
    }

    public int minElo() {
        return opponents.stream().mapToInt(o -> o.elo).min().orElse(0);
    }

    public int maxElo() {
        return opponents.stream().mapToInt(o -> o.elo).max().orElse(0);
    }
}
