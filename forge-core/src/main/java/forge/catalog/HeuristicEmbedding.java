package forge.catalog;

import forge.card.CardType;
import forge.card.ColorSet;
import forge.card.ICardFace;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * custom: a hand-made card embedding (docs/custom/catalog.md): one vector per card from what can be read off the
 * card: colors, mana value, types, keywords, power/toughness, effects found in the rules text, and the Scryfall tags
 * (their {@link TagEmbedding} vectors when res/catalog/tag-vectors.csv exists, else one dimension per common tag).
 * Each block is scaled to unit length and then weighted, so a big block (effects) can't drown a small one (colors).
 * Cosine similarity between vectors then reads as "plays a similar role". No training, so every dimension has a name
 * and a match can be explained.
 */
public final class HeuristicEmbedding {
    /** The attribute the vectors are stored under in {@link CardAttributes}. */
    public static final String ATTRIBUTE = "embedding:heuristic";

    private static final String[] COLORS = {"white", "blue", "black", "red", "green", "colorless", "multicolor"};
    private static final String[] TYPES = {"creature", "instant", "sorcery", "artifact", "enchantment", "land",
            "planeswalker", "battle", "legendary", "kindred", "equipment", "aura", "vehicle", "saga", "basic"};
    private static final String[] KEYWORDS = {"flying", "trample", "haste", "vigilance", "lifelink", "deathtouch",
            "first strike", "double strike", "reach", "menace", "hexproof", "indestructible", "flash", "defender",
            "ward", "prowess", "shroud", "convoke", "delve", "affinity", "kicker", "flashback", "cycling", "equip",
            "cascade", "storm", "changeling", "protection", "landwalk", "crew"};
    /** Effects found in the rules text, with the card's own name replaced by "~". */
    private static final String[][] EFFECTS = {
            {"destroy creature", "destroy (?:up to \\w+ )?target (?:[a-z]+ )?creature"},
            {"destroy permanent", "destroy target (?:nonland |nonartifact |noncreature )?permanent"},
            {"destroy artifact/enchantment", "destroy target (?:artifact|enchantment)"},
            {"exile target", "exile (?:up to \\w+ )?target (?!card)"},
            {"damage any target", "damage to any target"},
            {"damage creature", "damage to (?:target|each|another target) (?:[a-z]+ )?creature"},
            {"damage player", "damage to (?:target|each) (?:player|opponent)|damage to that player"},
            {"sweeper", "(?:destroy|exile) all (?:[a-z]+ )?(?:creatures|permanents|nonland)|damage to each creature|all creatures get -"},
            {"counter spell", "counter target (?:[a-z]+ )?spell"},
            {"draw cards", "draws? (?:a|an additional|two|three|four|x|\\w+) cards?"},
            {"loot", "draw[^.]*, then discard|discard[^.]*, then draw|draw[^.]* then discard"},
            {"tutor", "search your library for (?!(?:a |up to \\w+ |two )?(?:basic )?lands?)"},
            {"land search", "search your library for (?:a |up to \\w+ |two )?(?:basic )?lands?"},
            {"mana", "add \\{|add (?:one|two|three|x) mana|adds? an additional"},
            {"token", "create (?:a|an|one|two|three|four|five|x|\\w+) [^.]*tokens?"},
            {"treasure", "treasure"},
            {"bounce", "return (?:up to \\w+ )?target [^.]*to (?:its|their) owner'?s'? hands?"},
            {"reanimate", "from (?:a|your|any) graveyard (?:on)?to the battlefield|onto the battlefield from (?:a|your) graveyard"},
            {"recursion", "return [^.]*card[^.]* from your graveyard to your hand"},
            {"lifegain", "gain \\d+ life|gains? (?:x )?life|you gain life"},
            {"life loss", "loses? (?:\\d+|x|that much) life"},
            {"discard", "(?:target (?:player|opponent)|each (?:player|opponent)) discards"},
            {"mill", "\\bmills?\\b|put the top [^.]* into (?:his or her|their|your) graveyard"},
            {"+1/+1 counters", "\\+1/\\+1 counter"},
            {"-1/-1 effects", "-1/-1 counter|gets? -\\d+/-\\d+|get -x/-x|gets -x/-x"},
            {"pump", "gets? \\+\\d+/\\+\\d+ until end of turn|gets? \\+x/\\+x"},
            {"anthem", "creatures you control get \\+|other [a-z]+ (?:creatures )?you control get \\+"},
            {"sacrifice outlet", "sacrifice (?:a|an|another) (?:creature|permanent|artifact)[^.]*:"},
            {"edict", "(?:target player|target opponent|each opponent|each player) sacrifices"},
            {"enter trigger", "when ~ enters"},
            {"death trigger", "when ~ dies|whenever (?:a|another) [^.]*dies"},
            {"attack trigger", "whenever ~ attacks|whenever ~ deals combat damage"},
            {"upkeep trigger", "at the beginning of (?:your|each) upkeep"},
            {"end step trigger", "at the beginning of (?:your|each|the next) end step"},
            {"cast trigger", "whenever you cast"},
            {"landfall", "whenever a land (?:you control )?enters"},
            {"activated ability", "(?m)^[^:\\n\"]{1,60}: "},
            {"tap ability", "\\{t\\}[^:\\n]*:"},
            {"tap/stun", "tap target|doesn't untap|don't untap"},
            {"can't block", "can't block"},
            {"evasion grant", "can't be blocked|gains? flying|gains? trample|gains? menace"},
            {"scry/surveil", "\\bscry\\b|\\bsurveil\\b"},
            {"copy", "copy target|copy of|copies of"},
            {"extra turn", "extra turn"},
            {"steal", "gain control of"},
            {"flicker", "exile [^.]*\\. return (?:it|that card|them|those cards) to the battlefield|exile [^.]*then return"},
            {"cost reduction", "costs? \\{\\d\\} less|cost \\{\\w\\} less"},
            {"graveyard hate", "exile (?:target player's|each opponent's|all cards from|all) graveyards?"},
            {"x cost", "\\{x\\}"},
            {"win/lose game", "wins? the game|loses? the game"},
            {"untap", "untap (?:target|all|another|up to)"},
            {"prevent damage", "prevent (?:all|the next)"},
            {"modal", "choose (?:one|two|three|one or more|one or both)"},
            {"graveyard cast", "flashback|escape|unearth|retrace|embalm|disturb|jump-start|cast [^.]*from your graveyard"},
            {"protection grant", "gains? (?:protection|hexproof|indestructible)|gain (?:protection|hexproof|indestructible)"},
            {"opponent hand/library", "look at target (?:player|opponent)'s hand|reveals? (?:their|his or her) hand"},
            {"impulse draw", "exile the top [^.]*(?:you may play|you may cast)"},
            {"each opponent", "each opponent"},
            {"proliferate", "proliferate"},
            {"energy", "\\{e\\}"},
    };
    private static final Pattern[] EFFECT_PATTERNS = new Pattern[EFFECTS.length];

