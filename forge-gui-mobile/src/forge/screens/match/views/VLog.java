package forge.screens.match.views;

import java.util.Set;
import java.util.function.Supplier;

import com.badlogic.gdx.utils.Align;

import forge.Graphics;
import forge.game.GameLog;
import forge.game.GameLogEntryType;
import forge.game.GameLogVerbosity;
import forge.localinstance.properties.ForgePreferences.FPref;
import forge.menu.FDropDown;
import forge.menu.FMenuTab;
import forge.model.FModel;
import forge.screens.match.fx.Fx;
import forge.toolbox.FDisplayObject;
import forge.util.Utils;

//custom: the log reads as short lines grouped by turn (LogDigest, drawn by LogRow) instead of the raw entry text
public class VLog extends FDropDown {
    /** Routine lines (phases, mana, resolutions, unblocked attackers...) are hidden until the footer shows them. */
    private static boolean showDetails;

    protected final Supplier<GameLog> logSupplier;
    private final boolean showAllEntries;

    protected FDisplayObject owner;

    public VLog(Supplier<GameLog> logSupplier) {
        this(logSupplier, false);
    }

    /** {@code showAllEntries} bypasses the match-log verbosity preference — the draft
     *  log holds only DRAFT entries, which the default verbosity would filter out. */
    public VLog(Supplier<GameLog> logSupplier, boolean showAllEntries) {
        this.logSupplier = logSupplier;
        this.showAllEntries = showAllEntries;
    }

    @Override
    protected boolean autoHide() {
        return true;
    }

    @Override
    public void setMenuTab(FMenuTab menuTab) {
        super.setMenuTab(menuTab);
        this.owner = menuTab;
    }

    public void setDropdownOwner(FDisplayObject owner) {
        this.owner = owner;
    }

    @Override
    protected FDisplayObject getDropDownOwner() {
        return owner;
    }

    @Override
    protected void drawBackground(Graphics g) {
        g.fillRect(LogRow.BACK, 0, 0, getWidth(), getHeight());
    }

    /** Re-lay out the open dropdown so newly added entries appear without reopening it. */
    public void refresh() {
        if (isVisible()) {
            updateSizeAndPosition();
        }
    }

    /** The entry types the log verbosity preference shows (Settings: game log verbosity), or null for all. */
    public static Set<GameLogEntryType> shownTypes() {
        GameLogVerbosity verbosity = GameLogVerbosity.fromString(FModel.getPreferences().getPref(FPref.DEV_LOG_ENTRY_TYPE));
        if (verbosity == GameLogVerbosity.CUSTOM) {
            return FModel.getPreferences().getCustomLogTypes();
        }
        return verbosity.getIncludedTypes();
    }

    @Override
    protected ScrollBounds updateAndGetPaneSize(float maxWidth, float maxVisibleHeight) {
        clear();

        GameLog log = logSupplier.get();
        LogDigest.Digest digest = LogDigest.build(log.getAllEntries(), showAllEntries ? null : shownTypes(), showDetails || showAllEntries);

        //from the tab towards the screen edge, but no wider than a comfortable reading line
        float width = Math.min(maxWidth - getDropDownOwner().screenPos.x, Math.max(maxWidth * 0.42f, 9 * Utils.AVG_FINGER_WIDTH));
        width = Math.max(width, Math.min(maxWidth, 4 * Utils.AVG_FINGER_WIDTH));

        float y = 0;
        if (digest.lines.isEmpty()) {
            LogDigest.Line empty = new LogDigest.Line(false, LogDigest.Icon.NONE, null, null, null);
            empty.spans.add(new LogDigest.Span("Nothing has happened yet.", LogDigest.Tone.DIM, null));
            y = addRow(new LogRow(empty, false), width, y);
        } else {
            int index = 0; //zebra stripes restart under each turn header
            for (LogDigest.Line line : digest.lines) { //oldest first: the dropdown opens scrolled to the newest line
                index = line.header ? 0 : index + 1;
                y = addRow(new LogRow(line, index % 2 == 0), width, y);
            }
        }
        if (!showAllEntries && (digest.hidden > 0 || showDetails)) {
            Footer footer = add(new Footer(digest.hidden));
            float h = footer.getPreferredHeight();
            footer.setBounds(0, y, width, h);
            y += h;
        }
        return new ScrollBounds(width, y);
    }

    private float addRow(LogRow row, float width, float y) {
        add(row);
        float h = row.getPreferredHeight(width);
        row.setBounds(0, y, width, h);
        return y + h;
    }

    @Override
    protected void setScrollPositionsAfterLayout(float scrollLeft0, float scrollTop0) {
        super.setScrollPositionsAfterLayout(0, getMaxScrollTop()); //always scroll to bottom after layout
    }

    /** The last row: how many routine lines are hidden, and a toggle to show them. */
    private class Footer extends FDisplayObject {
        private final int hidden;

        Footer(int hidden0) {
            hidden = hidden0;
        }

        float getPreferredHeight() {
            return Math.round(LogRow.FONT.getLineHeight() + 2 * Utils.scale(4));
        }

        @Override
        public void draw(Graphics g) {
            float w = getWidth();
            float h = getHeight();
            g.fillRect(LogRow.BACK, 0, 0, w, h);
            g.fillRect(Fx.GOLD, 0, 0, w, Math.max(1, Utils.scale(0.5f)));
            String info = showDetails ? "Routine lines shown" : hidden + (hidden == 1 ? " routine line hidden" : " routine lines hidden");
            String action = showDetails ? "Key events only" : "Show all";
            g.drawText(info, LogRow.FONT, LogRow.DIM, LogRow.PAD_X * 2, 0, w, h, false, Align.left, true);
            g.drawText(action, LogRow.FONT, Fx.GOLD, 0, 0, w - LogRow.PAD_X * 2, h, false, Align.right, true);
        }

        @Override
        public boolean tap(float x, float y, int count) {
            showDetails = !showDetails;
            refresh();
            return true;
        }
    }
}
