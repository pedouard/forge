package forge.view;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import forge.ai.AiProfileUtil;
import forge.ai.DecisionClock;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.Match;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.model.FModel;
import forge.util.MyRandom;

/**
 * Custom addition: A/B testbench for AI configurations. Two AI profiles ("ArmA" and "ArmB", read from a profile
 * directory) play the same deck pairings against each other, each pairing as a block of four games in which both the
 * deck each arm plays and the seat order alternate, so neither a lopsided matchup nor the play/draw can favour an arm.
 * <pre>aiab &lt;deckDir&gt; &lt;blocksFile&gt; &lt;outFile&gt; &lt;timeoutSeconds&gt; &lt;profileDir&gt; &lt;maxA&gt; &lt;maxB&gt; [claimDir]</pre>
 * blocksFile has one "seed|deckX.dck|deckY.dck" per line. maxA/maxB switch on Monte Carlo's maximum (desktop) strength
 * for that arm, which is what a PC game uses. With claimDir several JVMs share one blocks file. Every game appends
 * <pre>block|game|deckOfA|deckOfB|aFirst|winner(A,B,D)|turns|aMs|aDecisions|aMaxMs|aSlow|bMs|bDecisions|bMaxMs|bSlow</pre>
 */
public final class AiAbBatch {
    private AiAbBatch() {
    }