    static {
        for (int i = 0; i < EFFECTS.length; i++)
            EFFECT_PATTERNS[i] = Pattern.compile(EFFECTS[i][1]);
    }

    // block weights after each block is scaled to unit length
    private static final float W_COLORS = 0.55f, W_MV = 0.5f, W_TYPES = 0.8f, W_KEYWORDS = 0.6f, W_STATS = 0.35f,
            W_EFFECTS = 1.0f, W_TAGS = 0.8f;

    /** Without tag vectors: one dimension per tag, for the MAX_TAGS most common tags with at least MIN_TAG_CARDS cards. */
    private static final int MAX_TAGS = 400, MIN_TAG_CARDS = 20;

    private final List<String> names = new ArrayList<>();
    private final List<String> tags;
    private final java.util.Map<String, Integer> tagIndex = new java.util.HashMap<>();
    private final TagEmbedding dense; // tag vectors (TagEmbedding), or EMPTY for one-hot tags
    private final java.util.Map<String, Integer> tagCounts;
    private final int taggedCards;
    private final int colorsAt, mvAt, typesAt, keywordsAt, statsAt, effectsAt, tagsAt, dimension;

    private HeuristicEmbedding(List<String> tags, TagEmbedding dense, java.util.Map<String, Integer> tagCounts, int taggedCards) {
        this.tags = tags;
        this.dense = dense;
        this.tagCounts = tagCounts;
        this.taggedCards = taggedCards;
        colorsAt = add("color: ", COLORS);
        mvAt = add("mana value: ", new String[]{"0", "1", "2", "3", "4", "5", "6", "7+", "scale"});
        typesAt = add("type: ", TYPES);
        keywordsAt = add("keyword: ", KEYWORDS);
        statsAt = add("", new String[]{"power", "toughness", "stats per mana", "variable P/T"});
        String[] effects = new String[EFFECTS.length];
        for (int i = 0; i < EFFECTS.length; i++)
            effects[i] = EFFECTS[i][0];
        effectsAt = add("effect: ", effects);
        if (!dense.isEmpty()) {
            String[] axes = new String[dense.getDimension()];
            for (int i = 0; i < axes.length; i++)
                axes[i] = String.valueOf(i + 1);
            tagsAt = add("tag axis ", axes);
        } else {
            tagsAt = add("tag: ", tags.toArray(new String[0]));
        }
        for (int i = 0; i < tags.size(); i++)
            tagIndex.put(tags.get(i), i);
        dimension = names.size();
    }

