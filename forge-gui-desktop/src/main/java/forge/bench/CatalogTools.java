package forge.bench;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import forge.StaticData;
import forge.catalog.CardAttributes;
import forge.catalog.Catalog;
import forge.catalog.CatalogCard;
import forge.catalog.CatalogData;
import forge.catalog.CatalogSet;
import forge.catalog.Printing;
import forge.game.CatalogFormats;
import forge.game.GameFormat;
import forge.model.FModel;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * custom: card catalog tools (docs/custom/catalog.md).
 * <ul>
 *     <li>{@code scryfall-import [--out DIR] [--skip-tags yes] [--skip-oracle yes] [--tags all|a,b]}: downloads Scryfall's oracle cards and community tags into
 *     res/catalog (oracle-ids.csv, tags.csv). Follows Scryfall's API rules: an identifying User-Agent and at most
 *     two requests a second, waiting when told to (429).</li>
 *     <li>{@code catalog-export --out DIR}: writes the catalog (cards, printings, sets, legality, tags) as CSV files.</li>
 * </ul>
 */
final class CatalogTools {
    private CatalogTools() {
    }

    /** Scryfall Tagger "oracle tags" to import; tags Scryfall doesn't know are reported and skipped. */
    static final String[] TAGS = {
            "removal", "creature-removal", "artifact-removal", "enchantment-removal", "land-removal", "removal-exile",
            "board-wipe", "counterspell", "ramp", "mana-rock", "mana-dork", "draw", "card-advantage", "cantrip",
            "tutor", "burn", "lifegain", "discard", "mill", "self-mill", "reanimate", "recursion", "sacrifice-outlet",
            "evasion", "lord", "protection", "graveyard-hate", "bounce", "flicker", "extra-turn", "copy", "threaten"
    };

