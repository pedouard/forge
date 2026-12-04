package forge.adventure.stage;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.scenes.scene2d.Actor;
import forge.adventure.world.WorldProgress;

/**
 * custom: the gate where a road crosses a ward (see WorldProgress). Two stone pillars and an arch; while the ring behind
 * it is locked a violet barrier with bars fills the arch. Purely visual: the ward itself blocks the way.
 */
public class WardGateActor extends Actor {
    private static final int W = 48, H = 46;
    private static Texture closedTexture, openTexture;
    private final int ring;
    private float time;

    public WardGateActor(float centerX, float bottomY, int ring) {
        this.ring = ring;
        setBounds(centerX - W / 2f, bottomY, W, H);
    }

    @Override
    public void act(float delta) {
        super.act(delta);
        time += delta;
    }

    @Override
    public void draw(Batch batch, float parentAlpha) {
        boolean closed = !WorldProgress.get().isOpen(ring);
        Texture t = texture(closed);
        if (closed) {
            Color old = batch.getColor().cpy();
            float pulse = 0.85f + 0.15f * (float) Math.sin(time * 3);
            batch.setColor(pulse, pulse, 1f, parentAlpha);
            batch.draw(t, getX(), getY());
            batch.setColor(old);
        } else {
            batch.draw(t, getX(), getY());
        }
    }

    private static Texture texture(boolean closed) {
        if (closed && closedTexture != null) return closedTexture;
        if (!closed && openTexture != null) return openTexture;
        Pixmap p = new Pixmap(W, H, Pixmap.Format.RGBA8888);
        p.setBlending(Pixmap.Blending.SourceOver);
        Color outline = new Color(0.16f, 0.15f, 0.16f, 1f), stone = new Color(0.58f, 0.56f, 0.53f, 1f);
        Color light = new Color(0.80f, 0.78f, 0.74f, 1f), shade = new Color(0.40f, 0.38f, 0.37f, 1f);
        // pixmap y grows downwards: the bottom of the gate is row H-1
        for (int side = 0; side < 2; side++) {
            int x = side == 0 ? 2 : W - 13;
            p.setColor(outline);
            p.fillRectangle(x, 8, 11, H - 8);
            p.setColor(stone);
            p.fillRectangle(x + 1, 9, 9, H - 10);
            p.setColor(light);
            p.fillRectangle(x + 1, 9, 2, H - 10);
            p.setColor(shade);
            p.fillRectangle(x + 8, 9, 2, H - 10);
            for (int y = 15; y < H - 2; y += 7) { // stone courses
                p.setColor(shade);
                p.drawLine(x + 1, y, x + 9, y);
            }
            p.setColor(outline); // cap
            p.fillRectangle(x - 1, 4, 13, 5);
            p.setColor(light);
            p.fillRectangle(x, 5, 11, 3);
        }
        // arch between the pillars
        p.setColor(outline);
        p.fillRectangle(12, 8, W - 24, 6);
        p.setColor(stone);
        p.fillRectangle(12, 9, W - 24, 4);
        p.setColor(light);
        p.drawLine(12, 9, W - 13, 9);
        if (closed) {
            p.setColor(new Color(0.55f, 0.25f, 0.95f, 0.45f));
            p.fillRectangle(13, 14, W - 26, H - 15);
            p.setColor(new Color(0.85f, 0.65f, 1f, 0.95f));
            for (int x = 15; x < W - 13; x += 4)
                p.drawLine(x, 14, x, H - 2);
            p.drawLine(13, 24, W - 14, 24);
            p.drawLine(13, 35, W - 14, 35);
            // rune on the arch
            p.fillRectangle(W / 2 - 1, 10, 3, 2);
        }
        Texture t = new Texture(p);
        p.dispose();
        if (closed) closedTexture = t;
        else openTexture = t;
        return t;
    }
}
