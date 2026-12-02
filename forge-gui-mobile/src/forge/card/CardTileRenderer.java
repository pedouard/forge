package forge.card;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.utils.Align;
import com.google.common.collect.Multiset;

import forge.Graphics;
import forge.ImageKeys;
import forge.assets.FImage;
import forge.assets.FImageComplex;
import forge.assets.FRotatedImage;
import forge.assets.FSkin;
import forge.assets.FSkinFont;
import forge.game.GameView;
import forge.game.card.CardView;
import forge.game.card.CardView.CardStateView;
import forge.game.card.CounterEnumType;
import forge.game.card.CounterType;
import forge.game.phase.PhaseType;
import forge.gui.card.CardDetailUtil;
import forge.gui.card.CardDetailUtil.DetailColors;
import forge.localinstance.properties.ForgePreferences.FPref;
import forge.localinstance.skin.FSkinProp;
import forge.model.FModel;
import forge.screens.match.MatchController;
import forge.toolbox.FSelectionBox;
import forge.util.CardRendererUtils;
import forge.util.CardTranslation;

/**
 * Art-only battlefield tiles (FPref.UI_ART_TILES): a permanent is drawn as its art crop with clear badges
 * (P/T against the printed values, damage, counters, loyalty, keyword icons, combat and status marks),
 * a land as a compact chip with the mana it makes, and an aura or equipment as a tab peeking out of its host.
 * The full card stays one long press, right click or hover away.
 */
public final class CardTileRenderer {
    public enum Kind { TILE, CHIP, TAB }

    private CardTileRenderer() { }

    // neutral greys with a gold accent; user blue and opponent red mark whose creature is in combat
    private static final Color INK = rgb(0xeceef1), INK_DIM = rgb(0xa7adb6), EDGE = rgb(0x090a0c);
    private static final Color GOLD = rgb(0xe9a83c), GOLD_HI = rgb(0xf7d48a), GOLD_INK = rgb(0x24180a);
    private static final Color USER = rgb(0x5ab6f0), OPPONENT = rgb(0xe2564c);
    private static final Color BUFF = rgb(0x8fe39a), HURT = rgb(0xff8778);
    private static final Color PLATE = new Color(0.07f, 0.075f, 0.085f, 0.94f); //custom: denser plates so values read on busy art
    private static final Color STRIP = new Color(0.06f, 0.065f, 0.075f, 0.9f);
    private static final Color FADE_CLEAR = new Color(0f, 0f, 0f, 0f), FADE_DARK = new Color(0f, 0f, 0f, 0.7f);
    private static final Color TAPPED_VEIL = new Color(0.04f, 0.045f, 0.05f, 0.52f);
    private static final Color UNSELECTABLE_VEIL = new Color(0f, 0f, 0f, 0.6f);
    private static final Color HOVER = new Color(1f, 1f, 1f, 0.85f);
    private static final Color PLACEHOLDER = rgb(0x282b30);
    // frame tints by colour, close to the Lamplight mana pips
    private static final Color F_W = rgb(0xf3ecd2), F_U = rgb(0x6faee6), F_B = rgb(0x8a7896), F_R = rgb(0xee7a58),
            F_G = rgb(0x6fbf7f), F_C = rgb(0x9aa3ad), F_LAND = rgb(0xb39a74), F_HIDDEN = rgb(0x4a4f57);
    private static final Color VEIL = new Color(), GLOW = new Color();
    private static final Map<CounterType, Color> COUNTER_COLORS = new HashMap<>();

    private static final TextureRegion REGION = new TextureRegion();
    private static final Map<String, int[]> BASE_PT = new HashMap<>();
    private static final int[] NO_BASE = new int[0];
    private static final Pattern TOKEN_PT = Pattern.compile("^[a-z]+_(\\d+)_(\\d+)_");
    private static final ColorSet ANY_COLOR = ColorSet.fromMask(MagicColor.ALL_COLORS);

    private static Color rgb(int rgb) {
        return new Color(((rgb >> 16) & 0xff) / 255f, ((rgb >> 8) & 0xff) / 255f, (rgb & 0xff) / 255f, 1f);
    }

    public static boolean isEnabled() {
        return FModel.getPreferences().getPrefBoolean(FPref.UI_ART_TILES);
    }

    /** Lands that aren't creatures become chips, everything else a tile. */
    public static Kind kindOf(CardView card) {
        final CardStateView state = card.getCurrentState();
        return state.isLand() && !state.isCreature() ? Kind.CHIP : Kind.TILE;
    }

