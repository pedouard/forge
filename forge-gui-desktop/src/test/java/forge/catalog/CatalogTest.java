package forge.catalog;

import forge.StaticData;
import forge.ai.AITest;
import forge.card.CardDb;
import forge.card.CardType;
import forge.card.ICardFace;
import forge.game.CatalogFormats;
import forge.game.GameFormat;
import forge.item.PaperCard;
import forge.model.FModel;
import org.testng.annotations.Test;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.function.Predicate;

import static org.testng.Assert.*;

/** custom: the card catalog agrees with CardDb and with the formats' own legality checks (docs/custom/catalog.md). */
public class CatalogTest extends AITest {

    private Catalog catalog() {
        return StaticData.instance().catalog();
    }

    @Test
    public void everyPrintingOfCardDbMapsToOnePrintingAndCard() {
        Catalog catalog = catalog();
        CardDb db = StaticData.instance().getCommonCards();
        List<PaperCard> all = CardDb.withExclusionsLifted(() -> new ArrayList<>(db.getAllCards()));
        assertEquals(catalog.getPrintings().size(), all.size(), "printings");
        assertEquals(catalog.getCardCount(), CardDb.withExclusionsLifted(() -> db.getUniqueCards().size()).intValue(), "cards");
        for (PaperCard pc : all) {
            Printing p = catalog.getPrinting(pc);
            assertNotNull(p, pc.getName() + "|" + pc.getEdition());
            assertSame(p.getCard().getRules(), pc.getRules(), pc.getName());
            assertSame(catalog.getCard(pc), p.getCard());
            assertSame(catalog.getPrinting(pc.getFoiled()), p, "foil maps to the same printing");
        }
        for (CatalogCard c : catalog.getCards()) {
            assertSame(catalog.getCard(c.getId()), c);
            assertFalse(c.getPrintings().isEmpty(), c.getName());
            assertTrue(c.getPrintings().contains(c.getRepresentative()), c.getName());
        }
    }

    @Test
    public void namesFacesAndFlavorNamesResolve() {
        Catalog catalog = catalog();
        for (CatalogCard c : catalog.getCards()) {
            assertSame(catalog.findCard(c.getName()), c, c.getName());
            for (ICardFace face : c.getFaces())
                if (face != null)
                    assertTrue(catalog.findCards(face.getName()).contains(c), face.getName());
            for (Printing p : c.getPrintings())
                assertTrue(catalog.findCards(p.getDisplayName()).contains(c), p.getDisplayName());
        }
        assertEquals(catalog.findCards("Fire").size() >= 2, true, "Fire is a face of two cards");
        assertEquals(catalog.findCard("fire // ice").getName(), "Fire // Ice");
        assertEquals(catalog.findCard("Lim-Dul's Vault").getName(), "Lim-Dûl's Vault", "accents don't matter");
    }

    @Test
    public void legalityBitsetsAgreeWithTheFormatChecks() {
        Catalog catalog = catalog();
        for (GameFormat format : mainFormats()) {
            BitSet legal = CatalogFormats.legal(catalog, format);
            Predicate<PaperCard> rules = format.getFilterRules();
            int checked = 0;
            for (Printing p : catalog.getPrintings()) {
                assertEquals(legal.get(p.getCard().getId()), rules.test(p.getPaperCard()),
                        format.getName() + ": " + p);
                checked++;
            }
            assertTrue(legal.cardinality() > 1000, format.getName() + " has " + legal.cardinality() + " cards");
            System.out.println("Catalog legality " + format.getName() + ": " + legal.cardinality() + " cards, " + checked + " printings checked");
        }
    }

    @Test
    public void queriesCombineConditions() {
        Catalog catalog = catalog();
        BitSet pauper = CatalogFormats.legal(catalog, FModel.getFormats().getPauper());
        List<CatalogCard> found = catalog.query().and(pauper).identityWithin("U").type(CardType.CoreType.Creature)
                .manaValue(1, 2).cards();
        assertFalse(found.isEmpty());
        for (CatalogCard c : found) {
            assertTrue(pauper.get(c.getId()));
            assertTrue(c.getType().isCreature(), c.getName());
            assertTrue(c.getManaValue() >= 1 && c.getManaValue() <= 2, c.getName());
            assertFalse(c.getColorIdentity().hasAnyColor((byte) ~forge.card.MagicColor.BLUE), c.getName());
        }
        assertTrue(catalog.query().printedIn("LEA").count() > 250);
    }

