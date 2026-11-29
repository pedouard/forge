package forge.screens.match.views;

import com.badlogic.gdx.graphics.Color;

import forge.Graphics;
import forge.assets.FImage;
import forge.game.GameView;
import forge.game.phase.PhaseType;
import forge.game.player.PlayerView;
import forge.screens.match.MatchController;
import forge.util.Utils;

/**
 * Custom addition: a draw-only phase progress bar centered between the two battlefields. One marker per step (same order
 * as {@link VUnifiedPhase#ORDER}, grouped beginning | main 1 | combat | main 2 | end), each step with its own shape and
 * size so the bar reads without text. Whose turn it is: their portrait at the left end, and the bar in their colour (blue
 * for the human, red for anyone else). The step name stays in the
 * top-right label. It is not a display object, so it never takes taps away from the field.
 */
public final class VPhaseProgress {
    private enum Shape { CIRCLE, CARD, SQUARE, DIAMOND, TRIANGLE, ATTACK }

    /** Shape and half size (in unscaled px) of each step, in {@link VUnifiedPhase#ORDER}. */
    private static final Shape[] SHAPES = {
        Shape.CIRCLE,   //upkeep
        Shape.CARD,     //draw
        Shape.SQUARE,   //main 1
        Shape.DIAMOND,  //begin combat
        Shape.ATTACK,   //declare attackers: points toward the defending side
        Shape.SQUARE,   //declare blockers: a shield
        Shape.TRIANGLE, //first strike damage
        Shape.DIAMOND,  //combat damage
        Shape.DIAMOND,  //end combat
        Shape.SQUARE,   //main 2
        Shape.CIRCLE,   //end step
        Shape.CIRCLE    //cleanup
    };
    private static final float[] SIZES = {2.4f, 2.8f, 4.4f, 2.4f, 3.8f, 3.0f, 2.6f, 3.8f, 2.4f, 4.4f, 2.4f, 1.5f};

    /** Index of the first step of each group after the first one, a small extra gap goes before it. */
    private static final int[] GROUP_STARTS = {2, 3, 9, 10};

    private static final float CURRENT_SCALE = 1.3f;
    private static final float HEIGHT = Utils.scale(18);
    private static final float PAD_X = Utils.scale(8);
    private static final float SPACING = Utils.scale(4.5f); //edge to edge between markers
    private static final float GROUP_GAP = Utils.scale(5);
    private static final float AVATAR_INSET = Utils.scale(2); //room between the turn player's portrait and the bar edge
    private static final float GAP = Utils.scale(7);

    private static final Color GLASS = new Color(30 / 255f, 35 / 255f, 40 / 255f, 0.9f); //VUnifiedPhase's glass, nearly opaque so the divider line doesn't show through
    //blue for the human at the bottom, red for anyone else: far apart in hue, and off the exact glass colours Lamplight.remap rewrites
    private static final Color MY_TURN = new Color(0x5AB6F0FF);
    private static final Color THEIR_TURN = new Color(0xE2564CFF);
    private static final Color IDLE = new Color(1f, 1f, 1f, 0.35f);
    private static final Color IDLE_LAMPLIGHT = new Color(236 / 255f, 238 / 255f, 241 / 255f, 0.6f); //theme ink: upcoming steps stay readable over the art
    private static final Color SCRATCH = new Color(); //render thread only

    private VPhaseProgress() {
    }

    /** Half width of a marker slot: room for the marker at its current-step size. */
    private static float slotHalf(int i) {
        return Utils.scale(SIZES[i]) * CURRENT_SCALE;
    }

    private static float getMarkersWidth() {
        float w = GROUP_GAP * GROUP_STARTS.length + SPACING * (SIZES.length - 1);
        for (int i = 0; i < SIZES.length; i++) {
            w += 2 * slotHalf(i);
        }
        return w;
    }

    public static float getHeight() {
        return HEIGHT;
    }

    private static int indexOf(PhaseType phase) {
        if (phase == null) { return -1; }
        for (int i = 0; i < VUnifiedPhase.ORDER.length; i++) {
            if (VUnifiedPhase.ORDER[i] == phase) { return i; }
        }
        return -1; //untap: nothing done yet
    }