    private static final String USER_AGENT = "ForgeCatalogImport/0.1";
    private static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(30)).build();
    private static long lastRequest;

    static int scryfallImport(Map<String, String> opt) throws IOException, InterruptedException {
        File out = new File(opt.getOrDefault("out", "forge-gui/res/catalog"));
        out.mkdirs();

        // 1. oracle ids from the bulk "Oracle Cards" file (one entry per card)
        if (!opt.containsKey("skip-oracle"))
            importOracleIds(out);

        // 2. community tags, one search per tag (slow: Scryfall rate-limits searches)
        if (opt.containsKey("skip-tags")) {
            System.out.println("Tags skipped, tags.csv kept");
            return 0;
        }
        return importTags(out, opt.getOrDefault("tags", ""));
    }

    private static void importOracleIds(File out) throws IOException, InterruptedException {
        String bulk = getText("https://api.scryfall.com/bulk-data/oracle_cards");
        // the bulk entry used to offer a JSON array (download_uri); now it offers gzipped JSON lines
        String uri = jsonField(bulk, "jsonl_download_uri");
        boolean lines = uri != null;
        if (uri == null)
            uri = jsonField(bulk, "download_uri");
        if (uri == null)
            throw new IOException("no download uri in Scryfall's answer: " + bulk.substring(0, Math.min(400, bulk.length())));
        Path tmp = Files.createTempFile("scryfall-oracle", ".json");
        try {
            System.out.println("Downloading " + uri);
            download(uri, tmp);
            Map<String, String[]> names = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            InputStream raw = Files.newInputStream(tmp);
            if (uri.endsWith(".gz"))
                raw = new java.util.zip.GZIPInputStream(raw, 1 << 16);
            try (JsonReader r = new JsonReader(new InputStreamReader(raw, StandardCharsets.UTF_8))) {
                r.setLenient(true); // JSON lines: several top-level objects
                if (!lines)
                    r.beginArray();
                while (lines ? r.peek() != JsonToken.END_DOCUMENT : r.hasNext()) {
                    String[] card = readOracleCard(r);
                    if (card != null)
                        names.putIfAbsent(card[1], card);
                }
            }
            try (PrintWriter w = new PrintWriter(new File(out, "oracle-ids.csv"), StandardCharsets.UTF_8)) {
                w.println("oracle_id,name,scryfall_id");
                names.forEach((name, card) -> w.println(card[0] + "," + CatalogData.csv(name) + "," + card[2]));
            }
            System.out.println("Wrote " + names.size() + " oracle ids");
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static int importTags(File out, String tagSpec) throws IOException, InterruptedException {
        List<String> tags = tagList(tagSpec);
        // one line per finished tag, so a long run can stop and resume: tag <TAB> oracle ids separated by spaces
        File partial = new File(out, "tags.partial.txt");
        Map<String, List<String>> done = new TreeMap<>();
        if (partial.isFile())
            for (String line : Files.readAllLines(partial.toPath(), StandardCharsets.UTF_8)) {
                String[] p = line.split("\t", -1);
                if (p.length == 2)
                    done.put(p[0], p[1].isEmpty() ? List.of() : List.of(p[1].split(" ")));
            }
        List<String> skipped = new ArrayList<>();
        long start = System.currentTimeMillis();
        int fetched = 0;
        try (PrintWriter log = new PrintWriter(new java.io.FileWriter(partial, StandardCharsets.UTF_8, true), true)) {
            for (int i = 0; i < tags.size(); i++) {
                String tag = tags.get(i);
                if (done.containsKey(tag))
                    continue;
                List<String> ids = searchTag(tag);
                done.put(tag, ids);
                log.println(tag + "\t" + String.join(" ", ids));
                fetched++;
                if (ids.isEmpty())
                    skipped.add(tag);
                long left = (System.currentTimeMillis() - start) / fetched * (tags.size() - done.size()) / 60000;
                System.out.println("[" + done.size() + "/" + tags.size() + "] " + tag + ": " + ids.size() + " cards (~" + left + " min left)");
            }
        }
        // compact file: one line per card, its tags separated by spaces (tags have none)
        Map<String, TreeSet<String>> byCard = new TreeMap<>();
        int pairs = 0;
        for (String tag : tags)
            for (String id : done.getOrDefault(tag, List.of())) {
                byCard.computeIfAbsent(id, k -> new TreeSet<>()).add(tag);
                pairs++;
            }
        try (PrintWriter w = new PrintWriter(new File(out, "tags.csv"), StandardCharsets.UTF_8)) {
            w.println("oracle_id,tags");
            byCard.forEach((id, t) -> w.println(id + "," + String.join(" ", t)));
        }
        Files.deleteIfExists(partial.toPath());
        System.out.println("Wrote " + pairs + " card tags (" + tags.size() + " tags) on " + byCard.size() + " cards"
                + (skipped.isEmpty() ? "" : "; tags without cards: " + skipped));
        return 0;
    }

    /**
     * The tags to import: "all" for every oracle (function) tag on Scryfall's tag list page, minus the "cycle-*" tags
     * (they only group cards of one cycle); a comma list; or {@link #TAGS} by default.
     */
    private static List<String> tagList(String spec) throws IOException, InterruptedException {
        if (spec.isBlank())
            return List.of(TAGS);
        if (!spec.equals("all"))
            return List.of(spec.split(","));
        String page = getText("https://scryfall.com/docs/tagger-tags");
        TreeSet<String> tags = new TreeSet<>(List.of(TAGS));
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("search[?]q=oracletag%3A([^\"&]+)").matcher(page);
        while (m.find()) {
            String tag = java.net.URLDecoder.decode(m.group(1), StandardCharsets.UTF_8);
            if (!tag.startsWith("cycle-") && tag.matches("[a-z0-9-]+"))
                tags.add(tag);
        }
        System.out.println(tags.size() + " tags on Scryfall's tag list");
        return new ArrayList<>(tags);
    }

    /** The oracle ids of the cards with the tag (all result pages), empty when Scryfall doesn't know it. */
    private static List<String> searchTag(String tag) throws IOException, InterruptedException {
        List<String> ids = new ArrayList<>();
        String next = "https://api.scryfall.com/cards/search?unique=cards&order=name&q="
                + URLEncoder.encode("otag:" + tag, StandardCharsets.UTF_8);
        while (next != null) {
            HttpResponse<String> res = get(next);
            if (res.statusCode() == 404 || res.statusCode() == 400)
                break;
            if (res.statusCode() != 200)
                throw new IOException("Scryfall " + res.statusCode() + " for " + next);
            next = null;
            try (JsonReader r = new JsonReader(new java.io.StringReader(res.body()))) {
                r.beginObject();
                while (r.hasNext()) {
                    String field = r.nextName();
                    if ("data".equals(field)) {
                        r.beginArray();
                        while (r.hasNext()) {
                            String[] card = readOracleCard(r);
                            if (card != null)
                                ids.add(card[0]);
                        }
                        r.endArray();
                    } else if ("next_page".equals(field) && r.peek() == JsonToken.STRING) {
                        next = r.nextString();
                    } else {
                        r.skipValue();
                    }
                }
            }
        }
        return ids;
    }

    /** Reads one Scryfall card object; returns {oracle_id, name, scryfall_id}, or null for tokens, emblems and art cards. */
    private static String[] readOracleCard(JsonReader r) throws IOException {
        String oracleId = null, name = null, layout = null, faceOracleId = null, id = null;
        r.beginObject();
        while (r.hasNext()) {
            switch (r.nextName()) {
                case "oracle_id" -> oracleId = r.nextString();
                case "id" -> id = r.nextString();
                case "name" -> name = r.nextString();
                case "layout" -> layout = r.nextString();
                case "card_faces" -> {
                    r.beginArray();
                    while (r.hasNext()) {
                        r.beginObject();
                        while (r.hasNext()) {
                            if ("oracle_id".equals(r.nextName()) && faceOracleId == null)
                                faceOracleId = r.nextString();
                            else
                                r.skipValue();
                        }
                        r.endObject();
                    }
                    r.endArray();
                }
                default -> r.skipValue();
            }
        }
        r.endObject();
        if (oracleId == null)
            oracleId = faceOracleId; // reversible cards keep their oracle ids on the faces
        if (oracleId == null || name == null || layout == null)
            return null;
        if (layout.equals("token") || layout.equals("double_faced_token") || layout.equals("emblem") || layout.equals("art_series"))
            return null;
        return new String[]{oracleId, name, id == null ? "" : id};
    }

    private static HttpResponse<String> get(String url) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).header("User-Agent", USER_AGENT)
                .header("Accept", "application/json;q=0.9,*/*;q=0.8").timeout(Duration.ofSeconds(60)).GET().build();
        for (int attempt = 1; ; attempt++) {
            throttle();
            HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() != 429 || attempt == 10)
                return res;
            long wait = res.headers().firstValueAsLong("Retry-After").orElse(30);
            System.out.println("Rate limited, waiting " + wait + " s");
            Thread.sleep(wait * 1000);
        }
    }

    private static String getText(String url) throws IOException, InterruptedException {
        HttpResponse<String> res = get(url);
        if (res.statusCode() != 200)
            throw new IOException("Scryfall " + res.statusCode() + " for " + url);
        return res.body();
    }

    private static void download(String url, Path to) throws IOException, InterruptedException {
        throttle();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).header("User-Agent", USER_AGENT)
                .header("Accept", "*/*").timeout(Duration.ofMinutes(10)).GET().build();
        HttpResponse<InputStream> res = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (res.statusCode() != 200)
            throw new IOException("Scryfall " + res.statusCode() + " for " + url);
        try (InputStream in = res.body()) {
            Files.copy(in, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** At most two requests a second: Scryfall's search answers 429 well before its documented 10 a second. */
    private static synchronized void throttle() throws InterruptedException {
        long wait = lastRequest + 600 - System.currentTimeMillis();
        if (wait > 0)
            Thread.sleep(wait);
        lastRequest = System.currentTimeMillis();
    }

    /** A top-level string field of a JSON object, or null. */
    private static String jsonField(String json, String field) throws IOException {
        try (JsonReader r = new JsonReader(new java.io.StringReader(json))) {
            r.beginObject();
            while (r.hasNext()) {
                if (field.equals(r.nextName()) && r.peek() == JsonToken.STRING)
                    return r.nextString();
                r.skipValue();
            }
        }
        return null;
    }

    /**
     * Builds the tag embedding (forge.catalog.TagEmbedding) from the tags on the cards and writes
     * tag-vectors.csv; prints the nearest tags of a few tags to eyeball the result.
     */
    static int catalogEmbed(Map<String, String> opt) throws IOException {
        File out = new File(opt.getOrDefault("out", "res/catalog"));
        int dim = Integer.parseInt(opt.getOrDefault("dim", "64"));
        int minCards = Integer.parseInt(opt.getOrDefault("min-cards", "5"));
        FModel.initialize(null, null);
        Catalog catalog = StaticData.instance().catalog();
        long t0 = System.currentTimeMillis();
        forge.catalog.TagEmbedding e = forge.catalog.TagEmbedding.build(catalog, dim, minCards, 1);
        System.out.println("Tag embedding: " + e.getTags().size() + " tags (on " + minCards + "+ cards) x " + e.getDimension()
                + " in " + (System.currentTimeMillis() - t0) + " ms");
        for (String tag : new String[]{"counterspell", "force-draw", "removal", "ramp", "reanimate", "lifegain"}) {
            List<String> near = new ArrayList<>();
            for (Map.Entry<String, Double> n : e.nearest(tag, 6))
                near.add(n.getKey() + String.format(java.util.Locale.ROOT, " %.2f", n.getValue()));
            System.out.println("  " + tag + " -> " + near);
        }
        out.mkdirs();
        e.save(new File(out, forge.catalog.TagEmbedding.FILE));
        System.out.println("Wrote " + new File(out, forge.catalog.TagEmbedding.FILE));
        return 0;
    }

    static int catalogExport(Map<String, String> opt) throws IOException {
        File out = new File(Bench.require(opt, "out"));
        out.mkdirs();
        FModel.initialize(null, null);
        Catalog catalog = StaticData.instance().catalog();
        CardAttributes attrs = catalog.attributes();

        try (PrintWriter w = new PrintWriter(new File(out, "cards.csv"), StandardCharsets.UTF_8)) {
            w.println("card_id,name,oracle_id,colors,color_identity,mana_value,type,printings,representative_printing_id");
            for (CatalogCard c : catalog.getCards()) {
                w.println(c.getId() + "," + CatalogData.csv(c.getName()) + "," + CatalogData.csv(attrs.getText(CatalogData.ORACLE_ID, c.getId()))
                        + "," + colors(c.getColor()) + "," + colors(c.getColorIdentity()) + "," + c.getManaValue()
                        + "," + CatalogData.csv(c.getType().toString()) + "," + c.getPrintings().size()
                        + "," + (c.getRepresentative() == null ? "" : c.getRepresentative().getId()));
            }
        }
        try (PrintWriter w = new PrintWriter(new File(out, "printings.csv"), StandardCharsets.UTF_8)) {
            w.println("printing_id,card_id,set,collector_number,art_index,rarity,artist,variant,display_name");
            for (Printing p : catalog.getPrintings()) {
                w.println(p.getId() + "," + p.getCard().getId() + "," + CatalogData.csv(p.getSetCode()) + "," + CatalogData.csv(p.getCollectorNumber())
                        + "," + p.getArtIndex() + "," + (p.getRarity() == null ? "" : p.getRarity().name()) + "," + CatalogData.csv(p.getArtist())
                        + "," + CatalogData.csv(p.getFunctionalVariant()) + "," + CatalogData.csv(p.getDisplayName()));
            }
        }
        try (PrintWriter w = new PrintWriter(new File(out, "sets.csv"), StandardCharsets.UTF_8)) {
            w.println("code,name,type,date,printings");
            java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd");
            for (CatalogSet s : catalog.getSets())
                w.println(CatalogData.csv(s.getCode()) + "," + CatalogData.csv(s.getName()) + "," + s.getType() + ","
                        + (s.getDate() == null ? "" : iso.format(s.getDate())) + "," + s.getPrintings().size());
        }
        int legalRows = 0;
        try (PrintWriter w = new PrintWriter(new File(out, "legality.csv"), StandardCharsets.UTF_8)) {
            w.println("card_id,format");
            for (GameFormat f : FModel.getFormats().getFilterList()) {
                BitSet legal = CatalogFormats.legal(catalog, f);
                for (int i = legal.nextSetBit(0); i >= 0; i = legal.nextSetBit(i + 1)) {
                    w.println(i + "," + CatalogData.csv(f.getName()));
                    legalRows++;
                }
            }
        }
        int tagRows = 0;
        try (PrintWriter w = new PrintWriter(new File(out, "tags.csv"), StandardCharsets.UTF_8)) {
            w.println("card_id,tag");
            for (String tag : attrs.getTagCounts().keySet()) {
                BitSet tagged = attrs.getTagged(tag);
                for (int i = tagged.nextSetBit(0); i >= 0; i = tagged.nextSetBit(i + 1)) {
                    w.println(i + "," + CatalogData.csv(tag));
                    tagRows++;
                }
            }
        }
        System.out.println("Exported " + catalog.getCardCount() + " cards, " + catalog.getPrintings().size() + " printings, "
                + catalog.getSets().size() + " sets, " + legalRows + " legality rows, " + tagRows + " tag rows to " + out);
        return 0;
    }

    private static String colors(forge.card.ColorSet colors) {
        StringBuilder sb = new StringBuilder();
        for (byte c : forge.card.MagicColor.WUBRG)
            if (colors.hasAnyColor(c))
                sb.append(forge.card.MagicColor.toShortString(c));
        return sb.toString();
    }
}
