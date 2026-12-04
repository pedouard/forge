package forge.view;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.model.FModel;

/**
 * Custom addition: a long running AI vs AI worker for the theme deck optimizer (themeopt). Like simbatch, but the
 * JVM stays up and keeps taking work from a queue folder, so the card database loads once for a whole run.
 * <pre>simserve &lt;deckDir&gt; &lt;queueDir&gt; &lt;workerId&gt; &lt;gamesPerPairing&gt; &lt;timeoutSeconds&gt;</pre>
 * Each {@code *.job} file in queueDir holds one "deckA.dck|deckB.dck" per line. Workers claim a line by creating
 * {@code <job>.claims/<line>}, play it and append "line|A|B|winsA|winsB|draws" to {@code <job>.w<workerId>.out}
 * (draws -1: a deck failed to load). The worker exits when queueDir holds a file named {@code stop}.
 */
public final class SimServe {
    private SimServe() {
    }

    public static void run(String[] args) {
        if (args.length < 6) {
            System.out.println("Syntax: simserve <deckDir> <queueDir> <workerId> <gamesPerPairing> <timeoutSeconds>");
            return;
        }
        FModel.initialize(null, null);
        final File deckDir = new File(args[1]);
        final File queue = new File(args[2]);
        final String worker = args[3];
        final int games = Integer.parseInt(args[4]);
        final int timeout = Integer.parseInt(args[5]);
        final Map<String, Deck> decks = new HashMap<>();
        final File stop = new File(queue, "stop");
        System.out.println("simserve " + worker + " ready");
        System.out.flush();
        while (!stop.exists()) {
            boolean worked = false;
            File[] jobs = queue.listFiles((d, n) -> n.endsWith(".job"));
            if (jobs != null) {
                Arrays.sort(jobs);
                for (File job : jobs) {
                    worked |= runJob(job, deckDir, worker, games, timeout, decks);
                    if (stop.exists()) {
                        break;
                    }
                }
            }
            if (!worked) {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }
        System.out.flush();
        System.exit(0);
    }

    /**
     * A timed out game is only interrupted: when its thread ignores that it keeps playing and holding memory, and
     * after hours the worker runs out of heap. True when the heap stays over 70% full after a collection or more
     * than two such game threads are still alive.
     */
    private static boolean worn() {
        int runaway = 0;
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.isAlive() && t.getName().startsWith("pool-")) {
                runaway++;
            }
        }
        if (runaway > 2) {
            return true;
        }
        final Runtime rt = Runtime.getRuntime();
        if (rt.totalMemory() - rt.freeMemory() < 0.7 * rt.maxMemory()) {
            return false;
        }
        System.gc();
        return rt.totalMemory() - rt.freeMemory() > 0.7 * rt.maxMemory();
    }

    private static boolean runJob(File job, File deckDir, String worker, int games, int timeout, Map<String, Deck> decks) {
        final List<String> pairs;
        try {
            pairs = Files.readAllLines(job.toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return false;
        }
        final File claims = new File(job.getPath() + ".claims");
        final File out = new File(job.getPath() + ".w" + worker + ".out");
        boolean worked = false;
        for (int idx = 0; idx < pairs.size(); idx++) {
            final String[] ab = pairs.get(idx).trim().split("\\|");
            if (ab.length != 2) {
                continue;
            }
            try {
                if (!claims.isDirectory() || !new File(claims, idx + ".claim").createNewFile()) {
                    continue;
                }
            } catch (IOException e) {
                continue;
            }
            worked = true;
            final Deck a = decks.computeIfAbsent(ab[0], n -> DeckSerializer.fromFile(new File(deckDir, n)));
            final Deck b = decks.computeIfAbsent(ab[1], n -> DeckSerializer.fromFile(new File(deckDir, n)));
            final int[] r = a != null && b != null ? SimBatch.playPairing(a, b, games, timeout) : new int[] {0, 0, -1};
            try (PrintWriter w = new PrintWriter(new FileWriter(out, StandardCharsets.UTF_8, true))) {
                w.println(idx + "|" + ab[0] + "|" + ab[1] + "|" + r[0] + "|" + r[1] + "|" + r[2]);
            } catch (IOException e) {
                e.printStackTrace();
            }
            if (decks.size() > 4000) {
                decks.clear();
            }
            if (worn()) {
                //theme-optimize.ps1 starts a fresh worker in its place; this pairing's result is already written
                System.out.println("simserve " + worker + ": memory or runaway games, exiting for a restart");
                System.out.flush();
                System.exit(3);
            }
        }
        return worked;
    }
}