    @Test
    public void attributesHoldTagsNumbersAndVectors() {
        Catalog catalog = catalog();
        CardAttributes a = catalog.attributes();
        int bolt = catalog.findCard("Lightning Bolt").getId();
        int shock = catalog.findCard("Shock").getId();
        int growth = catalog.findCard("Giant Growth").getId();
        a.addTag("test-burn", bolt);
        a.addTag("test-burn", shock);
        assertEquals(catalog.query().tagged("test-burn").count(), 2);
        assertTrue(a.getTags(bolt).contains("test-burn"));
        a.setNumber("test-rating", bolt, 3.5);
        assertEquals(a.getNumber("test-rating", bolt), 3.5);
        assertTrue(Double.isNaN(a.getNumber("test-rating", shock)));
        CardAttributes.Vectors v = a.vectors("test-vec", 3);
        v.set(bolt, new float[]{1, 0, 0});
        v.set(shock, new float[]{0.9f, 0.1f, 0});
        v.set(growth, new float[]{0, 0, 1});
        assertEquals(v.nearest(bolt, 2, null), new int[]{shock, growth});
    }

    @Test
    public void scryfallNamesMatchForgeCards() {
        Catalog catalog = catalog();
        assertEquals(CatalogData.match(catalog, "Bonecrusher Giant // Stomp").getName(), "Bonecrusher Giant");
        assertEquals(CatalogData.match(catalog, "Fire // Ice").getName(), "Fire // Ice");
        assertEquals(CatalogData.match(catalog, "Delver of Secrets // Insectile Aberration").getName(), "Delver of Secrets");
        assertNull(CatalogData.match(catalog, "Not A Real Card"));
        assertEquals(CatalogData.parseCsvLine("a,\"b, \"\"c\"\"\",d"), new String[]{"a", "b, \"c\"", "d"});
    }

    @Test
    public void shippedScryfallDataLoads() {
        Catalog catalog = catalog();
        CardAttributes a = catalog.attributes();
        assertEquals(a.getText(CatalogData.ORACLE_ID, catalog.findCard("Lightning Bolt").getId()), "4457ed35-7c10-48c8-9776-456485fdf070");
        assertNotNull(a.getText(CatalogData.ORACLE_ID, catalog.findCard("Fire // Ice").getId()));
        assertNotNull(a.getText(CatalogData.ORACLE_ID, catalog.findCard("Delver of Secrets").getId()));
        int withId = 0;
        for (CatalogCard c : catalog.getCards())
            if (a.getText(CatalogData.ORACLE_ID, c.getId()) != null)
                withId++;
        assertTrue(withId > catalog.getCardCount() * 0.95, withId + " of " + catalog.getCardCount() + " cards have an oracle id");
        assertTrue(a.getTags(catalog.findCard("Counterspell").getId()).contains("counterspell"));
        assertTrue(catalog.query().tagged("removal").count() > 1000);
    }

    @Test
    public void heuristicEmbeddingFindsCardsThatPlayAlike() {
        Catalog catalog = catalog();
        HeuristicEmbedding e = HeuristicEmbedding.of(catalog);
        assertSame(HeuristicEmbedding.of(catalog), e);
        assertEquals(e.getFeatureNames().size(), e.getDimension());
        CardAttributes.Vectors v = e.vectors(catalog);
        for (CatalogCard c : catalog.getCards())
            assertTrue(v.has(c.getId()), c.getName());

        assertMostNeighbors(catalog, "Lightning Bolt", 7, c -> c.getColor().hasRed() && text(c).contains("damage"));
        assertMostNeighbors(catalog, "Llanowar Elves", 7, c -> c.getType().isCreature() && text(c).contains("add {"));
        assertMostNeighbors(catalog, "Counterspell", 8, c -> text(c).contains("counter target"));
        assertMostNeighbors(catalog, "Wrath of God", 7, c -> text(c).matches("(?s).*(destroy|exile) all .*|.*damage to each creature.*|.*all creatures get -.*"));
        int bolt = catalog.findCard("Lightning Bolt").getId(), shock = catalog.findCard("Shock").getId();
        assertTrue(e.explain(catalog, bolt, shock, 3).contains("effect: damage any target"));
        assertTrue(e.similarity(catalog, bolt, shock) > e.similarity(catalog, bolt, catalog.findCard("Llanowar Elves").getId()));
    }

