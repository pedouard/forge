package forge.toolbox;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.utils.Align;
import forge.Forge;
import forge.Graphics;
import forge.assets.FSkinFont;
import forge.util.Utils;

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

    // ------------------------------------------------------------------------------------------
    // Drawing kit for FScreen widgets restyled in Lamplight (the Adventure deck editor): panels with
    // a brass double line, walnut buttons, chips, mana pips. None of these colours are remapped.

    public static final Color C_OUTLINE = hex(0x0b0806);
    public static final Color C_PANEL = hex(0x1d1712);
    public static final Color C_PANEL_A = new Color(C_PANEL.r, C_PANEL.g, C_PANEL.b, 242 / 255f);
    public static final Color C_PANEL2 = hex(0x2b2219);
    public static final Color C_PANEL_HI = hex(0x3a2e21);
    public static final Color C_PANEL_LO = hex(0x251d15);
    public static final Color C_BRASS = hex(0xc39a5b);
    public static final Color C_BRASS_DIM = hex(0x5d4528);
    public static final Color C_GOLD = hex(0xe9a83c);
    public static final Color C_GOLD_HI = hex(0xf7d48a);
    public static final Color C_GOLD_LO = hex(0xc98a26);
    public static final Color C_GOLD_BTN = hex(0xf0b850);
    public static final Color C_GOLD_INK = hex(0x24180a);
    public static final Color C_GOLD_COIN = hex(0xe9c157);
    public static final Color C_INK = hex(0xf4e8cf);
    public static final Color C_INK_DIM = hex(0xbba98a);
    public static final Color C_INK_DISABLED = hex(0x7d6f5c);
    public static final Color C_BAD = hex(0xd8644a);
    public static final Color C_SHADE = new Color(0, 0, 0, 0.62f);
    public static final Color C_GOLD_WASH = new Color(C_GOLD.r, C_GOLD.g, C_GOLD.b, 0.16f);
    public static final Color C_BAD_WASH = new Color(C_BAD.r, C_BAD.g, C_BAD.b, 0.16f);
    public static final Color C_KEY_BACK = new Color(0, 0, 0, 0.45f);
    private static final Color C_PIP_SHADOW = new Color(0, 0, 0, 0.4f);
    private static final Color C_MAXED_BACK = new Color(0, 0, 0, 0.6f);

    /** Mana pip fills (W U B R G C) from the mockup. */
    private static final Color PIP_W = hex(0xf3ecd2), PIP_U = hex(0x7fb6e6), PIP_B = hex(0x9b8f99),
            PIP_R = hex(0xee8a68), PIP_G = hex(0x88c98f), PIP_C = hex(0xcfc9c2), PIP_INK = hex(0x111111);


    private static Color hex(int rgb) {
        return new Color(((rgb >> 16) & 0xff) / 255f, ((rgb >> 8) & 0xff) / 255f, (rgb & 0xff) / 255f, 1f);
    }

    /** Hairline thickness: about one pixel of the mockup at the current scale. */
    public static float line() {
        return Math.max(1f, Utils.scale(1));
    }

    /** Inner padding of a panel: room for its double line plus a small gap. */
    public static float inset() {
        return Utils.scale(5);
    }

    /** Font of chips; looked up on use, since this class loads before the fonts do (Graphics remaps through it). */
    public static FSkinFont chipFont() {
        return FSkinFont.get(10);
    }

    private static void frame(Graphics g, Color color, float t, float x, float y, float w, float h, boolean top, boolean bottom) {
        g.fillRect(color, x, y, t, h);
        g.fillRect(color, x + w - t, y, t, h);
        if (top) g.fillRect(color, x, y, w, t);
        if (bottom) g.fillRect(color, x, y + h - t, w, t);
    }

    /** A rectangle outline drawn inside the bounds. */
    public static void border(Graphics g, Color color, float x, float y, float w, float h) {
        frame(g, color, line(), x, y, w, h, true, true);
    }

    /**
     * A walnut panel with the brass double line and diamond corners. An open top or bottom leaves that edge
     * (and its corners) out, so two panels drawn one above the other read as one.
     */
    public static void drawPanel(Graphics g, float x, float y, float w, float h, boolean top, boolean bottom) {
        float t = line();
        g.fillRect(C_PANEL_A, x, y, w, h);
        frame(g, C_BRASS, t, x, y, w, h, top, bottom);
        frame(g, C_BRASS_DIM, t, x + 2 * t, top ? y + 2 * t : y, w - 4 * t, h - (top ? 2 * t : 0) - (bottom ? 2 * t : 0), top, bottom);
        if (top) {
            float d = Utils.scale(3);
            diamond(g, C_BRASS, x + t / 2, y + t / 2, d);
            diamond(g, C_BRASS, x + w - t / 2, y + t / 2, d);
        }
    }

    public static void drawPanel(Graphics g, float x, float y, float w, float h) {
        drawPanel(g, x, y, w, h, true, true);
    }

    private static void diamond(Graphics g, Color color, float cx, float cy, float r) {
        g.fillTriangle(color, cx - r, cy, cx, cy - r, cx + r, cy);
        g.fillTriangle(color, cx - r, cy, cx, cy + r, cx + r, cy);
    }

    /** The walnut button face: a dark gradient with a dim brass edge that brightens on hover. */
    public static void drawButton(Graphics g, float x, float y, float w, float h, boolean pressed, boolean hovered) {
        g.fillGradientRect(pressed ? C_PANEL_LO : C_PANEL_HI, pressed ? C_PANEL_HI : C_PANEL_LO, true, x, y, w, h);
        border(g, hovered || pressed ? C_BRASS : C_BRASS_DIM, x, y, w, h);
    }

    /** The gold primary button face. */
    public static void drawPrimaryButton(Graphics g, float x, float y, float w, float h, boolean pressed, boolean hovered) {
        g.fillGradientRect(pressed ? C_GOLD_LO : C_GOLD_BTN, pressed ? C_GOLD_BTN : C_GOLD_LO, true, x, y, w, h);
        border(g, hovered ? Color.WHITE : C_GOLD_HI, x, y, w, h);
    }

    public enum ChipStyle { PLAIN, ACCENT, MAXED }

    public static float chipWidth(String text, FSkinFont font, float h) {
        return font.getBounds(text).width + h * 0.9f;
    }

    /** A small label box (owned counts, Maxed tag) and its width. */
    public static float drawChip(Graphics g, String text, FSkinFont font, ChipStyle style, float x, float y, float h) {
        float w = chipWidth(text, font, h);
        Color back, edge, ink;
        switch (style) {
            case ACCENT: back = C_GOLD; edge = C_GOLD; ink = C_GOLD_INK; break;
            case MAXED: back = C_MAXED_BACK; edge = C_GOLD_COIN; ink = C_GOLD_COIN; break;
            default: back = C_PANEL2; edge = C_BRASS_DIM; ink = C_INK_DIM; break;
        }
        g.fillRect(back, x, y, w, h);
        border(g, edge, x, y, w, h);
        g.drawText(text, font, ink, x, y, w, h, false, Align.center, true);
        return w;
    }

    /** A keyboard hint box like "ESC". */
    public static float drawKeyHint(Graphics g, String text, FSkinFont font, float x, float y, float h) {
        float w = font.getBounds(text).width + h * 0.6f;
        g.fillRect(C_KEY_BACK, x, y, w, h);
        border(g, C_BRASS_DIM, x, y, w, h);
        g.drawText(text, font, C_INK_DIM, x, y, w, h, false, Align.center, true);
        return w;
    }

    public static float keyHintWidth(String text, FSkinFont font, float h) {
        return font.getBounds(text).width + h * 0.6f;
    }

    /** Fill of a mana pip for W U B R G C (M is gold), or null for anything else. */
    public static Color pipColor(char letter) {
        switch (letter) {
            case 'W': return PIP_W;
            case 'U': return PIP_U;
            case 'B': return PIP_B;
            case 'R': return PIP_R;
            case 'G': return PIP_G;
            case 'C': return PIP_C;
            case 'M': return C_GOLD;
            default: return null;
        }
    }

    /** A flat round mana pip with its letter; an "off" pip is hollow and dim. */
    public static void drawPip(Graphics g, char letter, float cx, float cy, float r, boolean on, boolean hovered) {
        Color fill = pipColor(letter);
        if (fill == null) fill = PIP_C;
        FSkinFont font = FSkinFont.forHeight(r * 1.25f);
        if (on) {
            g.fillCircle(C_PIP_SHADOW, cx, cy + Math.max(1f, r * 0.12f), r);
            g.fillCircle(fill, cx, cy, r);
            g.drawText(String.valueOf(letter), font, letter == 'M' ? C_GOLD_INK : PIP_INK, cx - r, cy - r, 2 * r, 2 * r, false, Align.center, true);
        } else {
            g.fillCircle(C_PANEL_LO, cx, cy, r);
            g.drawCircle(line(), hovered ? C_BRASS : C_BRASS_DIM, cx, cy, r);
            g.drawText(String.valueOf(letter), font, C_INK_DISABLED, cx - r, cy - r, 2 * r, 2 * r, false, Align.center, true);
        }
        if (hovered && on) {
            g.drawCircle(line(), C_GOLD_HI, cx, cy, r + line());
        }
    }

    /** The mana colours of a colour set as pip letters in WUBRG order, or "C" when it has none. */
    public static String pipLetters(forge.card.ColorSet colors) {
        StringBuilder sb = new StringBuilder();
        if (colors.hasWhite()) sb.append('W');
        if (colors.hasBlue()) sb.append('U');
        if (colors.hasBlack()) sb.append('B');
        if (colors.hasRed()) sb.append('R');
        if (colors.hasGreen()) sb.append('G');
        if (sb.length() == 0) sb.append('C');
        return sb.toString();
    }
}
