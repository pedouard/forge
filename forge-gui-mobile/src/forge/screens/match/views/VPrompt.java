package forge.screens.match.views;

import com.badlogic.gdx.graphics.Color;
import forge.Forge;
import org.apache.commons.lang3.StringUtils;

import com.badlogic.gdx.utils.Align;

import forge.Graphics;
import forge.assets.FSkinColor;
import forge.assets.FSkinColor.Colors;
import forge.assets.FSkinFont;
import forge.assets.TextRenderer;
import forge.card.CardZoom;
import forge.game.card.CardView;
import forge.menu.FMagnifyView;
import forge.toolbox.FButton;
import forge.toolbox.FButton.Corner;
import forge.toolbox.FContainer;
import forge.toolbox.FDisplayObject;
import forge.toolbox.FEvent.FEventHandler;
import forge.util.TextBounds;
import forge.util.Utils;
import com.badlogic.gdx.math.MathUtils;
import forge.localinstance.properties.ForgeConstants;
import forge.localinstance.properties.ForgePreferences.FPref;
import forge.model.FModel;
import forge.screens.match.MatchController;
import forge.gamemodes.match.YieldController;
import forge.toolbox.FEvent;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.TextureAtlas;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import forge.assets.FImage;
import forge.assets.FTextureRegionImage;

public class VPrompt extends FContainer {
    public static final float HEIGHT = Utils.AVG_FINGER_HEIGHT;
    public static final float BTN_WIDTH = HEIGHT * 1.5f;
    public static final float PADDING = Utils.scale(2);
    private static final Color COMPACT_SCRIM = new Color(30 / 255f, 35 / 255f, 40 / 255f, 0.62f);
    private static final Color MENU_BTN_ON = new Color(1f, 1f, 1f, 0.28f);
    private static final Color MENU_BTN_OFF = new Color(1f, 1f, 1f, 0.14f);
    private static final java.util.regex.Pattern FROSTED_BREAKS = java.util.regex.Pattern.compile("\\s*\\n+\\s*");
    private String frostedSource, frostedText; //the frosted message block is fitted once per message and size, not every frame
    private float frostedW, frostedH;
    private FSkinFont frostedFont;
    private boolean frostedTable;
    private float frostedLeft, frostedFanX; //custom: width of the block left of the table hand fan (0 when centred as usual), and where the fan began
    private static final float TABLE_TEXT_X = Utils.scale(8);
    //custom: duel table, the hand fan rests on this bar and slides under a frosted edge above it
    public static final float TABLE_FADE = Math.round(HEIGHT * 0.4f);
    private static final Color FADE_CLEAR = new Color(30 / 255f, 35 / 255f, 40 / 255f, 0f);
    private static final Color FADE_GLASS = new Color(30 / 255f, 35 / 255f, 40 / 255f, 0.9f); //about how dark the bar looks
    private static final Color FADE_EDGE = new Color(1f, 1f, 1f, 0.2f);
    private final com.badlogic.gdx.math.Vector2 tableStrip = new com.badlogic.gdx.math.Vector2(), tableFan = new com.badlogic.gdx.math.Vector2();
    private boolean tableHand; //read each frame in drawBackground
    public static final FSkinFont FONT = FSkinFont.get(14);
    public static FSkinColor getBackColor() {
        if (Forge.isMobileAdventureMode)
            return FSkinColor.get(Colors.ADV_CLR_THEME2);
        return FSkinColor.get(Colors.CLR_THEME2);
    }
    public static FSkinColor getForeColor() {
        if (Forge.isMobileAdventureMode)
            return FSkinColor.get(Colors.ADV_CLR_TEXT);
        return FSkinColor.get(Colors.CLR_TEXT);
    }

    private final FButton btnOk, btnCancel;
    private final MessageLabel lblMessage;
    private String message;
    private CardView card;

    private static final float UNDO_SIZE = HEIGHT * 0.62f;
    private static final float UNDO_GAP = Utils.scale(10);
    private final UndoButton btnUndo;
    private final MenuButton btnMenu;
    private boolean menuShown;       //the compact layout hides the top menu, so this prompt carries the button that shows it
    private Runnable menuAction;
    private boolean column; //custom: duel table, the prompt sits in the left column: the message above, the buttons below it
    private boolean undoShown;      //whether the undo button is currently part of the layout
    private boolean undoRequested;  //the game labelled Cancel as Undo, so there is something to undo

