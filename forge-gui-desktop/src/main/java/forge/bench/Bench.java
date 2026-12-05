package forge.bench;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import forge.ai.AiProfileUtil;
import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.model.FModel;

/**
 * Custom addition: the benchmark command line, the one place AI vs AI games are played from.
 * <pre>
 * bench play --jobs jobs.jsonl --out results.jsonl [--decks DIR] [--profiles DIR] [--claims DIR]
 * bench hash deck.dck...
 * </pre>
 * play: every line of the jobs file is a {@link BenchJob}; each played game appends one JSON line to the out file.
 * With --claims, several JVMs share one jobs file: a job is played by whichever JVM creates its claim file first.
 * Exit code 3 means a timed-out game refused to stop; the caller restarts the worker, which skips claimed jobs.
 * hash: prints the content hash and name of decks (same hash as in the results).
 * scryfall-import, catalog-embed, catalog-export, catalog-serve: card catalog data, tag embedding, export and web explorer, see CatalogTools and CatalogServer.
 * New benchmark tools become subcommands here, so the desktop Main needs no further edits.
 */
public final class Bench {
    private Bench() {
    }

    public static void run(final String[] args) {
        final String sub = args.length > 1 ? args[1] : "";
        final Map<String, String> opt = new HashMap<>();
        final java.util.List<String> rest = new java.util.ArrayList<>();
        for (int i = 2; i < args.length; i++) {
            if (args[i].startsWith("--") && i + 1 < args.length) {
                opt.put(args[i].substring(2), args[++i]);
            } else {
                rest.add(args[i]);
            }
        }
        int code;
        try {
            switch (sub) {
                case "play":
                    code = play(opt);
                    break;
                case "hash":
                    FModel.initialize(null, null);
                    for (final String f : rest) {
                        final Deck d = DeckSerializer.fromFile(new File(f));
                        System.out.println((d == null ? "?" : GameRunner.hash(d)) + "\t" + f + "\t" + (d == null ? "" : d.getName()));
                    }
                    code = 0;
                    break;
                case "scryfall-import":
                    code = CatalogTools.scryfallImport(opt);
                    break;
                case "catalog-serve":
                    code = CatalogServer.serve(opt);
                    break;
                case "catalog-embed":
                    code = CatalogTools.catalogEmbed(opt);
                    break;
                case "catalog-export":
                    code = CatalogTools.catalogExport(opt);
                    break;
                default:
                    System.out.println("Usage: bench play --jobs F --out F [--decks DIR] [--profiles DIR] [--claims DIR] | bench hash FILES | bench scryfall-import [--out DIR] [--tags all|a,b] [--skip-tags yes] [--skip-oracle yes] | bench catalog-embed [--out DIR] [--dim 64] [--min-cards 5] | bench catalog-export --out DIR | bench catalog-serve [--port N] [--web DIR]");
                    code = 2;
            }
        } catch (Exception e) {
            e.printStackTrace();
            code = 1;
        }
        System.out.flush();
        System.exit(code);
    }

    private static int play(final Map<String, String> opt) throws IOException {
        final File jobsFile = new File(require(opt, "jobs"));
        final File outFile = new File(require(opt, "out"));
        final File deckDir = opt.containsKey("decks") ? new File(opt.get("decks")) : null;
        final File claimDir = opt.containsKey("claims") ? new File(opt.get("claims")) : null;
        if (claimDir != null) {
            claimDir.mkdirs();
        }
        FModel.initialize(null, null);
        if (opt.containsKey("profiles")) {
            AiProfileUtil.loadAllProfiles(opt.get("profiles"));
        }
        final Gson gson = new GsonBuilder().disableHtmlEscaping().create();
        final List<String> lines = Files.readAllLines(jobsFile.toPath(), StandardCharsets.UTF_8);
        final Map<String, Deck> deckCache = new HashMap<>();
        for (int idx = 0; idx < lines.size(); idx++) {
            final String line = lines.get(idx).trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (claimDir != null && !new File(claimDir, idx + ".claim").createNewFile()) {
                continue;
            }
            final BenchJob job = gson.fromJson(line, BenchJob.class);
            if (job.id == null) {
                job.id = jobsFile.getName() + ":" + idx;
            }
            final Map<String, Object> result = GameRunner.play(job, deckDir, deckCache);
            try (PrintWriter w = new PrintWriter(new OutputStreamWriter(new FileOutputStream(outFile, true), StandardCharsets.UTF_8))) {
                w.println(gson.toJson(result));
            }
            System.out.println("bench " + job.id + " " + result.get("result") + " " + result.get("ms") + " ms");
            if (GameRunner.poisoned) {
                return 3;
            }
        }
        return 0;
    }

    static String require(final Map<String, String> opt, final String key) {
        final String v = opt.get(key);
        if (v == null) {
            throw new IllegalArgumentException("missing --" + key);
        }
        return v;
    }
}