    private int add(String prefix, String[] items) {
        int at = names.size();
        for (String s : items)
            names.add(prefix + s);
        return at;
    }

    /** The embedding for this catalog, computed once (memoized on the catalog) and stored in its attributes. */
    public static HeuristicEmbedding of(Catalog catalog) {
        return catalog.derived(ATTRIBUTE, c -> {
            // the most common tags only: thousands of rare ones would make the vectors huge and mostly empty
            List<String> tags = new ArrayList<>();
            c.attributes().getTagCounts().entrySet().stream()
                    .filter(t -> t.getValue() >= MIN_TAG_CARDS)
                    .sorted(java.util.Map.Entry.<String, Integer>comparingByValue().reversed())
                    .limit(MAX_TAGS)
                    .forEach(t -> tags.add(t.getKey()));
            tags.sort(null);
            TagEmbedding dense = TagEmbedding.of(c);
            java.util.Map<String, Integer> counts = c.attributes().getTagCounts();
            int tagged = 0;
            for (CatalogCard card : c.getCards())
                if (!c.attributes().getTags(card.getId()).isEmpty())
                    tagged++;
            HeuristicEmbedding e = new HeuristicEmbedding(dense.isEmpty() ? tags : List.of(), dense, counts, tagged);
            CardAttributes.Vectors v = c.attributes().vectors(ATTRIBUTE, e.dimension);
            for (CatalogCard card : c.getCards())
                v.set(card.getId(), e.embed(card, c.attributes()));
            return e;
        });
    }

    public int getDimension() {
        return dimension;
    }

    /** What each dimension means, e.g. "effect: counter spell". */
    public List<String> getFeatureNames() {
        return names;
    }

    public CardAttributes.Vectors vectors(Catalog catalog) {
        return catalog.attributes().vectors(ATTRIBUTE);
    }

