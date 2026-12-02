package forge.screens.match.fx;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.math.Interpolation;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Align;

import forge.Graphics;
import forge.screens.match.MatchController;
import forge.screens.match.MatchScreen;
import forge.screens.match.views.VPlayerPanel;

/** "Your turn" / "Goblin's turn": a slim band across the table between the two battlefields. */
public class TurnBanner extends FxEffect {
    private static final Rectangle R = new Rectangle();
    private static final Rectangle A = new Rectangle();

    private final String title;
    private final String subtitle;
    private final Color color;

    public TurnBanner(String title, String subtitle, Color color, float seconds) {
        super(0f, seconds);
        this.title = title;
        this.subtitle = subtitle;
        this.color = color;
    }

    @Override
    public Object key() { return TurnBanner.class; }

    @Override
    protected boolean drawAt(Graphics g, float t) {
        MatchScreen screen = MatchController.getView();
        if (screen == null || !FxAnchors.spotlight(R)) { return false; }
        // span the table up to the avatar column, whichever side it is on
        VPlayerPanel bottom = screen.getBottomPlayerPanel();
        float left = 0, right = screen.getWidth();
        if (bottom != null && FxAnchors.avatar(bottom.getPlayer(), A) && A.width > 0) {
            if (A.x > right / 2) { right = A.x; } else { left = A.x + A.width; }
        }
        float width = right - left;

        float fullH = Fx.BIG_FONT.getLineHeight() * 1.9f;
        float open = Interpolation.pow2Out.apply(Math.min(1f, t / 0.15f));
        float a = Fx.fadeOut(t, 0.72f);
        float bandH = fullH * (0.35f + 0.65f * open);
        float y = R.y - bandH / 2;
        g.fillGradientRect(Fx.alpha(Fx.PANEL, 0f), Fx.alpha(Fx.PANEL, 0.86f * a), false, left, y, width * 0.25f, bandH);
        g.fillRect(Fx.alpha(Fx.PANEL, 0.86f * a), left + width * 0.25f, y, width * 0.5f, bandH);
        g.fillGradientRect(Fx.alpha(Fx.PANEL, 0.86f * a), Fx.alpha(Fx.PANEL, 0f), false, left + width * 0.75f, y, width * 0.25f, bandH);
        // coloured edges grow out from the middle
        float edge = Fx.dp(2.5f);
        float ew = width * 0.6f * open;
        float ex = left + (width - ew) / 2;
        g.fillRect(Fx.alpha(color, a), ex, y, ew, edge);
        g.fillRect(Fx.alpha(color, a), ex, y + bandH - edge, ew, edge);

        // the title slides in a little from the left
        float slide = (1f - open) * width * 0.04f;
        float titleH = Fx.BIG_FONT.getLineHeight();
        float subH = Fx.SMALL_FONT.getLineHeight();
        float ty = y + (bandH - titleH - subH * 0.9f) / 2;
        g.drawOutlinedText(title, Fx.BIG_FONT, Fx.alpha(color, a * open), Fx.alpha(Fx.OUTLINE, a * open),
                left - slide, ty, width, titleH, false, Align.center, true);
        g.drawText(subtitle, Fx.SMALL_FONT, Fx.alpha(Fx.GOLD, a * open), left - slide, ty + titleH * 0.95f, width, subH, false, Align.center, true);
        return true;
    }
}
