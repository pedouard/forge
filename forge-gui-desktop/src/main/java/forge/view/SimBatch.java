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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.Match;
import forge.game.player.RegisteredPlayer;
import forge.model.FModel;
import forge.player.GamePlayerUtil;

/**
 * Custom addition: plays many AI vs AI pairings in one JVM, so the card database loads once instead of once per
 * pairing (the "sim" mode spends most of its time starting up when games take a second or two).
 * <pre>simbatch &lt;deckDir&gt; &lt;pairsFile&gt; &lt;outFile&gt; &lt;gamesPerPairing&gt; &lt;timeoutSeconds&gt; [claimDir]</pre>
 * With claimDir, several JVMs share one pairs file: each pairing is played by whichever JVM claims it first.
 * pairsFile has one "deckA.dck|deckB.dck" per line; each finished pairing appends "A|B|winsA|winsB|draws" to outFile.
 */
public final class SimBatch {
    private SimBatch() {
    }

    public static void run(String[] args) {
        if (args.length < 6) {
            System.out.println("Syntax: simbatch <deckDir> <pairsFile> <outFile> <gamesPerPairing> <timeoutSeconds>");
            return;
        }
        FModel.initialize(null, null);
        final File deckDir = new File(args[1]);
        final File outFile = new File(args[3]);
        final int games = Integer.parseInt(args[4]);
        final int timeout = Integer.parseInt(args[5]);
        final List<String> pairs;
        try {
            pairs = Files.readAllLines(new File(args[2]).toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            e.printStackTrace();
            return;
        }
        //optional shared queue: several JVMs read the same pairs file and each claims the next unclaimed line
        final File claimDir = args.length > 6 ? new File(args[6]) : null;
        final Map<String, Deck> decks = new HashMap<>();
        for (int idx = 0; idx < pairs.size(); idx++) {
            final String line = pairs.get(idx);
            final String[] ab = line.trim().split("\\|");
            if (ab.length != 2) {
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
            final Deck a = decks.computeIfAbsent(ab[0], n -> DeckSerializer.fromFile(new File(deckDir, n)));
            final Deck b = decks.computeIfAbsent(ab[1], n -> DeckSerializer.fromFile(new File(deckDir, n)));
            //draws -1: a deck failed to load
            final int[] r = a != null && b != null ? playPairing(a, b, games, timeout) : new int[] {0, 0, -1};
            try (PrintWriter w = new PrintWriter(new FileWriter(outFile, StandardCharsets.UTF_8, true))) {
                w.println(ab[0] + "|" + ab[1] + "|" + r[0] + "|" + r[1] + "|" + r[2]);
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        System.out.flush();
        System.exit(0);
    }

    /** Plays one AI vs AI match of {@code games} games; returns {winsA, winsB, draws} (a timeout is a draw). */
    static int[] playPairing(final Deck a, final Deck b, final int games, final int timeout) {
        int winsA = 0, winsB = 0, draws = 0;
        final GameRules rules = new GameRules(GameType.Constructed);
        rules.setAppliedVariants(EnumSet.of(GameType.Constructed));
        rules.setSimTimeout(timeout);
        rules.setGamesPerMatch(games);
        final List<RegisteredPlayer> pp = new ArrayList<>();
        final RegisteredPlayer ra = new RegisteredPlayer(a);
        ra.setPlayer(GamePlayerUtil.createAiPlayer("A", 0, ""));
        final RegisteredPlayer rb = new RegisteredPlayer(b);
        rb.setPlayer(GamePlayerUtil.createAiPlayer("B", 1, ""));
        pp.add(ra);
        pp.add(rb);
        final Match mc = new Match(rules, pp, "Batch");
        for (int g = 0; g < games; g++) {
            final Game game = mc.createGame();
            game.setNoGUIUser();
            try {
                TimeLimitedCodeBlock.runWithTimeout(() -> mc.startGame(game), timeout, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                //counted as a draw below
            } catch (Exception | StackOverflowError e) {
                e.printStackTrace();
            } finally {
                game.setGameOver(GameEndReason.Draw);
            }
            if (game.getOutcome() == null || game.getOutcome().isDraw()) {
                draws++;
            } else if ("A".equals(game.getOutcome().getWinningLobbyPlayer().getName())) {
                winsA++;
            } else {
                winsB++;
            }
        }
        return new int[] {winsA, winsB, draws};
    }
}
