package forge.screens.match.fx;

import java.util.ArrayList;
import java.util.List;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.Rectangle;

import forge.Graphics;
import forge.assets.FImage;
import forge.card.CardRenderer;
import forge.card.CardRenderer.CardStackPosition;
import forge.game.card.CardView;
import forge.screens.match.CardFlightOverlay;
import forge.toolbox.FCardPanel;

/**
 * A copy of a card flying between zones (draw, discard, mill, a spell going to the graveyard), or a spell
 * being cast: it flies from the hand to the middle of the table, waits there while it is on the stack,
 * points at its targets, then heads to the graveyard (or hands over to the battlefield entry animation).
 */
public class CardGhost extends FxEffect {
    private static final Rectangle R = new Rectangle();
    private static final Rectangle T = new Rectangle();
    private static final float LEG = 0.32f;        // one flight between two places
    private static final float CAST_IN = 0.24f;    // hand to the middle of the table
    private static final float FADE = 0.15f;

    private enum Phase { TRAVEL, CAST_IN, HOLD, OUT, FADE }

    private final CardView card;
    private final boolean faceUp;
    private final FImage back;
    private final Color glow;
    private final long holdMin;    // a cast spell stays in the middle at least this long
    private final long holdMax;    // and at most this long if nothing else happens to it
    private final boolean showTargets; // gold lines to its targets (the table stack draws its own arrows)

    private Phase phase;
    private long phaseStart;
    private long phaseNanos;
    // current leg: from a fixed point to a live anchor
    private float fromCx, fromCy, fromH;
    private Anchor to;
    private float toH;             // card height at the end of the leg, 0 = the target rect's own height
    private boolean fadeAtEnd;
    private Anchor pendingTo;      // where to go once the minimum hold is over
    private final List<Anchor> targets = new ArrayList<>(2);
    // last drawn position, for retargeting and the battlefield hand-over
    private float cx, cy, h;

    /**
     * A card moving between two zones.
     * @param from   where it starts (its centre is used; its height is the starting card height)
     * @param toH    card height on arrival, 0 to match the target's height
     * @param fadeAtEnd fade out while arriving (into a pile or tab), else arrive fully visible (into the hand)
     */
    public CardGhost(CardView card, boolean faceUp, FImage back, Rectangle from, Anchor to, float toH, boolean fadeAtEnd,
                     float delay, Color glow) {
        super(delay, LEG);
        this.card = card;
        this.faceUp = faceUp;
        this.back = back;
        this.glow = glow;
        this.holdMin = 0;
        this.holdMax = 0;
        this.showTargets = false;
        leg(Phase.TRAVEL, from.x + from.width / 2, from.y + from.height / 2, from.height, to, toH, fadeAtEnd, LEG, start);
    }

    /** A spell being cast: flies to the middle of the table (spotlightH tall) and waits there. */
    public CardGhost(CardView card, boolean faceUp, FImage back, Rectangle from, float spotlightH,
                     float holdMin, float holdMax, Color glow) {
        this(card, faceUp, back, from, FxAnchors::spotlight, spotlightH, holdMin, holdMax, glow, true);
    }

    /**
     * A spell being cast: flies to where it is shown while on the stack and waits there.
     * @param destH card height there, 0 to match the destination rect
     * @param holdMax how long it stays there if nothing else happens to it (0 when the destination shows the card itself)
     */
    public CardGhost(CardView card, boolean faceUp, FImage back, Rectangle from, Anchor dest, float destH,
                     float holdMin, float holdMax, Color glow, boolean showTargets) {
        super(0f, CAST_IN);
        this.card = card;
        this.faceUp = faceUp;
        this.back = back;
        this.glow = glow;
        this.holdMin = Fx.nanos(holdMin);
        this.holdMax = Fx.nanos(holdMax);
        this.showTargets = showTargets;
        leg(Phase.CAST_IN, from.x + from.width / 2, from.y + from.height / 2, from.height, dest, destH, false, CAST_IN, start);
    }

    private void leg(Phase p, float x, float y, float height, Anchor dest, float destH, boolean fade, float seconds, long at) {
        phase = p;
        phaseStart = at;
        phaseNanos = Fx.nanos(seconds);
        fromCx = x;
        fromCy = y;
        fromH = height;
        to = dest;
        toH = destH;
        fadeAtEnd = fade;
        cx = x;
        cy = y;
        h = height;
    }

    public int cardId() { return card.getId(); }

    /** Where the card is drawn right now (a point rect). */
    public void center(Rectangle out) {
        out.set(cx, cy, 0, 0);
    }

    /** When a spell still flying to the middle of the table gets there, else 0. */
    public long arrivesAt() {
        return phase == Phase.CAST_IN ? phaseStart + phaseNanos : 0;
    }

    @Override
    public void notBefore(long at) {
        super.notBefore(at);
        if (phase == Phase.TRAVEL && phaseStart < at) { phaseStart = at; }
    }

    /** About when a spell shown in the middle of the table will have left it, else 0. */
    public long clearsAt() {
        if (phase == Phase.CAST_IN) { return phaseStart + phaseNanos + holdMin + Fx.nanos(LEG); }
        if (phase == Phase.HOLD) { return phaseStart + holdMin + Fx.nanos(LEG); }
        return 0;
    }

