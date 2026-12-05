package forge.catalog;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Data attached to the catalog's cards by id, filled from files rather than from card scripts: text values (such as
 * Scryfall's oracle id), tags, numbers and vectors (embeddings). Each attribute has a name; a card without a value has
 * null, no tag, NaN or no vector.
 */
public final class CardAttributes {
    private final int cardCount;
    private final Map<String, String[]> texts = new ConcurrentHashMap<>();
    private final Map<String, BitSet> tags = new ConcurrentHashMap<>();
    private final Map<String, double[]> numbers = new ConcurrentHashMap<>();
    private final Map<String, Vectors> vectors = new ConcurrentHashMap<>();

    CardAttributes(int cardCount) {
        this.cardCount = cardCount;
    }

    // --- text values

    public synchronized void setText(String attribute, int cardId, String value) {
        texts.computeIfAbsent(attribute, k -> new String[cardCount])[cardId] = value;
    }

    public String getText(String attribute, int cardId) {
        String[] values = texts.get(attribute);
        return values == null ? null : values[cardId];
    }

    // --- tags

    public synchronized void addTag(String tag, int cardId) {
        tags.computeIfAbsent(tag, k -> new BitSet(cardCount)).set(cardId);
    }

    /** The cards with the tag, as a copy (empty for an unknown tag). */
    public BitSet getTagged(String tag) {
        BitSet bits = tags.get(tag);
        return bits == null ? new BitSet(cardCount) : (BitSet) bits.clone();
    }

    /** The tags of the card, sorted. */
    public List<String> getTags(int cardId) {
        List<String> result = new ArrayList<>();
        for (Map.Entry<String, BitSet> e : tags.entrySet())
            if (e.getValue().get(cardId))
                result.add(e.getKey());
        Collections.sort(result);
        return result;
    }

    /** Every tag with its card count, sorted by tag. */
    public Map<String, Integer> getTagCounts() {
        Map<String, Integer> result = new TreeMap<>();
        tags.forEach((tag, bits) -> result.put(tag, bits.cardinality()));
        return result;
    }

    // --- numbers

    public synchronized void setNumber(String attribute, int cardId, double value) {
        numbers.computeIfAbsent(attribute, k -> {
            double[] values = new double[cardCount];
            java.util.Arrays.fill(values, Double.NaN);
            return values;
        })[cardId] = value;
    }

    /** The value, or NaN when the card has none. */
    public double getNumber(String attribute, int cardId) {
        double[] values = numbers.get(attribute);
        return values == null ? Double.NaN : values[cardId];
    }

    // --- vectors

    /** The vectors of the attribute, created with the given dimension on first use. */
    public synchronized Vectors vectors(String attribute, int dimension) {
        Vectors v = vectors.computeIfAbsent(attribute, k -> new Vectors(cardCount, dimension));
        if (v.dimension != dimension)
            throw new IllegalArgumentException(attribute + " has dimension " + v.dimension + ", not " + dimension);
        return v;
    }

    /** The vectors of the attribute, or null when there are none. */
    public Vectors vectors(String attribute) {
        return vectors.get(attribute);
    }

    /** One vector per card in a single flat array, so a scan over all cards stays in memory order. */
    public static final class Vectors {
        private final int dimension;
        private final float[] data;
        private final BitSet present;

        Vectors(int cardCount, int dimension) {
            this.dimension = dimension;
            this.data = new float[cardCount * dimension];
            this.present = new BitSet(cardCount);
        }

        public int getDimension() {
            return dimension;
        }

        public synchronized void set(int cardId, float[] vector) {
            if (vector.length != dimension)
                throw new IllegalArgumentException("vector of " + vector.length + ", expected " + dimension);
            System.arraycopy(vector, 0, data, cardId * dimension, dimension);
            present.set(cardId);
        }

        public boolean has(int cardId) {
            return present.get(cardId);
        }

        /** A copy of the card's vector, or null. */
        public float[] get(int cardId) {
            if (!present.get(cardId))
                return null;
            float[] v = new float[dimension];
            System.arraycopy(data, cardId * dimension, v, 0, dimension);
            return v;
        }

        /**
         * The ids of the k cards whose vectors are most similar to the card's (cosine similarity), most similar first,
         * among the cards in {@code among} (all cards when null). The card itself is left out.
         */
        public int[] nearest(int cardId, int k, BitSet among) {
            float[] q = get(cardId);
            if (q == null)
                return new int[0];
            double qNorm = norm(q, 0);
            int[] best = new int[k];
            double[] bestScore = new double[k];
            java.util.Arrays.fill(best, -1);
            java.util.Arrays.fill(bestScore, Double.NEGATIVE_INFINITY);
            for (int c = present.nextSetBit(0); c >= 0; c = present.nextSetBit(c + 1)) {
                if (c == cardId || (among != null && !among.get(c)))
                    continue;
                double dot = 0;
                int off = c * dimension;
                for (int i = 0; i < dimension; i++)
                    dot += q[i] * data[off + i];
                double n = norm(data, off);
                double score = n == 0 || qNorm == 0 ? 0 : dot / (n * qNorm);
                if (score <= bestScore[k - 1])
                    continue;
                int pos = k - 1;
                while (pos > 0 && bestScore[pos - 1] < score) {
                    bestScore[pos] = bestScore[pos - 1];
                    best[pos] = best[pos - 1];
                    pos--;
                }
                bestScore[pos] = score;
                best[pos] = c;
            }
            int n = 0;
            while (n < k && best[n] >= 0)
                n++;
            return java.util.Arrays.copyOf(best, n);
        }

        private double norm(float[] v, int off) {
            double s = 0;
            for (int i = 0; i < dimension; i++)
                s += v[off + i] * v[off + i];
            return Math.sqrt(s);
        }
    }
}
