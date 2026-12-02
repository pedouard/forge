package forge.screens.match.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Align;

import forge.Graphics;
import forge.assets.FSkinFont;
import forge.screens.match.MatchController;

/** A number or short label that pops up over something and drifts up while fading ("-3", "+2", "+1/+1"). */
public class FloatText extends FxEffect {
    private static final Rectangle R = new Rectangle();

    private final Anchor anchor;
    private final Object key;
    private final Color color;
    private final FSkinFont font;
    private final String suffix;
    private final boolean signed;
    private boolean beside;
    private int amount;
    private String text;

    /** Shows a signed amount ("-3"); same-key numbers that arrive soon after are added up. */
    public FloatText(Anchor anchor, Object key, int amount, String suffix, Color color, FSkinFont font, float seconds) {
        super(0f, seconds);
        this.anchor = anchor;
        this.key = key;
        this.amount = amount;
        this.suffix = suffix;
        this.signed = true;
        this.color = color;
        this.font = font;
        updateText();
    }

    /** Shows a fixed label. */
    public FloatText(Anchor anchor, Object key, String label, Color color, FSkinFont font, float seconds) {
        super(0f, seconds);
        this.anchor = anchor;
        this.key = key;
        this.suffix = label;
        this.signed = false;
        this.color = color;
        this.font = font;
        updateText();
    }

    private void updateText() {
        text = signed ? (amount > 0 ? "+" : "") + amount + (suffix == null ? "" : suffix) : suffix;
    }

    @Override
    public Object key() { return key; }

    /** Shows the label next to the anchor on the side facing the middle of the screen (life totals), not on top of it. */
    public FloatText beside() {
        beside = true;
        return this;
    }

    /** Adds to the shown number and restarts the pop, keeping one label per target. */
    public void merge(int more) {
        amount += more;
        updateText();
        start = Math.max(start, Fx.now() - duration / 5);
    }

    @Override
    protected boolean drawAt(Graphics g, float t) {
        if (!anchor.get(R)) { return false; }
        float lineH = font.getLineHeight();
        float boxW = font.getBounds(text).width + lineH * 1.1f;
        float boxH = lineH * 1.05f;
        float rise = Interpolation.pow2Out.apply(Math.min(1f, t * 1.6f)) * Math.max(boxH, R.height * 0.25f);
        float cx = R.x + R.width / 2;
        float cy = R.y + R.height * 0.35f - rise;
        if (beside) {
            float gap = Fx.dp(6);
            boolean rightHalf = MatchController.getView() != null && cx > MatchController.getView().getWidth() / 2f;
            cx = rightHalf ? R.x - gap - boxW / 2 : R.x + R.width + gap + boxW / 2;
            cy = R.y + R.height / 2 - rise * 0.6f;
        }
        float a = Fx.fadeOut(t, 0.6f) * Math.min(1f, t * 10f);
        // a quick punch: the box starts wider and settles
        float punch = 1f + 0.35f * (1f - Math.min(1f, t * 6f));
        float w = boxW * punch;
        float h = boxH * punch;
        // rim then body as two plain fills: Graphics' round-rect pieces overlap and show seams when translucent
        float rim = Fx.dp(1.5f), r = h * 0.3f;
        g.fillEllipticRoundRect(Fx.alpha(color, 0.9f * a), cx - w / 2 - rim, cy - h / 2 - rim, w + 2 * rim, h + 2 * rim, r + rim, r + rim);
        g.fillEllipticRoundRect(Fx.alpha(Fx.PANEL, 0.88f * a), cx - w / 2, cy - h / 2, w, h, r, r);
        g.drawOutlinedText(text, font, Fx.alpha(color, a), Fx.alpha(Fx.OUTLINE, a), cx - w / 2, cy - h / 2, w, h, false, Align.center, true);
        return true;
    }
}
