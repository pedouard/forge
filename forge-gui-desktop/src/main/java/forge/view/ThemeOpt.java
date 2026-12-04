package forge.view;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import forge.StaticData;
import forge.card.CardDb;
import forge.card.CardEdition;
import forge.card.CardRarity;
import forge.card.CardRules;
import forge.card.CardType;
import forge.deck.CardPool;
import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * Custom addition: themed enemy deck optimizer for Adventure ("frogs play frog decks", only stronger).
 * <pre>themeopt &lt;config.properties&gt;</pre>
 * For every enemy listed in the config's enemies file it
 * <ol>
 * <li>detects the deck's identity: casting colors, theme (a creature type, else up to two mechanics, else just the
 * colors), signature cards (lands, legendaries, planeswalkers, cards named like the enemy, the two most played
 * on-theme cards) and its share of on-theme cards;</li>
 * <li>hill climbs: every generation makes a few variants of the current deck that swap some unlocked cards for
 * better rated cards of the same role (creature or not) and mana value, in the deck's colors, AI playable, not
 * restricted. A slot holding an on-theme card (or any creature slot of a tribal deck) only takes on-theme cards,
 * so the on-theme share never drops; off-theme spells may also become generic staples while the share stays at or
 * above {@code minThemeShare};</li>
 * <li>rates each variant by AI vs AI games against a fixed panel of already rated decks (the simserve workers play
 * them) and keeps a variant when it brings the deck's Elo closer to the enemy's target Elo, not higher than that:
 * early enemies stay beatable, bosses get strong;</li>
 * <li>rates the original and the final deck again against a second, disjoint panel and writes the final deck to
 * {@code decks/themed/<enemy>.dck} when it is really closer to the target. Reports go to the work folder.</li>
 * </ol>
 */
public final class ThemeOpt {
    private ThemeOpt() {
    }

    // ---------------------------------------------------------------- configuration

    private static Properties cfg;
    private static File work, decksDir, queueDir, resCommon;
    private static PrintWriter log;
    private static Random rnd;

    private static String s(String key, String def) {
        return cfg.getProperty(key, def).trim();
    }

    private static int i(String key, int def) {
        return Integer.parseInt(s(key, String.valueOf(def)));
    }

    private static double d(String key, double def) {
        return Double.parseDouble(s(key, String.valueOf(def)));
    }

    private static void say(String line) {
        System.out.println(line);
        System.out.flush();
        if (log != null) {
            log.println(line);
            log.flush();
        }
    }

    // ---------------------------------------------------------------- card data

    static final class CardInfo {
        final String name;
        final CardRules rules;
        final CardType type;
        final int cmc;
        final byte colors;    // casting colors (mana cost)
        final byte identity;  // color identity
        final String oracle;  // lower case
        final double q;       // estimated card quality 0..1
        PaperCard printing;   // a printing in an allowed edition (pool cards only)

        CardInfo(CardRules r, double q) {
            this.name = r.getName();
            this.rules = r;
            this.type = r.getType();
            this.cmc = r.getManaCost().getCMC();
            this.colors = r.getColor().getColor();
            this.identity = r.getColorIdentity().getColor();
            String o = r.getOracleText();
            this.oracle = o == null ? "" : o.toLowerCase(Locale.ROOT).replace("\\n", "\n");
            this.q = q;
        }

        boolean creature() {
            return type.isCreature();
        }

        private String role;

        /** The card's job in a deck; a swap keeps it (creature, removal, counter, ramp, draw, discard, buff...). */
        String role() {
            if (role == null) {
                role = findRole();
            }
            return role;
        }

        private String findRole() {
            if (creature()) {
                return "creature";
            }
            if (type.isPlaneswalker()) {
                return "planeswalker";
            }
            String o = oracle;
            if (o.contains("counter target")) {
                return "counter";
            }
            if (o.matches("(?s).*\\b(destroy|exile) (target|all|each|up to).*") || o.contains("fights")
                    || o.matches("(?s).*deals? (\\d+|x|that much) damage to (target|any target|each|all|up to).*")
                    || o.matches("(?s).*gets? [-+]\\d+/-\\d+.*") || o.matches("(?s).*gets? -x/-x.*")
                    || o.matches("(?s).*enchanted (creature|permanent) (can't attack|can't block|loses all abilities|doesn't untap).*")
                    || o.matches("(?s).*return target [^.]*to its owner's hand.*") || o.contains("sacrifices a creature")) {
                return "removal";
            }
            if (o.matches("(?s).*\\badd \\{.*") || o.matches("(?s).*\\badd (one|two|three) mana.*")
                    || o.matches("(?s).*search your library for [^.]*land.*") || o.contains("put a land card")) {
                return "ramp";
            }
            if (o.matches("(?s).*\\bdraws? (a|an|two|three|four|x|that many) (additional )?cards?.*")) {
                return "draw";
            }
            if (o.contains("discard")) {
                return "discard";
            }
            if (type.isEquipment() || type.isAura() || o.matches("(?s).*creatures? [^.]*gets? \\+.*")) {
                return "buff";
            }
            if (o.matches("(?s).*\\bcreates? .*token.*")) {
                return "tokens";
            }
            if (o.contains("from your graveyard")) {
                return "recursion";
            }
            return "other";
        }