    private static final boolean UNDO_ICON_MIRRORED = false; //flip this if the arrow points the wrong way
    private static TextureAtlas undoAtlas;
    private static FImage undoIcon;

    private static FImage getUndoIcon() {
        TextureAtlas atlas = null;
        try {
            atlas = Forge.getAssets().getTransformAtlas(); //kept by the asset manager, so a reloaded atlas is noticed
        } catch (Exception ignored) { }
        if (atlas != undoAtlas) { //first use, or the atlas was reloaded
            undoAtlas = atlas;
            undoIcon = null;
            TextureRegion region = atlas == null ? null : atlas.findRegion("rotate");
            if (region != null) {
                if (UNDO_ICON_MIRRORED) {
                    region = new TextureRegion(region);
                    region.flip(true, false);
                }
                undoIcon = new FTextureRegionImage(region);
            }
        }
        return undoIcon;
    }

    private boolean overMatch; //the match screen's own prompts float over the background in the compact layout, a dialog's prompt does not

    public void setOverMatch(boolean value) { overMatch = value; }

    //custom: duel table, see column
    public void setColumn(boolean value) {
        if (column != value) {
            column = value;
            frostedSource = null;
            revalidate();
        }
    }

    /** @return true while the match screen is showing in the compact layout, so its prompts and dialogs use the frosted look */
    public static boolean isFrostedMatch() {
        return VPlayerPanel.isFrosted() && Forge.getCurrentScreen() instanceof forge.screens.match.MatchScreen;
    }

    public static final Color GLASS_SOLID = new Color(30 / 255f, 35 / 255f, 40 / 255f, 0.95f);
    public static final Color GLASS_EDGE = new Color(1f, 1f, 1f, 0.14f);

    /** Shows or hides the round menu button beside the OK button; pressing it runs the action. */
    public void setMenuButton(boolean shown, Runnable action) {
        menuAction = action;
        if (menuShown != shown) {
            menuShown = shown;
            revalidate();
        }
    }

    private class MenuButton extends FDisplayObject {
        boolean pressed;

        @Override
        public boolean press(float x, float y) { pressed = true; return true; }

        @Override
        public boolean release(float x, float y) {
            if (pressed) { pressed = false; return true; }
            return false;
        }

        @Override
        public boolean tap(float x, float y, int count) {
            if (menuAction != null) { menuAction.run(); }
            return true;
        }

        @Override
        public void draw(Graphics g) {
            final float cx = getWidth() / 2, cy = getHeight() / 2;
            final float r = Math.min(getWidth(), getHeight()) / 2f * 0.9f;
            g.fillCircle(pressed || isHovered() ? MENU_BTN_ON : MENU_BTN_OFF, cx, cy, r);
            g.drawCircle(Utils.scale(1), GLASS_EDGE, cx, cy, r);
            final float lineW = r * 1.0f, lineH = Math.max(1.5f, r * 0.14f), gap = r * 0.36f;
            final Color c = Color.WHITE;
            for (int i = -1; i <= 1; i++) { //three bars
                g.fillRect(c, cx - lineW / 2, cy + i * gap - lineH / 2, lineW, lineH);
            }
        }
    }

    public void setCardView(final CardView card) {
        this.card = card;
    }

    public VPrompt(String okText, String cancelText, FEventHandler okCommand, FEventHandler cancelCommand) {
        lblMessage = add(new MessageLabel());
        lblMessage.setLeft(BTN_WIDTH);
        lblMessage.setHeight(HEIGHT);
        btnOk = add(new FButton(okText, okCommand));
        btnCancel = add(new CancelButton(cancelText, e -> onCancelPressed(cancelCommand, e)));
        btnUndo = add(new UndoButton());
        btnMenu = add(new MenuButton());
        btnMenu.setVisible(false);
        btnOk.setSize(BTN_WIDTH, HEIGHT);
        btnCancel.setSize(BTN_WIDTH, HEIGHT);
        btnOk.setCorner(Corner.BottomLeft);
        btnCancel.setCorner(Corner.BottomRight);
        btnOk.setEnabled(false); //disable buttons until first input queued
        btnCancel.setEnabled(false);
    }