    public static void run(final String[] args) {
        if (args.length < 8) {
            System.out.println("Syntax: aiab <deckDir> <blocksFile> <outFile> <timeoutSeconds> <profileDir> <maxA> <maxB> [claimDir]");
            return;
        }
        FModel.initialize(null, null);
        final File deckDir = new File(args[1]);
        final File outFile = new File(args[3]);
        final int timeout = Integer.parseInt(args[4]);
        AiProfileUtil.loadAllProfiles(args[5]);
        final boolean maxA = Boolean.parseBoolean(args[6]);
        final boolean maxB = Boolean.parseBoolean(args[7]);
        final File claimDir = args.length > 8 ? new File(args[8]) : null;
        final List<String> lines;
        try {
            lines = Files.readAllLines(new File(args[2]).toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            e.printStackTrace();
            return;
        }
        final ExecutorService pool = Executors.newCachedThreadPool(r -> {
            final Thread t = new Thread(null, r, "aiab-game", 256L << 20);
            t.setDaemon(true);
            return t;
        });
        final Map<String, Deck> decks = new HashMap<>();
        for (int idx = 0; idx < lines.size(); idx++) {
            final String[] p = lines.get(idx).trim().split("\\|");
            if (p.length != 3) {
                continue;
            }
            if (claimDir != null) {
                try {
                    if (!new File(claimDir, idx + ".claim").createNewFile()) {
                        continue;
                    }
                } catch (IOException e) {
                    continue;
                }
            }
            final long seed = Long.parseLong(p[0]);
            final Deck x = decks.computeIfAbsent(p[1], n -> DeckSerializer.fromFile(new File(deckDir, n)));
            final Deck y = decks.computeIfAbsent(p[2], n -> DeckSerializer.fromFile(new File(deckDir, n)));
            if (x == null || y == null) {
                continue;
            }
            for (int g = 0; g < 4; g++) {
                // g0: A plays X, A seated first; g1: same decks, B seated first; g2/g3: decks swapped
                final boolean swapDecks = g >= 2;
                final boolean aFirstSeat = g % 2 == 0;
                final Deck deckA = swapDecks ? y : x;
                final Deck deckB = swapDecks ? x : y;
                final String line = playGame(pool, deckA, deckB, aFirstSeat, maxA, maxB, seed * 4 + g, timeout);
                try (PrintWriter w = new PrintWriter(new FileWriter(outFile, StandardCharsets.UTF_8, true))) {
                    w.println(idx + "|" + g + "|" + (swapDecks ? p[2] : p[1]) + "|" + (swapDecks ? p[1] : p[2]) + "|" + line);
                } catch (IOException e) {
                    e.printStackTrace();
                }
                System.out.println("AIAB game " + idx + "/" + g + ": " + forge.ai.simulation.FlatMonteCarloPicker.replySearchStats());
            }
        }
        pool.shutdownNow();
        System.out.println(forge.ai.simulation.FlatMonteCarloStats.summary());
        System.out.flush();
        System.exit(0);
    }

    private static String playGame(final ExecutorService pool, final Deck deckA, final Deck deckB, final boolean aFirstSeat,
                                   final boolean maxA, final boolean maxB, final long seed, final int timeout) {
        MyRandom.setRandom(new Random(seed));
        final RegisteredPlayer ra = new RegisteredPlayer(deckA);
        final LobbyPlayerAi la = new LobbyPlayerAi("A", null);
        la.setAiProfile("ArmA");
        ra.setPlayer(la);
        final RegisteredPlayer rb = new RegisteredPlayer(deckB);
        final LobbyPlayerAi lb = new LobbyPlayerAi("B", null);
        lb.setAiProfile("ArmB");
        rb.setPlayer(lb);
        final List<RegisteredPlayer> players = new ArrayList<>();
        if (aFirstSeat) {
            players.add(ra);
            players.add(rb);
        } else {
            players.add(rb);
            players.add(ra);
        }
        final GameRules rules = new GameRules(GameType.Constructed);
        rules.setAppliedVariants(EnumSet.of(GameType.Constructed));
        rules.setSimTimeout(timeout);
        final Match match = new Match(rules, players, "aiab");
        final Game game = match.createGame();
        game.setNoGUIUser();
        // as in a real match (HostedMatch): Monte Carlo on when the preference says so
        game.AI_FLAT_MONTE_CARLO = FModel.getPreferences().getPrefBoolean(forge.localinstance.properties.ForgePreferences.FPref.MATCH_AI_FLAT_MONTE_CARLO);
        game.AI_TIMEOUT = FModel.getPreferences().getPrefInt(forge.localinstance.properties.ForgePreferences.FPref.MATCH_AI_TIMEOUT);
        Player pa = null, pb = null;
        for (final Player pl : game.getPlayers()) {
            final boolean isA = "A".equals(pl.getName());
            ((PlayerControllerAi) pl.getController()).getAi().setFlatMonteCarloMaxOverride(isA ? maxA : maxB);
            if (isA) {
                pa = pl;
            } else {
                pb = pl;
            }
        }
        String winner = "D";
        final Future<?> running = pool.submit(() -> match.startGame(game));
        try {
            running.get(timeout, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            running.cancel(true);
            game.setGameOver(GameEndReason.Draw);
        } catch (Exception | StackOverflowError e) {
            e.printStackTrace();
            game.setGameOver(GameEndReason.Draw);
        }
        if (game.getOutcome() != null && !game.getOutcome().isDraw() && game.getOutcome().getWinningLobbyPlayer() != null) {
            winner = "A".equals(game.getOutcome().getWinningLobbyPlayer().getName()) ? "A" : "B";
        }
        // who really went first: the coin flip of the first game picks a seat at random
        final Player first = game.getPhaseHandler().getPlayerTurn() == null ? null : firstPlayer(game);
        final String aFirst = first == null ? "?" : first == pa ? "1" : "0";
        return aFirst + "|" + winner + "|" + game.getPhaseHandler().getTurn() + "|" + clock(pa) + "|" + clock(pb);
    }

    private static Player firstPlayer(final Game game) {
        // the player who took turn 1: turn parity tells it in a two player game
        final Player now = game.getPhaseHandler().getPlayerTurn();
        final int turn = game.getPhaseHandler().getTurn();
        if (turn % 2 == 1) {
            return now;
        }
        for (final Player p : game.getRegisteredPlayers()) {
            if (p != now) {
                return p;
            }
        }
        return null;
    }

    private static String clock(final Player p) {
        if (p == null || !(p.getController() instanceof PlayerControllerAi)) {
            return "0|0|0|0";
        }
        final DecisionClock c = ((PlayerControllerAi) p.getController()).getDecisionClock();
        return TimeUnit.NANOSECONDS.toMillis(c.getTotalNanos()) + "|" + c.getCount() + "|"
                + TimeUnit.NANOSECONDS.toMillis(c.getMaxNanos()) + "|" + c.getSlowCount();
    }
}
