package forge.adventure.world;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.math.Vector2;
import forge.adventure.data.BiomeData;
import forge.adventure.data.DialogData;
import forge.adventure.data.EnemyData;
import forge.adventure.data.PointOfInterestData;
import forge.adventure.data.WorldData;
import forge.adventure.player.AdventurePlayer;
import forge.adventure.pointofintrest.PointOfInterest;
import forge.adventure.util.EloRatings;

import java.util.*;

/**
 * custom: world progression. The land is cut into three rings around the start (Heartland, Midlands, Frontier) by magical
 * wards. A locked ring is veiled and impassable; it opens after beating dungeon bosses (Midlands) or a castle (Frontier).
 * Rings are computed from the saved map when a world is loaded or generated, nothing is written into the terrain, so old
 * saves get the same rings; every ring that holds a place the player already visited is opened for good on load.
 * Also places the nine Power 9 vaults in the Frontier when a world doesn't have them yet.
 * Only active for planes whose world.json sets "progression": true.
 */
public final class WorldProgress {
    public static final int HEARTLAND = 1, MIDLANDS = 2, FRONTIER = 3;
    /** Ring edges, as a fraction of half the map width (a little noise is added so the rings don't look drawn with a compass). */
    private static final float EDGE_MIDLANDS = 0.40f, EDGE_FRONTIER = 0.76f;
    public static final int BOSSES_FOR_MIDLANDS = 2;
    public static final int CASTLES_FOR_FRONTIER = 1;
    /** Quest flags: wpRing2 / wpRing3 = 1 once that ring is open, wpBosses = dungeon bosses beaten, wpBoss_<id> = that place counted. */
    public static final String FLAG_RING = "wpRing", FLAG_BOSSES = "wpBosses", FLAG_BOSS = "wpBoss_";
    public static final String FLAG_CASTLES = "Ch1CastlesComplete";
    public static final String VAULT_TAG = "Power9Vault";
    private static final String[] RING_NAMES = {"", "the Heartland", "the Midlands", "the Frontier"};

    private static final WorldProgress INSTANCE = new WorldProgress();

    public static WorldProgress get() {
        return INSTANCE;
    }

    private World world;
    private boolean enabled;
    private byte[][] rings; // [x][y], y counted from the bottom like world positions
    private int width, height, tileSize, roadBit = -1;
    private final boolean[] open = new boolean[4];
    private final List<int[]> gates = new ArrayList<>(); // {tileX, tileY, outer ring}
    private Pixmap miniMap;
    private Pixmap miniMapSource;
    private final Map<String, Integer> eloCache = new HashMap<>();
    private long version; // bumps when a ring opens, so views know to redraw

    private WorldProgress() { }

    public boolean enabled() {
        return enabled;
    }

    public long version() {
        return version;
    }

    // ---------------------------------------------------------------- setup

    /** Called once a world is loaded or generated (player data already loaded). */
    public void attach(World w) {
        world = w;
        WorldData data = w.getData();
        enabled = data != null && data.progression;
        disposeMiniMap();
        eloCache.clear();
        gates.clear();
        rings = null;
        version++;
        if (!enabled)
            return;
        width = w.getWidthInTiles();
        height = w.getHeightInTiles();
        tileSize = w.getTileSize();
        roadBit = data.GetBiomes().size();
        computeRings(w);
        placeVaults(w);
        fitRingsAroundPlaces(w);
        findGates(w);
        seedFromVisits(w);
        refresh(false);
    }

    private float wobble(double angle, long seed) {
        Random r = new Random(seed ^ 0x5eedL);
        double a = r.nextDouble() * Math.PI * 2, b = r.nextDouble() * Math.PI * 2, c = r.nextDouble() * Math.PI * 2;
        return (float) (0.014 * Math.sin(3 * angle + a) + 0.009 * Math.sin(5 * angle + b) + 0.005 * Math.sin(11 * angle + c));
    }

