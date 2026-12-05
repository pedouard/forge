package forge.bench;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import forge.ImageKeys;
import forge.StaticData;
import forge.card.CardRarity;
import forge.card.CardType;
import forge.card.ColorSet;
import forge.card.ICardFace;
import forge.card.mana.ManaCost;
import forge.catalog.CardAttributes;
import forge.catalog.CardQuery;
import forge.catalog.Catalog;
import forge.catalog.CatalogCard;
import forge.catalog.CatalogData;
import forge.catalog.CatalogSet;
import forge.catalog.HeuristicEmbedding;
import forge.catalog.Printing;
import forge.game.CatalogFormats;
import forge.game.GameFormat;
import forge.model.FModel;
import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * custom: {@code bench catalog-serve [--port 8765] [--web DIR]}: a local web explorer for the card catalog
 * (docs/custom/catalog.md). Serves a JSON API over the live catalog and the page in res/catalog/explorer
 * (or DIR), read from disk on each request. Listens on 127.0.0.1 only.
 */
final class CatalogServer {
    private static final Gson GSON = new Gson();
    private static final String[] MV_BUCKETS = {"0", "1", "2", "3", "4", "5", "6", "7+"};

    private final Catalog catalog;
    private final File webDir;
    private final List<GameFormat> formats = new ArrayList<>();
    private final String[] texts; // lowercase name + oracle text per card, for text search

    private CatalogServer(Catalog catalog, File webDir) {
        this.catalog = catalog;
        this.webDir = webDir;
        for (GameFormat f : FModel.getFormats().getFilterList())
            formats.add(f);
        texts = new String[catalog.getCardCount()];
        for (CatalogCard c : catalog.getCards())
            texts[c.getId()] = (c.getName() + "\n" + oracle(c.getRules().getOracleText())).toLowerCase(Locale.ROOT);
    }

