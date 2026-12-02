package forge.screens.match.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.Rectangle;

import forge.Graphics;

/** A bright dash that shoots from one thing to another (who hit whom, what an ability targets), with a small impact ring. */
public class Streak extends FxEffect {
    private static final Rectangle A = new Rectangle();
    private static final Rectangle B = new Rectangle();

    private final Anchor from;
    private final Anchor to;
    private final Color color;
    private final boolean arrow;
    private final Object key;

    public Streak(Anchor from, Anchor to, Color color, boolean arrow, float delay, float seconds, Object key) {
        super(delay, seconds);
        this.from = from;
        this.to = to;
        this.color = color;
        this.arrow = arrow;
        this.key = key;
    }

    @Override
    public Object key() { return key; }

    @Override
    protected boolean drawAt(Graphics g, float t) {
        if (!from.get(A) || !to.get(B)) { return false; }
        float x1 = A.x + A.width / 2, y1 = A.y + A.height / 2;
        float x2 = B.x + B.width / 2, y2 = B.y + B.height / 2;
        // the head reaches the target at 55%, the tail follows; then the impact ring fades
        float head = Interpolation.pow2Out.apply(Math.min(1f, t / 0.55f));
        float tail = Interpolation.pow2In.apply(Math.min(1f, t / 0.8f));
        float hx = x1 + (x2 - x1) * head, hy = y1 + (y2 - y1) * head;
        float tx = x1 + (x2 - x1) * tail, ty = y1 + (y2 - y1) * tail;
        float a = Fx.fadeOut(t, 0.7f);
        if (head > tail) {
            if (arrow && head < 1f) {
                g.drawArrow(Fx.dp(1), Fx.dp(5), Fx.dp(14), Fx.alpha(color, 0.9f * a), tx, ty, hx, hy);
            } else {
                g.drawLine(Fx.dp(6), Fx.alpha(color, 0.35f * a), tx, ty, hx, hy);
                g.drawLine(Fx.dp(2.5f), Fx.alpha(Fx.TEXT, 0.9f * a), tx, ty, hx, hy);
            }
            g.fillCircle(Fx.alpha(color, a), hx, hy, Fx.dp(4));
        }
        if (t > 0.5f) {
            float k = (t - 0.5f) / 0.5f;
            float rad = Fx.dp(6) + Math.min(B.width, B.height) * 0.45f * Interpolation.pow2Out.apply(k);
            g.drawCircle(Fx.dp(3) * (1f - k) + 1, Fx.alpha(color, 1f - k), x2, y2, rad);
        }
        return true;
    }
}
