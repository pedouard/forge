package forge.toolbox;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input.Keys;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.utils.Align;

import forge.Forge;
import forge.Graphics;
import forge.assets.FSkinFont;
import forge.assets.TextRenderer;
import forge.card.CardRenderer;
import forge.card.CardRenderer.CardStackPosition;
import forge.card.CardZoom;
import forge.game.card.CardView;
import forge.game.card.IHasCardView;
import forge.util.CardTranslation;
import forge.util.Utils;

/**
 * Adventure (Lamplight) dialog for putting a list of things in order: simultaneous triggers, replacement effects,
 * cards going to the library, damage order and so on. It replaces the full-screen two-list picker
 * ({@link DualListBox}) for pure ordering tasks with one compact, centred walnut panel: a numbered list with up/down
 * buttons per row, the "always use this order" box, Auto and an always enabled Confirm.
 * <p>
 * The result is the same list the old dialog returned once every item had been moved across: Confirm returns the
 * current order, Auto returns the order the game offered (what the old Auto produced when nothing had been moved).
 */
public class LampOrderDialog<T> extends FOverlay {
    //trailing tags such as "[Phase: Bat]" that the game appends to stack descriptions (display only)
    private static final Pattern TRAILING_TAG = Pattern.compile("\\s*\\[[^\\[\\]]*:[^\\[\\]]*\\]\\s*$");

    private static final float MARGIN = Utils.scale(12);
    private static final float PAD = Utils.scale(12);
    private static final float GAP = Utils.scale(6);
    private static final float ROW_GAP = Utils.scale(5);
    private static final float ROW_PAD = Utils.scale(6);
    private static final float NUM_W = Utils.scale(18);
    private static final float THUMB_W = Utils.scale(30);
    private static final float THUMB_H = THUMB_W * 88f / 63f;
    private static final float ARROW = Utils.scale(26);
    private static final float BTN_H = Utils.scale(30);
    private static final float CHECK = Utils.scale(14);

    private static final FSkinFont TITLE_FONT = FSkinFont.get(16);
    private static final FSkinFont HINT_FONT = FSkinFont.get(12);
    private static final FSkinFont NUM_FONT = FSkinFont.get(16);
    private static final FSkinFont NAME_FONT = FSkinFont.get(13);
    private static final FSkinFont SUMMARY_FONT = FSkinFont.get(11);
    private static final FSkinFont BUTTON_FONT = FSkinFont.get(13);

    private final String title;
    private final String hint;
    private final List<Entry> entries = new ArrayList<>();
    private final List<Entry> offeredOrder;
    private final Consumer<List<T>> callback;
    private final boolean showRemember;
    private boolean remember = true; //same default as the old dialog's checkbox
    private int selected = 0;
    private boolean finished;

    private final RowPane pane;
    private final FButton btnAuto, btnConfirm;
    private final RememberBox chkRemember;
    private final TextRenderer textRenderer = new TextRenderer(true); //summaries: card symbols and reminder text like the old list
    private final TextRenderer plainRenderer = new TextRenderer();    //title, hint, names

    private float px, py, pw, ph, titleH, hintH;

    private final class Entry {
        final T item;
        final CardView card;
        final String name;
        final String summary;

        Entry(T item0) {
            item = item0;
            CardView cv = null;
            if (item0 instanceof CardView) {
                cv = (CardView) item0;
            } else if (item0 instanceof IHasCardView) {
                try {
                    cv = ((IHasCardView) item0).getCardView();
                } catch (RuntimeException ignored) { }
            }
            card = cv;
            String cardName = cv == null ? null : cardName(cv);
            String text;
            if (item0 instanceof CardView) {
                text = typeLine(cv);
            } else {
                text = cleanText(String.valueOf(item0), cardName);
            }
            if (cardName == null || cardName.isEmpty()) {
                name = text;
                summary = "";
            } else {
                name = cardName;
                summary = text;
            }
        }
    }

    public LampOrderDialog(String title0, String hint0, List<T> items, boolean showRemember0, Consumer<List<T>> callback0) {
        title = title0 == null ? "" : title0;
        hint = hint0 == null ? "" : hint0;
        callback = callback0;
        showRemember = showRemember0;
        for (T item : items) {
            entries.add(new Entry(item));
        }
        offeredOrder = new ArrayList<>(entries);

        pane = add(new RowPane());
        btnAuto = add(new FButton(Forge.getLocalizer().getMessage("lblAuto"), e -> finish(offeredOrder)));
        btnConfirm = add(new FButton(Forge.getLocalizer().getMessageorUseDefault("lblConfirm", "Confirm"), e -> finish(entries)));
        btnAuto.setLampStyle(FButton.LampStyle.NORMAL);
        btnConfirm.setLampStyle(FButton.LampStyle.PRIMARY);
        btnAuto.setFont(BUTTON_FONT);
        btnConfirm.setFont(BUTTON_FONT);
        chkRemember = add(new RememberBox(Forge.getLocalizer().getMessage("lblAlwaysUseThisOrder")));
        chkRemember.setVisible(showRemember);
    }

