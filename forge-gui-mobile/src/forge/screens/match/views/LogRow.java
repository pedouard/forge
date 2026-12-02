package forge.screens.match.views;

import java.util.ArrayList;
import java.util.List;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.utils.Align;

import forge.Graphics;
import forge.assets.FImage;
import forge.assets.FSkin;
import forge.assets.FSkinFont;
import forge.assets.FSkinImage;
import forge.card.CardType.CoreType;
import forge.card.CardZoom;
import forge.game.card.CardView;
import forge.localinstance.skin.FSkinProp;
import forge.screens.match.fx.Fx;
import forge.screens.match.views.LogDigest.Line;
import forge.screens.match.views.LogDigest.Side;
import forge.screens.match.views.LogDigest.Span;
import forge.screens.match.views.LogDigest.Tone;
import forge.toolbox.FDisplayObject;
import forge.util.Utils;

/**
 * One line of the duel log: a turn header, or an event with an icon, a bar in the colour of the player it is
 * about, and card names highlighted. Tapping a card name zooms that card (swipe for the line's other cards).
 */
public class LogRow extends FDisplayObject {
    public static final FSkinFont FONT = FSkinFont.get(12);
    public static final FSkinFont HEADER_FONT = FSkinFont.get(12);

    // neutral greys with the gold accent and the phase bar's player colours (Fx)
    public static final Color BACK = rgb(0x17191c);
    static final Color BACK_ALT = rgb(0x1c1f23);
    static final Color HEADER_BACK = rgb(0x25282d);
    static final Color LATEST_BACK = rgb(0x2d3137);
    static final Color HOVER_BACK = rgb(0x33373e);
    static final Color RULE = rgb(0x3a3e45);
    public static final Color TEXT = rgb(0xe4e6e9);
    public static final Color DIM = rgb(0x8c929a);
    static final Color CARD = rgb(0xf3d38e);
    static final Color HURT = rgb(0xff8778);
    static final Color HEAL = rgb(0x8fe39a);

    public static final float PAD_X = Utils.scale(6);
    static final float PAD_Y = Utils.scale(3);
    static final float BAR = Math.max(2, Utils.scale(1.5f));
    private static final float BOLD = Math.max(1, Utils.scale(0.4f));

    private static Color rgb(int rgb) {
        return new Color((rgb << 8) | 0xff);
    }

    private record Run(String text, float x, int row, float w, Tone tone, CardView card) { }

    private final Line line;
    private final boolean alt;
    private final List<Run> runs = new ArrayList<>();
    private float laidOutWidth = -1;
    private int rows = 1;

    public LogRow(Line line0, boolean alt0) {
        line = line0;
        alt = alt0;
    }

    public Line getLine() {
        return line;
    }

    private FSkinFont font() {
        return line.header ? HEADER_FONT : FONT;
    }

    private float textLeft() {
        return line.header ? BAR + PAD_X : BAR + PAD_X + iconSize() + PAD_X;
    }

    private float iconSize() {
        return Math.round(FONT.getLineHeight() * 0.8f);
    }

    private float topGap() {
        return line.header ? Utils.scale(4) : 0;
    }

    /** Lays the text out for this width and returns the row height. */
    public float getPreferredHeight(float width) {
        layout(width);
        return Math.round(topGap() + rows * font().getLineHeight() + 2 * PAD_Y);
    }