        boolean kw(String... keywords) {
            for (String k : keywords) {
                if (rules.hasStartOfKeyword(k)) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final Map<String, double[]> simElo = new HashMap<>();  // card -> {sum of deck Elo, decks}
    private static final Map<String, Integer> cubeRank = new HashMap<>();
    private static int cubeSize = 1;
    private static final Map<String, Double> setPct = new HashMap<>();
    private static final Set<String> restrictedCards = new HashSet<>();
    private static final Set<String> restrictedEditions = new HashSet<>();
    private static final Map<String, CardInfo> infoCache = new HashMap<>();
    private static final List<CardInfo> pool = new ArrayList<>();

    /** Card quality 0..1 from three sources: Elo of the rated sim decks that play it, CubeCobra rank, set draft rank. */
    static double quality(String name) {
        double sum = 0, w = 0;
        double[] se = simElo.get(name);
        if (se != null) {
            double avg = (se[0] + 2 * 1500) / (se[1] + 2);
            double ww = 1.2 * Math.min(se[1], 6) / 6.0;
            sum += ww / (1 + Math.exp(-(avg - 1500) / 120.0));
            w += ww;
        }
        Integer r = cubeRank.get(name);
        //the cube list favors constructed synergy cards, the draft ranks stand alone power (what the AI plays well)
        if (r != null) {
            sum += 0.6 * (1 - 0.6 * (r - 1) / (double) cubeSize);
            w += 0.6;
        } else if (se != null || setPct.containsKey(name)) {
            sum += 0.3 * 0.3; //not in the 4000 card cube list: a mild penalty
            w += 0.3;
        }
        Double p = setPct.get(name);
        if (p != null) {
            sum += p;
            w += 1;
        }
        return w == 0 ? 0.3 : sum / w;
    }

    static CardInfo info(String name) {
        return infoCache.computeIfAbsent(name, n -> {
            CardRules r = StaticData.instance().getCommonCards().getRules(n, true);
            return r == null ? null : new CardInfo(r, quality(r.getName()));
        });
    }

    private static void loadQualityData(File panelFile, File poolDir) throws IOException {
        //every rated sim deck: its cards get the deck's Elo
        for (String line : Files.readAllLines(panelFile.toPath(), StandardCharsets.UTF_8)) {
            String[] p = line.split("\\|");
            if (p.length < 2) {
                continue;
            }
            File f = new File(poolDir, p[0]);
            if (!f.isFile()) {
                continue;
            }
            double elo = Double.parseDouble(p[1]);
            Set<String> names = new HashSet<>();
            String section = "";
            for (String l : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                if (l.startsWith("[")) {
                    section = l.toLowerCase(Locale.ROOT);
                    continue;
                }
                if (!section.equals("[main]")) {
                    continue;
                }
                Matcher m = Pattern.compile("^\\s*\\d+\\s+([^|]+)").matcher(l);
                if (m.find()) {
                    names.add(m.group(1).trim());
                }
            }
            for (String n : names) {
                double[] a = simElo.computeIfAbsent(n, k -> new double[2]);
                a[0] += elo;
                a[1] += 1;
            }
        }
        File draft = new File(resCommon, "../../draft");
        File cube = new File(draft, "rankings_cubecobra.txt");
        if (cube.isFile()) {
            for (String l : Files.readAllLines(cube.toPath(), StandardCharsets.UTF_8)) {
                Matcher m = Pattern.compile("^#(\\d+)\\|([^|]+)\\|").matcher(l);
                if (m.find()) {
                    int r = Integer.parseInt(m.group(1));
                    cubeRank.putIfAbsent(m.group(2).trim(), r);
                    cubeSize = Math.max(cubeSize, r);
                }
            }
        }
        File[] rnk = new File(draft, "rankings").listFiles((dd, n) -> n.endsWith(".rnk"));
        if (rnk != null) {
            for (File f : rnk) {
                List<String[]> rows = new ArrayList<>();
                for (String l : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                    Matcher m = Pattern.compile("^#(\\d+)\\|([^|]+)\\|").matcher(l);
                    if (m.find()) {
                        rows.add(new String[] {m.group(1), m.group(2).trim()});
                    }
                }
                for (String[] row : rows) {
                    double pct = 1 - (Integer.parseInt(row[0]) - 1) / (double) rows.size();
                    setPct.merge(row[1], pct, Math::max);
                }
            }
        }
        say("quality data: " + simElo.size() + " cards in rated decks, " + cubeRank.size() + " cube ranks, "
                + setPct.size() + " set ranks");
    }

    private static void loadRestrictions() throws IOException {
        String json = new String(Files.readAllBytes(new File(resCommon, "config.json").toPath()), StandardCharsets.UTF_8);
        for (String[] kv : new String[][] {{"restrictedCards", "c"}, {"restrictedEditions", "e"}}) {
            Matcher m = Pattern.compile("\"" + kv[0] + "\"\\s*:\\s*\\[(.*?)\\]", Pattern.DOTALL).matcher(json);
            if (m.find()) {
                Matcher q = Pattern.compile("\"([^\"]+)\"").matcher(m.group(1));
                while (q.find()) {
                    (kv[1].equals("c") ? restrictedCards : restrictedEditions).add(q.group(1).trim());
                }
            }
        }
        say("restricted: " + restrictedCards.size() + " cards, " + restrictedEditions.size() + " editions");
    }

    private static final Set<CardEdition.Type> PRINTING_TYPES = Set.of(CardEdition.Type.CORE, CardEdition.Type.EXPANSION,
            CardEdition.Type.DRAFT, CardEdition.Type.REPRINT, CardEdition.Type.COMMANDER, CardEdition.Type.DUEL_DECK,
            CardEdition.Type.STARTER, CardEdition.Type.BOXED_SET, CardEdition.Type.MULTIPLAYER);

    /** Universes Beyond sets: their cards (Doctor Who, Fallout...) break the fantasy world's flavor. */
    private static final Set<String> OTHER_WORLDS = new HashSet<>(List.of("WHO", "40K", "PIP", "LTR", "LTC", "ACR",
            "FIN", "FIC", "SPM", "SPE", "TLA", "TLE", "TMT", "TMC", "BOT", "REX", "MSH", "MSC", "HOB"));

    /** The newest printing in an edition the Adventure allows (not restricted, not funny/online), or null. */
    private static PaperCard allowedPrinting(String name) {
        CardDb db = StaticData.instance().getCommonCards();
        PaperCard best = null;
        java.util.Date bestDate = null;
        for (PaperCard pc : db.getAllCards(name)) {
            if (restrictedEditions.contains(pc.getEdition()) || OTHER_WORLDS.contains(pc.getEdition())) {
                continue;
            }
            CardEdition ed = StaticData.instance().getEditions().get(pc.getEdition());
            if (ed == null || !PRINTING_TYPES.contains(ed.getType())) {
                continue;
            }
            if (best == null || (ed.getDate() != null && bestDate != null && ed.getDate().after(bestDate))) {
                best = pc;
                bestDate = ed.getDate();
            }
        }
        return best;
    }

    /** All cards a deck may take in: nonland, AI playable, not restricted, with an allowed printing. */
    private static void buildPool() {
        for (PaperCard pc : StaticData.instance().getCommonCards().getUniqueCards()) {
            CardRules r = pc.getRules();
            String n = r.getName();
            CardType t = r.getType();
            if (r.isUnsupported() || r.isCustom() || t.isLand() || t.isConspiracy() || t.isScheme() || t.isPlane()
                    || t.isPhenomenon() || t.isVanguard() || t.isDungeon() || t.isAttraction() || t.isContraption()
                    || t.isStickers()) {
                continue;
            }
            if (r.getAiHints().getRemAIDecks() || r.getAiHints().getRemRandomDecks() || restrictedCards.contains(n)
                    || n.startsWith("A-")) {
                continue;
            }
            String o = r.getOracleText() == null ? "" : r.getOracleText().toLowerCase(Locale.ROOT);
            if (o.contains("ante") && o.matches("(?s).*\\bante\\b.*") || o.contains("commander") || o.contains("sticker")
                    //tutors and combo pieces the AI plays poorly
                    || o.contains("search your library for a card") || o.contains("you win the game")
                    || o.contains("extra turn") || r.hasStartOfKeyword("Storm")) {
                continue;
            }
            PaperCard printing = allowedPrinting(n);
            if (printing == null) {
                continue;
            }
            CardInfo ci = info(n);
            if (ci == null) {
                continue;
            }
            ci.printing = printing;
            pool.add(ci);
        }
        say("card pool: " + pool.size() + " AI playable nonland cards with an allowed printing");
    }

    // ---------------------------------------------------------------- theme

    private static final Map<String, Predicate<CardInfo>> MECH = new LinkedHashMap<>();
    private static final Map<String, Double> MECH_MIN = new HashMap<>();

    static {
        mech("Flying", 0.35, c -> c.kw("Flying"));
        mech("+1/+1 counters", 0.3, c -> c.oracle.contains("+1/+1 counter"));
        mech("Tokens", 0.3, c -> c.oracle.matches("(?s).*\\bcreates? .*token.*"));
        mech("Artifacts", 0.35, c -> c.type.isArtifact() || c.oracle.contains("artifact"));
        mech("Enchantments", 0.35, c -> c.type.isEnchantment() || c.oracle.contains("enchantment"));
        mech("Graveyard", 0.35, c -> c.oracle.contains("graveyard")
                || c.kw("Flashback", "Unearth", "Escape", "Embalm", "Eternalize", "Delve", "Disturb", "Scavenge", "Dredge"));
        mech("Spells", 0.55, c -> c.type.isInstant() || c.type.isSorcery() || c.oracle.contains("instant or sorcery")
                || c.kw("Prowess"));
        mech("Lifegain", 0.3, c -> c.kw("Lifelink") || c.oracle.matches("(?s).*\\bgains? \\d* ?life.*")
                || c.oracle.contains("gain life") || c.oracle.contains("you gain"));
        mech("Poison", 0.25, c -> c.kw("Infect", "Toxic", "Poisonous") || c.oracle.contains("poison counter"));
        mech("Sacrifice", 0.3, c -> c.oracle.contains("sacrifice a") || c.oracle.contains("sacrifice another"));
        mech("Discard", 0.3, c -> c.oracle.contains("discard"));
        mech("Lands", 0.3, c -> c.oracle.contains("landfall") || c.oracle.contains("additional land")
                || c.oracle.contains("search your library for a basic land"));
        mech("Deathtouch", 0.3, c -> c.kw("Deathtouch"));
        mech("Equipment", 0.3, c -> c.type.isEquipment() || c.oracle.contains("equipped creature"));
        mech("Auras", 0.3, c -> c.type.isAura() || c.oracle.contains("enchanted creature"));
        mech("Mill", 0.3, c -> c.oracle.matches("(?s).*\\bmills?\\b.*"));
        mech("Counterspells", 0.3, c -> c.oracle.contains("counter target"));
    }

    private static void mech(String name, double min, Predicate<CardInfo> p) {
        MECH.put(name, p);
        MECH_MIN.put(name, min);
    }

    static final class Theme {
        String tribe;               // creature type, or null
        boolean strict;             // a real tribal deck: every creature slot takes only the tribe
        Pattern tribeText;          // the type (or its plural) in rules text
        final List<String> mechanics = new ArrayList<>();
        String label;

        boolean onTheme(CardInfo c) {
            if (tribe != null) {
                return c.type.hasCreatureType(tribe) || (c.creature() && c.kw("Changeling")) || tribeText.matcher(c.oracle).find();
            }
            for (String m : mechanics) {
                if (MECH.get(m).test(c)) {
                    return true;
                }
            }
            return mechanics.isEmpty(); //colors only: every card in the colors fits
        }

        boolean mentionsTribe(CardInfo c) {
            return tribe != null && tribeText.matcher(c.oracle).find();
        }
    }

    private static Pattern tribePattern(String tribe) {
        String t = tribe.toLowerCase(Locale.ROOT);
        Set<String> forms = new HashSet<>(List.of(t, t + "s", t + "es"));
        if (t.endsWith("f")) {
            forms.add(t.substring(0, t.length() - 1) + "ves");
        }
        if (t.equals("mouse")) {
            forms.add("mice");
        }
        if (t.equals("ox")) {
            forms.add("oxen");
        }
        if (t.equals("fungus")) {
            forms.add("fungi");
        }
        return Pattern.compile("\\b(" + String.join("|", forms) + ")\\b");
    }

    private static String capitalize(String w) {
        return w.isEmpty() ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1);
    }

    private static String singular(String w) {
        if (w.endsWith("ves")) {
            return w.substring(0, w.length() - 3) + "f";
        }
        if (w.endsWith("ies")) {
            return w.substring(0, w.length() - 3) + "y";
        }
        if (w.endsWith("s") && w.length() > 3) {
            return w.substring(0, w.length() - 1);
        }
        return w;
    }

    // ---------------------------------------------------------------- enemies

    static final class Enemy {
        String name, slug, deckPath, hints, sprite;
        int target, listedElo;
        Deck original;
        byte colors;
        Theme theme;
        final Set<String> locked = new HashSet<>();
        final Map<String, String> lockReason = new LinkedHashMap<>();
        List<CardInfo> colorPool;
        List<String> panel, finalPanel;
        String incumbent;           // deck file of the current best
        final Map<String, Deck> variants = new HashMap<>();
        final List<String> swapLog = new ArrayList<>();
        final Map<String, List<String>> swapsOf = new HashMap<>();
        final Set<String> seen = new HashSet<>();
        boolean done;
        String status = "";
        int generation;
        double origShare;
    }

    /** Elo of every panel deck file. */
    private static final Map<String, Double> ratedElo = new HashMap<>();
    private static final List<String> ratedDecks = new ArrayList<>();
    /** results: deck file -> panel deck file -> {wins, losses, draws}. */
    private static final Map<String, Map<String, int[]>> results = new HashMap<>();

    public static void run(String[] args) {
        try {
            runChecked(args);
        } catch (Exception e) {
            e.printStackTrace();
            say("FAILED: " + e);
        }
        if (log != null) {
            log.close();
        }
        System.out.flush();
        System.exit(0);
    }

    private static void runChecked(String[] args) throws Exception {
        cfg = new Properties();
        try (InputStreamReader r = new InputStreamReader(new FileInputStream(args[1]), StandardCharsets.UTF_8)) {
            cfg.load(r);
        }
        work = new File(s("work", "."));
        decksDir = new File(work, "decks");
        queueDir = new File(work, "queue");
        resCommon = new File(s("res", "res/adventure/common"));
        decksDir.mkdirs();
        queueDir.mkdirs();
        new File(work, "report").mkdirs();
        log = new PrintWriter(new java.io.FileWriter(new File(work, "log.txt"), StandardCharsets.UTF_8, true));
        rnd = new Random(Long.parseLong(s("seed", "1")));
        final boolean dryRun = Boolean.parseBoolean(s("dryRun", "false"));
        say("themeopt start " + new java.util.Date());

        FModel.initialize(null, null);
        File panelFile = new File(s("panel", ""));
        File poolDir = new File(s("poolDir", ""));
        for (String line : Files.readAllLines(panelFile.toPath(), StandardCharsets.UTF_8)) {
            String[] p = line.split("\\|");
            if (p.length >= 3 && Integer.parseInt(p[2]) >= i("panelMinGames", 40) && new File(poolDir, p[0]).isFile()) {
                ratedElo.put(p[0], Double.parseDouble(p[1]));
                ratedDecks.add(p[0]);
            }
        }
        ratedDecks.sort(Comparator.comparingDouble(ratedElo::get));
        loadRestrictions();
        loadQualityData(panelFile, poolDir);
        buildPool();

        List<Enemy> enemies = new ArrayList<>();
        for (String line : Files.readAllLines(new File(s("enemies", "")).toPath(), StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] p = line.split("\t", -1);
            Enemy e = new Enemy();
            e.name = p[0];
            e.deckPath = p[1];
            e.target = Integer.parseInt(p[2]);
            e.listedElo = p[3].isEmpty() ? 1500 : Integer.parseInt(p[3]);
            e.hints = p.length > 4 ? p[4] : "";
            e.sprite = p.length > 5 ? p[5] : "";
            e.slug = e.name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
            e.original = DeckSerializer.fromFile(new File(resCommon, e.deckPath));
            if (e.original == null) {
                say("SKIP " + e.name + ": cannot read " + e.deckPath);
                continue;
            }
            analyze(e);
            enemies.add(e);
        }
        for (Enemy e : enemies) {
            say(describe(e));
        }
        if (dryRun) {
            for (Enemy e : enemies) {
                for (int k = 0; k < 3; k++) {
                    Deck v = mutate(e, e.original, "dry" + k, 3);
                    say("  sample variant " + k + ": " + (v == null ? "none" : String.join("; ", e.swapsOf.get(e.slug + "__dry" + k + ".dck"))));
                }
            }
            return;
        }
        optimize(enemies);
    }

    // ---------------------------------------------------------------- analysis

    private static void analyze(Enemy e) {
        CardPool main = e.original.getMain();
        int colors = 0, creatureCopies = 0, nonland = 0;
        Map<String, Integer> typeCopies = new TreeMap<>();
        Map<String, Integer> mechCopies = new LinkedHashMap<>();
        for (Map.Entry<PaperCard, Integer> en : main) {
            CardInfo c = info(en.getKey().getName());
            if (c == null || c.type.isLand()) {
                continue;
            }
            int n = en.getValue();
            nonland += n;
            colors |= c.colors;
            if (c.creature() || c.type.isKindred()) {
                if (c.creature()) {
                    creatureCopies += n;
                }
                if (!c.kw("Changeling")) {
                    for (String t : c.type.getCreatureTypes()) {
                        typeCopies.merge(t, n, Integer::sum);
                    }
                }
            }
            for (Map.Entry<String, Predicate<CardInfo>> m : MECH.entrySet()) {
                if (m.getValue().test(c)) {
                    mechCopies.merge(m.getKey(), n, Integer::sum);
                }
            }
        }
        e.colors = (byte) colors;

        //hints: words of the enemy's name, sprite, quest tags and reward subtypes
        Set<String> hintWords = new HashSet<>();
        for (String w : (e.name + " " + e.hints + " " + e.sprite).toLowerCase(Locale.ROOT).split("[^a-z]+")) {
            if (w.length() >= 3) {
                hintWords.add(w);
                hintWords.add(singular(w));
            }
        }
        String spriteFile = e.sprite.toLowerCase(Locale.ROOT).replaceAll(".*/", "").replace(".atlas", "");
        String bestType = null;
        double bestScore = 0;
        for (Map.Entry<String, Integer> t : typeCopies.entrySet()) {
            String lt = t.getKey().toLowerCase(Locale.ROOT);
            boolean hinted = hintWords.contains(lt) || (lt.length() >= 3 && spriteFile.contains(lt));
            double score = t.getValue() * (hinted ? 2.0 : 1.0);
            if (score > bestScore) {
                bestScore = score;
                bestType = t.getKey();
            }
        }
        Theme th = new Theme();
        if (bestType != null) {
            int copies = typeCopies.get(bestType);
            String lt = bestType.toLowerCase(Locale.ROOT);
            boolean hinted = hintWords.contains(lt) || spriteFile.contains(lt);
            if (copies >= 6 && (copies >= 0.3 * creatureCopies || hinted && copies >= 4)) {
                th.tribe = bestType;
                th.tribeText = tribePattern(bestType);
                th.strict = true;
            } else if (hinted && copies >= 3) {
                //a "Minor Demon" with a few Demons: they stay Demons, other creatures may be any good creature
                th.tribe = bestType;
                th.tribeText = tribePattern(bestType);
            }
        }
        if (th.tribe == null) {
            final int nl = Math.max(1, nonland);
            mechCopies.entrySet().stream()
                    .filter(m -> m.getValue() >= MECH_MIN.get(m.getKey()) * nl)
                    .sorted((a, b) -> Double.compare(b.getValue() / MECH_MIN.get(b.getKey()), a.getValue() / MECH_MIN.get(a.getKey())))
                    .limit(2).forEach(m -> th.mechanics.add(m.getKey()));
        }
        th.label = th.tribe != null ? (th.strict ? "tribe " : "light tribe ") + th.tribe
                : !th.mechanics.isEmpty() ? "mechanics " + String.join(" + ", th.mechanics) : "colors only";
        e.theme = th;

        //locked (signature) cards
        Set<String> nameWords = new HashSet<>();
        Set<String> generic = Set.of("the", "lord", "king", "elite", "ancient", "greater", "minor", "lesser", "adult",
                "young", "great", "high", "dark", "wild", "giant", "weak", "big", "small", "black", "white", "blue", "red",
                "green", "warrior", "soldier", "knight", "wizard", "master", "captain", "boss", "queen", "chief", "elder");
        for (String w : e.name.toLowerCase(Locale.ROOT).split("[^a-z]+")) {
            //a creature type in the name ("Vampire Lord") is the theme, not a signature: it would lock every Vampire
            if (w.length() >= 4 && !generic.contains(w) && !CardType.isACreatureType(capitalize(singular(w)))
                    && !CardType.isACreatureType(capitalize(w))) {
                nameWords.add(w);
            }
        }
        List<Map.Entry<PaperCard, Integer>> themed = new ArrayList<>();
        int onTheme = 0;
        for (Map.Entry<PaperCard, Integer> en : main) {
            CardInfo c = info(en.getKey().getName());
            if (c == null) {
                lock(e, en.getKey().getName(), "unknown card");
                continue;
            }
            if (c.type.isLand()) {
                lock(e, c.name, "land");
                continue;
            }
            //named characters of the theme (Grolnok, Yargle...) and planeswalkers stay; off-theme legendaries may go
            if (c.type.isPlaneswalker()) {
                lock(e, c.name, "planeswalker");
            } else if (c.type.isLegendary() && th.onTheme(c) && (th.tribe != null || !th.mechanics.isEmpty())) {
                lock(e, c.name, "legendary " + (th.tribe != null ? th.tribe : "theme card"));
            }
            for (String w : nameWords) {
                if (c.name.toLowerCase(Locale.ROOT).contains(w)) {
                    lock(e, c.name, "named like the enemy");
                }
            }
            if (th.onTheme(c)) {
                onTheme += en.getValue();
                themed.add(en);
            }
        }
        e.origShare = onTheme / (double) Math.max(1, nonland);
        {
            themed.sort((a, b) -> {
                int c = Integer.compare(b.getValue(), a.getValue());
                if (c != 0) {
                    return c;
                }
                c = Integer.compare(rarityRank(b.getKey().getRarity()), rarityRank(a.getKey().getRarity()));
                return c != 0 ? c : Double.compare(info(b.getKey().getName()).q, info(a.getKey().getName()).q);
            });
            int k = 0;
            for (Map.Entry<PaperCard, Integer> en : themed) {
                if (e.locked.contains(en.getKey().getName())) {
                    continue;
                }
                lock(e, en.getKey().getName(), "signature " + (th.tribe != null ? th.tribe : "theme") + " card");
                if (++k >= i("signatureCards", 2)) {
                    break;
                }
            }
        }

        //the cards this deck may take in: its colors only
        e.colorPool = new ArrayList<>();
        for (CardInfo c : pool) {
            if ((c.identity & ~e.colors) == 0) {
                e.colorPool.add(c);
            }
        }
    }

    private static void lock(Enemy e, String name, String reason) {
        if (e.locked.add(name)) {
            e.lockReason.put(name, reason);
        }
    }

    private static int rarityRank(CardRarity r) {
        if (r == CardRarity.MythicRare) {
            return 4;
        }
        if (r == CardRarity.Rare) {
            return 3;
        }
        if (r == CardRarity.Uncommon || r == CardRarity.Special) {
            return 2;
        }
        return 1;
    }

    private static String colorString(byte mask) {
        StringBuilder sb = new StringBuilder();
        String[] l = {"W", "U", "B", "R", "G"};
        for (int k = 0; k < 5; k++) {
            if ((mask & (1 << k)) != 0) {
                sb.append(l[k]);
            }
        }
        return sb.length() == 0 ? "C" : sb.toString();
    }

    private static String describe(Enemy e) {
        StringBuilder sb = new StringBuilder();
        sb.append(e.name).append(" (").append(e.deckPath).append(", listed Elo ").append(e.listedElo)
                .append(", target ").append(e.target).append("): colors ").append(colorString(e.colors))
                .append(", theme ").append(e.theme.label)
                .append(String.format(Locale.ROOT, ", on-theme share %.0f%%", 100 * e.origShare))
                .append(", pool in colors ").append(e.colorPool.size()).append("\n  locked: ");
        List<String> l = new ArrayList<>();
        for (Map.Entry<String, String> en : e.lockReason.entrySet()) {
            if (!en.getValue().equals("land")) {
                l.add(en.getKey() + " (" + en.getValue() + ")");
            }
        }
        sb.append(l.isEmpty() ? "lands only" : String.join(", ", l) + ", lands");
        return sb.toString();
    }

    // ---------------------------------------------------------------- mutation

    static final class Slot {
        PaperCard card;
        CardInfo info;
        int count;
        boolean onTheme;
    }

    private static List<Slot> slots(Enemy e, Deck deck) {
        List<Slot> list = new ArrayList<>();
        for (Map.Entry<PaperCard, Integer> en : deck.getMain()) {
            String n = en.getKey().getName();
            CardInfo c = info(n);
            if (c == null || e.locked.contains(n) || c.type.isLand()) {
                continue;
            }
            Slot sl = new Slot();
            sl.card = en.getKey();
            sl.info = c;
            sl.count = en.getValue();
            sl.onTheme = e.theme.onTheme(c);
            list.add(sl);
        }
        return list;
    }

    private static double share(Enemy e, Deck deck) {
        int on = 0, all = 0;
        for (Map.Entry<PaperCard, Integer> en : deck.getMain()) {
            CardInfo c = info(en.getKey().getName());
            if (c == null || c.type.isLand()) {
                continue;
            }
            all += en.getValue();
            if (e.theme.onTheme(c)) {
                on += en.getValue();
            }
        }
        return on / (double) Math.max(1, all);
    }

    /** A variant of {@code base} with a few unlocked slots swapped for better rated fitting cards, or null. */
    private static Deck mutate(Enemy e, Deck base, String tag, int maxSwaps) {
        final double minShare = d("minThemeShare", 0.4);
        final boolean tribal = e.theme.strict;
        for (int attempt = 0; attempt < 20; attempt++) {
            Deck v = new Deck(base, e.slug + "__" + tag);
            List<Slot> sl = slots(e, v);
            if (sl.isEmpty()) {
                return null;
            }
            int swaps = 1 + rnd.nextInt(Math.max(1, maxSwaps));
            Set<String> names = new HashSet<>();
            for (Map.Entry<PaperCard, Integer> en : v.getMain()) {
                names.add(en.getKey().getName());
            }
            List<String> done = new ArrayList<>();
            for (int k = 0; k < swaps && !sl.isEmpty(); k++) {
                //weaker cards are swapped first
                double tot = 0;
                for (Slot s : sl) {
                    tot += 1.05 - s.info.q;
                }
                double x = rnd.nextDouble() * tot;
                Slot s = sl.get(sl.size() - 1);
                for (Slot c : sl) {
                    x -= 1.05 - c.info.q;
                    if (x <= 0) {
                        s = c;
                        break;
                    }
                }
                sl.remove(s);
                double shareNow = share(e, v);
                boolean needTheme = s.onTheme || (tribal && s.info.creature()) || shareNow < minShare;
                int lo = s.info.cmc - 1, hi = s.info.cmc + (s.info.cmc >= 5 ? 2 : 1);
                if (s.info.cmc >= 6) {
                    lo = s.info.cmc - 2;
                }
                List<CardInfo> cands = new ArrayList<>();
                for (CardInfo c : e.colorPool) {
                    if (names.contains(c.name) || !c.role().equals(s.info.role()) || c.cmc < lo || c.cmc > hi
                            || c.q < s.info.q + 0.02 || (c.type.isLegendary() && s.count > 2)
                            //colored cards stay colored: no colorless filler unless the deck is about artifacts
                            || (s.info.colors != 0 && c.colors == 0 && !e.theme.mechanics.contains("Artifacts"))
                            || (needTheme && !e.theme.onTheme(c))) {
                        continue;
                    }
                    cands.add(c);
                }
                if (cands.isEmpty()) {
                    continue;
                }
                cands.sort((a, b) -> Double.compare(b.q, a.q));
                List<CardInfo> top = cands.subList(0, Math.min(30, cands.size()));
                double wt = 0;
                double[] w = new double[top.size()];
                for (int j = 0; j < top.size(); j++) {
                    w[j] = Math.pow(top.get(j).q, 4) * (e.theme.mentionsTribe(top.get(j)) ? 1.5 : 1);
                    wt += w[j];
                }
                double y = rnd.nextDouble() * wt;
                CardInfo pick = top.get(top.size() - 1);
                for (int j = 0; j < top.size(); j++) {
                    y -= w[j];
                    if (y <= 0) {
                        pick = top.get(j);
                        break;
                    }
                }
                v.getMain().remove(s.card, s.count);
                v.getMain().add(pick.printing, s.count);
                names.add(pick.name);
                done.add(s.count + " " + s.info.name + " -> " + pick.name);
            }
            if (done.isEmpty()) {
                continue;
            }
            String sig = signature(v);
            if (!e.seen.add(sig)) {
                continue;
            }
            e.swapsOf.put(v.getName() + ".dck", done);
            return v;
        }
        return null;
    }

    private static String signature(Deck d) {
        List<String> l = new ArrayList<>();
        for (Map.Entry<PaperCard, Integer> en : d.getMain()) {
            l.add(en.getValue() + " " + en.getKey().getName());
        }
        Collections.sort(l);
        return String.join("|", l);
    }

    // ---------------------------------------------------------------- rating

    /** Panel of {@code size} rated decks spread evenly over [lo, hi], leaving out {@code exclude}. */
    private static List<String> panel(double lo, double hi, int size, Collection<String> exclude, String own) {
        List<String> in = new ArrayList<>();
        for (String dk : ratedDecks) {
            double el = ratedElo.get(dk);
            if (el >= lo && el <= hi && !exclude.contains(dk) && !dk.equals(own)) {
                in.add(dk);
            }
        }
        List<String> out = new ArrayList<>();
        if (in.size() <= size) {
            out.addAll(in);
        } else {
            for (int k = 0; k < size; k++) {
                out.add(in.get((int) Math.round(k * (in.size() - 1) / (double) (size - 1))));
            }
        }
        for (String dk : out) {
            copyToDecks(dk);
        }
        return out;
    }

    private static void copyToDecks(String file) {
        File dst = new File(decksDir, file);
        if (!dst.exists()) {
            try {
                Files.copy(new File(s("poolDir", ""), file).toPath(), dst.toPath());
            } catch (IOException ex) {
                throw new RuntimeException(ex);
            }
        }
    }

    /** Maximum likelihood Elo from the games against rated decks, with one virtual draw pair at 1500 as prior. */
    static double elo(String deck) {
        Map<String, int[]> r = results.getOrDefault(deck, Map.of());
        double lo = 400, hi = 2800;
        for (int it = 0; it < 60; it++) {
            double x = (lo + hi) / 2, f = 0;
            f += 2 / (1 + Math.pow(10, (1500 - x) / 400)) - 1;
            for (Map.Entry<String, int[]> en : r.entrySet()) {
                int[] g = en.getValue();
                double n = g[0] + g[1] + g[2];
                double p = 1 / (1 + Math.pow(10, (ratedElo.get(en.getKey()) - x) / 400));
                f += n * p - (g[0] + g[2] / 2.0);
            }
            if (f > 0) {
                hi = x;
            } else {
                lo = x;
            }
        }
        return (lo + hi) / 2;
    }

    static int games(String deck) {
        int n = 0;
        for (int[] g : results.getOrDefault(deck, Map.of()).values()) {
            n += g[0] + g[1] + g[2];
        }
        return n;
    }

    private static int jobSeq = 0;

    /** Plays every pair (deck file vs panel deck file), repeated {@code reps} times, and records the results. */
    private static void play(List<String[]> pairs, int reps, String what) throws Exception {
        if (pairs.isEmpty()) {
            return;
        }
        List<String> lines = new ArrayList<>();
        for (int r = 0; r < reps; r++) {
            for (String[] p : pairs) {
                lines.add(p[0] + "|" + p[1]);
            }
        }
        Collections.shuffle(lines, rnd);
        final long t0 = System.currentTimeMillis();
        List<String> got = new ArrayList<>();
        List<String> todo = lines;
        //a pairing claimed by a worker that died (out of memory) never comes back: after 10 minutes without any
        //result the missing pairings go out again as a new job, at most twice
        for (int attempt = 0; attempt < 3 && !todo.isEmpty(); attempt++) {
            final String job = String.format(Locale.ROOT, "%04d", ++jobSeq);
            new File(queueDir, job + ".job.claims").mkdirs();
            File tmp = new File(queueDir, job + ".tmp");
            Files.write(tmp.toPath(), todo, StandardCharsets.UTF_8);
            if (!tmp.renameTo(new File(queueDir, job + ".job"))) {
                throw new IOException("cannot publish job " + job);
            }
            long lastProgress = System.currentTimeMillis();
            int lastCount = -1;
            List<String> jobGot = new ArrayList<>();
            while (true) {
                jobGot.clear();
                File[] outs = queueDir.listFiles((dd, n) -> n.startsWith(job + ".job.w") && n.endsWith(".out"));
                if (outs != null) {
                    for (File o : outs) {
                        for (String g : Files.readAllLines(o.toPath(), StandardCharsets.UTF_8)) {
                            if (g.split("\\|").length == 6) {
                                jobGot.add(g);
                            }
                        }
                    }
                }
                if (jobGot.size() >= todo.size()) {
                    break;
                }
                if (jobGot.size() != lastCount) {
                    lastCount = jobGot.size();
                    lastProgress = System.currentTimeMillis();
                } else if (System.currentTimeMillis() - lastProgress > d("stallMinutes", 10) * 60_000L) {
                    say("  job " + job + ": no progress for " + s("stallMinutes", "10") + " min at " + jobGot.size() + "/" + todo.size());
                    break;
                }
                Thread.sleep(2000);
            }
            got.addAll(jobGot);
            Set<Integer> doneIdx = new HashSet<>();
            for (String g : jobGot) {
                doneIdx.add(Integer.parseInt(g.split("\\|")[0]));
            }
            List<String> missing = new ArrayList<>();
            for (int k = 0; k < todo.size(); k++) {
                if (!doneIdx.contains(k)) {
                    missing.add(todo.get(k));
                }
            }
            todo = missing;
        }
        if (!todo.isEmpty()) {
            say("  " + todo.size() + " pairings never came back, going on without them");
        }
        int failed = 0;
        for (String g : got) {
            String[] p = g.split("\\|");
            if (p.length != 6) {
                continue;
            }
            int wa = Integer.parseInt(p[3]), wb = Integer.parseInt(p[4]), dr = Integer.parseInt(p[5]);
            if (dr < 0) {
                failed++;
                continue;
            }
            int[] acc = results.computeIfAbsent(p[1], k -> new HashMap<>()).computeIfAbsent(p[2], k -> new int[3]);
            acc[0] += wa;
            acc[1] += wb;
            acc[2] += dr;
        }
        say(String.format(Locale.ROOT, "  %s: %d pairings in %.1f min%s", what, lines.size(),
                (System.currentTimeMillis() - t0) / 60000.0, failed > 0 ? " (" + failed + " failed to load)" : ""));
    }

    private static String writeVariant(Deck v) {
        String file = v.getName() + ".dck";
        DeckSerializer.writeDeck(v, new File(decksDir, file));
        return file;
    }

    private static double dist(Enemy e, String deck) {
        return Math.abs(elo(deck) - e.target);
    }

    // ---------------------------------------------------------------- search

    private static void optimize(List<Enemy> enemies) throws Exception {
        final int gens = i("generations", 4), cands = i("candidates", 6), panelSize = i("panelSize", 12);
        final double tol = d("tolerance", 40), margin = d("margin", 25);
        List<String[]> pairs = new ArrayList<>();
        for (Enemy e : enemies) {
            String own = e.original.getName();
            double lo = Math.min(e.listedElo, e.target) - 200, hi = Math.max(e.listedElo, e.target) + 200;
            e.panel = panel(lo, hi, panelSize, List.of(), "adv__" + e.deckPath.replace("decks/", "").replace("/", "__"));
            e.finalPanel = panel(lo - 50, hi + 50, i("finalPanelSize", 20), e.panel,
                    "adv__" + e.deckPath.replace("decks/", "").replace("/", "__"));
            Deck orig = new Deck(e.original, e.slug + "__orig");
            e.incumbent = writeVariant(orig);
            e.variants.put(e.incumbent, orig);
            e.seen.add(signature(orig));
            if (e.listedElo > e.target + tol) {
                e.done = true;
                e.status = "already above target";
                say(e.name + ": listed Elo " + e.listedElo + " is above the target " + e.target + ", left as is");
                continue;
            }
            for (String p : e.panel) {
                pairs.add(new String[] {e.incumbent, p});
            }
            say(e.name + ": panel " + e.panel.size() + " decks " + Math.round(lo) + ".." + Math.round(hi) + " (own " + own + ")");
        }
        play(pairs, i("initialReps", 4), "originals");
        for (Enemy e : enemies) {
            if (!e.done) {
                say(String.format(Locale.ROOT, "%s: original %.0f over %d games (listed %d, target %d)", e.name,
                        elo(e.incumbent), games(e.incumbent), e.listedElo, e.target));
                if (dist(e, e.incumbent) <= tol) {
                    e.done = true;
                    e.status = "already at target";
                }
            }
        }

        for (int g = 1; g <= gens; g++) {
            //stage A: new variants, two games against each panel deck
            Map<Enemy, List<String>> made = new LinkedHashMap<>();
            pairs.clear();
            for (Enemy e : enemies) {
                if (e.done) {
                    continue;
                }
                e.generation = g;
                List<String> files = new ArrayList<>();
                for (int c = 0; c < cands; c++) {
                    //far from the target: bigger steps
                    double away = dist(e, e.incumbent);
                    Deck v = mutate(e, e.variants.get(e.incumbent), "g" + g + "c" + c, away > 250 ? 5 : away > 120 ? 3 : 2);
                    if (v == null) {
                        continue;
                    }
                    String f = writeVariant(v);
                    e.variants.put(f, v);
                    files.add(f);
                    for (String p : e.panel) {
                        pairs.add(new String[] {f, p});
                    }
                }
                if (files.isEmpty()) {
                    e.done = true;
                    e.status = "no more swaps";
                }
                made.put(e, files);
            }
            if (made.isEmpty()) {
                break;
            }
            play(pairs, i("screenReps", 1), "generation " + g + " screening");
            //stage B: the two best variants (by distance to the target) and the incumbent get more games
            pairs.clear();
            Map<Enemy, List<String>> finalists = new LinkedHashMap<>();
            for (Map.Entry<Enemy, List<String>> en : made.entrySet()) {
                Enemy e = en.getKey();
                List<String> f = new ArrayList<>(en.getValue());
                f.sort(Comparator.comparingDouble(x -> dist(e, x)));
                List<String> top = new ArrayList<>(f.subList(0, Math.min(2, f.size())));
                finalists.put(e, top);
                List<String> all = new ArrayList<>(top);
                all.add(e.incumbent);
                for (String x : all) {
                    for (String p : e.panel) {
                        pairs.add(new String[] {x, p});
                    }
                }
            }
            play(pairs, i("confirmReps", 2), "generation " + g + " confirmation");
            for (Map.Entry<Enemy, List<String>> en : finalists.entrySet()) {
                Enemy e = en.getKey();
                String best = null;
                for (String x : en.getValue()) {
                    if (best == null || dist(e, x) < dist(e, best)) {
                        best = x;
                    }
                }
                double incElo = elo(e.incumbent);
                StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "%s g%d: incumbent %.0f (%d games)",
                        e.name, g, incElo, games(e.incumbent)));
                for (String x : made.get(e)) {
                    sb.append(String.format(Locale.ROOT, " | %s %.0f/%d", x.replaceAll(".*__", "").replace(".dck", ""), elo(x), games(x)));
                }
                say(sb.toString());
                if (best != null && dist(e, best) < dist(e, e.incumbent) - margin) {
                    say(String.format(Locale.ROOT, "  -> takes %s (%.0f): %s", best, elo(best), String.join("; ", e.swapsOf.get(best))));
                    e.swapLog.add(String.format(Locale.ROOT, "generation %d (%.0f -> %.0f): %s", g, incElo, elo(best),
                            String.join("; ", e.swapsOf.get(best))));
                    e.incumbent = best;
                }
                if (dist(e, e.incumbent) <= tol) {
                    e.done = true;
                    e.status = "reached target";
                }
            }
        }

