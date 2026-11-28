package forge.screens.match.views;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.utils.Align;

import forge.Graphics;
import forge.assets.FSkinFont;
import forge.game.GameView;
import forge.game.phase.PhaseType;
import forge.game.player.PlayerView;
import forge.screens.match.MatchController;
import forge.util.Utils;

/**
 * Custom addition: a draw-only phase progress bar centered between the two battlefields. One dot per step (same order as
 * {@link VUnifiedPhase#ORDER}, grouped beginning | main 1 | combat | main 2 | end), a triangle pointing at the player whose
 * turn it is and the current step's name. It is not a display object, so it never takes taps away from the field.
 */
public final class VPhaseProgress {
    /** Index of the first step of each group after the first one, a small extra gap goes before it. */
    private static final int[] GROUP_STARTS = {2, 3, 9, 10};

    private static final FSkinFont NAME_FONT = FSkinFont.get(11);
    private static final float HEIGHT = Utils.scale(16);
    private static final float PAD_X = Utils.scale(8);
    private static final float DOT_STEP = Utils.scale(10); //center to center
    private static final float GROUP_GAP = Utils.scale(6);
    private static final float DOT_RADIUS = Utils.scale(2.5f);
    private static final float CURRENT_RADIUS = Utils.scale(3.5f);
    private static final float ARROW = Utils.scale(4); //half width of the turn triangle
    private static final float GAP = Utils.scale(7);

    private static final Color GLASS = new Color(30 / 255f, 35 / 255f, 40 / 255f, 0.62f); //same glass as VUnifiedPhase
    private static final Color EDGE = new Color(1f, 1f, 1f, 0.12f);
    private static final Color MY_TURN = new Color(0x5EC8FFFF); //the human at the bottom
    private static final Color THEIR_TURN = new Color(0xFF8A5CFF); //anyone else
    private static final Color IDLE = new Color(1f, 1f, 1f, 0.35f);
    private static final Color SCRATCH = new Color(); //render thread only

    private static float nameWidth = -1f;

    private VPhaseProgress() {
    }

    private static float getNameWidth() {
        if (nameWidth < 0f) { //measured once, so the pill never changes width with the step name
            float max = NAME_FONT.getBounds(VUnifiedPhase.getPhaseName(PhaseType.UNTAP)).width;
            for (PhaseType phase : VUnifiedPhase.ORDER) {
                max = Math.max(max, NAME_FONT.getBounds(VUnifiedPhase.getPhaseName(phase)).width);
            }
            nameWidth = Math.round(max);
        }
        return nameWidth;
    }

    private static float getDotsWidth() {
        return DOT_STEP * (VUnifiedPhase.ORDER.length - 1) + GROUP_GAP * GROUP_STARTS.length + 2 * CURRENT_RADIUS;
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

        final float nameW = getNameWidth();
        final float dotsW = getDotsWidth();
        final float w = Math.round(2 * PAD_X + 2 * ARROW + GAP + dotsW + GAP + nameW);
        final float h = HEIGHT;
        final float left = Math.round(centerX - w / 2);
        final float top = Math.round(centerY - h / 2);
        final float cy = top + h / 2;

        g.fillRoundRect(GLASS, left, top, w, h, h / 2);
        g.drawRoundRect(1, EDGE, left, top, w, h, h / 2);

        //turn triangle: up toward the top panel on the opponent's turn, down toward the bottom panel on the human's turn
        final float ax = left + PAD_X + ARROW;
        final float ah = ARROW * 0.9f;
        if (myTurn) {
            g.fillTriangle(accent, ax - ARROW, cy - ah, ax + ARROW, cy - ah, ax, cy + ah);
        } else {
            g.fillTriangle(accent, ax - ARROW, cy + ah, ax + ARROW, cy + ah, ax, cy - ah);
        }

        //dots: passed = filled, current = bright, larger and ringed, upcoming = hollow
        float x = left + PAD_X + 2 * ARROW + GAP + CURRENT_RADIUS;
        int group = 0;
        for (int i = 0; i < VUnifiedPhase.ORDER.length; i++) {
            if (group < GROUP_STARTS.length && GROUP_STARTS[group] == i) {
                x += GROUP_GAP;
                group++;
            }
            if (i < current) {
                SCRATCH.set(accent.r, accent.g, accent.b, 0.7f);
                g.fillCircle(SCRATCH, x, cy, DOT_RADIUS);
            } else if (i == current) {
                g.fillCircle(accent, x, cy, CURRENT_RADIUS);
                g.drawCircle(Math.max(1f, Utils.scale(1)), Color.WHITE, x, cy, CURRENT_RADIUS);
            } else {
                g.drawCircle(1, IDLE, x, cy, DOT_RADIUS);
            }
            x += DOT_STEP;
        }

        final float nameX = left + PAD_X + 2 * ARROW + GAP + dotsW + GAP;
        g.drawText(VUnifiedPhase.getPhaseName(phase), NAME_FONT, Color.WHITE, nameX, top, nameW, h, false, Align.left, true);
    }
}
