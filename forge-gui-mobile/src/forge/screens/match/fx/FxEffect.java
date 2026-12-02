package forge.screens.match.fx;

import com.badlogic.gdx.math.Rectangle;

import forge.Graphics;
import forge.game.player.PlayerView;
import forge.game.zone.ZoneType;

/** One short-lived duel effect. Drawn on the render thread above the match screen; never takes input. */
public abstract class FxEffect {
    /** A screen position looked up every frame, so the effect follows the layout. */
    public interface Anchor {
        boolean get(Rectangle out);
    }

    public static Anchor card(int cardId) { return out -> FxAnchors.card(cardId, out); }
    public static Anchor avatar(PlayerView p) { return out -> FxAnchors.avatar(p, out); }
    public static Anchor life(PlayerView p) { return out -> FxAnchors.life(p, out); }
    public static Anchor zone(PlayerView p, ZoneType z) { return out -> FxAnchors.zone(p, z, out); }
    public static Anchor fixed(Rectangle r) {
        final Rectangle copy = new Rectangle(r);
        return out -> {
            out.set(copy);
            return true;
        };
    }

    protected long start;
    protected final long duration;

    protected FxEffect(float delaySeconds, float seconds) {
        start = Fx.now() + Fx.nanos(delaySeconds);
        duration = Math.max(1, Fx.nanos(seconds));
    }

    /** Draws one frame; returns false once the effect is over. */
    public boolean draw(Graphics g, long now) {
        if (now < start) { return true; }
        float t = (now - start) / (float) duration;
        if (t >= 1f) { return false; }
        return drawAt(g, t);
    }

    /** t runs from 0 to 1 over the effect's duration; return false to end early. */
    protected abstract boolean drawAt(Graphics g, float t);

    /** Holds the effect back until the given time (a later own delay wins). */
    public void notBefore(long at) {
        if (start < at) { start = at; }
    }

    /** Nanoseconds since the effect started (negative while delayed). */
    public long ageNanos(long now) {
        return now - start;
    }

    /** Effects with the same non-null key may be merged instead of stacked. */
    public Object key() { return null; }
}