        //final rating of the original and the result against a second, disjoint panel
        pairs.clear();
        for (Enemy e : enemies) {
            if (e.status.equals("already above target")) {
                continue;
            }
            String orig = e.slug + "__orig.dck";
            for (String p : e.finalPanel) {
                pairs.add(new String[] {orig, p});
                if (!e.incumbent.equals(orig)) {
                    pairs.add(new String[] {e.incumbent, p});
                }
            }
        }
        //the final numbers use the final panel only
        results.clear();
        play(pairs, i("finalReps", 4), "final rating");
        writeReports(enemies);
    }

    // ---------------------------------------------------------------- output

    private static void writeReports(List<Enemy> enemies) throws IOException {
        File summary = new File(work, "summary.tsv");
        boolean header = !summary.exists();
        try (PrintWriter sum = new PrintWriter(new java.io.FileWriter(summary, StandardCharsets.UTF_8, true))) {
            if (header) {
                sum.println("enemy\tslug\told_deck\tnew_deck\ttarget\tlisted_elo\telo_before\telo_after\tgames\ttheme\tshare_before\tshare_after\tstatus\tswaps");
            }
            File themedDir = new File(resCommon, "decks/themed");
            themedDir.mkdirs();
            for (Enemy e : enemies) {
                String orig = e.slug + "__orig.dck";
                boolean rated = results.containsKey(orig);
                double before = rated ? elo(orig) : e.listedElo;
                double after = e.incumbent.equals(orig) ? before : elo(e.incumbent);
                Deck best = e.variants.get(e.incumbent);
                String newPath = "";
                String status = e.status.isEmpty() ? "generations used up" : e.status;
                //written only when the disjoint panel confirms the move towards the target
                if (!e.incumbent.equals(orig) && Math.abs(after - e.target) < Math.abs(before - e.target) - d("minGain", 50)) {
                    newPath = "decks/themed/" + e.slug + ".dck";
                    Deck out = new Deck(best, e.slug);
                    DeckSerializer.writeDeck(out, new File(resCommon, newPath));
                } else if (!e.incumbent.equals(orig)) {
                    status += ", not confirmed on the final panel: not written";
                }
                List<String> swaps = new ArrayList<>();
                for (String l : e.swapLog) {
                    swaps.add(l);
                }
                sum.println(String.join("\t", e.name, e.slug, e.deckPath, newPath, String.valueOf(e.target),
                        String.valueOf(e.listedElo), String.valueOf(Math.round(before)), String.valueOf(Math.round(after)),
                        String.valueOf(games(e.incumbent)), e.theme.label,
                        String.format(Locale.ROOT, "%.2f", e.origShare), String.format(Locale.ROOT, "%.2f", share(e, best)),
                        status, String.join(" / ", swaps)));
                try (PrintWriter w = new PrintWriter(new File(work, "report/" + e.slug + ".md"), StandardCharsets.UTF_8)) {
                    w.println("# " + e.name);
                    w.println();
                    w.println(describe(e).replace("\n  ", "\n\n"));
                    w.println();
                    w.println(String.format(Locale.ROOT, "Final panel (%d decks, not used by the search): before %.0f, after %.0f (target %d). Status: %s.",
                            e.finalPanel.size(), before, after, e.target, status));
                    if (!newPath.isEmpty()) {
                        w.println();
                        w.println("Written to `" + newPath + "`.");
                    }
                    w.println();
                    w.println("## Accepted swaps");
                    w.println();
                    if (swaps.isEmpty()) {
                        w.println("none");
                    }
                    for (String l : swaps) {
                        w.println("- " + l);
                    }
                    w.println();
                    w.println("## Decklists (nonland; lands unchanged)");
                    w.println();
                    w.println("| before | after |");
                    w.println("|---|---|");
                    List<String> a = nonland(e.original), b = nonland(best);
                    for (int k = 0; k < Math.max(a.size(), b.size()); k++) {
                        w.println("| " + (k < a.size() ? a.get(k) : "") + " | " + (k < b.size() ? b.get(k) : "") + " |");
                    }
                }
            }
        }
        say("reports written to " + new File(work, "report"));
    }

    private static List<String> nonland(Deck d) {
        List<String> l = new ArrayList<>();
        for (Map.Entry<PaperCard, Integer> en : d.getMain()) {
            CardInfo c = info(en.getKey().getName());
            if (c != null && c.type.isLand()) {
                continue;
            }
            l.add(en.getValue() + " " + en.getKey().getName());
        }
        l.sort(Comparator.comparing(x -> x.replaceFirst("^\\d+ ", "")));
        return l;
    }

}