    private void layout(float width) {
        if (width == laidOutWidth) {
            return;
        }
        laidOutWidth = width;
        runs.clear();
        FSkinFont font = font();
        float left = textLeft();
        float right = width - PAD_X;
        float space = font.getBounds("a a").width - font.getBounds("aa").width;
        float x = left;
        int row = 0;
        boolean pendingSpace = false;
        List<Span> spans = new ArrayList<>(line.spans);
        if (line.repeat > 1) {
            spans.add(new Span(" ×" + line.repeat, Tone.DIM, null));
        }
        for (Span span : spans) {
            List<String> words = new ArrayList<>();
            List<Boolean> spaced = new ArrayList<>();
            if (span.tone() == Tone.ARROW || span.tone() == Tone.SEP) {
                words.add("");
                spaced.add(span.tone() == Tone.ARROW);
            } else if (span.card() != null) {
                words.add(span.text().trim()); //keep a card name together when it fits
                spaced.add(pendingSpace || span.text().startsWith(" "));
            } else {
                StringBuilder word = new StringBuilder();
                boolean before = pendingSpace;
                for (int i = 0; i < span.text().length(); i++) {
                    char ch = span.text().charAt(i);
                    if (ch == ' ') {
                        if (word.length() > 0) {
                            words.add(word.toString());
                            spaced.add(before);
                            word.setLength(0);
                        }
                        before = true;
                    } else {
                        word.append(ch);
                    }
                }
                if (word.length() > 0) {
                    words.add(word.toString());
                    spaced.add(before);
                    before = false;
                }
                pendingSpace = before;
            }
            for (int i = 0; i < words.size(); i++) {
                String word = words.get(i);
                float w = span.tone() == Tone.ARROW ? arrowWidth() : span.tone() == Tone.SEP ? sepWidth() : font.getBounds(word).width + (span.card() != null ? BOLD : 0);
                float gap = spaced.get(i) && x > left ? space : 0;
                if (x + gap + w > right && x > left) {
                    if (span.card() != null && w > right - left) {
                        //a name longer than a whole line: break it into words
                        String[] parts = word.split(" ");
                        for (String part : parts) {
                            float pw = font.getBounds(part).width + BOLD;
                            float pg = x > left ? space : 0;
                            if (x + pg + pw > right && x > left) {
                                row++;
                                x = left;
                                pg = 0;
                            }
                            runs.add(new Run(part, x + pg, row, pw, span.tone(), span.card()));
                            x += pg + pw;
                        }
                        continue;
                    }
                    row++;
                    x = left;
                    gap = 0;
                }
                runs.add(new Run(word, x + gap, row, w, span.tone(), span.card()));
                x += gap + w;
            }
            if (span.tone() == Tone.ARROW || span.tone() == Tone.SEP || span.card() != null) {
                pendingSpace = span.tone() == Tone.ARROW || span.text().endsWith(" ");
            }
        }
        rows = row + 1;
    }

    private float sepWidth() {
        return Math.round(FONT.getCapHeight() * 1.3f);
    }

    private float arrowWidth() {
        return Math.round(FONT.getCapHeight() * 1.6f);
    }

    private static Color color(Tone tone, Side side) {
        return switch (tone) {
            case DIM, ARROW, SEP -> DIM;
            case YOU -> Fx.USER;
            case OPPONENT -> Fx.OPPONENT;
            case CARD -> CARD;
            case HURT -> HURT;
            case HEAL -> HEAL;
            case GOLD -> Fx.GOLD;
            default -> TEXT;
        };
    }

    private static Color sideColor(Side side) {
        return side == Side.YOU ? Fx.USER : side == Side.OPPONENT ? Fx.OPPONENT : null;
    }

    @Override
    public void draw(Graphics g) {
        float w = getWidth();
        float h = getHeight();
        layout(w);
        FSkinFont font = font();
        float lineHeight = font.getLineHeight();
        float top = topGap() + PAD_Y;

        if (line.header) {
            g.fillRect(HEADER_BACK, 0, topGap(), w, h - topGap());
            g.fillRect(RULE, 0, topGap(), w, Math.max(1, Utils.scale(0.5f)));
            Color bar = sideColor(line.side);
            if (bar != null) {
                g.fillRect(bar, 0, topGap(), BAR, h - topGap());
            }
        } else {
            Color back = isHovered() && !line.cards().isEmpty() ? HOVER_BACK : line.latest ? LATEST_BACK : alt ? BACK_ALT : BACK;
            g.fillRect(back, 0, 0, w, h);
            Color bar = sideColor(line.side);
            if (bar != null) {
                g.fillRect(bar, 0, 0, BAR, h);
            }
            float size = iconSize();
            drawIcon(g, line, BAR + PAD_X, top + (lineHeight - size) / 2, size);
        }

        for (Run run : runs) {
            float y = top + run.row() * lineHeight;
            if (run.tone() == Tone.ARROW) {
                drawArrow(g, run.x(), y, run.w(), lineHeight);
                continue;
            }
            if (run.tone() == Tone.SEP) {
                g.fillCircle(DIM, run.x() + run.w() / 2, y + lineHeight / 2, Math.max(1.5f, run.w() * 0.09f));
                continue;
            }
            Color c = color(run.tone(), line.side);
            g.drawText(run.text(), font, c, run.x(), y, run.w() + PAD_X, lineHeight, false, Align.left, true);
            if (run.card() != null) { //fake bold: card names stand out from the sentence around them
                g.drawText(run.text(), font, c, run.x() + BOLD, y, run.w() + PAD_X, lineHeight, false, Align.left, true);
            }
        }
    }

