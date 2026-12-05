package forge.catalog;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

/**
 * custom: dense vectors for the Scryfall tags (docs/custom/catalog.md, "Tag embedding"), so thousands of tags fit in a
 * few dozen numbers per card.
 * <p>
 * Two tags are alike when they are on the same cards: the similarity of tags a and b is
 * {@code cards with both / sqrt(cards with a * cards with b)} (the cosine of their card sets). That matrix is
 * compressed to its strongest directions (a truncated eigendecomposition, by subspace iteration), so the dot product
 * of two tag vectors approximates their similarity. A card's tag vector is the average of its tags' vectors, rare tags
 * weighted up (IDF), scaled to unit length.
 * <p>
 * Built by the maintenance tool ({@code bench catalog-embed}) into res/catalog/tag-vectors.csv and loaded with the
 * catalog's data; computing it takes seconds, too slow for every game start.
 */
public final class TagEmbedding {
    /** The key of the loaded embedding in {@link Catalog#derived}. */
    public static final String KEY = "embedding:tags";
    public static final String FILE = "tag-vectors.csv";
    /** No tag vectors (the file is missing). */
    public static final TagEmbedding EMPTY = new TagEmbedding(List.of(), new float[0], 0);

    private final List<String> tags;
    private final Map<String, Integer> index = new HashMap<>();
    private final float[] data; // tags.size() x dimension, row-major
    private final int dimension;

    private TagEmbedding(List<String> tags, float[] data, int dimension) {
        this.tags = tags;
        this.data = data;
        this.dimension = dimension;
        for (int i = 0; i < tags.size(); i++)
            index.put(tags.get(i), i);
    }

    /** The embedding loaded with the catalog's data, or {@link #EMPTY}. */
    public static TagEmbedding of(Catalog catalog) {
        return catalog.derived(KEY, c -> EMPTY);
    }

    public boolean isEmpty() {
        return dimension == 0;
    }

    public int getDimension() {
        return dimension;
    }

    public List<String> getTags() {
        return tags;
    }

    /** A copy of the tag's vector, or null. */
    public float[] get(String tag) {
        Integer i = index.get(tag);
        return i == null ? null : Arrays.copyOfRange(data, i * dimension, (i + 1) * dimension);
    }

    /** The k tags most similar to the tag (cosine of the vectors), most similar first. */
    public List<Map.Entry<String, Double>> nearest(String tag, int k) {
        Integer q = index.get(tag);
        List<Map.Entry<String, Double>> out = new ArrayList<>();
        if (q == null)
            return out;
        double qn = norm(q);
        List<Map.Entry<String, Double>> all = new ArrayList<>();
        for (int t = 0; t < tags.size(); t++) {
            if (t == q)
                continue;
            double dot = 0;
            for (int i = 0; i < dimension; i++)
                dot += data[q * dimension + i] * data[t * dimension + i];
            double n = norm(t);
            all.add(Map.entry(tags.get(t), n == 0 || qn == 0 ? 0 : dot / (n * qn)));
        }
        all.sort(Map.Entry.<String, Double>comparingByValue().reversed());
        return new ArrayList<>(all.subList(0, Math.min(k, all.size())));
    }

    /** The card's tag vector: the IDF-weighted average of its tags' vectors at unit length; null without tags. */
    public float[] cardVector(CardAttributes attrs, int cardId, Map<String, Integer> tagCounts, int taggedCards) {
        if (isEmpty())
            return null;
        float[] v = new float[dimension];
        boolean any = false;
        for (String tag : attrs.getTags(cardId)) {
            Integer t = index.get(tag);
            Integer n = tagCounts.get(tag);
            if (t == null || n == null)
                continue;
            float w = (float) Math.log((double) taggedCards / n);
            for (int i = 0; i < dimension; i++)
                v[i] += w * data[t * dimension + i];
            any = true;
        }
        if (!any)
            return null;
        double s = 0;
        for (float x : v)
            s += x * x;
        if (s == 0)
            return null;
        float f = (float) (1 / Math.sqrt(s));
        for (int i = 0; i < dimension; i++)
            v[i] *= f;
        return v;
    }

