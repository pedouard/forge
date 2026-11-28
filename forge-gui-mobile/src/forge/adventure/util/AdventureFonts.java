package forge.adventure.util;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.freetype.FreeTypeFontGenerator;
import com.github.tommyettinger.textra.Font;

/**
 * Sharp text for the adventure UI (Lamplight theme).
 * <p>
 * Adventure screens are laid out on a small virtual canvas (480x270) that is stretched to the
 * window. The old pixel font was stretched with it, so text got blocky at high resolutions.
 * Here the TrueType font is rendered at the window's real pixel size (virtual size x k, where
 * k = window short side / 270) and then scaled back by 1/k, so it lands on screen at about one
 * texel per pixel: crisp at any resolution, with the same layout size as before.
 */
public final class AdventureFonts {
    /** Virtual pixel size of body text; the old pixel font had a 13px line height. */
    public static final float TEXT_SIZE = 10f;
    /** Virtual pixel size of title text. */
    public static final float TITLE_SIZE = 12f;
    public static final String TEXT_FONT = "skin/fonts/AlegreyaSans-Bold.ttf";
    public static final String TITLE_FONT = "skin/fonts/AlegreyaSC-Bold.ttf";

    private static final String EXTRA_CHARS =
            "‘’“”–—…•←↑→↓×™■□◆◇"
            + latinExtendedA();

    private static float baseScale = 1f;

    private AdventureFonts() { }

    /** 1/k: the data scale every adventure BitmapFont runs at. Multiply any absolute font scale by this. */
    public static float baseScale() {
        return baseScale;
    }

    /** k: how many real pixels one virtual pixel covers on the short side of the window. */
    public static float supersample() {
        int shortSide = Math.min(Gdx.graphics.getBackBufferWidth(), Gdx.graphics.getBackBufferHeight());
        float k = shortSide / 270f;
        if (Float.isNaN(k) || k < 1f) k = 1f;
        String cap = System.getenv("FORGE_FONT_K"); //testing switch
        if (cap != null) { try { return Math.min(k, Float.parseFloat(cap)); } catch (NumberFormatException ignored) { } }
        return Math.min(k, 8f);
    }

    /**
     * Renders a TrueType font for the adventure UI, or returns null when the file is missing or
     * FreeType fails (the caller then falls back to the pixel font).
     */
    public static BitmapFont create(String path, float virtualSize) {
        FileHandle file = Config.instance().getFile(path);
        if (file == null || !file.exists()) {
            System.err.println("AdventureFonts: missing " + path);
            return null;
        }
        float k = supersample();
        try {
            FreeTypeFontGenerator.setMaxTextureSize(2048);
            FreeTypeFontGenerator generator = new FreeTypeFontGenerator(file);
            FreeTypeFontGenerator.FreeTypeFontParameter p = new FreeTypeFontGenerator.FreeTypeFontParameter();
            p.size = Math.max(8, Math.round(virtualSize * k));
            p.characters = FreeTypeFontGenerator.DEFAULT_CHARS + EXTRA_CHARS;
            p.minFilter = Texture.TextureFilter.Linear;
            p.magFilter = Texture.TextureFilter.Linear;
            p.hinting = FreeTypeFontGenerator.Hinting.AutoMedium;
            p.kerning = true;
            BitmapFont font = generator.generateFont(p);
            generator.dispose();
            font.setUseIntegerPositions(false);
            font.getData().setScale(1f / k);
            baseScale = 1f / k;
            return font;
        } catch (Throwable t) {
            System.err.println("AdventureFonts: could not render " + path + ": " + t);
            return null;
        }
    }

    /**
     * Builds a TextraTypist font from an adventure BitmapFont at the same on-screen size.
     * TextraTypist reads glyph metrics in texels, so it is built from the unscaled data and
     * then scaled by the same 1/k as the BitmapFont.
     */
    public static Font textra(BitmapFont bitmapFont, float xAdjust, float yAdjust, float widthAdjust, float heightAdjust) {
        return textra(bitmapFont, xAdjust, yAdjust, widthAdjust, heightAdjust, 0f);
    }

    /**
     * Button variant: TextraTypist centres a line by its full cell, and a TrueType font's deep descenders make
     * centred text sit low. Growing the cell by {@link #BUTTON_CELL_LIFT} x the font size centres it (measured
     * off-screen); it also widens line spacing, so only buttons, which are mostly one line, use it.
     */
    public static final float BUTTON_CELL_LIFT = 0.5f;

    public static Font textraButton(BitmapFont bitmapFont) {
        return textra(bitmapFont, 0f, 2f, 0f, 1f, BUTTON_CELL_LIFT);
    }

    private static Font textra(BitmapFont bitmapFont, float xAdjust, float yAdjust, float widthAdjust, float heightAdjust, float cellLift) {
        float scale = bitmapFont.getData().scaleX;
        if (scale >= 0.999f) {
            // pixel font (no supersampling): keep the original behaviour
            return new Font(bitmapFont, xAdjust, yAdjust, widthAdjust, heightAdjust);
        }
        float scaleY = bitmapFont.getData().scaleY;
        bitmapFont.getData().setScale(1f);
        Font font;
        try {
            // the adjust values were tuned for the old pixel font, so a TrueType font gets none (buttons: see cellLift)
            float size = bitmapFont.getData().lineHeight / 1.2f;
            font = new Font(bitmapFont, 0f, 0f, 0f, cellLift * size);
        } finally {
            bitmapFont.getData().setScale(scale, scaleY);
        }
        font.scale(scale, scale);
        return font;
    }

    private static String latinExtendedA() {
        StringBuilder sb = new StringBuilder();
        for (char c = 'Ā'; c <= 'ſ'; c++) sb.append(c);
        return sb.toString();
    }
}
