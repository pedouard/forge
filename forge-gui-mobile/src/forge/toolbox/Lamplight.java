package forge.toolbox;

import com.badlogic.gdx.graphics.Color;
import forge.Forge;

import java.util.HashMap;
import java.util.Map;

/**
 * Lamplight theme for the duel screen in Adventure mode.
 * <p>
 * The match HUD (prompt bar, phase bar, stack, menu bar, player panels, drop-downs) draws its
 * "frosted glass" with a handful of hardcoded slate colours and faint white edges spread over many
 * classes. Rather than fork each class, {@link forge.Graphics} passes every shape colour through
 * {@link #remap(Color)}: in Adventure mode those exact glass colours become the Lamplight walnut,
 * brass and gold (alpha kept). Everything else, and all of classic mode, is untouched.
 */
public final class Lamplight {
    private static final Map<Integer, Color> CACHE = new HashMap<>();

    // Lamplight tokens (tools/ui-theme/lamplight.json)
    private static final int[] PANEL = {29, 23, 18};
    private static final int[] PANEL2 = {43, 34, 25};
    private static final int[] PANEL_HI = {58, 46, 33};
    private static final int[] OUTLINE = {18, 14, 10};
    private static final int[] BRASS = {195, 154, 91};
    private static final int[] GOLD = {233, 168, 60};
    private static final int[] BAD = {216, 100, 74};

    private Lamplight() { }

    public static boolean on() {
        return Forge.isMobileAdventureMode;
    }

    /** The Lamplight replacement for a frosted-glass colour, or the colour itself. */
    public static Color remap(Color c) {
        if (c == null || !Forge.isMobileAdventureMode) return c;
        int r = Math.round(c.r * 255), g = Math.round(c.g * 255), b = Math.round(c.b * 255);
        int[] to = null;
        if (near(r, g, b, 30, 35, 40)) to = PANEL;            // SLATE, COMPACT_GLASS, scrims
        else if (near(r, g, b, 35, 40, 44)) to = PANEL2;      // GLASS panes, menu bar, drop-downs
        else if (near(r, g, b, 20, 24, 29)) to = OUTLINE;     // VUnifiedPhase menu background
        else if (near(r, g, b, 62, 72, 82)) to = PANEL_HI;    // hover fill
        else if (near(r, g, b, 94, 200, 255)) to = GOLD;      // phase progress: your turn
        else if (near(r, g, b, 255, 138, 92)) to = BAD;       // phase progress: their turn
        else if (r >= 250 && g >= 250 && b >= 250 && c.a <= 0.35f) to = BRASS; // faint white edges/bands
        if (to == null) return c;
        int key = Color.rgba8888(c);
        Color mapped = CACHE.get(key);
        if (mapped == null) {
            mapped = new Color(to[0] / 255f, to[1] / 255f, to[2] / 255f, c.a);
            CACHE.put(key, mapped);
        }
        return mapped;
    }

    private static boolean near(int r, int g, int b, int r0, int g0, int b0) {
        return Math.abs(r - r0) <= 1 && Math.abs(g - g0) <= 1 && Math.abs(b - b0) <= 1;
    }
}