    @Test
    public void tagEmbeddingKeepsTagSimilarity() throws Exception {
        Catalog catalog = catalog();
        CardAttributes a = catalog.attributes();
        TagEmbedding e = TagEmbedding.build(catalog, 64, 5, 1);
        assertTrue(e.getDimension() > 0);
        // tags on the same cards point the same way (a low-rank fit shrinks dot products, but keeps their order)
        String x = "removal", y = "creature-removal";
        BitSet bx = a.getTagged(x), by = a.getTagged(y);
        BitSet both = (BitSet) bx.clone();
        both.and(by);
        double cosine = both.cardinality() / Math.sqrt((double) bx.cardinality() * by.cardinality());
        float[] vx = e.get(x), vy = e.get(y);
        double dot = 0, nx = 0, ny = 0;
        for (int i = 0; i < vx.length; i++) {
            dot += vx[i] * vy[i];
            nx += vx[i] * vx[i];
            ny += vy[i] * vy[i];
        }
        assertTrue(cosine > 0.5, "removal and creature-removal share most cards: " + cosine);
        assertTrue(dot / Math.sqrt(nx * ny) > 0.8, "vectors of removal / creature-removal: " + dot / Math.sqrt(nx * ny));
        assertTrue(e.nearest("creature-removal", 3).stream().anyMatch(n -> n.getKey().equals("removal")),
                "near creature-removal: " + e.nearest("creature-removal", 3));

        java.io.File f = java.io.File.createTempFile("tag-vectors", ".csv");
        try {
            e.save(f);
            TagEmbedding loaded = TagEmbedding.load(f);
            assertEquals(loaded.getTags(), e.getTags());
            assertEquals(loaded.get(x)[0], e.get(x)[0], 1e-3);
        } finally {
            f.delete();
        }
        if (a.getTagCounts().size() > 1000) { // the full Tagger import
            List<String> near = new ArrayList<>();
            for (java.util.Map.Entry<String, Double> n : TagEmbedding.build(catalog, 64, 5, 1).nearest("counterspell", 8))
                near.add(n.getKey());
            assertTrue(near.stream().anyMatch(t -> t.contains("counter")), "near counterspell: " + near);
        }
    }

    private static String text(CatalogCard c) {
        return c.getRules().getOracleText().toLowerCase();
    }

    private static void assertMostNeighbors(Catalog catalog, String name, int atLeast, Predicate<CatalogCard> alike) {
        HeuristicEmbedding e = HeuristicEmbedding.of(catalog);
        int id = catalog.findCard(name).getId();
        int[] near = e.vectors(catalog).nearest(id, 10, null);
        List<String> names = new ArrayList<>();
        int ok = 0;
        for (int n : near) {
            names.add(catalog.getCard(n).getName());
            if (alike.test(catalog.getCard(n)))
                ok++;
        }
        System.out.println("Nearest to " + name + ": " + names);
        assertTrue(ok >= atLeast, name + ": only " + ok + " of " + names + " look alike");
    }

    @Test
    public void rebuildsOnlyWhenTheCardsChange() {
        Catalog first = catalog();
        assertSame(catalog(), first);
    }

    static List<GameFormat> mainFormats() {
        List<GameFormat> formats = new ArrayList<>();
        for (String name : new String[]{"Standard", "Pioneer", "Modern", "Legacy", "Vintage", "Pauper"}) {
            GameFormat f = FModel.getFormats().get(name);
            if (f != null)
                formats.add(f);
        }
        return formats;
    }
}