    private double norm(int t) {
        double s = 0;
        for (int i = 0; i < dimension; i++)
            s += data[t * dimension + i] * data[t * dimension + i];
        return Math.sqrt(s);
    }

    // ---- building (maintenance) ----

    /**
     * Builds the embedding from the tags on the catalog's cards: tags on at least {@code minCards} cards, compressed
     * to {@code dimension} numbers. Deterministic for a given seed.
     */
    public static TagEmbedding build(Catalog catalog, int dimension, int minCards, long seed) {
        CardAttributes attrs = catalog.attributes();
        List<String> tags = new ArrayList<>();
        attrs.getTagCounts().forEach((tag, n) -> {
            if (n >= minCards)
                tags.add(tag);
        });
        tags.sort(null);
        int n = tags.size();
        Map<String, Integer> idx = new HashMap<>();
        for (int i = 0; i < n; i++)
            idx.put(tags.get(i), i);

        // co-occurrence counts over cards, then cosine of the card sets
        float[] s = new float[n * n];
        int[] count = new int[n];
        for (int c = 0; c < catalog.getCardCount(); c++) {
            List<String> on = attrs.getTags(c);
            int[] ids = on.stream().map(idx::get).filter(java.util.Objects::nonNull).mapToInt(Integer::intValue).toArray();
            for (int a : ids) {
                count[a]++;
                for (int b : ids)
                    s[a * n + b]++;
            }
        }
        for (int a = 0; a < n; a++)
            for (int b = 0; b < n; b++)
                if (s[a * n + b] != 0)
                    s[a * n + b] /= (float) Math.sqrt((double) count[a] * count[b]);

        // subspace iteration for the strongest directions, a few extra columns for accuracy
        int k = Math.min(n, dimension + 8);
        double[][] q = new double[k][n]; // columns of Q, stored as rows
        Random rnd = new Random(seed);
        for (double[] col : q)
            for (int i = 0; i < n; i++)
                col[i] = rnd.nextGaussian();
        orthonormalize(q);
        for (int iter = 0; iter < 20; iter++) {
            q = multiply(s, n, q);
            orthonormalize(q);
        }
        // Rayleigh-Ritz: B = Q^T S Q, its eigenvectors rotate Q onto the eigenvectors of S
        double[][] sq = multiply(s, n, q);
        double[][] b = new double[k][k];
        for (int i = 0; i < k; i++)
            for (int j = 0; j < k; j++)
                b[i][j] = dot(q[i], sq[j]);
        double[] lambda = new double[k];
        double[][] vecs = jacobi(b, lambda);
        Integer[] order = new Integer[k];
        for (int i = 0; i < k; i++)
            order[i] = i;
        Arrays.sort(order, (x, y) -> Double.compare(lambda[y], lambda[x]));

        int d = Math.min(dimension, k);
        float[] data = new float[n * d];
        for (int c = 0; c < d; c++) {
            int e = order[c];
            double scale = Math.sqrt(Math.max(lambda[e], 0));
            for (int t = 0; t < n; t++) {
                double x = 0;
                for (int j = 0; j < k; j++)
                    x += q[j][t] * vecs[j][e];
                data[t * d + c] = (float) (x * scale);
            }
        }
        return new TagEmbedding(tags, data, d);
    }

    private static double[][] multiply(float[] s, int n, double[][] cols) {
        double[][] out = new double[cols.length][n];
        IntStream.range(0, n).parallel().forEach(row -> {
            int off = row * n;
            for (int c = 0; c < cols.length; c++) {
                double[] col = cols[c];
                double x = 0;
                for (int i = 0; i < n; i++)
                    x += s[off + i] * col[i];
                out[c][row] = x;
            }
        });
        return out;
    }

    private static void orthonormalize(double[][] cols) {
        for (int i = 0; i < cols.length; i++) {
            for (int j = 0; j < i; j++) {
                double p = dot(cols[i], cols[j]);
                for (int t = 0; t < cols[i].length; t++)
                    cols[i][t] -= p * cols[j][t];
            }
            double nrm = Math.sqrt(dot(cols[i], cols[i]));
            for (int t = 0; t < cols[i].length; t++)
                cols[i][t] = nrm == 0 ? 0 : cols[i][t] / nrm;
        }
    }