    public FButton getBtnOk() {
        return btnOk;
    }

    public FButton getBtnCancel() {
        return btnCancel;
    }

    public String getMessage() {
        return message;
    }
    public void setMessage(String message0) {
        message = message0;
        card = null;
    }
    public void setMessage(String message0, CardView card0) {
        message = message0;
        card = card0;
    }

    /** Flashes animation on input panel if play is currently waiting on input. */
    public void remind() {
        //SDisplayUtil.remind(view);
    }

    /** Small round undo button that sits beside the End Turn button. */
    private class UndoButton extends FDisplayObject {
        boolean pressed;
        @Override
        public boolean press(float x, float y) {
            if (isVisible() && isEnabled()) {
                pressed = true;
                return true;
            }
            return false;
        }

        @Override
        public boolean release(float x, float y) {
            if (pressed) {
                pressed = false;
                return true;
            }
            return false;
        }

        @Override
        public boolean tap(float x, float y, int count) {
            MatchController.instance.getGameController().undoLastAction();
            return true;
        }

        @Override
        public void draw(Graphics g) {
            float cx = getWidth() / 2, cy = getHeight() / 2;
            FImage icon = getUndoIcon();
            if (icon != null) { //round art from the zoom atlas: dim at rest, bright on hover, blue tint while pressed
                float d = Math.min(getWidth(), getHeight()) * (isHovered() || pressed ? 1f : 0.9f);
                Batch b = g.getBatch();
                float oldColor = b.getPackedColor();
                float a = g.getfloatAlphaComposite();
                if (pressed) {
                    b.setColor(0.45f, 0.7f, 1f, a);
                } else {
                    b.setColor(1f, 1f, 1f, a * (isHovered() ? 1f : 0.75f));
                }
                g.drawImage(icon, cx - d / 2, cy - d / 2, d, d);
                b.setPackedColor(oldColor);
                return;
            }
            float r = Math.min(getWidth(), getHeight()) / 2f * (isHovered() ? 1f : 0.9f);
            boolean adv = Forge.isMobileAdventureMode;
            FSkinColor fill = FSkinColor.get(isHovered() && !pressed
                ? (adv ? Colors.ADV_CLR_PHASE_INACTIVE_ENABLED : Colors.CLR_PHASE_INACTIVE_ENABLED)
                : isHovered() && pressed ? (adv ? Colors.ADV_CLR_PHASE_ACTIVE_ENABLED : Colors.CLR_PHASE_ACTIVE_ENABLED)
                : (adv ? Colors.ADV_CLR_INACTIVE : Colors.CLR_INACTIVE));
            FSkinColor fore = getForeColor();
            float line = Utils.scale(1.5f);
            g.fillCircle(fill, cx, cy, r);
            g.drawCircle(Utils.scale(1), fore, cx, cy, r);

            //counter-clockwise arc with an arrowhead
            float ar = r * 0.45f, start = 25f, end = 255f;
            int steps = 14;
            float px = cx + ar * MathUtils.cosDeg(start), py = cy - ar * MathUtils.sinDeg(start);
            for (int i = 1; i <= steps; i++) {
                float a = start + (end - start) * i / steps;
                float nx = cx + ar * MathUtils.cosDeg(a), ny = cy - ar * MathUtils.sinDeg(a);
                g.drawLine(line, fore, px, py, nx, ny);
                px = nx;
                py = ny;
            }
            float dx = -MathUtils.sinDeg(end), dy = -MathUtils.cosDeg(end); //direction of travel on screen
            float head = r * 0.38f;
            drawHead(g, fore, line, px, py, dx, dy, head, 150f);
            drawHead(g, fore, line, px, py, dx, dy, head, -150f);
        }

        private void drawHead(Graphics g, FSkinColor c, float line, float px, float py, float dx, float dy, float len, float deg) {
            float rx = dx * MathUtils.cosDeg(deg) - dy * MathUtils.sinDeg(deg);
            float ry = dx * MathUtils.sinDeg(deg) + dy * MathUtils.cosDeg(deg);
            g.drawLine(line, c, px, py, px + rx * len, py + ry * len);
        }
    }

    private static int separateUndoCache = -1;