    private static void drawArrow(Graphics g, float x, float y, float w, float h) {
        float cy = y + h / 2;
        float head = w * 0.32f;
        float thick = Math.max(1, Utils.scale(0.9f));
        float x0 = x + w * 0.12f;
        float x1 = x + w * 0.88f;
        g.drawLine(thick, DIM, x0, cy, x1 - head * 0.6f, cy);
        g.fillTriangle(DIM, x1, cy, x1 - head, cy - head * 0.62f, x1 - head, cy + head * 0.62f);
    }

    /** The icon for a line: the card type for casts, the zone icons the table's piles use, combat marks. */
    static void drawIcon(Graphics g, Line line, float x, float y, float size) {
        FImage image = null;
        switch (line.icon) {
            case CAST:
                CoreType type = LogDigest.mainType(line.iconCard);
                FSkinProp prop = FSkinProp.iconFromCoreType(type == null ? CoreType.Instant : type); //no card: a generic spell
                image = prop == null ? null : FSkin.getImages().get(prop);
                if (image == null) {
                    drawDiamond(g, Fx.GOLD, x, y, size, true);
                    return;
                }
                break;
            case LAND:
                image = FSkinImage.LAND;
                break;
            case ATTACK:
                image = FSkinImage.ATTACK;
                break;
            case BLOCK:
                image = FSkinImage.DEFEND;
                break;
            case LIFE:
                image = FSkinImage.QUEST_LIFE;
                break;
            case DRAW:
                image = FSkinImage.HDLIBRARY;
                break;
            case DIES:
                image = FSkinImage.HDGRAVEYARD;
                break;
            case EXILE:
                image = FSkinImage.HDEXILE;
                break;
            case POISON:
                image = FSkinImage.POISON;
                break;
            case HAND:
                image = FSkinImage.HDHAND;
                break;
            case ABILITY:
                drawDiamond(g, Fx.GOLD, x, y, size, true);
                return;
            case TRIGGER:
                drawDiamond(g, Fx.GOLD, x, y, size, false);
                return;
            case DAMAGE:
                drawBurst(g, HURT, x, y, size);
                return;
            case OUTCOME:
                drawBurst(g, Fx.GOLD, x, y, size);
                return;
            case INFO:
                g.fillCircle(DIM, x + size / 2, y + size / 2, size / 7);
                return;
            default:
                return;
        }
        g.drawImage(image, x, y, size, size);
    }

    private static void drawDiamond(Graphics g, Color color, float x, float y, float size, boolean filled) {
        float cx = x + size / 2, cy = y + size / 2, r = size * 0.42f;
        if (filled) {
            g.fillTriangle(color, cx - r, cy, cx + r, cy, cx, cy - r);
            g.fillTriangle(color, cx - r, cy, cx + r, cy, cx, cy + r);
            return;
        }
        float t = Math.max(1, Utils.scale(1f));
        g.drawLine(t, color, cx - r, cy, cx, cy - r);
        g.drawLine(t, color, cx, cy - r, cx + r, cy);
        g.drawLine(t, color, cx + r, cy, cx, cy + r);
        g.drawLine(t, color, cx, cy + r, cx - r, cy);
    }

    /** An eight-point burst: two overlapping triangles over a square. */
    private static void drawBurst(Graphics g, Color color, float x, float y, float size) {
        float cx = x + size / 2, cy = y + size / 2, r = size * 0.48f, s = r * 0.62f;
        g.fillTriangle(color, cx, cy - r, cx - r * 0.87f, cy + r * 0.5f, cx + r * 0.87f, cy + r * 0.5f);
        g.fillTriangle(color, cx, cy + r, cx - r * 0.87f, cy - r * 0.5f, cx + r * 0.87f, cy - r * 0.5f);
        g.fillRect(color, cx - s / 2, cy - s / 2, s, s);
    }

    @Override
    public boolean tap(float x, float y, int count) {
        List<CardView> cards = line.cards();
        if (cards.isEmpty()) {
            return false;
        }
        float lineHeight = font().getLineHeight();
        float top = topGap() + PAD_Y;
        CardView hit = cards.get(0);
        for (Run run : runs) {
            float ry = top + run.row() * lineHeight;
            if (run.card() != null && x >= run.x() && x <= run.x() + run.w() && y >= ry && y <= ry + lineHeight) {
                hit = run.card();
                break;
            }
        }
        CardZoom.show(cards, cards.indexOf(hit), null);
        return true;
    }
}