    private void computeRings(World w) {
        rings = new byte[width][height];
        float cx = width / 2f, cy = height / 2f, half = width / 2f;
        long seed = w.getSeed();
        // the noise only depends on the angle: precompute it per degree
        float[] wob = new float[361];
        for (int i = 0; i <= 360; i++)
            wob[i] = wobble(Math.toRadians(i), seed);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                float dx = x + 0.5f - cx, dy = y + 0.5f - cy;
                float d = (float) Math.sqrt(dx * dx + dy * dy) / half;
                int deg = (int) ((Math.toDegrees(Math.atan2(dy, dx)) + 360) % 360);
                d += wob[deg];
                rings[x][y] = (byte) (d < EDGE_MIDLANDS ? HEARTLAND : d < EDGE_FRONTIER ? MIDLANDS : FRONTIER);
            }
        }
    }

    /** A place sits fully inside its own ring: the tiles under it (plus a margin) take the ring of its centre. */
    private void fitRingsAroundPlaces(World w) {
        for (PointOfInterest poi : w.getAllPointOfInterest()) {
            Rectangle r = poi.getBoundingRectangle();
            int ring = ringAtPixel(r.x + r.width / 2, r.y + r.height / 2);
            int x0 = (int) (r.x / tileSize) - 2, x1 = (int) ((r.x + r.width) / tileSize) + 2;
            int y0 = (int) (r.y / tileSize) - 2, y1 = (int) ((r.y + r.height) / tileSize) + 2;
            for (int x = x0; x <= x1; x++)
                for (int y = y0; y <= y1; y++)
                    if (x >= 0 && y >= 0 && x < width && y < height)
                        rings[x][y] = (byte) ring;
        }
    }

    /** Gates stand where a road crosses into an outer ring. */
    private void findGates(World w) {
        long road = 1L << roadBit;
        for (int x = 1; x < width - 1; x++) {
            for (int y = 1; y < height - 1; y++) {
                if ((w.getBiome(x, y) & road) == 0)
                    continue;
                int r = rings[x][y];
                for (int nx = -1; nx <= 1; nx++) {
                    for (int ny = -1; ny <= 1; ny++) {
                        int o = rings[x + nx][y + ny];
                        if (o <= r || (w.getBiome(x + nx, y + ny) & road) == 0)
                            continue;
                        boolean near = false;
                        for (int[] g : gates) {
                            if (g[2] == o && Math.abs(g[0] - x) < 20 && Math.abs(g[1] - y) < 20) {
                                near = true;
                                break;
                            }
                        }
                        if (!near)
                            gates.add(new int[]{x + nx, y + ny, o});
                    }
                }
            }
        }
    }

    /** Old saves: a ring holding a visited place (or the player) was reached already, so it stays open. */
    private void seedFromVisits(World w) {
        AdventurePlayer p = AdventurePlayer.current();
        if (p == null)
            return;
        int reached = ringAtPixel(p.getWorldPosX(), p.getWorldPosY());
        for (PointOfInterest poi : w.getAllPointOfInterest()) {
            if (WorldSave.getCurrentSave().hasVisited(poi.getID()))
                reached = Math.max(reached, ringOf(poi));
        }
        for (int ring = MIDLANDS; ring <= reached; ring++)
            p.setQuestFlag(FLAG_RING + ring, 1);
    }

    // ---------------------------------------------------------------- rules

    /** Re-evaluates the rings. Returns a text for every ring that just opened (empty when nothing changed). */
    public List<String> refresh(boolean announce) {
        List<String> opened = new ArrayList<>();
        if (!enabled)
            return opened;
        AdventurePlayer p = AdventurePlayer.current();
        open[0] = open[HEARTLAND] = true;
        boolean frontier = p.getQuestFlag(FLAG_RING + FRONTIER) > 0 || p.getQuestFlag(FLAG_CASTLES) >= CASTLES_FOR_FRONTIER;
        boolean midlands = frontier || p.getQuestFlag(FLAG_RING + MIDLANDS) > 0 || p.getQuestFlag(FLAG_BOSSES) >= BOSSES_FOR_MIDLANDS;
        boolean changed = setOpen(p, MIDLANDS, midlands, opened, announce);
        changed |= setOpen(p, FRONTIER, frontier, opened, announce);
        if (changed) {
            version++;
            disposeMiniMap();
        }
        return opened;
    }

    private boolean setOpen(AdventurePlayer p, int ring, boolean value, List<String> opened, boolean announce) {
        boolean was = open[ring];
        open[ring] = value;
        if (value && p.getQuestFlag(FLAG_RING + ring) == 0)
            p.setQuestFlag(FLAG_RING + ring, 1);
        if (value && !was && announce)
            opened.add("The ward around " + RING_NAMES[ring] + " fades. " + ringBlurb(ring));
        return was != value;
    }

    private static String ringBlurb(int ring) {
        return ring == MIDLANDS ? "The capitals and three castles lie beyond, and the enemies there are tougher."
                : "The far coasts are open. The strongest enemies roam there, and the Power 9 vaults wait for the castle lords' conquerors.";
    }

    public boolean isOpen(int ring) {
        return !enabled || ring <= HEARTLAND || open[ring];
    }

    /** Called when a boss enemy is beaten inside a place; each place counts once. */
    public void onBossDefeated(PointOfInterest poi) {
        if (poi == null)
            return;
        AdventurePlayer p = AdventurePlayer.current();
        String key = FLAG_BOSS + Integer.toHexString(poi.getID().hashCode());
        if (p.getQuestFlag(key) > 0)
            return;
        p.setQuestFlag(key, 1);
        p.setQuestFlag(FLAG_BOSSES, Math.min(120, p.getQuestFlag(FLAG_BOSSES) + 1));
    }

    /** What opens a ring, with progress. */
    public String lockReason(int ring) {
        AdventurePlayer p = AdventurePlayer.current();
        if (ring == MIDLANDS) {
            int left = BOSSES_FOR_MIDLANDS - p.getQuestFlag(FLAG_BOSSES);
            return "A ward seals " + RING_NAMES[ring] + ". Defeat " + left + " more dungeon boss" + (left > 1 ? "es" : "")
                    + " in the Heartland to break it (" + p.getQuestFlag(FLAG_BOSSES) + "/" + BOSSES_FOR_MIDLANDS + ").";
        }
        return "A ward seals " + RING_NAMES[ring] + ". Defeat a castle lord to break it.";
    }

    public String ringName(int ring) {
        return ring > 0 && ring < RING_NAMES.length ? RING_NAMES[ring] : "";
    }

    // ---------------------------------------------------------------- queries

    public int ringAt(int tx, int ty) {
        if (rings == null || tx < 0 || ty < 0 || tx >= width || ty >= height)
            return FRONTIER;
        return rings[tx][ty];
    }

    public int ringAtPixel(float x, float y) {
        return ringAt((int) (x / tileSize), (int) (y / tileSize));
    }

    public int ringOf(PointOfInterest poi) {
        Rectangle r = poi.getBoundingRectangle();
        return ringAtPixel(r.x + r.width / 2, r.y + r.height / 2);
    }

    public boolean isLockedTile(int tx, int ty) {
        return enabled && rings != null && !open[ringAt(tx, ty)];
    }

    public boolean isLocked(PointOfInterest poi) {
        return enabled && rings != null && poi != null && !open[ringOf(poi)];
    }

    /** True when the rectangle (world pixels) touches a locked tile. */
    public boolean lockedRect(Rectangle r) {
        if (!enabled || rings == null || (open[MIDLANDS] && open[FRONTIER]))
            return false;
        int x0 = (int) (r.x / tileSize), x1 = (int) ((r.x + r.width) / tileSize);
        int y0 = (int) (r.y / tileSize), y1 = (int) ((r.y + r.height) / tileSize);
        return isLockedTile(x0, y0) || isLockedTile(x1, y0) || isLockedTile(x0, y1) || isLockedTile(x1, y1);
    }

    /** Locked ring the rectangle runs into, or 0. */
    public int lockedRingAt(Rectangle r) {
        if (!lockedRect(r))
            return 0;
        int x0 = (int) (r.x / tileSize), x1 = (int) ((r.x + r.width) / tileSize);
        int y0 = (int) (r.y / tileSize), y1 = (int) ((r.y + r.height) / tileSize);
        int ring = 0;
        for (int[] t : new int[][]{{x0, y0}, {x1, y0}, {x0, y1}, {x1, y1}})
            if (isLockedTile(t[0], t[1]))
                ring = ring == 0 ? ringAt(t[0], t[1]) : Math.min(ring, ringAt(t[0], t[1]));
        return ring;
    }

    public List<int[]> gates() {
        return gates;
    }

    // ---------------------------------------------------------------- enemies

    /** Spawn weight factor: weaker decks are favoured in the Heartland, stronger ones in the Frontier. */
    public double spawnWeight(EnemyData enemy, int ring) {
        if (!enabled || enemy == null || ring == MIDLANDS)
            return 1;
        int elo = eloCache.computeIfAbsent(enemy.getName(), k -> EloRatings.estimate(enemy));
        double f = Math.pow(2, (elo - 1500) / 200.0);
        if (ring == HEARTLAND)
            return clamp(elo > 1700 ? 0.1 / f : 1 / f);
        return clamp(f);
    }

    private static double clamp(double v) {
        return Math.max(0.05, Math.min(8, v));
    }

    // ---------------------------------------------------------------- vaults

    public static boolean isVault(PointOfInterestData data) {
        return data != null && data.questTags != null && Arrays.asList(data.questTags).contains(VAULT_TAG);
    }

    /** Text for a sealed vault: which castles are still missing. */
    public String vaultLockReason(PointOfInterest poi) {
        AdventurePlayer p = AdventurePlayer.current();
        StringBuilder sb = new StringBuilder("The vault of " + poi.getDisplayName().replace("Vault of ", "") + " is sealed. ");
        for (DialogData.ActionData.QuestFlag flag : poi.getData().questFlagsToActivate) {
            int have = p.getQuestFlag(flag.key);
            if (have >= flag.val)
                continue;
            if (FLAG_CASTLES.equals(flag.key))
                sb.append("Defeat all five castle lords (").append(have).append("/").append(flag.val).append(").");
            else
                sb.append("Defeat the lord of the ").append(flag.key.replace("Ch1", "").replace("CastleComplete", "")).append(" Castle.");
        }
        return sb.toString();
    }

    private void placeVaults(World w) {
        List<PointOfInterestData> vaults = new ArrayList<>();
        for (PointOfInterestData d : PointOfInterestData.getAllPointOfInterest())
            if (isVault(d))
                vaults.add(d);
        if (vaults.isEmpty())
            return;
        // directions: the colour of a Mox points at its biome; the other vaults go in the gaps between colours
        Map<String, Double> colourAngle = new LinkedHashMap<>();
        for (BiomeData b : w.getData().GetBiomes()) {
            String c = colourOfBiome(b.name);
            if (c != null)
                colourAngle.put(c, Math.atan2((1 - b.startPointY) - 0.5, b.startPointX - 0.5));
        }
        List<Double> sorted = new ArrayList<>(colourAngle.values());
        Collections.sort(sorted);
        List<Double> gaps = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            double a = sorted.get(i), b = i + 1 < sorted.size() ? sorted.get(i + 1) : sorted.get(0) + Math.PI * 2;
            gaps.add((a + b) / 2);
        }
        int gapIndex = 0;
        Random rand = new Random(w.getSeed() ^ 0x9a17L);
        for (PointOfInterestData d : vaults) {
            if (w.findPointsOfInterest(d.name) != null)
                continue;
            String colour = vaultColour(d);
            double angle;
            if (colour != null && colourAngle.containsKey(colour))
                angle = colourAngle.get(colour) + 0.22; // beside the castle, not on top of it
            else if (!gaps.isEmpty())
                angle = gaps.get(gapIndex++ % gaps.size());
            else
                angle = rand.nextDouble() * Math.PI * 2;
            Vector2 pos = findVaultSpot(w, angle);
            if (pos == null) {
                System.err.println("WorldProgress: no room for " + d.name);
                continue;
            }
            // the spot is already walkable: the terrain is left alone so the same spot is found on every load
            // (vaults are not saved, see PointOfInterestMap.save, and their id depends on the position)
            w.addPointOfInterest(new PointOfInterest(d, pos, rand));
        }
    }

    private static String colourOfBiome(String name) {
        if (name == null) return null;
        switch (name.toLowerCase()) {
            case "white": return "W";
            case "blue": return "U";
            case "black": return "B";
            case "red": return "R";
            case "green": return "G";
            default: return null;
        }
    }

    private static String vaultColour(PointOfInterestData d) {
        for (String t : d.questTags) {
            if (t.startsWith("VaultColor"))
                return t.substring("VaultColor".length());
        }
        return null;
    }

    /** Free land along a ray from the centre: walkable 7x7 tiles, outer ring, far from other places. */
    private Vector2 findVaultSpot(World w, double angle) {
        float cx = width / 2f, cy = height / 2f, half = width / 2f;
        List<PointOfInterest> all = w.getAllPointOfInterest();
        // first pass is picky (roomy spot, far from other places), the second one settles for less
        for (int pass = 0; pass < 2; pass++) {
            int room = pass == 0 ? 3 : 2;
            float apart = tileSize * (pass == 0 ? 14 : 9);
            Vector2 spot = findVaultSpot(w, angle, all, cx, cy, half, room, apart);
            if (spot != null)
                return spot;
        }
        return null;
    }

    private Vector2 findVaultSpot(World w, double angle, List<PointOfInterest> all, float cx, float cy, float half, int room, float apart) {
        for (int spread = 0; spread <= 80; spread++) {
            double a = angle + (spread % 2 == 0 ? 1 : -1) * (spread / 2) * 0.02;
            for (float d = 0.95f; d >= EDGE_FRONTIER + 0.03f; d -= 0.005f) {
                int tx = (int) (cx + Math.cos(a) * d * half), ty = (int) (cy + Math.sin(a) * d * half);
                if (tx < 5 || ty < 5 || tx >= width - 5 || ty >= height - 5 || rings[tx][ty] != FRONTIER)
                    continue;
                if (!walkable(w, tx, ty, room))
                    continue;
                float px = tx * tileSize, py = ty * tileSize;
                boolean crowded = false;
                for (PointOfInterest o : all) {
                    if (o.getPosition().dst(px, py) < apart) {
                        crowded = true;
                        break;
                    }
                }
                if (!crowded)
                    return new Vector2(px, py);
            }
        }
        return null;
    }

    private boolean walkable(World w, int tx, int ty, int r) {
        for (int x = tx - r; x <= tx + r; x++) {
            for (int y = ty - r; y <= ty + r; y++) {
                if (w.isTerrainColliding(x, y))
                    return false;
                int biome = World.highestBiome(w.getBiome(x, y));
                if (biome == 0) // ocean
                    return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- drawing

    private static final Color VEIL = new Color(0.12f, 0.04f, 0.24f, 0.62f);
    private static final Color WARD = new Color(0.72f, 0.42f, 1f, 0.85f);
    private static final Color WARD_SOFT = new Color(0.62f, 0.36f, 0.95f, 0.35f);
    private static final Color STONE = new Color(0.62f, 0.60f, 0.56f, 1f);
    private static final Color STONE_DARK = new Color(0.25f, 0.24f, 0.24f, 1f);
    private static final Color STONE_LIGHT = new Color(0.82f, 0.80f, 0.76f, 1f);
    private static final Color RUNE = new Color(0.85f, 0.65f, 1f, 1f);

    /** Paints veil, ward line and standing stones on one chunk texture (pixmap y grows downwards). */
    public void decorateChunk(Pixmap pix, int chunkX, int chunkY, int chunkSize, int ts) {
        if (!enabled || rings == null)
            return;
        Pixmap.Blending old = pix.getBlending();
        pix.setBlending(Pixmap.Blending.SourceOver);
        int size = chunkSize * ts;
        for (int cx = 0; cx < chunkSize; cx++) {
            for (int cy = 0; cy < chunkSize; cy++) {
                int tx = cx + chunkSize * chunkX, ty = cy + chunkSize * chunkY;
                if (tx >= width || ty >= height)
                    continue;
                int ring = rings[tx][ty];
                boolean locked = !open[ring];
                int px = cx * ts, py = size - (cy + 1) * ts;
                if (locked) {
                    pix.setColor(VEIL);
                    pix.fillRectangle(px, py, ts, ts);
                }
                // outer side of a ring edge: the ward
                int edges = 0; // bit 0 left, 1 right, 2 up, 3 down (towards the inner ring)
                if (ringAt(tx - 1, ty) < ring) edges |= 1;
                if (ringAt(tx + 1, ty) < ring) edges |= 2;
                if (ringAt(tx, ty + 1) < ring) edges |= 4;
                if (ringAt(tx, ty - 1) < ring) edges |= 8;
                if (edges == 0)
                    continue;
                if (locked) {
                    pix.setColor(WARD_SOFT);
                    pix.fillRectangle(px, py, ts, ts);
                    pix.setColor(WARD);
                    if ((edges & 1) != 0) pix.fillRectangle(px, py, 3, ts);
                    if ((edges & 2) != 0) pix.fillRectangle(px + ts - 3, py, 3, ts);
                    if ((edges & 4) != 0) pix.fillRectangle(px, py, ts, 3);
                    if ((edges & 8) != 0) pix.fillRectangle(px, py + ts - 3, ts, 3);
                }
                if (Math.floorMod(tx * 7 + ty * 13, 3) == 0 && !isRoad(tx, ty) && isDryLand(tx, ty))
                    drawStone(pix, px + ts / 2 - 2, py + 2, locked);
            }
        }
        pix.setBlending(old);
    }

    private boolean isRoad(int tx, int ty) {
        return world != null && (world.getBiome(tx, ty) & (1L << roadBit)) != 0;
    }

    private boolean isDryLand(int tx, int ty) {
        return world != null && !world.isTerrainColliding(tx, ty) && World.highestBiome(world.getBiome(tx, ty)) != 0;
    }

    private void drawStone(Pixmap pix, int x, int y, boolean glowing) {
        pix.setColor(STONE_DARK);
        pix.fillRectangle(x, y + 1, 5, 11);
        pix.fillRectangle(x + 1, y, 3, 1);
        pix.setColor(STONE);
        pix.fillRectangle(x + 1, y + 1, 3, 10);
        pix.setColor(STONE_LIGHT);
        pix.fillRectangle(x + 1, y + 1, 1, 9);
        pix.setColor(glowing ? RUNE : STONE_DARK);
        pix.drawPixel(x + 2, y + 4);
        pix.drawPixel(x + 3, y + 5);
        pix.drawPixel(x + 2, y + 7);
    }

    /** The minimap with veil, ward lines and vault markers drawn on top. Cached until a ring opens. */
    public Pixmap decorateMiniMap(Pixmap base) {
        if (!enabled || rings == null || base == null)
            return base;
        if (miniMap != null && miniMapSource == base)
            return miniMap;
        disposeMiniMap();
        miniMapSource = base;
        miniMap = new Pixmap(base.getWidth(), base.getHeight(), base.getFormat());
        miniMap.setBlending(Pixmap.Blending.None);
        miniMap.drawPixmap(base, 0, 0);
        miniMap.setBlending(Pixmap.Blending.SourceOver);
        int mt = Math.max(1, base.getWidth() / width);
        Color edgeOpen = new Color(0.95f, 0.82f, 0.45f, 0.85f);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                int ring = rings[x][y];
                boolean locked = !open[ring];
                int px = x * mt, py = (height - 1 - y) * mt; // minimap row 0 is the top
                boolean edge = ringAt(x - 1, y) < ring || ringAt(x + 1, y) < ring || ringAt(x, y - 1) < ring || ringAt(x, y + 1) < ring;
                if (locked) {
                    miniMap.setColor(VEIL);
                    miniMap.fillRectangle(px, py, mt, mt);
                }
                if (edge) {
                    miniMap.setColor(locked ? WARD : edgeOpen);
                    miniMap.fillRectangle(px, py, mt, mt);
                }
            }
        }
        for (PointOfInterest poi : world.getAllPointOfInterest()) {
            if (!isVault(poi.getData()))
                continue;
            int px = (int) (poi.getPosition().x / tileSize * mt), py = (int) ((height - poi.getPosition().y / tileSize) * mt);
            boolean active = poi.getActive();
            drawDiamond(miniMap, px, py, 7, Color.BLACK);
            drawDiamond(miniMap, px, py, 5, active ? new Color(1f, 0.82f, 0.25f, 1f) : new Color(0.55f, 0.45f, 0.70f, 1f));
        }
        return miniMap;
    }

    private static void drawDiamond(Pixmap p, int cx, int cy, int r, Color c) {
        p.setColor(c);
        for (int dy = -r; dy <= r; dy++) {
            int w = r - Math.abs(dy);
            p.drawLine(cx - w, cy + dy, cx + w, cy + dy);
        }
    }

    private void disposeMiniMap() {
        if (miniMap != null) {
            miniMap.dispose();
            miniMap = null;
        }
        miniMapSource = null;
    }
}
