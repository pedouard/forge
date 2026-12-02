package forge.screens.match.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.TimeUtils;

import forge.assets.FSkinFont;
import forge.util.Utils;

/** Shared palette, timing and small drawing helpers for the duel effects. Render thread only. */
public final class Fx {
    private Fx() { }

    // palette: neutral greys, gold accent, the phase bar's player colours
    public static final Color GOLD = Color.valueOf("E9A83C");
    public static final Color USER = Color.valueOf("5AB6F0");
    public static final Color OPPONENT = Color.valueOf("E2564C");
    public static final Color DAMAGE = Color.valueOf("FF5A4E");
    public static final Color HEAL = Color.valueOf("6FD36A");
    public static final Color EXILE = Color.valueOf("CFE3F2");
    public static final Color PANEL = new Color(0.09f, 0.10f, 0.11f, 1f);
    public static final Color OUTLINE = new Color(0.05f, 0.05f, 0.06f, 1f);
    public static final Color TEXT = Color.valueOf("EDEDED");

    public static final FSkinFont BIG_FONT = FSkinFont.get(30);
    public static final FSkinFont NUMBER_FONT = FSkinFont.get(24);
    public static final FSkinFont SMALL_FONT = FSkinFont.get(14);

    /** Dev builds only (FORGE_AUTOSHOT_DIR set): FORGE_FX_SLOWMO=4 plays every effect four times slower, to screenshot frames. */
    private static final float SLOWMO = readSlowmo();

    private static float readSlowmo() {
        if (System.getenv("FORGE_AUTOSHOT_DIR") == null) { return 1f; }
        try {
            String v = System.getenv("FORGE_FX_SLOWMO");
            return v == null ? 1f : MathUtils.clamp(Float.parseFloat(v), 0.1f, 20f);
        } catch (NumberFormatException e) {
            return 1f;
        }
    }

    /** Seconds to nanoseconds, slowed down in a dev build when asked. */
    public static long nanos(float seconds) {
        return (long) (seconds * SLOWMO * 1_000_000_000L);
    }

    public static long now() {
        return TimeUtils.nanoTime();
    }

    public static float dp(float v) {
        return Utils.scale(v);
    }

    // one scratch colour per call site is enough: every effect draws immediately
    private static final Color[] SCRATCH = new Color[8];
    private static int scratchIndex;
    static {
        for (int i = 0; i < SCRATCH.length; i++) { SCRATCH[i] = new Color(); }
    }

    /** The colour with its alpha multiplied by a; the result is reused, so use it right away. */
    public static Color alpha(Color c, float a) {
        Color s = SCRATCH[scratchIndex++ & (SCRATCH.length - 1)];
        s.set(c.r, c.g, c.b, c.a * MathUtils.clamp(a, 0f, 1f));
        return s;
    }

    /** 0..1 fade that is 1 until 'from' and reaches 0 at t = 1. */
    public static float fadeOut(float t, float from) {
        return t <= from ? 1f : MathUtils.clamp(1f - (t - from) / (1f - from), 0f, 1f);
    }
}