    /** @return true if undo has its own round button and Cancel stays End Turn (otherwise the old look is kept) */
    public static boolean isSeparateUndo() {
        if (separateUndoCache < 0) { reloadSeparateUndo(); }
        return separateUndoCache == 1;
    }

    /** Call when the setting changes. */
    public static void reloadSeparateUndo() {
        separateUndoCache = FModel.getPreferences().getPrefBoolean(FPref.UI_SEPARATE_UNDO_BUTTON) ? 1 : 0;
    }

    /** Sets whether the current Cancel button represents an available undo action. */
    public void setUndoAvailable(boolean available) {
        boolean requested = available
                && !ForgeConstants.UNDO_MODE_OFF.equals(
                        FModel.getPreferences().getPref(FPref.UI_UNDO_MODE));
        boolean showUndo = requested && isSeparateUndo();

        if (undoRequested == requested && undoShown == showUndo) {
            return;
        }

        undoRequested = requested;
        undoShown = showUndo;
        revalidate();
    }

    /**
     * The Cancel button. While an undo is possible the game labels it "Undo (n)"; with the separate undo button that
     * turns into the round undo button and Cancel stays End Turn.
     */
    private class CancelButton extends FButton {
        private CancelButton(String text, FEventHandler command) {
            super(text, command);
        }

        private static String msg(String key) {
            try {
                return Forge.getLocalizer().getMessage(key);
            } catch (NullPointerException e) { // localizer not ready (startup / teardown)
                return null;
            }
        }

        @Override
        public void setText(String text0) {
            if (undoRequested && isSeparateUndo()
                    && !ForgeConstants.UNDO_MODE_OFF.equals(FModel.getPreferences().getPref(FPref.UI_UNDO_MODE))) {
                String endTurn = msg("lblEndTurn");
                if (endTurn != null) {
                    text0 = endTurn;
                }
            }
            super.setText(text0);
        }
    }

    private void onCancelPressed(FEventHandler command, FEvent e) {
        if (undoRequested && isSeparateUndo()) {
            // With a separate Undo button, Cancel has been repurposed as End Turn.
            YieldController.endTurn(MatchController.instance.getGameController(), MatchController.instance.getCurrentPlayer());
        } else if (undoRequested) {
            // Without a separate Undo button, Cancel itself performs Undo.
            MatchController.instance.getGameController().undoLastAction();
        } else if (command != null) {
            command.handleEvent(e);
        }
    }

    @Override
    protected void doLayout(float width, float height) {
        boolean showUndo = undoShown;
        btnUndo.setVisible(showUndo);

        // Custom layout: every action button is grouped at the right end of the bar, so OK and Cancel/End Turn are
        // next to each other instead of in opposite corners. Order from the right: OK, Cancel, Undo, Menu
        // (reversed prompt swaps OK and Cancel). The message gets the rest of the bar on the left.
        final FButton outer = Forge.reversedPrompt ? btnCancel : btnOk;
        final FButton inner = Forge.reversedPrompt ? btnOk : btnCancel;
        if (column) {
            layoutColumn(width, height, outer, inner, showUndo);
            return;
        }
        lblMessage.setTop(0);
        lblMessage.setHeight(height);
        float clusterLeft;
        if (forge.toolbox.Lamplight.on()) {
            //Adventure: whole buttons with a margin, instead of corner art that runs off the screen edge
            final float gap = Utils.scale(4), inset = Utils.scale(3);
            outer.setCorner(Corner.None);
            inner.setCorner(Corner.None);
            outer.setBounds(width - BTN_WIDTH - gap, inset, BTN_WIDTH, height - 2 * inset);
            inner.setBounds(width - 2 * BTN_WIDTH - 2 * gap, inset, BTN_WIDTH, height - 2 * inset);
            clusterLeft = width - 2 * BTN_WIDTH - 2 * gap;
        } else {
            outer.setCorner(Corner.BottomRight);
            inner.setCorner(Corner.BottomMiddle);
            outer.setBounds(width - BTN_WIDTH, 0, BTN_WIDTH, HEIGHT);
            inner.setBounds(width - 2 * BTN_WIDTH, 0, BTN_WIDTH, HEIGHT);
            clusterLeft = width - 2 * BTN_WIDTH;
        }
        if (showUndo) {
            clusterLeft -= UNDO_GAP + UNDO_SIZE;
            btnUndo.setBounds(clusterLeft, (height - UNDO_SIZE) / 2, UNDO_SIZE, UNDO_SIZE);
            clusterLeft -= UNDO_GAP;
        }
        final boolean showMenu = menuShown;
        btnMenu.setVisible(showMenu);
        if (showMenu) {
            clusterLeft -= UNDO_GAP + UNDO_SIZE;
            btnMenu.setBounds(clusterLeft, (height - UNDO_SIZE) / 2, UNDO_SIZE, UNDO_SIZE);
            clusterLeft -= UNDO_GAP;
        }
        lblMessage.setLeft(0);
        lblMessage.setWidth(Math.max(0, clusterLeft));
    }

