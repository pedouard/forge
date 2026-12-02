package forge.screens.match.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Rectangle;

import forge.Graphics;

/** A flash, ring or pulse drawn over a card or an avatar. */
public class Burst extends FxEffect {
    public enum Kind {
        /** a quick tinted flash over the rect (a hit) */
        HIT,
        /** flash, an expanding outline and shards flying out (a creature dies) */
        SHATTER,
        /** a pale outline that grows and fades (exiled) */
        DISSOLVE,
        /** two soft outline pulses around the rect (just played, attacking) */
        PULSE,
        /** a ring that expands from the rect once (an ability or trigger) */
        RING
    }

    private static final Rectangle R = new Rectangle();
    private static final int SHARDS = 8;

    private final Anchor anchor;
    private final Kind kind;
    private final Color color;
    private final Object key;
    private final float seed = MathUtils.random(MathUtils.PI2);

    public Burst(Anchor anchor, Kind kind, Color color, float delay, float seconds, Object key) {
        super(delay, seconds);
        this.anchor = anchor;
        this.kind = kind;
        this.color = color;
        this.key = key;
    }

    @Override
    public Object key() { return key; }

    @Override
    protected boolean drawAt(Graphics g, float t) {
        if (!anchor.get(R)) { return false; }
        float x = R.x, y = R.y, w = R.width, h = R.height;
        float r = Math.min(w, h) * 0.08f;
        switch (kind) {
            case HIT: {
                float a = 1f - Interpolation.pow2In.apply(t);
                g.fillEllipticRoundRect(Fx.alpha(color, 0.55f * a), x, y, w, h, r, r);
                g.drawRect(Fx.dp(2.5f), Fx.alpha(color, a), x, y, w, h);
                break;
            }
            case SHATTER: {
                float flash = 1f - Math.min(1f, t / 0.45f);
                if (flash > 0) {
                    g.fillEllipticRoundRect(Fx.alpha(color, 0.3f * flash), x, y, w, h, r, r);
                }
                float e = Interpolation.pow2Out.apply(t);
                float grow = Math.max(w, h) * 0.25f * e;
                float a = 1f - t;
                g.drawRect(Fx.dp(3f) * a + 1, Fx.alpha(color, a), x - grow, y - grow, w + 2 * grow, h + 2 * grow);
                float cx = x + w / 2, cy = y + h / 2;
                float reach = Math.max(w, h) * (0.35f + 0.55f * e);
                float len = Math.max(w, h) * 0.18f * (1f - t);
                for (int i = 0; i < SHARDS; i++) {
                    float ang = seed + i * MathUtils.PI2 / SHARDS;
                    float dx = MathUtils.cos(ang), dy = MathUtils.sin(ang);
                    g.drawLine(Fx.dp(2.5f), Fx.alpha(i % 2 == 0 ? color : Fx.GOLD, a),
                            cx + dx * reach, cy + dy * reach, cx + dx * (reach + len), cy + dy * (reach + len));
                }
                break;
            }
            case DISSOLVE: {
                float e = Interpolation.pow2Out.apply(t);
                float grow = Math.max(w, h) * 0.2f * e;
                float a = 1f - t;
                g.fillEllipticRoundRect(Fx.alpha(color, 0.35f * a), x, y, w, h, r, r);
                g.drawRect(Fx.dp(2f), Fx.alpha(color, a), x - grow, y - grow, w + 2 * grow, h + 2 * grow);
                break;
            }
            case PULSE: {
                // two beats, each swelling out and fading
                float beat = (t * 2f) % 1f;
                float a = (1f - beat) * Fx.fadeOut(t, 0.7f);
                float grow = Fx.dp(2) + Math.min(w, h) * 0.12f * Interpolation.pow2Out.apply(beat);
                g.drawRect(Fx.dp(3f), Fx.alpha(color, a), x - grow, y - grow, w + 2 * grow, h + 2 * grow);
                g.drawRect(Fx.dp(1.5f), Fx.alpha(color, 0.8f * Fx.fadeOut(t, 0.5f)), x - Fx.dp(1), y - Fx.dp(1), w + Fx.dp(2), h + Fx.dp(2));
                break;
            }
            case RING:
            default: {
                float e = Interpolation.pow2Out.apply(t);
                float cx = x + w / 2, cy = y + h / 2;
                float rad = Math.max(w, h) * (0.45f + 0.35f * e);
                g.drawCircle(Fx.dp(3f) * (1f - t) + 1, Fx.alpha(color, 1f - t), cx, cy, rad);
                break;
            }
        }
        return true;
    }
}
