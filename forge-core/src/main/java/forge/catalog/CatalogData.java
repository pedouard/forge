package forge.catalog;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the catalog's data files (res/catalog, written by the Scryfall import) into the attributes:
 * <ul>
 *     <li>{@code oracle-ids.csv}: {@code oracle_id,name}. Sets the {@link #ORACLE_ID} text of each card.</li>
 *     <li>{@code tags.csv}: {@code oracle_id,tag}. Adds Scryfall's community tags, matched on oracle ids.</li>
 * </ul>
 * Names that match no card are counted and logged, not fatal: the files can be newer or older than the cards.
 */
public final class CatalogData {
    public static final String ORACLE_ID = "oracle_id";
    /** Scryfall's id of the printing it shows for the card (for its image), when imported. */
    public static final String SCRYFALL_ID = "scryfall_id";

    private CatalogData() {
    }

    public static void load(Catalog catalog, File folder) {
        if (folder == null || !folder.isDirectory())
            return;
        Map<String, Integer> cardByOracleId = loadOracleIds(catalog, dataFile(folder, "oracle-ids.csv"));
        loadTags(catalog, dataFile(folder, "tags.csv"), cardByOracleId);
        TagEmbedding tagVectors = TagEmbedding.load(dataFile(folder, TagEmbedding.FILE));
        catalog.derived(TagEmbedding.KEY, c -> tagVectors);
        if (!tagVectors.isEmpty())
            System.out.println("Catalog: " + tagVectors.getTags().size() + " tag vectors of " + tagVectors.getDimension());
    }

    /** The file, or its gzipped copy (name.gz) when only that exists. */
    private static File dataFile(File folder, String name) {
        File plain = new File(folder, name);
        File gz = new File(folder, name + ".gz");
        return !plain.isFile() && gz.isFile() ? gz : plain;
    }

    private static Map<String, Integer> loadOracleIds(Catalog catalog, File file) {
        Map<String, Integer> byOracleId = new HashMap<>();
        if (!file.isFile())
            return byOracleId;
        int unmatched = 0;
        List<String> examples = new ArrayList<>();
        for (String[] row : readCsv(file)) {
            if (row.length < 2)
                continue;
            CatalogCard card = match(catalog, row[1]);
            if (card == null) {
                unmatched++;
                if (examples.size() < 5)
                    examples.add(row[1]);
                continue;
            }
            if (catalog.attributes().getText(ORACLE_ID, card.getId()) == null) {
                catalog.attributes().setText(ORACLE_ID, card.getId(), row[0]);
                if (row.length > 2 && !row[2].isEmpty())
                    catalog.attributes().setText(SCRYFALL_ID, card.getId(), row[2]);
            }
            byOracleId.put(row[0], card.getId());
        }
        System.out.println("Catalog: " + byOracleId.size() + " oracle ids, " + unmatched
                + " Scryfall cards without a Forge card" + (examples.isEmpty() ? "" : " (e.g. " + String.join("; ", examples) + ")"));
        return byOracleId;
    }

    private static void loadTags(Catalog catalog, File file, Map<String, Integer> cardByOracleId) {
        if (!file.isFile())
            return;
        int count = 0;
        for (String[] row : readCsv(file)) {
            if (row.length < 2)
                continue;
            Integer id = cardByOracleId.get(row[0]);
            if (id != null) {
                for (String tag : row[1].split(" ")) // "oracle_id,tag" or the compact "oracle_id,tag tag tag"
                    if (!tag.isEmpty()) {
                        catalog.attributes().addTag(tag, id);
                        count++;
                    }
            }
        }
        System.out.println("Catalog: " + count + " tags on cards");
    }

    /**
     * The card for a Scryfall name: the full name, else its front face ("Bonecrusher Giant // Stomp" is "Bonecrusher
     * Giant" in Forge), preferring the card whose own name it is.
     */
    static CatalogCard match(Catalog catalog, String name) {
        CatalogCard card = exact(catalog, name);
        if (card == null && name.contains(" // "))
            card = exact(catalog, name.substring(0, name.indexOf(" // ")));
        return card;
    }

    private static CatalogCard exact(Catalog catalog, String name) {
        for (CatalogCard c : catalog.findCards(name))
            if (c.getName().equalsIgnoreCase(name))
                return c;
        return null;
    }

    /** Reads a CSV file with a header line; fields may be quoted with "". */
    static List<String[]> readCsv(File file) {
        List<String[]> rows = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new java.io.InputStreamReader(file.getName().endsWith(".gz")
                ? new java.util.zip.GZIPInputStream(Files.newInputStream(file.toPath()), 1 << 16) : Files.newInputStream(file.toPath()),
                StandardCharsets.UTF_8))) {
            in.readLine();
            String line;
            while ((line = in.readLine()) != null)
                if (!line.isEmpty())
                    rows.add(parseCsvLine(line));
        } catch (IOException e) {
            System.err.println("Catalog: cannot read " + file + ": " + e.getMessage());
        }
        return rows;
    }

    static String[] parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (quoted) {
                if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    sb.append('"');
                    i++;
                } else if (ch == '"') {
                    quoted = false;
                } else {
                    sb.append(ch);
                }
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == ',') {
                fields.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(ch);
            }
        }
        fields.add(sb.toString());
        return fields.toArray(new String[0]);
    }

    /** A CSV field, quoted when it needs to be. */
    public static String csv(String value) {
        if (value == null)
            return "";
        if (value.indexOf(',') < 0 && value.indexOf('"') < 0 && value.indexOf('\n') < 0)
            return value;
        return '"' + value.replace("\"", "\"\"") + '"';
    }
}