    /**
     * @param centerX horizontal center of the bar
     * @param centerY vertical center of the bar (the line between the two battlefields)
     * @param bottomPlayer the player whose panel is at the bottom, the triangle points down on their turn
     */
    public static void draw(Graphics g, float centerX, float centerY, PlayerView bottomPlayer) {
        final GameView gv = MatchController.instance == null ? null : MatchController.instance.getGameView();
        if (gv == null) { return; }
        final PhaseType phase = gv.getPhase();
        final PlayerView turn = gv.getPlayerTurn();
        if (phase == null || turn == null) { return; }

        final boolean myTurn = bottomPlayer != null && bottomPlayer.equals(turn);
        final Color accent = myTurn ? MY_TURN : THEIR_TURN;
        final int current = indexOf(phase);

        final float h = HEIGHT;
        final float face = h - 2 * AVATAR_INSET; //portrait of the player whose turn it is, at the left end
        final float w = Math.round(PAD_X + AVATAR_INSET + face + GAP + getMarkersWidth() + PAD_X);
        final float left = Math.round(centerX - w / 2);
        final float top = Math.round(centerY - h / 2);
        final float cy = top + h / 2;

        //the bar takes the turn player's colour: a faint wash and a coloured edge
        //(the edge is a filled pill under a slightly smaller one: an outlined round rect leaves seams at the ends)
        final float edge = Math.max(1f, Utils.scale(1.2f));
        final float ih = h - 2 * edge;
        SCRATCH.set(accent.r, accent.g, accent.b, 0.9f);
        g.fillRoundRect(SCRATCH, left, top, w, h, h / 2);
        g.fillRoundRect(GLASS, left + edge, top + edge, w - 2 * edge, ih, ih / 2);
        SCRATCH.set(accent.r, accent.g, accent.b, 0.16f);
        g.fillRoundRect(SCRATCH, left + edge, top + edge, w - 2 * edge, ih, ih / 2);

        //whose turn: their portrait framed in their colour (a triangle here read like one more step)
        final float fx = left + PAD_X + AVATAR_INSET;
        final float fy = top + AVATAR_INSET;
        final FImage avatar = MatchController.getPlayerAvatar(turn);
        if (avatar != null) {
            g.drawImage(avatar, fx, fy, face, face);
        } else {
            g.fillRect(accent, fx, fy, face, face);
        }
        g.drawRect(Math.max(1.5f, Utils.scale(1.5f)), accent, fx, fy, face, face);

        //markers: passed = filled, current = bright, larger and outlined in white, upcoming = outline only
        float x = fx + face + GAP;
        int group = 0;
        final float line = Math.max(1f, Utils.scale(1));
        for (int i = 0; i < SIZES.length; i++) {
            if (group < GROUP_STARTS.length && GROUP_STARTS[group] == i) {
                x += GROUP_GAP;
                group++;
            }
            final float half = slotHalf(i);
            final float mx = x + half;
            final float size = Utils.scale(SIZES[i]);
            //the attack arrow points away from the attacker, toward the defending side
            final boolean pointUp = myTurn;
            if (i < current) {
                SCRATCH.set(accent.r, accent.g, accent.b, 0.7f);
                drawShape(g, SHAPES[i], mx, cy, size, pointUp, SCRATCH, true, 0);
            } else if (i == current) {
                drawShape(g, SHAPES[i], mx, cy, size * CURRENT_SCALE, pointUp, accent, true, 0);
                drawShape(g, SHAPES[i], mx, cy, size * CURRENT_SCALE, pointUp, Color.WHITE, false, line);
            } else {
                drawShape(g, SHAPES[i], mx, cy, size, pointUp, forge.toolbox.Lamplight.on() ? IDLE_LAMPLIGHT : IDLE, false, 1);
            }
            x += 2 * half + SPACING;
        }
    }

    private static void drawShape(Graphics g, Shape shape, float cx, float cy, float s, boolean pointUp, Color color,
                                  boolean fill, float thickness) {
        switch (shape) {
            case CIRCLE:
                if (fill) { g.fillCircle(color, cx, cy, s); } else { g.drawCircle(thickness, color, cx, cy, s); }
                break;
            case CARD: { //upright rectangle with card proportions
                final float hw = s * 0.68f;
                if (fill) { g.fillRect(color, cx - hw, cy - s, 2 * hw, 2 * s); } else { g.drawRect(thickness, color, cx - hw, cy - s, 2 * hw, 2 * s); }
                break;
            }
            case SQUARE: {
                final float r = s * 0.35f;
                if (fill) { g.fillRoundRect(color, cx - s, cy - s, 2 * s, 2 * s, r); } else { g.drawRoundRect(thickness, color, cx - s, cy - s, 2 * s, 2 * s, r); }
                break;
            }
            case DIAMOND:
                if (fill) {
                    g.fillTriangle(color, cx - s, cy, cx + s, cy, cx, cy - s);
                    g.fillTriangle(color, cx - s, cy, cx + s, cy, cx, cy + s);
                } else {
                    polygon(g, color, thickness, cx - s, cy, cx, cy - s, cx + s, cy, cx, cy + s);
                }
                break;
            case TRIANGLE: //small upward triangle
                triangle(g, color, fill, thickness, cx, cy, s, true);
                break;
            case ATTACK:
                triangle(g, color, fill, thickness, cx, cy, s, pointUp);
                break;
            default:
                break;
        }
    }

    private static void triangle(Graphics g, Color color, boolean fill, float thickness, float cx, float cy, float s, boolean up) {
        final float tip = up ? cy - s : cy + s;
        final float base = up ? cy + s * 0.8f : cy - s * 0.8f;
        if (fill) {
            g.fillTriangle(color, cx - s, base, cx + s, base, cx, tip);
        } else {
            polygon(g, color, thickness, cx - s, base, cx + s, base, cx, tip);
        }
    }

    /** Closed outline through the given x, y pairs. */
    private static void polygon(Graphics g, Color color, float thickness, float... xy) {
        final int n = xy.length / 2;
        for (int i = 0; i < n; i++) {
            final int j = (i + 1) % n;
            g.drawLine(thickness, color, xy[2 * i], xy[2 * i + 1], xy[2 * j], xy[2 * j + 1]);
        }
    }
}