    /**
     * Draws a battlefield card as a tile, chip or tab filling x, y, w, h.
     * @param group number of identical cards piled under this one (badge shown when above 1)
     * @param tapped how far the tapped look applies, 0 untapped to 1 tapped
     */
    public static void draw(Graphics g, CardView card, Kind kind, float x, float y, float w, float h,
                            int group, boolean hovered, float tapped) {
        final MatchController mc = MatchController.instance;
        final boolean canShow = mc.mayView(card);
        final CardStateView state = card.getCurrentState();

        g.fillRect(EDGE, x - 1, y - 1, w + 2, h + 2);
        drawFrame(g, kind == Kind.CHIP ? manaColors(state) : null, state, canShow, x, y, w, h);
        final float ft = kind == Kind.TAB ? 1f : Math.max(2f, Math.round(w * 0.028f));
        final float ax = x + ft, ay = y + ft, aw = w - 2 * ft, ah = h - 2 * ft;
        drawArt(g, card, canShow, ax, ay, aw, ah);
        if (tapped > 0f) {
            g.fillRect(VEIL.set(TAPPED_VEIL.r, TAPPED_VEIL.g, TAPPED_VEIL.b, TAPPED_VEIL.a * tapped), ax, ay, aw, ah);
        }

        switch (kind) {
            case TILE -> drawTileBadges(g, card, state, canShow, ax, ay, aw, ah, group);
            case CHIP -> drawChipBadges(g, card, state, canShow, ax, ay, aw, ah, group);
            case TAB -> drawTabLabel(g, state, canShow, ax, ay, aw, ah);
        }
        drawInteraction(g, card, kind, x, y, w, h, hovered);
    }

    // ---- frame and art ----

    private static void drawFrame(Graphics g, ColorSet landMana, CardStateView state, boolean canShow, float x, float y, float w, float h) {
        if (landMana != null) { //a land is tinted by the mana it makes
            final int n = landMana.countColors();
            if (n == 1) {
                g.fillRect(manaTint(landMana), x, y, w, h);
            } else if (n == 2) {
                final MagicColor.Color[] cs = landMana.getOrderedColors().toArray(new MagicColor.Color[0]);
                g.fillGradientRect(manaTint(ColorSet.fromMask(cs[0].getColorMask())), manaTint(ColorSet.fromMask(cs[1].getColorMask())), false, x, y, w, h);
            } else {
                g.fillRect(n > 2 ? GOLD : F_LAND, x, y, w, h);
            }
            return;
        }
        final List<DetailColors> colors = CardDetailUtil.getBorderColors(state, canShow);
        if (colors.size() >= 2) {
            g.fillGradientRect(frameTint(colors.get(0)), frameTint(colors.get(1)), false, x, y, w, h);
        } else {
            g.fillRect(frameTint(colors.isEmpty() ? DetailColors.COLORLESS : colors.get(0)), x, y, w, h);
        }
    }

    private static Color frameTint(DetailColors c) {
        return switch (c) {
            case WHITE -> F_W;
            case BLUE -> F_U;
            case BLACK -> F_B;
            case RED -> F_R;
            case GREEN -> F_G;
            case MULTICOLOR -> GOLD;
            case LAND -> F_LAND;
            case FACE_DOWN -> F_HIDDEN;
            default -> F_C;
        };
    }

    private static Color manaTint(ColorSet one) {
        if (one.hasWhite()) { return F_W; }
        if (one.hasBlue()) { return F_U; }
        if (one.hasBlack()) { return F_B; }
        if (one.hasRed()) { return F_R; }
        if (one.hasGreen()) { return F_G; }
        return F_C;
    }

    /** Colours of mana a land makes: null when it makes none (a fetch land), all five for "any colour". */
    private static ColorSet manaColors(CardStateView state) {
        if (state.origProduceAnyMana()) {
            return ANY_COLOR;
        }
        final ColorSet mana = state.origProduceMana();
        if (mana == null || mana.isColorless() && !String.valueOf(state.getOracleText()).contains("{C}")) {
            return null; //"makes no mana" reads as colorless here too, so only trust {C} written on the card
        }
        return mana;
    }