    //custom: duel table column. The buttons side by side at the bottom, undo above them on the right, the message over them
    private void layoutColumn(float width, float height, FButton outer, FButton inner, boolean showUndo) {
        final float gap = Utils.scale(4);
        final float btnW = (width - 3 * gap) / 2;
        final float btnTop = height - gap - HEIGHT;
        outer.setCorner(Corner.None);
        inner.setCorner(Corner.None);
        inner.setBounds(gap, btnTop, btnW, HEIGHT);
        outer.setBounds(2 * gap + btnW, btnTop, btnW, HEIGHT);
        float msgBottom = btnTop - gap;
        if (showUndo) {
            msgBottom -= UNDO_SIZE + gap;
            btnUndo.setBounds(width - gap - UNDO_SIZE, msgBottom + gap, UNDO_SIZE, UNDO_SIZE);
        }
        btnMenu.setVisible(false);
        lblMessage.setBounds(0, 0, width, Math.max(0, msgBottom));
    }

    @Override
    protected void drawBackground(Graphics g) {
        if (column) { //custom: on the left column's own glass
            tableHand = false;
            return;
        }
        if (isFrostedMatch()) {
            //the match's own prompt lets the background show through, a dialog's prompt must hide what is behind it
            g.fillRect(overMatch ? COMPACT_SCRIM : GLASS_SOLID, 0, 0, getWidth(), getHeight());
            tableHand = readTableHand();
            if (tableHand) { //custom: the hand's lower edge fades into the bar's glass instead of being cut off
                //under the cards only, so the table beside them keeps its look
                g.fillGradientRect(FADE_CLEAR, FADE_GLASS, true, tableFan.x - screenPos.x, -TABLE_FADE, tableFan.y - tableFan.x, TABLE_FADE);
                g.fillRect(FADE_EDGE, tableStrip.x - screenPos.x, 0, tableStrip.y - tableStrip.x, Utils.scale(1));
            }
            return;
        }
        tableHand = false;
        g.fillRect(getBackColor(), 0, 0, getWidth(), getHeight());
    }

    //custom: duel table, where the own hand strip and fan are above this bar; false when there is none
    private boolean readTableHand() {
        if (!overMatch || !VPlayerPanel.isTableLayout()) { return false; }
        final forge.screens.match.MatchScreen view = MatchController.getView();
        final VPlayerPanel bottom = view == null ? null : view.getBottomPlayerPanel();
        return bottom != null && bottom.getTableHandSpan(tableStrip, tableFan);
    }

