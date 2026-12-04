package forge.bench;

import java.util.List;

/**
 * One game to play, as one JSON line of a jobs file (read with Gson, so field names are the JSON keys).
 * <pre>{"id":"r1-17","seed":17,"seats":[{"deck":"a.dck","ai":"Hard","mc":"max","work":"fixed"},{"deck":"b.dck"}]}</pre>
 * Missing fields take the defaults below: Constructed, 20 life, 300 s, AI "Hard" with Monte Carlo at desktop
 * strength and fixed work (what an Adventure enemy plays, without the clock).
 */
public final class BenchJob {
    public String id;
    public long seed;
    /** "Constructed" or "Adventure" (the game type an Adventure duel uses). */
    public String type = "Constructed";
    public int life = 20;
    public int timeout = 300;
    /** Folder the deck paths are relative to (the driver usually passes it once on the command line instead). */
    public String deckDir;
    public List<Seat> seats;

    public static final class Seat {
        public String deck;
        /** AI profile name: Default, Cautious, Reckless, Experimental, Hard, Hardest (and any profile in the profile folder). */
        public String ai = "Hard";
        /** Monte Carlo: "off", "on" (profile strength) or "max" (desktop strength, what the PC game uses). */
        public String mc = "max";
        /** "fixed": Monte Carlo's limits are rollout counts only, so busy machines don't weaken it; "time": the game's clock budgets. */
        public String work = "fixed";
        /** Free text carried to the result, e.g. "A" / "B" for an A/B test. */
        public String label;
    }
}