    private static double dot(double[] a, double[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++)
            s += a[i] * b[i];
        return s;
    }

    /** Eigenvalues (into lambda) and eigenvectors (columns of the result) of a small symmetric matrix. */
    private static double[][] jacobi(double[][] m, double[] lambda) {
        int k = m.length;
        double[][] a = new double[k][];
        for (int i = 0; i < k; i++)
            a[i] = m[i].clone();
        double[][] v = new double[k][k];
        for (int i = 0; i < k; i++)
            v[i][i] = 1;
        for (int sweep = 0; sweep < 100; sweep++) {
            double off = 0;
            for (int i = 0; i < k; i++)
                for (int j = i + 1; j < k; j++)
                    off += a[i][j] * a[i][j];
            if (off < 1e-18)
                break;
            for (int p = 0; p < k; p++)
                for (int r = p + 1; r < k; r++) {
                    if (Math.abs(a[p][r]) < 1e-15)
                        continue;
                    double theta = (a[r][r] - a[p][p]) / (2 * a[p][r]);
                    double t = Math.signum(theta) / (Math.abs(theta) + Math.sqrt(theta * theta + 1));
                    if (theta == 0)
                        t = 1;
                    double c = 1 / Math.sqrt(t * t + 1), sn = t * c;
                    for (int i = 0; i < k; i++) { // columns p and r
                        double ip = a[i][p], ir = a[i][r];
                        a[i][p] = c * ip - sn * ir;
                        a[i][r] = sn * ip + c * ir;
                    }
                    for (int i = 0; i < k; i++) { // rows p and r
                        double pi = a[p][i], ri = a[r][i];
                        a[p][i] = c * pi - sn * ri;
                        a[r][i] = sn * pi + c * ri;
                    }
                    for (int i = 0; i < k; i++) {
                        double ip = v[i][p], ir = v[i][r];
                        v[i][p] = c * ip - sn * ir;
                        v[i][r] = sn * ip + c * ir;
                    }
                }
        }
        for (int i = 0; i < k; i++)
            lambda[i] = a[i][i];
        return v;
    }

    // ---- file ----

    /** Writes {@code tag,v1 v2 ...} lines. */
    public void save(File file) throws IOException {
        try (PrintWriter w = new PrintWriter(file, StandardCharsets.UTF_8)) {
            w.println("tag,vector");
            StringBuilder sb = new StringBuilder();
            for (int t = 0; t < tags.size(); t++) {
                sb.setLength(0);
                sb.append(tags.get(t)).append(',');
                for (int i = 0; i < dimension; i++) {
                    if (i > 0)
                        sb.append(' ');
                    sb.append(String.format(Locale.ROOT, "%.4f", data[t * dimension + i]));
                }
                w.println(sb);
            }
        }
    }

    /** Reads a file written by {@link #save}; {@link #EMPTY} when it is missing or unreadable. */
    public static TagEmbedding load(File file) {
        if (file == null || !file.isFile())
            return EMPTY;
        List<String> tags = new ArrayList<>();
        List<float[]> rows = new ArrayList<>();
        for (String[] row : CatalogData.readCsv(file)) {
            if (row.length < 2)
                continue;
            String[] parts = row[1].trim().split(" ");
            float[] v = new float[parts.length];
            for (int i = 0; i < parts.length; i++)
                v[i] = Float.parseFloat(parts[i]);
            if (!rows.isEmpty() && v.length != rows.get(0).length)
                continue;
            tags.add(row[0]);
            rows.add(v);
        }
        if (rows.isEmpty())
            return EMPTY;
        int d = rows.get(0).length;
        float[] data = new float[rows.size() * d];
        for (int t = 0; t < rows.size(); t++)
            System.arraycopy(rows.get(t), 0, data, t * d, d);
        return new TagEmbedding(tags, data, d);
    }
}