    //custom: duel table, the turn colours, the phase label and the table stack already show priority, the phase and the
    //stack (the step is in the top right label too), so the status block keeps the turn: "Turn: 5 (Anne)"
    private static String shortenForTable(String text) {
        final String priority = Forge.getLocalizer().getMessage("lblPriority") + ":";
        final String phase = Forge.getLocalizer().getMessage("lblPhase") + ":";
        final String stack = Forge.getLocalizer().getMessage("lblStack") + ":";
        if (!text.contains(phase) || !text.contains(stack)) { return text; } //not the status block
        final StringBuilder sb = new StringBuilder();
        for (String line : text.split("\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith(priority) || line.startsWith(stack) || line.startsWith(phase)) { continue; }
            if (sb.length() > 0) { sb.append('\n'); }
            sb.append(line);
        }
        return sb.length() > 0 ? sb.toString() : text;
    }
    
    private class MessageLabel extends FDisplayObject {
        private final TextRenderer renderer = new TextRenderer();

        @Override
        public boolean tap(float x, float y, int count) {
            //if not enough room for prompt at given size, show magnify view
            float maxWidth = getWidth() - 2 * PADDING;
            float maxHeight = getHeight() - 2 * PADDING;
            TextBounds textBounds = renderer.getWrappedBounds(message, FONT, maxWidth);
            if (textBounds.height > maxHeight) {
                FMagnifyView.show(this, message, getForeColor(), getBackColor(), FONT, false);
            }
            return true;
        }

        @Override
        public boolean fling(float x, float y) {
            if (card != null) {
                CardZoom.show(card);
            }
            return true;
        }

        @Override
        public boolean longPress(float x, float y) {
            if (card != null) {
                CardZoom.show(card);
            }
            return true;
        }

        //the biggest font from 14 down to 11 that fits the text in two lines, or null
        private FSkinFont fitFont(String text, float w, float h) {
            for (int size = 14; size >= 11; size--) {
                final FSkinFont font = FSkinFont.get(size);
                if (renderer.getWrappedBounds(text, font, w).height <= Math.min(h, font.getLineHeight() * 2.1f)) { return font; }
            }
            return null;
        }

        @Override
        public void draw(Graphics g) {
            if (!StringUtils.isEmpty(message)) {
                float x = PADDING;
                float y = PADDING;
                float w = getWidth() - 2 * PADDING;
                float h = getHeight() - 2 * PADDING;
                if (column) { //custom: duel table column, as many lines as it takes, in the biggest font that fits
                    x = TABLE_TEXT_X;
                    w = getWidth() - 2 * x;
                    if (!message.equals(frostedSource) || w != frostedW || h != frostedH) {
                        frostedSource = message;
                        frostedW = w;
                        frostedH = h;
                        frostedText = shortenForTable(message).trim();
                        frostedFont = FSkinFont.get(10);
                        for (int size = 13; size > 10; size--) {
                            final FSkinFont font = FSkinFont.get(size);
                            if (renderer.getWrappedBounds(frostedText, font, w).height <= h) {
                                frostedFont = font;
                                break;
                            }
                        }
                    }
                    renderer.drawText(g, frostedText, frostedFont, getForeColor(), x, y, w, h, y, h, true, Align.center, true);
                    return;
                }
                if (isFrostedMatch()) { //one tidy block: the biggest font that fits two lines, centred
                    if (!message.equals(frostedSource) || w != frostedW || h != frostedH || tableHand != frostedTable
                            || tableHand && tableFan.x != frostedFanX) {
                        frostedSource = message;
                        frostedW = w;
                        frostedH = h;
                        frostedTable = tableHand;
                        frostedFanX = tableFan.x;
                        frostedLeft = 0;
                        if (tableHand) { //custom: duel table, the shorter block left of the hand fan when it fits there
                            final String text = FROSTED_BREAKS.matcher(shortenForTable(message).trim()).replaceAll("  \u00b7  ");
                            final float leftW = Math.max(getWidth() * 0.22f, tableFan.x - screenPos.x - Utils.scale(10)) - TABLE_TEXT_X;
                            final FSkinFont font = leftW < w ? fitFont(text, leftW, h) : null;
                            if (font != null) {
                                frostedText = text;
                                frostedFont = font;
                                frostedLeft = leftW;
                            }
                        }
                        if (frostedLeft == 0) { //a long prompt keeps the whole bar
                            frostedText = FROSTED_BREAKS.matcher(message.trim()).replaceAll("  \u00b7  ");
                            final FSkinFont font = fitFont(frostedText, w, h);
                            frostedFont = font != null ? font : FSkinFont.get(11);
                        }
                    }
                    if (frostedLeft > 0) {
                        renderer.drawText(g, frostedText, frostedFont, getForeColor(), TABLE_TEXT_X, y, frostedLeft, h, y, h, true, Align.left, true);
                    } else {
                        renderer.drawText(g, frostedText, frostedFont, getForeColor(), x, y, w, h, y, h, true, Align.center, true);
                    }
                    return;
                }
                renderer.drawText(g, message, FONT, getForeColor(), x, y, w, h, y, h, true, Align.center, true);
            }
        }
    }
}