    public boolean isRememberDecisionSelected() {
        return showRemember && remember;
    }

    private void finish(List<Entry> order) {
        if (finished) { return; }
        finished = true;
        List<T> result = new ArrayList<>(order.size());
        for (Entry e : order) {
            result.add(e.item);
        }
        hide();
        callback.accept(result);
    }

    private void select(int index) {
        if (index < 0 || index >= entries.size()) { return; }
        selected = index;
        pane.scrollIntoView(pane.rows.get(index), ROW_GAP);
    }

    private void move(int index, int delta) {
        int target = index + delta;
        if (index < 0 || target < 0 || index >= entries.size() || target >= entries.size()) { return; }
        Collections.swap(entries, index, target);
        selected = target; //the selection follows the moved item
        pane.revalidate();
        pane.scrollIntoView(pane.rows.get(target), ROW_GAP);
    }

    // ---- text helpers -------------------------------------------------------------------------------------------

    private static String cardName(CardView cv) {
        try {
            String n = cv.getName();
            if (n == null || n.isEmpty()) { return null; }
            return CardTranslation.getTranslatedName(n);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String typeLine(CardView cv) {
        try {
            return String.valueOf(cv.getCurrentState().getType());
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** Display text for an item: trailing "[Label: value]" tags removed, and a leading "Card name - " dropped. */
    static String cleanText(String raw, String cardName) {
        if (raw == null) { return ""; }
        String t = raw.trim();
        Matcher m = TRAILING_TAG.matcher(t);
        while (m.find()) {
            t = t.substring(0, m.start()).trim();
            m = TRAILING_TAG.matcher(t);
        }
        if (cardName != null && !cardName.isEmpty() && t.startsWith(cardName)) {
            String rest = t.substring(cardName.length());
            for (String sep : new String[] {" - ", ": ", " -- "}) {
                if (rest.startsWith(sep) && rest.length() > sep.length()) {
                    t = rest.substring(sep.length()).trim();
                    break;
                }
            }
        }
        return t;
    }

    // ---- layout and drawing -------------------------------------------------------------------------------------

    @Override
    protected void doLayout(float width, float height) {
        final float maxW = width - 2 * MARGIN;
        pw = Math.min(maxW, Math.max(width * 0.52f, Utils.scale(340)));
        final float innerW = pw - 2 * PAD;

        titleH = Math.max(TITLE_FONT.getLineHeight(), plainRenderer.getWrappedBounds(title, TITLE_FONT, innerW).height);
        hintH = hint.isEmpty() ? 0 : plainRenderer.getWrappedBounds(hint, HINT_FONT, innerW).height;
        final float headerH = titleH + (hintH > 0 ? Utils.scale(2) + hintH : 0);

        final float autoW = Math.max(btnAuto.getAutoSizeBounds().width, Utils.scale(64));
        final float confirmW = Math.max(btnConfirm.getAutoSizeBounds().width, Utils.scale(96));
        final float buttonsW = autoW + GAP + confirmW;
        final float checkW = showRemember ? chkRemember.getPreferredWidth() : 0;
        final boolean checkOwnLine = showRemember && checkW + 2 * GAP + buttonsW > innerW;
        final float footerH = BTN_H + (checkOwnLine ? BTN_H + GAP : 0);

        final float fixedH = PAD + headerH + GAP + GAP + footerH + PAD;
        final float rowsH = pane.getPreferredHeight(innerW);
        final float maxListH = Math.max(height - 2 * MARGIN - fixedH, Math.min(rowsH, ARROW + 2 * ROW_PAD));
        final float listH = Math.min(rowsH, maxListH);

        ph = fixedH + listH;
        px = (width - pw) / 2;
        py = Math.max(MARGIN, (height - ph) / 2);
        if (py + ph > height - MARGIN) { //only on absurdly small windows: keep the buttons on screen
            py = Math.max(0, height - MARGIN - ph);
        }

        float y = py + PAD + headerH + GAP;
        pane.setBounds(px + PAD, y, innerW, listH);

        final float by = py + ph - PAD - BTN_H;
        btnConfirm.setBounds(px + pw - PAD - confirmW, by, confirmW, BTN_H);
        btnAuto.setBounds(btnConfirm.getLeft() - GAP - autoW, by, autoW, BTN_H);
        if (showRemember) {
            if (checkOwnLine) {
                chkRemember.setBounds(px + PAD, by - GAP - BTN_H, innerW, BTN_H);
            } else {
                chkRemember.setBounds(px + PAD, by, innerW - buttonsW - GAP, BTN_H);
            }
        }
        if (selected >= 0 && selected < pane.rows.size()) {
            pane.scrollIntoView(pane.rows.get(selected), ROW_GAP);
        }
    }

    @Override
    protected void drawBackground(Graphics g) {
        super.drawBackground(g);
        g.fillRect(Lamplight.C_SCRIM, 0, 0, getWidth(), getHeight());
        Lamplight.drawDialogPanel(g, px, py, pw, ph);
        final float innerW = pw - 2 * PAD;
        float y = py + PAD;
        plainRenderer.drawText(g, title, TITLE_FONT, Lamplight.C_GOLD, px + PAD, y, innerW, titleH, y, titleH, true, Align.left, true);
        y += titleH + Utils.scale(2);
        if (hintH > 0) {
            plainRenderer.drawText(g, hint, HINT_FONT, Lamplight.C_INK_DIM, px + PAD, y, innerW, hintH, y, hintH, true, Align.left, false);
        }
    }

    @Override
    public boolean keyDown(int keyCode) {
        switch (keyCode) {
        case Keys.ENTER:
        case Keys.SPACE:
        case Keys.ESCAPE: //the current order is always valid, so these confirm it (the old dialog fell back to Auto)
            btnConfirm.trigger();
            return true;
        case Keys.BACK:
            return true; //suppress Back button
        case Keys.UP:
            if (isShiftDown()) { move(selected, -1); } else { select(selected - 1); }
            return true;
        case Keys.DOWN:
            if (isShiftDown()) { move(selected, 1); } else { select(selected + 1); }
            return true;
        }
        return super.keyDown(keyCode);
    }

    private static boolean isShiftDown() {
        return Gdx.input != null && (Gdx.input.isKeyPressed(Keys.SHIFT_LEFT) || Gdx.input.isKeyPressed(Keys.SHIFT_RIGHT));
    }

    // ---- rows -----------------------------------------------------------------------------------------------------

    private final class RowPane extends FScrollPane {
        private final List<Row> rows = new ArrayList<>();

        private RowPane() {
            for (int i = 0; i < entries.size(); i++) {
                rows.add(add(new Row(i)));
            }
        }

        private float getPreferredHeight(float width) {
            float h = 0;
            for (Entry e : entries) {
                h += rowHeight(e, width) + ROW_GAP;
            }
            return Math.max(0, h - ROW_GAP);
        }

        private float textWidth(Entry e, float width) {
            float w = width - 2 * ROW_PAD - NUM_W - GAP - (2 * ARROW + GAP / 2) - GAP;
            if (e.card != null) {
                w -= THUMB_W + GAP;
            }
            return Math.max(Utils.scale(40), w);
        }

        private float nameHeight(Entry e, float textW) {
            return plainRenderer.getWrappedBounds(e.name, NAME_FONT, textW).height;
        }

        private float summaryHeight(Entry e, float textW) {
            return e.summary.isEmpty() ? 0 : textRenderer.getWrappedBounds(e.summary, SUMMARY_FONT, textW).height;
        }

        private float rowHeight(Entry e, float width) {
            float textW = textWidth(e, width);
            float textH = nameHeight(e, textW);
            float sh = summaryHeight(e, textW);
            if (sh > 0) {
                textH += Utils.scale(2) + sh;
            }
            return Math.max(e.card != null ? THUMB_H : ARROW, textH) + 2 * ROW_PAD;
        }

        @Override
        protected ScrollBounds layoutAndGetScrollBounds(float visibleWidth, float visibleHeight) {
            float y = 0;
            for (int i = 0; i < rows.size(); i++) {
                float h = rowHeight(entries.get(i), visibleWidth);
                rows.get(i).setBounds(0, y, visibleWidth, h);
                y += h + ROW_GAP;
            }
            return new ScrollBounds(visibleWidth, Math.max(0, y - ROW_GAP));
        }
    }

    private final class Row extends FContainer {
        private final int index;
        private final FButton btnUp, btnDown;

        private Row(int index0) {
            index = index0;
            btnUp = add(new ArrowButton(true, e -> move(index, -1)));
            btnDown = add(new ArrowButton(false, e -> move(index, 1)));
        }

        private Entry entry() {
            return entries.get(index);
        }

        @Override
        protected void doLayout(float width, float height) {
            float x = width - ROW_PAD - ARROW;
            float y = (height - ARROW) / 2;
            btnDown.setBounds(x, y, ARROW, ARROW);
            btnUp.setBounds(x - GAP / 2 - ARROW, y, ARROW, ARROW);
            btnUp.setEnabled(index > 0);
            btnDown.setEnabled(index < entries.size() - 1);
        }

        private boolean overThumb(float x) {
            return entry().card != null && x >= ROW_PAD + NUM_W + GAP && x <= ROW_PAD + NUM_W + GAP + THUMB_W;
        }

        @Override
        public boolean tap(float x, float y, int count) {
            if (overThumb(x)) {
                CardZoom.show(entry().card);
            }
            select(index);
            return true;
        }

        @Override
        public boolean longPress(float x, float y) {
            if (entry().card != null) {
                CardZoom.show(entry().card);
            }
            return true;
        }

        @Override
        protected void drawBackground(Graphics g) {
            final Entry e = entry();
            final float w = getWidth(), h = getHeight();
            g.fillRect(Lamplight.C_WELL, 0, 0, w, h);
            if (index == selected) {
                g.drawRect(Utils.scale(1.5f), Lamplight.C_GOLD, 0, 0, w, h);
            } else {
                g.drawRect(Utils.scale(1), Lamplight.C_BRASS_DIM, 0, 0, w, h);
            }

            float x = ROW_PAD;
            g.drawText(String.valueOf(index + 1), NUM_FONT, Lamplight.C_GOLD, x, 0, NUM_W, h, false, Align.center, true);
            x += NUM_W + GAP;

            if (e.card != null) {
                try {
                    CardRenderer.drawCard(g, e.card, x, (h - THUMB_H) / 2, THUMB_W, THUMB_H, CardStackPosition.Top, false, true, false);
                } catch (RuntimeException ignored) { //a card that cannot be drawn just has no thumbnail
                }
                x += THUMB_W + GAP;
            }

            final float textW = pane.textWidth(e, w);
            final float nameH = pane.nameHeight(e, textW);
            final float sumH = pane.summaryHeight(e, textW);
            final float blockH = nameH + (sumH > 0 ? Utils.scale(2) + sumH : 0);
            float y = Math.max(ROW_PAD, (h - blockH) / 2);
            plainRenderer.drawText(g, e.name, NAME_FONT, Lamplight.C_INK, x, y, textW, nameH, y, nameH, true, Align.left, false);
            if (sumH > 0) {
                y += nameH + Utils.scale(2);
                textRenderer.drawText(g, e.summary, SUMMARY_FONT, Lamplight.C_INK_DIM, x, y, textW, sumH, y, sumH, true, Align.left, false);
            }
        }
    }

    /** Small Lamplight button with an up or down triangle. */
    private static final class ArrowButton extends FButton {
        private final boolean up;

        private ArrowButton(boolean up0, FEvent.FEventHandler command) {
            super("", command);
            up = up0;
            setLampStyle(LampStyle.NORMAL);
        }

        @Override
        public void draw(Graphics g) {
            super.draw(g);
            final float w = getWidth(), h = getHeight();
            final float cx = w / 2, cy = h / 2, s = Math.min(w, h) * 0.22f;
            final Color c = isEnabled() ? Lamplight.C_INK : Lamplight.C_INK_DIM;
            if (up) {
                g.fillTriangle(c, cx - s, cy + s * 0.6f, cx + s, cy + s * 0.6f, cx, cy - s * 0.7f);
            } else {
                g.fillTriangle(c, cx - s, cy - s * 0.6f, cx + s, cy - s * 0.6f, cx, cy + s * 0.7f);
            }
        }
    }

    /** "Always use this order" box: a brass square, gold-filled when on, with the label beside it. */
    private final class RememberBox extends FDisplayObject {
        private final String text;

        private RememberBox(String text0) {
            text = text0;
        }

        private float getPreferredWidth() {
            return CHECK + GAP + HINT_FONT.getBounds(text).width + Utils.scale(2);
        }

        @Override
        public boolean tap(float x, float y, int count) {
            remember = !remember;
            return true;
        }

        @Override
        public void draw(Graphics g) {
            final float h = getHeight();
            final float by = (h - CHECK) / 2;
            if (remember) {
                g.fillRect(Lamplight.C_GOLD, 0, by, CHECK, CHECK);
                final float in = Utils.scale(3);
                g.drawRect(Utils.scale(2), Lamplight.C_PANEL2, in / 2, by + in / 2, CHECK - in, CHECK - in);
            }
            g.drawRect(Utils.scale(1.5f), Lamplight.C_BRASS, 0, by, CHECK, CHECK);
            g.drawText(text, HINT_FONT, Lamplight.C_INK, CHECK + GAP, 0, getWidth() - CHECK - GAP, h, false, Align.left, true);
        }
    }
}