    /** True while it is a spell still flying to where it is shown on the stack. */
    public boolean isArriving() { return phase == Phase.CAST_IN; }

    /** True while it is a spell waiting on the stack (or flying there). */
    public boolean isOnStack() { return phase == Phase.CAST_IN || phase == Phase.HOLD; }

    @Override
    public Object key() { return card.getId(); }

    public void addTarget(Anchor target) {
        if (targets.size() < 4) { targets.add(target); }
    }

    /** The spell left the stack for another zone: fly there once it has been seen long enough. */
    public void retarget(Anchor dest) {
        if (isOnStack()) { pendingTo = dest; }
    }

    /** The spell became a permanent: the battlefield entry animation takes over from the last noted spot. */
    public void landed() {
        phase = Phase.FADE;
        phaseNanos = 0;
    }

    @Override
    public boolean draw(Graphics g, long now) {
        if (now < phaseStart) { return true; }
        float t = (now - phaseStart) / (float) Math.max(1, phaseNanos);
        switch (phase) {
            case FADE:
                if (t >= 1f) { return false; }
                drawCard(g, cx, cy, h, 1f - t);
                return true;
            case HOLD: {
                long held = now - phaseStart;
                if (pendingTo != null && held >= holdMin) {
                    leg(Phase.OUT, cx, cy, h, pendingTo, 0f, true, LEG, now);
                    pendingTo = null;
                    return draw(g, now);
                }
                if (pendingTo == null && held >= holdMax) {
                    phase = Phase.FADE;
                    phaseStart = now;
                    phaseNanos = Fx.nanos(FADE);
                }
                if (!to.get(T)) { return false; }
                cx = T.x + T.width / 2;
                cy = T.y + T.height / 2;
                if (showTargets) { drawTargets(g, 1f); }
                drawCard(g, cx, cy, h, 1f);
                noteStackRect();
                return true;
            }
            default:
                break;
        }
        // flying (TRAVEL, CAST_IN, OUT)
        if (t >= 1f) {
            if (phase != Phase.CAST_IN) { return false; }
            phase = Phase.HOLD;
            phaseStart = now;
            return draw(g, now);
        }
        if (!to.get(T)) { return false; }
        float e = Interpolation.fastSlow.apply(t);
        float endH = toH > 0 ? toH : Math.max(T.height, 1f);
        float tx = T.x + T.width / 2, ty = T.y + T.height / 2;
        cx = fromCx + (tx - fromCx) * e;
        cy = fromCy + (ty - fromCy) * e;
        h = fromH + (endH - fromH) * e;
        if (phase == Phase.CAST_IN && showTargets) { drawTargets(g, t); }
        drawCard(g, cx, cy, h, fadeAtEnd ? Fx.fadeOut(t, 0.55f) : 1f);
        if (phase == Phase.CAST_IN) { noteStackRect(); }
        return true;
    }

    // lets the battlefield entry flight start where the spell is shown
    private void noteStackRect() {
        float w = h / FCardPanel.ASPECT_RATIO;
        CardFlightOverlay.noteStackRect(card.getId(), cx - w / 2, cy - h / 2, w, h);
    }

    private void drawTargets(Graphics g, float a) {
        for (int i = 0; i < targets.size(); i++) {
            if (!targets.get(i).get(R)) { continue; }
            float x2 = R.x + R.width / 2, y2 = R.y + R.height / 2;
            g.drawLine(Fx.dp(5), Fx.alpha(Fx.GOLD, 0.3f * a), cx, cy, x2, y2);
            g.drawLine(Fx.dp(2), Fx.alpha(Fx.GOLD, 0.95f * a), cx, cy, x2, y2);
            g.drawCircle(Fx.dp(2.5f), Fx.alpha(Fx.GOLD, a), x2, y2, Math.max(Fx.dp(10), Math.min(R.width, R.height) * 0.4f));
        }
    }

    private void drawCard(Graphics g, float x, float y, float height, float a) {
        if (a <= 0.01f || height <= 1f) { return; }
        float w = height / FCardPanel.ASPECT_RATIO;
        float r = w * 0.06f;
        float left = x - w / 2, top = y - height / 2;
        g.fillEllipticRoundRect(Fx.alpha(Fx.OUTLINE, 0.45f * a), left + Fx.dp(3), top + Fx.dp(4), w, height, r, r);
        if (a < 1f) { g.setAlphaComposite(a); }
        if (faceUp) {
            CardRenderer.drawCard(g, card, left, top, w, height, CardStackPosition.Top, false, false, true);
        } else if (back != null) {
            g.drawImage(back, left, top, w, height);
        }
        if (a < 1f) { g.resetAlphaComposite(); }
        if (glow != null) {
            g.drawRect(Fx.dp(2.5f), Fx.alpha(glow, 0.9f * a), left, top, w, height);
        }
    }

    @Override
    protected boolean drawAt(Graphics g, float t) {
        return true; // draw(Graphics, long) does the work
    }
}