    // the art crop scaled to cover the box, cut evenly from the sides or a little more from the bottom than the top
    private static void drawArt(Graphics g, CardView card, boolean canShow, float x, float y, float w, float h) {
        if (!canShow) {
            final FImage sleeve = MatchController.getPlayerSleeve(card.getOwner());
            g.fillRect(F_HIDDEN, x, y, w, h);
            if (sleeve != null) {
                g.drawImage(sleeve, x, y, w, h);
            }
            return;
        }
        final FImageComplex art = CardRenderer.getCardArt(card);
        if (art == null || art.getTexture() == null) {
            g.fillRect(PLACEHOLDER, x, y, w, h);
            return;
        }
        if (art instanceof FRotatedImage) { //sideways art (battles, planes): stretch rather than crop the rotation
            g.drawImage(art, x, y, w, h);
            return;
        }
        float sx = art.getRegionX(), sy = art.getRegionY(), sw = art.getWidth(), sh = art.getHeight();
        final float target = w / h;
        if (sw / sh > target) {
            final float cw = sh * target;
            sx += (sw - cw) / 2f;
            sw = cw;
        } else {
            final float ch = sw / target;
            sy += (sh - ch) * 0.4f;
            sh = ch;
        }
        REGION.setTexture(art.getTexture());
        REGION.setRegion(Math.round(sx), Math.round(sy), Math.max(1, Math.round(sw)), Math.max(1, Math.round(sh)));
        g.drawImage(REGION, x, y, w, h);
    }

    // ---- tile badges ----

    private static void drawTileBadges(Graphics g, CardView card, CardStateView state, boolean canShow,
                                       float x, float y, float w, float h, int group) {
        final float pad = Math.max(2f, Math.round(w * 0.035f));
        final float stripH = Math.round(h * 0.15f);
        final float stripY = y + h - stripH;

        //darken the lower art so the badges read on bright art, then the name strip
        g.fillGradientRect(FADE_CLEAR, FADE_DARK, true, x, y + h * 0.5f, w, h * 0.5f - stripH);
        g.fillRect(STRIP, x, stripY, w, stripH);
        if (canShow) {
            final FSkinFont nameFont = FSkinFont.forHeight(stripH * 0.66f);
            final String name = CardTranslation.getTranslatedName(state.getName());
            drawFitted(g, name, nameFont, INK, x + pad, stripY, w - 2 * pad, stripH);
        }

        //P/T, loyalty or defense just above the strip on the right
        float statsTop = stripY;
        final float badgeH = Math.round(h * 0.19f);
        final FSkinFont statFont = FSkinFont.forHeight(badgeH * 0.8f);
        if (canShow || card.isFaceDown()) {
            if (state.isCreature() || state.hasPrintedPT()) {
                statsTop = drawPtBadge(g, card, state, statFont, x + w - pad, statsTop - pad, badgeH);
            }
            if (state.isPlaneswalker()) {
                statsTop = drawValueBadge(g, state.getLoyalty(), statFont, GOLD, x + w - pad, statsTop - pad, badgeH);
            }
            if (state.isBattle()) {
                statsTop = drawValueBadge(g, state.getDefense(), statFont, OPPONENT, x + w - pad, statsTop - pad, badgeH);
            }
        }

        //counters stacked up from the strip on the left
        if (canShow) {
            drawCounters(g, card, x + pad, stripY - pad, w * 0.62f, Math.round(h * 0.13f));
        }

        //keyword icons along the top, status marks down the right edge
        final float iconSize = Math.round(w * 0.19f);
        if (canShow && CardRendererUtils.showAbilityIcons(card)) {
            drawKeywordIcons(g, state, x + pad, y + pad, w - 3 * pad - iconSize, iconSize);
        }
        float sy = y + pad;
        if (group > 1) {
            sy += drawGroupBadge(g, group, x + w - pad, sy, iconSize) + pad;
        }
        drawStatusMarks(g, card, x + w - pad - iconSize, sy, iconSize, pad);
    }

