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

    // Drawing colours for Lamplight widgets (dialog panels, buttons). None of them is close to a remapped glass colour.
    public static final Color C_PANEL = rgb(29, 23, 18, 0.97f);
    public static final Color C_PANEL2 = rgb(43, 34, 25, 1f);
    public static final Color C_PANEL_HI = rgb(58, 46, 33, 1f);
    public static final Color C_BRASS = rgb(195, 154, 91, 1f);
    public static final Color C_BRASS_DIM = rgb(93, 69, 40, 1f);
    public static final Color C_GOLD = rgb(233, 168, 60, 1f);
    public static final Color C_GOLD_INK = rgb(36, 24, 10, 1f);
    public static final Color C_INK = rgb(244, 232, 207, 1f);
    public static final Color C_INK_DIM = rgb(187, 169, 138, 1f);
    public static final Color C_WELL = new Color(0f, 0f, 0f, 0.33f);   //recessed rows and slots
    public static final Color C_SCRIM = new Color(0f, 0f, 0f, 0.35f);  //extra shade behind a centred dialog
    private static final Color BTN_BOTTOM = rgb(37, 29, 21, 1f);
    private static final Color PRI_TOP = rgb(240, 184, 80, 1f);
    private static final Color PRI_TOP_HOVER = rgb(248, 202, 110, 1f);
    private static final Color PRI_BOTTOM = rgb(201, 138, 38, 1f);
    private static final Color PRI_EDGE = rgb(247, 212, 138, 1f);

    private Lamplight() { }

    public static boolean on() {
        return Forge.isMobileAdventureMode;
    }

    private static Color rgb(int r, int g, int b, float a) {
        return new Color(r / 255f, g / 255f, b / 255f, a);
    }

    /** A walnut panel with a brass edge, a dim inner brass line and brass studs on the top corners (mockup ".d-lamp .pn"). */
    public static void drawPanel(forge.Graphics g, float x, float y, float w, float h) {
        g.fillRect(C_PANEL, x, y, w, h);
        g.drawRect(forge.util.Utils.scale(1.5f), C_BRASS, x, y, w, h);
        final float inset = forge.util.Utils.scale(4);
        g.drawRect(forge.util.Utils.scale(1), C_BRASS_DIM, x + inset, y + inset, w - 2 * inset, h - 2 * inset);
        final float d = forge.util.Utils.scale(4);
        drawDiamond(g, C_BRASS, x, y, d);
        drawDiamond(g, C_BRASS, x + w, y, d);
    }

    private static void drawDiamond(forge.Graphics g, Color c, float cx, float cy, float d) {
        g.fillTriangle(c, cx - d, cy, cx, cy - d, cx + d, cy);
        g.fillTriangle(c, cx - d, cy, cx, cy + d, cx + d, cy);
    }

    /**
     * A Lamplight button face (mockup ".d-lamp .bt"): a dark walnut gradient with a dim brass edge that lights up on
     * hover, or for the primary action a gold gradient with a pale gold edge. Pressing flips the gradient.
     */
    public static void drawButton(forge.Graphics g, float w, float h, boolean primary, boolean hover, boolean pressed) {
        Color top, bottom, edge;
        if (primary) {
            top = hover && !pressed ? PRI_TOP_HOVER : PRI_TOP;
            bottom = PRI_BOTTOM;
            edge = PRI_EDGE;
        } else {
            top = C_PANEL_HI;
            bottom = BTN_BOTTOM;
            edge = hover || pressed ? C_BRASS : C_BRASS_DIM;
        }
        if (pressed) {
            Color t = top;
            top = bottom;
            bottom = t;
        }
        g.fillGradientRect(top, bottom, true, 0, 0, w, h);
        g.drawRect(forge.util.Utils.scale(1.2f), edge, 0, 0, w, h);
    }

    /** Text colour for a Lamplight button. */
    public static Color buttonText(boolean primary, boolean enabled) {
        if (primary) { return C_GOLD_INK; }
        return enabled ? C_INK : C_INK_DIM;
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