    /**
     * Why two cards are close: the named features they share most (largest products of their vector entries), then,
     * when tags are dense vectors (whose axes have no names), up to three tags both cards carry, rarest first.
     */
    public List<String> explain(Catalog catalog, int a, int b, int count) {
        CardAttributes.Vectors v = vectors(catalog);
        float[] x = v.get(a), y = v.get(b);
        int named = dense.isEmpty() ? dimension : tagsAt;
        Integer[] order = new Integer[named];
        for (int i = 0; i < named; i++)
            order[i] = i;
        Arrays.sort(order, (i, j) -> Float.compare(x[j] * y[j], x[i] * y[i]));
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(count, named) && x[order[i]] * y[order[i]] > 0; i++)
            out.add(names.get(order[i]));
        if (!dense.isEmpty()) {
            List<String> shared = new ArrayList<>(catalog.attributes().getTags(a));
            shared.retainAll(catalog.attributes().getTags(b));
            shared.sort(java.util.Comparator.comparingInt(t -> tagCounts.getOrDefault(t, Integer.MAX_VALUE)));
            for (String t : shared.subList(0, Math.min(3, shared.size())))
                out.add("tag: " + t);
        }
        return out;
    }

    /** Cosine similarity of two cards' vectors. */
    public double similarity(Catalog catalog, int a, int b) {
        CardAttributes.Vectors v = vectors(catalog);
        float[] x = v.get(a), y = v.get(b);
        double dot = 0, nx = 0, ny = 0;
        for (int i = 0; i < dimension; i++) {
            dot += x[i] * y[i];
            nx += x[i] * x[i];
            ny += y[i] * y[i];
        }
        return nx == 0 || ny == 0 ? 0 : dot / Math.sqrt(nx * ny);
    }

    float[] embed(CatalogCard card, CardAttributes attrs) {
        float[] v = new float[dimension];

        ColorSet color = card.getColor();
        if (color.hasWhite()) v[colorsAt] = 1;
        if (color.hasBlue()) v[colorsAt + 1] = 1;
        if (color.hasBlack()) v[colorsAt + 2] = 1;
        if (color.hasRed()) v[colorsAt + 3] = 1;
        if (color.hasGreen()) v[colorsAt + 4] = 1;
        if (color.isColorless()) v[colorsAt + 5] = 1;
        if (color.isMulticolor()) v[colorsAt + 6] = 0.5f;
        scale(v, colorsAt, mvAt, W_COLORS);

        CardType type = card.getType();
        if (!type.isLand()) { // a land's mana value says nothing about it
            int mv = card.getManaValue();
            int bucket = Math.min(mv, 7);
            v[mvAt + bucket] = 1;
            if (bucket > 0) v[mvAt + bucket - 1] = 0.4f; // neighbouring costs are a bit alike
            if (bucket < 7) v[mvAt + bucket + 1] = 0.4f;
            v[mvAt + 8] = Math.min(mv, 10) / 10f;
        }
        scale(v, mvAt, typesAt, W_MV);

        boolean[] types = {type.isCreature(), type.isInstant(), type.isSorcery(), type.isArtifact(), type.isEnchantment(),
                type.isLand(), type.isPlaneswalker(), type.isBattle(), type.isLegendary(), type.hasStringType("Kindred") || type.hasStringType("Tribal"),
                type.hasSubtype("Equipment"), type.hasSubtype("Aura"), type.hasSubtype("Vehicle"), type.hasSubtype("Saga"), type.isBasic()};
        for (int i = 0; i < types.length; i++)
            if (types[i])
                v[typesAt + i] = 1;
        scale(v, typesAt, keywordsAt, W_TYPES);

        StringBuilder text = new StringBuilder();
        for (ICardFace face : card.getFaces()) {
            for (String kw : face.getKeywords()) {
                String k = kw.toLowerCase(Locale.ROOT);
                int cut = k.indexOf(':');
                if (cut >= 0)
                    k = k.substring(0, cut);
                for (int i = 0; i < KEYWORDS.length; i++)
                    if (k.equals(KEYWORDS[i]) || (KEYWORDS[i].equals("landwalk") && k.endsWith("walk")))
                        v[keywordsAt + i] = 1;
            }
            String oracle = face.getOracleText();
            if (oracle != null)
                text.append(oracle.replace("\\n", "\n").replace(face.getName(), "~")).append('\n');
        }
        scale(v, keywordsAt, statsAt, W_KEYWORDS);

        if (type.isCreature()) {
            ICardFace main = card.getRules().getMainPart();
            int power = parseStat(main.getPower()), toughness = parseStat(main.getToughness());
            boolean variable = power < 0 || toughness < 0;
            power = Math.max(power, 0);
            toughness = Math.max(toughness, 0);
            v[statsAt] = Math.min(power, 10) / 10f;
            v[statsAt + 1] = Math.min(toughness, 10) / 10f;
            v[statsAt + 2] = Math.min((power + toughness) / (2f * Math.max(1, card.getManaValue())), 2f) / 2f;
            if (variable)
                v[statsAt + 3] = 1;
        }
        scale(v, statsAt, effectsAt, W_STATS);

        String t = text.toString().toLowerCase(Locale.ROOT).replace(card.getName().toLowerCase(Locale.ROOT), "~");
        for (int i = 0; i < EFFECT_PATTERNS.length; i++)
            if (EFFECT_PATTERNS[i].matcher(t).find())
                v[effectsAt + i] = 1;
        scale(v, effectsAt, tagsAt, W_EFFECTS);

        if (!dense.isEmpty()) {
            float[] tv = dense.cardVector(attrs, card.getId(), tagCounts, taggedCards);
            if (tv != null)
                System.arraycopy(tv, 0, v, tagsAt, tv.length);
        } else {
            for (String tag : attrs.getTags(card.getId())) {
                Integer i = tagIndex.get(tag);
                if (i != null)
                    v[tagsAt + i] = 1;
            }
        }
        scale(v, tagsAt, dimension, W_TAGS);
        return v;
    }

    /** -1 for "*" and other variable values. */
    private static int parseStat(String s) {
        if (s == null)
            return 0;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static void scale(float[] v, int from, int to, float weight) {
        double sum = 0;
        for (int i = from; i < to; i++)
            sum += v[i] * v[i];
        if (sum == 0)
            return;
        float f = (float) (weight / Math.sqrt(sum));
        for (int i = from; i < to; i++)
            v[i] *= f;
    }
}