    // P/T with buffs in green, debuffs and damage in red (damage shows the toughness left)
    private static float drawPtBadge(Graphics g, CardView card, CardStateView state, FSkinFont font, float right, float bottom, float h) {
        final int power = state.getPower(), toughness = state.getToughness(), damage = card.getDamage();
        final int[] base = state.isCreature() ? basePt(state) : NO_BASE;
        final Color pColor = base.length == 2 ? compare(power, base[0]) : INK;
        final Color tColor = damage > 0 ? HURT : base.length == 2 ? compare(toughness, base[1]) : INK;
        final String p = String.valueOf(power), t = String.valueOf(damage > 0 ? toughness - damage : toughness);
        final float pw = font.getBounds(p).width, sw = font.getBounds("/").width, tw = font.getBounds(t).width;
        final float inner = Math.round(h * 0.22f);
        final float w = pw + sw + tw + 2 * inner;
        final float x = right - w, y = bottom - h;
        final boolean vehicle = !state.isCreature();
        g.fillRect(PLATE, x, y, w, h);
        g.drawRect(2f, damage > 0 ? HURT : vehicle ? INK_DIM : GOLD, x, y, w, h);
        float tx = x + inner;
        g.drawText(p, font, vehicle ? INK_DIM : pColor, tx, y, pw + 2, h, false, Align.left, true);
        tx += pw;
        g.drawText("/", font, INK_DIM, tx, y, sw + 2, h, false, Align.left, true);
        tx += sw;
        g.drawText(t, font, vehicle ? INK_DIM : tColor, tx, y, tw + 2, h, false, Align.left, true);
        return y;
    }

    private static float drawValueBadge(Graphics g, String value, FSkinFont font, Color accent, float right, float bottom, float h) {
        if (value == null || value.isEmpty()) {
            return bottom;
        }
        final float inner = Math.round(h * 0.3f);
        final float w = Math.max(h, font.getBounds(value).width + 2 * inner);
        final float x = right - w, y = bottom - h;
        g.fillRect(PLATE, x, y, w, h);
        g.fillRect(accent, x, y + h - Math.max(2f, h * 0.1f), w, Math.max(2f, h * 0.1f));
        g.drawRect(1f, accent, x, y, w, h);
        g.drawText(value, font, INK, x, y, w, h, false, Align.center, true);
        return y;
    }

    private static Color compare(int value, int base) {
        return value > base ? BUFF : value < base ? HURT : INK;
    }

    // one pill per kind of counter, the first at the bottom; loyalty and defense already have their badge
    private static void drawCounters(Graphics g, CardView card, float x, float bottom, float maxW, float h) {
        final Multiset<CounterType> counters = card.getCounters();
        if (counters == null || counters.isEmpty()) {
            return;
        }
        final FSkinFont font = FSkinFont.forHeight(h * 0.72f);
        final float inner = Math.round(h * 0.25f), dot = Math.round(h * 0.36f);
        float y = bottom - h;
        for (Multiset.Entry<CounterType> e : counters.entrySet()) {
            final CounterType type = e.getElement();
            if (type == null || e.getCount() <= 0 || type.is(CounterEnumType.LOYALTY) || type.is(CounterEnumType.DEFENSE)) {
                continue;
            }
            final String label = counterLabel(type, e.getCount());
            final float w = Math.min(maxW, dot + 3 * inner + font.getBounds(label).width);
            g.fillRect(PLATE, x, y, w, h);
            final Color dotColor = COUNTER_COLORS.computeIfAbsent(type, k -> new Color(k.getRed() / 255f, k.getGreen() / 255f, k.getBlue() / 255f, 1f));
            g.fillRect(dotColor, x + inner, y + (h - dot) / 2f, dot, dot);
            drawFitted(g, label, font, INK, x + 2 * inner + dot, y, w - 3 * inner - dot, h);
            y -= h + 2;
        }
    }

    private static String counterLabel(CounterType type, int count) {
        if (type.is(CounterEnumType.P1P1)) {
            return "+" + count + "/+" + count;
        }
        if (type.is(CounterEnumType.M1M1)) {
            return "-" + count + "/-" + count;
        }
        String name = type.getCounterOnCardDisplayName();
        if (name == null || name.isEmpty()) {
            name = type.getName();
        }
        if (name.length() > 7) {
            name = name.substring(0, 6) + ".";
        }
        return count == 1 ? name : name + " " + count;
    }

    private static void drawKeywordIcons(Graphics g, CardStateView state, float x, float y, float maxW, float size) {
        final int perRow = Math.max(1, (int) (maxW / size));
        int i = 0;
        for (FSkinProp prop : FSkinProp.iconsFromCardState(state)) {
            if (i >= perRow * 2) {
                break;
            }
            final FImage icon = FSkin.getImages().get(prop);
            if (icon != null) {
                g.drawImage(icon, x + (i % perRow) * size, y + (i / perRow) * size, size, size);
                i++;
            }
        }
    }