    static int serve(Map<String, String> opt) throws IOException {
        int port = Integer.parseInt(opt.getOrDefault("port", "8765"));
        FModel.initialize(null, null);
        File web = new File(opt.getOrDefault("web", forge.localinstance.properties.ForgeConstants.RES_DIR + "catalog/explorer"));
        Catalog catalog = StaticData.instance().catalog();
        CatalogServer s = new CatalogServer(catalog, web);
        for (GameFormat f : s.formats)
            CatalogFormats.legal(catalog, f); // build the legality bitsets now, not on the first request
        HeuristicEmbedding.of(catalog);
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        http.setExecutor(Executors.newFixedThreadPool(8));
        http.createContext("/", s::handle);
        http.start();
        System.out.println("Catalog explorer: http://localhost:" + port + "/  (" + catalog.getCardCount() + " cards)");
        try {
            Thread.currentThread().join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return 0;
    }

    private void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            Map<String, String> q = query(ex.getRequestURI().getRawQuery());
            if (path.equals("/api/meta")) {
                json(ex, meta());
            } else if (path.equals("/api/tags/near")) {
                json(ex, nearTags(q.getOrDefault("tag", "")));
            } else if (path.equals("/api/search")) {
                json(ex, search(q));
            } else if (path.startsWith("/api/card/")) {
                CatalogCard c = card(path.substring("/api/card/".length()));
                if (c == null)
                    send(ex, 404, "text/plain", "no such card".getBytes(StandardCharsets.UTF_8));
                else
                    json(ex, card(c, q.get("format")));
            } else if (path.startsWith("/img/card/")) {
                cardImage(ex, path.substring("/img/card/".length()), q);
            } else if (path.startsWith("/img/")) {
                image(ex, path.substring("/img/".length()), q);
            } else {
                page(ex, path);
            }
        } catch (RuntimeException e) {
            e.printStackTrace();
            send(ex, 500, "text/plain", String.valueOf(e).getBytes(StandardCharsets.UTF_8));
        } finally {
            ex.close();
        }
    }

    private JsonObject meta() {
        JsonObject o = new JsonObject();
        o.addProperty("cards", catalog.getCardCount());
        o.addProperty("printings", catalog.getPrintings().size());
        JsonArray fs = new JsonArray();
        for (GameFormat f : formats) {
            JsonObject j = new JsonObject();
            j.addProperty("name", f.getName());
            j.addProperty("cards", CatalogFormats.legal(catalog, f).cardinality());
            fs.add(j);
        }
        o.add("formats", fs);
        JsonArray tags = new JsonArray();
        catalog.attributes().getTagCounts().entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .forEach(e -> {
                    JsonObject j = new JsonObject();
                    j.addProperty("tag", e.getKey());
                    j.addProperty("cards", e.getValue());
                    tags.add(j);
                });
        o.add("tags", tags);
        JsonArray sets = new JsonArray();
        SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd");
        List<CatalogSet> sorted = new ArrayList<>(catalog.getSets());
        sorted.sort(Comparator.comparing(CatalogSet::getDate, Comparator.nullsFirst(Comparator.naturalOrder())).reversed());
        for (CatalogSet s : sorted) {
            if (s.getPrintings().isEmpty())
                continue;
            JsonObject j = new JsonObject();
            j.addProperty("code", s.getCode());
            j.addProperty("name", s.getName());
            j.addProperty("date", s.getDate() == null ? "" : day.format(s.getDate()));
            j.addProperty("printings", s.getPrintings().size());
            sets.add(j);
        }
        o.add("sets", sets);
        JsonArray types = new JsonArray();
        for (CardType.CoreType t : CardType.CoreType.values())
            types.add(t.name());
        o.add("types", types);
        return o;
    }

    private JsonObject search(Map<String, String> q) {
        CardQuery query = catalog.query();
        String format = q.get("format");
        if (StringUtils.isNotBlank(format))
            for (GameFormat f : formats)
                if (f.getName().equals(format))
                    query.and(CatalogFormats.legal(catalog, f));
        for (String tag : StringUtils.split(q.getOrDefault("tags", ""), ','))
            query.tagged(tag);
        String identity = q.get("identity");
        if (identity != null)
            query.identityWithin(identity);
        String colors = q.get("colors");
        if (colors != null)
            query.colorsWithin(colors);
        if (StringUtils.isNotBlank(q.get("type")))
            query.type(CardType.CoreType.valueOf(q.get("type")));
        int mvMin = intOr(q.get("mvMin"), 0), mvMax = intOr(q.get("mvMax"), 99);
        if (mvMin > 0 || mvMax < 99)
            query.manaValue(mvMin, mvMax);
        if (StringUtils.isNotBlank(q.get("set")))
            query.printedIn(q.get("set"));
        if (StringUtils.isNotBlank(q.get("rarity")))
            query.printedAt(CardRarity.valueOf(q.get("rarity")));
        String text = q.getOrDefault("q", "").trim().toLowerCase(Locale.ROOT);
        if (!text.isEmpty()) {
            String[] words = text.split("\\s+");
            query.where(c -> {
                String t = texts[c.getId()];
                for (String w : words)
                    if (!t.contains(w))
                        return false;
                return true;
            });
        }
        List<CatalogCard> cards = query.cards();
        switch (q.getOrDefault("sort", "name")) {
            case "mv" -> cards.sort(Comparator.comparingInt(CatalogCard::getManaValue).thenComparing(CatalogCard::getName));
            case "printings" -> cards.sort(Comparator.comparingInt((CatalogCard c) -> -c.getPrintings().size()).thenComparing(CatalogCard::getName));
            case "newest" -> cards.sort(Comparator.comparing(CatalogServer::firstPrinted, Comparator.nullsLast(Comparator.<java.util.Date>reverseOrder())).thenComparing(CatalogCard::getName));
            default -> { } // query results are in name order already
        }
        if (!text.isEmpty()) { // names matching the search come first: exact, then starting with it, then containing it
            String key = text;
            cards.sort(Comparator.comparingInt((CatalogCard c) -> {
                String n = c.getName().toLowerCase(Locale.ROOT);
                return n.equals(key) ? 0 : n.startsWith(key) ? 1 : n.contains(key) ? 2 : 3;
            }));
        }

        JsonObject o = new JsonObject();
        o.addProperty("total", cards.size());
        int offset = intOr(q.get("offset"), 0), limit = Math.min(intOr(q.get("limit"), 60), 500);
        JsonArray list = new JsonArray();
        for (int i = offset; i < Math.min(cards.size(), offset + limit); i++)
            list.add(summary(cards.get(i)));
        o.add("cards", list);

        // facets of the whole result: mana curve, colors, top tags
        int[] curve = new int[MV_BUCKETS.length];
        Map<String, Integer> colorCounts = new LinkedHashMap<>();
        for (String c : new String[]{"W", "U", "B", "R", "G", "C", "M"})
            colorCounts.put(c, 0);
        BitSet bits = new BitSet();
        for (CatalogCard c : cards) {
            bits.set(c.getId());
            if (!c.getType().isLand())
                curve[Math.min(c.getManaValue(), 7)]++;
            ColorSet col = c.getColor();
            if (col.isColorless())
                colorCounts.merge("C", 1, Integer::sum);
            else if (col.isMulticolor())
                colorCounts.merge("M", 1, Integer::sum);
            else
                colorCounts.merge(colorLetters(col), 1, Integer::sum);
        }
        JsonArray curveJson = new JsonArray();
        for (int i = 0; i < curve.length; i++) {
            JsonObject j = new JsonObject();
            j.addProperty("mv", MV_BUCKETS[i]);
            j.addProperty("cards", curve[i]);
            curveJson.add(j);
        }
        o.add("curve", curveJson);
        o.add("colors", GSON.toJsonTree(colorCounts));
        Map<String, Integer> tagCounts = new HashMap<>();
        CardAttributes attrs = catalog.attributes();
        for (String tag : attrs.getTagCounts().keySet()) {
            BitSet t = attrs.getTagged(tag);
            t.and(bits);
            if (!t.isEmpty())
                tagCounts.put(tag, t.cardinality());
        }
        JsonArray topTags = new JsonArray();
        tagCounts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(12).forEach(e -> {
            JsonObject j = new JsonObject();
            j.addProperty("tag", e.getKey());
            j.addProperty("cards", e.getValue());
            topTags.add(j);
        });
        o.add("topTags", topTags);
        return o;
    }

    /** The tags closest to a tag in the tag embedding (forge.catalog.TagEmbedding); empty without tag vectors. */
    private JsonObject nearTags(String tag) {
        JsonObject o = new JsonObject();
        JsonArray near = new JsonArray();
        Map<String, Integer> counts = catalog.attributes().getTagCounts();
        for (Map.Entry<String, Double> e : forge.catalog.TagEmbedding.of(catalog).nearest(tag, 10)) {
            JsonObject j = new JsonObject();
            j.addProperty("tag", e.getKey());
            j.addProperty("score", Math.round(e.getValue() * 100) / 100.0);
            j.addProperty("cards", counts.getOrDefault(e.getKey(), 0));
            near.add(j);
        }
        o.add("near", near);
        return o;
    }

    private JsonObject summary(CatalogCard c) {
        JsonObject j = new JsonObject();
        j.addProperty("id", c.getId());
        j.addProperty("name", c.getName());
        j.addProperty("cost", cost(c.getRules().getManaCost()));
        j.addProperty("mv", c.getManaValue());
        j.addProperty("type", c.getType().toString());
        j.addProperty("colors", colorLetters(c.getColor()));
        j.addProperty("printing", c.getRepresentative().getId());
        return j;
    }

    private JsonObject card(CatalogCard c, String format) {
        JsonObject j = summary(c);
        j.addProperty("identity", colorLetters(c.getColorIdentity()));
        j.addProperty("text", oracle(c.getRules().getOracleText()));
        j.addProperty("oracleId", catalog.attributes().getText(CatalogData.ORACLE_ID, c.getId()));
        JsonArray faces = new JsonArray();
        for (ICardFace f : c.getFaces()) {
            JsonObject fj = new JsonObject();
            fj.addProperty("name", f.getName());
            fj.addProperty("cost", cost(f.getManaCost()));
            fj.addProperty("type", f.getType().toString());
            fj.addProperty("text", oracle(f.getOracleText()));
            if (f.getPower() != null)
                fj.addProperty("pt", f.getPower() + "/" + f.getToughness());
            if (f.getInitialLoyalty() != null && !f.getInitialLoyalty().isEmpty())
                fj.addProperty("loyalty", f.getInitialLoyalty());
            faces.add(fj);
        }
        j.add("faces", faces);
        j.add("tags", GSON.toJsonTree(catalog.attributes().getTags(c.getId())));
        JsonArray legal = new JsonArray();
        for (GameFormat f : formats)
            if (CatalogFormats.legal(catalog, f).get(c.getId()))
                legal.add(f.getName());
        j.add("legal", legal);
        JsonArray printings = new JsonArray();
        SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd");
        List<Printing> ps = new ArrayList<>(c.getPrintings());
        ps.sort(Comparator.comparing((Printing p) -> p.getSet().getDate(), Comparator.nullsLast(Comparator.reverseOrder())));
        for (Printing p : ps) {
            JsonObject pj = new JsonObject();
            pj.addProperty("id", p.getId());
            pj.addProperty("set", p.getSetCode());
            pj.addProperty("setName", p.getSet().getName());
            pj.addProperty("date", p.getSet().getDate() == null ? "" : day.format(p.getSet().getDate()));
            pj.addProperty("number", p.getCollectorNumber());
            pj.addProperty("rarity", p.getRarity() == null ? "" : p.getRarity().name());
            pj.addProperty("artist", p.getArtist());
            printings.add(pj);
        }
        j.add("printings", printings);
        j.add("similar", similar(c, format));
        j.add("features", features(c));
        j.addProperty("doubleFaced", c.getRules().getOtherPart() != null && c.getRules().getSplitType().getAggregationMethod() != forge.card.CardSplitType.FaceSelectionMethod.COMBINE);
        return j;
    }

    /**
     * The nearest cards by the heuristic embedding (forge.catalog.HeuristicEmbedding), among the cards legal in
     * {@code format} when given, each with its similarity and the features it shares most with the card.
     */
    private JsonArray similar(CatalogCard c, String format) {
        HeuristicEmbedding e = HeuristicEmbedding.of(catalog);
        BitSet among = null;
        for (GameFormat f : formats)
            if (f.getName().equals(format))
                among = CatalogFormats.legal(catalog, f);
        JsonArray out = new JsonArray();
        for (int id : e.vectors(catalog).nearest(c.getId(), 18, among)) {
            JsonObject j = summary(catalog.getCard(id));
            j.addProperty("score", Math.round(e.similarity(catalog, c.getId(), id) * 1000) / 1000.0);
            j.add("why", GSON.toJsonTree(e.explain(catalog, c.getId(), id, 4)));
            out.add(j);
        }
        return out;
    }

    /** The card's strongest features in the embedding, for "what the embedding sees". */
    private JsonArray features(CatalogCard c) {
        HeuristicEmbedding e = HeuristicEmbedding.of(catalog);
        float[] v = e.vectors(catalog).get(c.getId());
        List<Integer> dims = new ArrayList<>();
        for (int i = 0; i < v.length; i++)
            if (v[i] > 0)
                dims.add(i);
        dims.sort((a, b) -> Float.compare(v[b], v[a]));
        JsonArray out = new JsonArray();
        for (int i : dims) {
            JsonObject j = new JsonObject();
            j.addProperty("name", e.getFeatureNames().get(i));
            j.addProperty("weight", Math.round(v[i] * 100) / 100.0);
            out.add(j);
        }
        return out;
    }

    /**
     * A card's picture: its representative printing, else any printing in the local Forge image cache, else the
     * picture Scryfall shows for the card, from Scryfall's image server (not rate-limited, unlike its API).
     */
    private void cardImage(HttpExchange ex, String id, Map<String, String> q) throws IOException {
        CatalogCard c = card(id);
        if (c == null) {
            send(ex, 404, "text/plain", new byte[0]);
            return;
        }
        boolean back = "1".equals(q.get("back"));
        List<Printing> order = new ArrayList<>();
        order.add(c.getRepresentative());
        order.addAll(c.getPrintings());
        for (Printing p : order) {
            File f = ImageKeys.getImageFile(p.getPaperCard().getImageKey(back));
            if (f != null && f.isFile()) {
                ex.getResponseHeaders().add("Cache-Control", "max-age=86400");
                send(ex, 200, f.getName().endsWith(".png") ? "image/png" : "image/jpeg", Files.readAllBytes(f.toPath()));
                return;
            }
        }
        String sid = catalog.attributes().getText(CatalogData.SCRYFALL_ID, c.getId());
        if (sid != null && sid.length() > 2) {
            ex.getResponseHeaders().add("Location", "https://cards.scryfall.io/normal/" + (back ? "back" : "front") + "/"
                    + sid.charAt(0) + "/" + sid.charAt(1) + "/" + sid + ".jpg");
            send(ex, 302, "text/plain", new byte[0]);
            return;
        }
        send(ex, 404, "text/plain", new byte[0]);
    }

    /** A printing's picture from the local Forge image cache; with remote=1, a redirect to Scryfall's otherwise. */
    private void image(HttpExchange ex, String id, Map<String, String> q) throws IOException {
        int pid = intOr(id, -1);
        if (pid < 0 || pid >= catalog.getPrintings().size()) {
            send(ex, 404, "text/plain", new byte[0]);
            return;
        }
        Printing p = catalog.getPrinting(pid);
        boolean back = "1".equals(q.get("back"));
        File f = ImageKeys.getImageFile(p.getPaperCard().getImageKey(back));
        if (f != null && f.isFile()) {
            ex.getResponseHeaders().add("Cache-Control", "max-age=86400");
            send(ex, 200, f.getName().endsWith(".png") ? "image/png" : "image/jpeg", Files.readAllBytes(f.toPath()));
            return;
        }
        if ("1".equals(q.get("remote"))) {
            String set = p.getSet().getEdition().getScryfallCode();
            String url = "https://api.scryfall.com/cards/" + set + "/" + p.getCollectorNumber().toLowerCase(Locale.ROOT)
                    + "?format=image&version=normal" + (back ? "&face=back" : "");
            ex.getResponseHeaders().add("Location", url);
            send(ex, 302, "text/plain", new byte[0]);
            return;
        }
        send(ex, 404, "text/plain", new byte[0]);
    }

    private void page(HttpExchange ex, String path) throws IOException {
        String name = path.equals("/") ? "index.html" : path.substring(1);
        if (name.contains("..") || name.contains("/") || name.contains("\\")) {
            send(ex, 404, "text/plain", new byte[0]);
            return;
        }
        File f = new File(webDir, name);
        byte[] body = f.isFile() ? Files.readAllBytes(f.toPath()) : null;
        if (body == null) {
            send(ex, 404, "text/plain", "not found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        String type = name.endsWith(".html") ? "text/html; charset=utf-8" : name.endsWith(".js") ? "text/javascript"
                : name.endsWith(".css") ? "text/css" : name.endsWith(".svg") ? "image/svg+xml" : "application/octet-stream";
        ex.getResponseHeaders().add("Cache-Control", "no-cache");
        send(ex, 200, type, body);
    }

    private CatalogCard card(String id) {
        int i = intOr(id, -1);
        return i < 0 || i >= catalog.getCardCount() ? null : catalog.getCard(i);
    }

    private static java.util.Date firstPrinted(CatalogCard c) {
        java.util.Date first = null;
        for (Printing p : c.getPrintings()) {
            java.util.Date d = p.getSet().getDate();
            if (d != null && (first == null || d.before(first)))
                first = d;
        }
        return first;
    }

    private static String cost(ManaCost cost) {
        if (cost == null || cost.isNoCost())
            return "";
        return cost.getSimpleString();
    }

    private static String oracle(String text) {
        return text == null ? "" : text.replace("\\n", "\n").replace("\r\n", "\n");
    }

    private static String colorLetters(ColorSet c) {
        StringBuilder sb = new StringBuilder();
        if (c.hasWhite()) sb.append('W');
        if (c.hasBlue()) sb.append('U');
        if (c.hasBlack()) sb.append('B');
        if (c.hasRed()) sb.append('R');
        if (c.hasGreen()) sb.append('G');
        return sb.toString();
    }

    private static int intOr(String s, int fallback) {
        try {
            return s == null ? fallback : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> m = new HashMap<>();
        if (raw == null)
            return m;
        for (String part : raw.split("&")) {
            int eq = part.indexOf('=');
            if (eq > 0)
                m.put(URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8), URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return m;
    }

    private static void json(HttpExchange ex, JsonObject o) throws IOException {
        send(ex, 200, "application/json; charset=utf-8", GSON.toJson(o).getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().add("Content-Type", type);
        ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0)
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
    }
}
