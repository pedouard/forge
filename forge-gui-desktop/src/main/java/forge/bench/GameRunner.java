package forge.bench;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import forge.ai.AiController;
import forge.ai.DecisionClock;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.simulation.FlatMonteCarloStats;
import forge.deck.CardPool;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.deck.io.DeckSerializer;
import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.GameOutcome;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.Match;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.item.PaperCard;
import forge.util.MyRandom;

/**
 * Plays one {@link BenchJob} the way a real duel is set up (HostedMatch / Adventure's DuelScene: AI timeout,
 * Monte Carlo switches, no mana burn), with nobody watching, and describes the game as a map for one JSON line.
 * Seat 0 and seat 1 keep their index in the result whatever the coin flip says; "first" tells who started.
 */
final class GameRunner {
    /** Set when a timed-out game would not stop: its thread still runs, so the worker should exit and be restarted. */
    static volatile boolean poisoned;

    private GameRunner() {
    }

    static Map<String, Object> play(final BenchJob job, final File deckDir, final Map<String, Deck> deckCache) {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", job.id);
        out.put("seed", job.seed);
        out.put("build", System.getProperty("bench.build", "?"));
        out.put("type", job.type);
        out.put("life", job.life);
        final List<Map<String, Object>> seatsOut = new ArrayList<>();
        out.put("seats", seatsOut);
        if (job.seats == null || job.seats.size() != 2) {
            out.put("result", "error");
            out.put("error", "a job needs exactly 2 seats");
            return out;
        }
        final File dir = job.deckDir != null ? new File(job.deckDir) : deckDir;
        final Deck[] decks = new Deck[2];
        for (int i = 0; i < 2; i++) {
            final BenchJob.Seat s = job.seats.get(i);
            final Map<String, Object> so = new LinkedHashMap<>();
            so.put("deck", s.deck);
            so.put("ai", s.ai);
            so.put("mc", s.mc);
            so.put("work", s.work);
            if (s.label != null) {
                so.put("label", s.label);
            }
            seatsOut.add(so);
            final File f = dir == null || new File(s.deck).isAbsolute() ? new File(s.deck) : new File(dir, s.deck);
            decks[i] = deckCache.computeIfAbsent(f.getPath(), p -> f.isFile() ? DeckSerializer.fromFile(f) : null);
            if (decks[i] == null) {
                out.put("result", "error");
                out.put("error", "deck not found or unreadable: " + f);
                return out;
            }
            so.put("deckName", decks[i].getName());
            so.put("deckHash", hash(decks[i]));
        }

        final Holder h = new Holder();
        final long rolloutsBefore = FlatMonteCarloStats.getRollouts();
        final long t0 = System.nanoTime();
        final Thread t = new Thread(null, () -> run(job, decks, h), "bench-game", 512L << 20);
        t.setDaemon(true);
        t.start();
        try {
            t.join(TimeUnit.SECONDS.toMillis(job.timeout));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        boolean timedOut = false;
        if (t.isAlive()) {
            timedOut = true;
            if (h.game != null) {
                h.game.setGameOver(GameEndReason.Draw); //the engine may notice at its next step
            }
            t.interrupt();
            try {
                t.join(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (t.isAlive()) {
                poisoned = true;
            }
        }
        out.put("ms", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0));
        out.put("rollouts", FlatMonteCarloStats.getRollouts() - rolloutsBefore);

        final Game game = h.game;
        if (h.error != null && !timedOut) {
            out.put("result", "error");
            out.put("error", h.error);
        } else if (timedOut) {
            out.put("result", "timeout");
        } else {
            final GameOutcome o = game == null ? null : game.getOutcome();
            if (o == null || o.isDraw() || o.getWinningLobbyPlayer() == null) {
                out.put("result", "draw");
            } else {
                out.put("result", "win");
                out.put("winner", "S0".equals(o.getWinningLobbyPlayer().getName()) ? 0 : 1);
            }
            if (o != null && o.getWinCondition() != null) {
                out.put("end", o.getWinCondition().name());
            }
        }
        if (game != null) {
            out.put("turns", game.getPhaseHandler().getTurn());
            if (h.first != null) {
                out.put("first", "S0".equals(h.first.getName()) ? 0 : 1);
            }
            for (final Player p : game.getRegisteredPlayers()) {
                final int i = "S0".equals(p.getName()) ? 0 : 1;
                final Map<String, Object> so = seatsOut.get(i);
                so.put("lifeEnd", p.getLife());
                if (p.getController() instanceof PlayerControllerAi) {
                    final DecisionClock c = ((PlayerControllerAi) p.getController()).getDecisionClock();
                    so.put("thinkMs", TimeUnit.NANOSECONDS.toMillis(c.getTotalNanos()));
                    so.put("decisions", c.getCount());
                    so.put("maxMs", TimeUnit.NANOSECONDS.toMillis(c.getMaxNanos()));
                    so.put("slow", c.getSlowCount());
                }
            }
        }
        return out;
    }

    private static final class Holder {
        volatile Game game;
        volatile Player first;
        volatile String error;
    }

    private static void run(final BenchJob job, final Deck[] decks, final Holder h) {
        try {
            //the game thread owns its random generator (MyRandom is per thread): the seed decides shuffles and coin flips
            MyRandom.setRandom(new Random(job.seed));
            final List<RegisteredPlayer> players = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                final RegisteredPlayer rp = new RegisteredPlayer(decks[i]);
                rp.setStartingLife(job.life);
                final LobbyPlayerAi lp = new LobbyPlayerAi("S" + i, null);
                lp.setAiProfile(job.seats.get(i).ai);
                rp.setPlayer(lp);
                players.add(rp);
            }
            final GameType type = "Adventure".equalsIgnoreCase(job.type) ? GameType.Adventure : GameType.Constructed;
            final GameRules rules = new GameRules(type);
            rules.setAppliedVariants(EnumSet.of(type));
            rules.setGamesPerMatch(1);
            rules.setManaBurn(false);
            rules.setWarnAboutAICards(false);
            rules.setSimTimeout(job.timeout);
            final Match match = new Match(rules, players, "bench");
            final Game game = match.createGame();
            game.setNoGUIUser();
            game.AI_TIMEOUT = forge.model.FModel.getPreferences().getPrefInt(forge.localinstance.properties.ForgePreferences.FPref.MATCH_AI_TIMEOUT);
            boolean anyMc = false, anyFixed = false;
            for (final BenchJob.Seat s : job.seats) {
                anyMc |= !"off".equalsIgnoreCase(s.mc);
                anyFixed |= !"off".equalsIgnoreCase(s.mc) && !"time".equalsIgnoreCase(s.work);
            }
            if (anyFixed) {
                //Monte Carlo also stops at half the AI timeout left for the decision: lift it, or the clock still decides
                game.AI_TIMEOUT = 3600;
            }
            game.AI_FLAT_MONTE_CARLO = anyMc;
            for (final Player p : game.getPlayers()) {
                final BenchJob.Seat s = job.seats.get("S0".equals(p.getName()) ? 0 : 1);
                final AiController ai = ((PlayerControllerAi) p.getController()).getAi();
                ai.setFlatMonteCarloOverride(!"off".equalsIgnoreCase(s.mc));
                ai.setFlatMonteCarloMaxOverride("max".equalsIgnoreCase(s.mc));
                ai.setFlatMonteCarloFixedWork(!"time".equalsIgnoreCase(s.work));
            }
            h.game = game;
            match.startGame(game, () -> h.first = game.getPhaseHandler().getPlayerTurn());
        } catch (Throwable e) {
            h.error = e.toString();
            if (!(e instanceof ThreadDeath)) {
                e.printStackTrace();
            }
        }
    }

    /** Identity of a deck's contents: card names and counts of main and sideboard, whatever the editions or file name. */
    static String hash(final Deck d) {
        final StringBuilder sb = new StringBuilder();
        for (final DeckSection sec : new DeckSection[]{DeckSection.Commander, DeckSection.Main, DeckSection.Sideboard}) {
            final CardPool pool = d.get(sec);
            if (pool == null || pool.isEmpty()) {
                continue;
            }
            final TreeMap<String, Integer> byName = new TreeMap<>();
            for (final Map.Entry<PaperCard, Integer> e : pool) {
                byName.merge(e.getKey().getName(), e.getValue(), Integer::sum);
            }
            sb.append('[').append(sec.name()).append(']');
            byName.forEach((n, c) -> sb.append(c).append(' ').append(n).append('\n'));
        }
        try {
            final byte[] dig = MessageDigest.getInstance("SHA-1").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            final StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 6; i++) {
                hex.append(String.format("%02x", dig[i]));
            }
            return hex.toString();
        } catch (Exception e) {
            return "?";
        }
    }
}