    // combat first, then summoning sickness, token and phasing
    private static void drawStatusMarks(Graphics g, CardView card, float x, float y, float size, float pad) {
        if (card.isAttacking() || card.isBlocking()) {
            final float big = size * 1.15f;
            CardFaceSymbols.drawSymbol(card.isAttacking() ? "attack" : "defend", g, x - (big - size), y, big, big);
            y += big + pad;
        }
        if (card.isSick() && card.getCurrentState().isCreature()) {
            CardFaceSymbols.drawSymbol("summonsick", g, x, y, size, size);
            y += size + pad;
        }
        if (card.isToken()) {
            CardFaceSymbols.drawSymbol("token", g, x, y, size, size);
            y += size + pad;
        }
        if (card.isPhasedOut()) {
            CardFaceSymbols.drawSymbol("phasing", g, x, y, size, size);
        }
    }

    // gold "xN" pill, right aligned at right; returns its height
    private static float drawGroupBadge(Graphics g, int count, float right, float y, float h) {
        final FSkinFont font = FSkinFont.forHeight(h * 0.62f);
        final String text = "×" + count;
        final float w = Math.max(h, font.getBounds(text).width + h * 0.5f);
        g.fillRect(GOLD, right - w, y, w, h);
        g.drawRect(1f, GOLD_HI, right - w, y, w, h);
        g.drawText(text, font, GOLD_INK, right - w, y, w, h, false, Align.center, true);
        return h;
    }

    // ---- land chips ----

    private static void drawChipBadges(Graphics g, CardView card, CardStateView state, boolean canShow,
                                       float x, float y, float w, float h, int group) {
        final float pad = Math.max(2f, Math.round(h * 0.05f));
        if (canShow && !state.isBasicLand()) { //basic lands are told apart by their mana symbol alone
            final float nameH = Math.round(h * 0.2f);
            g.fillRect(STRIP, x, y, w, nameH);
            drawFitted(g, CardTranslation.getTranslatedName(state.getName()), FSkinFont.forHeight(nameH * 0.62f), INK,
                    x + pad, y, w - 2 * pad - (group > 1 ? h * 0.34f : 0), nameH);
        }
        final ColorSet mana = canShow ? manaColors(state) : null;
        if (mana != null) {
            final int n = Math.max(1, mana.countColors());
            final float size = Math.min(Math.round(h * 0.34f), (w - 2 * pad - 4) / n);
            final float my = y + h - pad - size;
            g.fillRect(PLATE, x + pad - 2, my - 2, n * size + 4, size + 4);
            if (mana.isColorless()) {
                CardFaceSymbols.drawSymbol("C", g, x + pad, my, size, size);
            } else {
                CardFaceSymbols.drawColorSet(g, mana, x + pad, my, size);
            }
        }
        if (group > 1) {
            drawGroupBadge(g, group, x + w - pad, y + pad, Math.round(h * 0.26f));
        }
        if (card.isAttacking() || card.isBlocking() || card.isPhasedOut()) {
            final float size = Math.round(h * 0.3f);
            drawStatusMarks(g, card, x + w - pad - size, y + h - pad - size, size, pad);
        }
    }

    // ---- attachment tabs ----

    private static void drawTabLabel(Graphics g, CardStateView state, boolean canShow, float x, float y, float w, float h) {
        g.fillGradientRect(STRIP, FADE_CLEAR, false, x, y, w, h);
        if (canShow) {
            final float pad = Math.max(2f, Math.round(h * 0.18f));
            drawFitted(g, CardTranslation.getTranslatedName(state.getName()), FSkinFont.forHeight(h * 0.56f), INK, x + pad, y, w - 2 * pad, h);
        }
    }

    // ---- selection, targeting, playable and combat cues ----

    private static void drawInteraction(Graphics g, CardView card, Kind kind, float x, float y, float w, float h, boolean hovered) {
        final MatchController mc = MatchController.instance;
        final boolean selecting = mc.isSelecting();
        final boolean unselectable = selecting && !mc.isSelectable(card);
        if (unselectable) {
            g.fillRect(UNSELECTABLE_VEIL, x, y, w, h);
        }
        final float t = Math.max(2f, Math.round(Math.min(w, h) * 0.02f));
        if (card.isAttacking() || card.isBlocking()) {
            drawGlow(g, mc.isLocalPlayer(card.getController()) ? USER : OPPONENT, x, y, w, h, t);
        } else if (combatCue(card)) { //can attack now, or can block now
            drawGlow(g, GOLD, x, y, w, h, t);
        }
        if (mc.isHighlighted(card)) {
            FSelectionBox.drawChosen(g, t, x, y, w, h);
            if (kind != Kind.TAB) {
                final float s = Math.min(w, h) * 0.34f;
                CardFaceSymbols.drawSymbol("sacrifice", g, x + (w - s) / 2f, y + (h - s) / 2f, s, s);
            }
        } else {
            if (mc.isSelectable(card)) {
                FSelectionBox.draw(g, t, x, y, w, h);
            }
            if (!unselectable && FModel.getPreferences().getPrefBoolean(FPref.UI_SHOW_ACTIONABLE_HIGHLIGHTS) && mc.isActionable(card)) {
                g.drawRect(t, CardRenderer.getActionableHighlightColor(), x, y, w, h);
            }
            if (FModel.getPreferences().getPrefBoolean(FPref.UI_SHOW_AUTOTAP_PREVIEW) && mc.getActionableStrength(card) >= 2) {
                drawGlow(g, Color.YELLOW, x, y, w, h, t);
            }
        }
        if (hovered) {
            g.drawRect(Math.max(1f, t * 0.75f), HOVER, x, y, w, h);
        }
    }

    // the creature could be declared as an attacker (or blocker) in the step now being played
    private static boolean combatCue(CardView card) {
        final MatchController mc = MatchController.instance;
        final GameView game = mc.getGameView();
        if (game == null || !mc.isActionable(card) || !card.getCurrentState().isCreature()) {
            return false;
        }
        final PhaseType phase = game.getPhase();
        return phase == PhaseType.COMBAT_DECLARE_ATTACKERS || phase == PhaseType.COMBAT_DECLARE_BLOCKERS;
    }

    // outset rings fading outwards
    private static void drawGlow(Graphics g, Color color, float x, float y, float w, float h, float t) {
        for (int i = 0; i < 3; i++) {
            final float o = i * t;
            g.drawRect(t, GLOW.set(color.r, color.g, color.b, i == 0 ? 1f : i == 1 ? 0.55f : 0.25f), x - o, y - o, w + 2 * o, h + 2 * o);
        }
    }

    // ---- helpers ----

    // one line, cut with an ellipsis instead of shrinking or clipping (clipping breaks inside the tapped tilt)
    private static void drawFitted(Graphics g, String text, FSkinFont font, Color color, float x, float y, float w, float h) {
        if (text == null || text.isEmpty() || w <= 0) {
            return;
        }
        String shown = text;
        if (font.getBounds(text).width > w) {
            shown = "";
            for (int n = text.length() - 1; n > 0; n--) {
                final String cut = text.substring(0, n).trim() + "...";
                if (font.getBounds(cut).width <= w) {
                    shown = cut;
                    break;
                }
            }
        }
        g.drawText(shown, font, color, x, y, w + 2, h, false, Align.left, true);
    }

    /** Printed power and toughness of the current face, or an empty array when unknown or variable (* or X). */
    private static int[] basePt(CardStateView state) {
        final boolean token = state.getCard().isToken();
        final String key = token ? state.getImageKey() : state.getName();
        if (key == null || key.isEmpty()) {
            return NO_BASE;
        }
        int[] pt = BASE_PT.get(key);
        if (pt == null) {
            pt = token ? tokenBasePt(key) : cardBasePt(key);
            BASE_PT.put(key, pt);
        }
        return pt;
    }

    // token scripts are named colour_power_toughness_name, e.g. w_1_1_soldier
    private static int[] tokenBasePt(String imageKey) {
        final String name = imageKey.startsWith(ImageKeys.TOKEN_PREFIX) ? imageKey.substring(ImageKeys.TOKEN_PREFIX.length()) : imageKey;
        final Matcher m = TOKEN_PT.matcher(name);
        return m.find() ? new int[] {Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))} : NO_BASE;
    }

    private static int[] cardBasePt(String name) {
        final CardRules rules = FModel.getMagicDb().getCommonCards().getRules(name, true);
        if (rules == null) {
            return NO_BASE;
        }
        ICardFace face = rules.getMainPart();
        if (face == null || !name.equals(face.getName())) {
            face = rules.getOtherPart() != null && name.equals(rules.getOtherPart().getName()) ? rules.getOtherPart() : face;
        }
        if (face == null || !isNumber(face.getPower()) || !isNumber(face.getToughness())) {
            return NO_BASE;
        }
        return new int[] {face.getIntPower(), face.getIntToughness()};
    }

    private static boolean isNumber(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
