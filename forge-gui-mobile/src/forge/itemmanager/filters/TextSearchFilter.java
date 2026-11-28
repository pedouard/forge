package forge.itemmanager.filters;

import com.badlogic.gdx.utils.Align;

import forge.Forge;
import forge.Graphics;
import forge.assets.FSkinColor;
import forge.assets.FSkinFont;
import forge.item.InventoryItem;
import forge.itemmanager.ItemManager;
import forge.itemmanager.SFilterUtil;
import forge.toolbox.FDisplayObject;
import forge.toolbox.FTextField;
import forge.toolbox.Lamplight;

import java.util.function.Predicate;


public class TextSearchFilter<T extends InventoryItem> extends ItemFilter<T> {
    private static final FSkinFont FONT = FSkinFont.get(12);
    private static final FSkinColor LAMPLIGHT_RATIO_COLOR = FSkinColor.getStandardColor(Lamplight.C_INK_DIM);
    protected SearchField txtSearch;

    public TextSearchFilter(ItemManager<? super T> itemManager0) {
        super(itemManager0);
    }

    @Override
    public ItemFilter<T> createCopy() {
        TextSearchFilter<T> copy = new TextSearchFilter<>(itemManager);
        copy.getWidget(); //initialize widget
        copy.txtSearch.setText(this.txtSearch.getText());
        return copy;
    }

    @Override
    public boolean isEmpty() {
        return txtSearch.isEmpty();
    }

    @Override
    public void reset() {
        txtSearch.setText("");
    }

    @Override
    public FDisplayObject getMainComponent() {
        return txtSearch;
    }

    @Override
    protected void buildWidget(Widget widget) {
        txtSearch = new SearchField();
        widget.add(txtSearch);

        txtSearch.setChangedHandler(e -> applyChange());
    }

    @Override
    protected void doWidgetLayout(float width, float height) {
        txtSearch.setSize(width, height);
    }

    @Override
    protected Predicate<T> buildPredicate() {
        String text = txtSearch.getText();
        if (text.trim().isEmpty()) {
            return x -> true;
        }
        return SFilterUtil.buildItemTextFilter(text);
    }

    public void setRatio(String ratio0) {
        txtSearch.ratio = ratio0;
    }

    /** Whether the filters hide some items; the Lamplight field only shows the ratio then. */
    public void setFiltered(boolean filtered0) {
        txtSearch.filtered = filtered0;
    }

    public String getCaption() {
        return txtSearch.getGhostText().substring((Forge.getLocalizer().getMessage("lblSearch") + " ").length());
    }
    public void setCaption(String caption0) {
        txtSearch.setGhostText(Forge.getLocalizer().getMessage("lblSearch") + " " + caption0);
    }

    protected class SearchField extends FTextField {
        private String ratio = "(0 / 0)";
        private boolean filtered;

        private SearchField() {
            setFont(FONT);
            setGhostText(Forge.getLocalizer().getMessage("lblSearch"));
            setHeight(getDefaultHeight(DEFAULT_FONT)); //set height based on default filter font
            setLiveChangeEvents(true); //filter the list as characters are typed (local-only, no network)
        }

        /** Lamplight: a short hint, and the "(shown / total)" ratio only while something is filtered out. */
        private boolean showRatio() {
            return !isLamplightStyle() || filtered;
        }

        @Override
        protected String getDisplayGhostText() {
            if (isLamplightStyle())
                return Forge.getLocalizer().getMessage("lblSearch") + "...";
            return super.getDisplayGhostText();
        }

        @Override
        protected float getRightPadding() {
            if (!showRatio())
                return PADDING;
            return renderedFont.getBounds(ratio).width + 2 * PADDING;
        }

        @Override
        public void draw(Graphics g) {
            super.draw(g);
            if (showRatio())
                g.drawText(ratio, renderedFont, isLamplightStyle() ? LAMPLIGHT_RATIO_COLOR : getGhostTextColor(), 0, 0, getWidth() - PADDING, getHeight(), false, Align.right, true);
        }
    }
}
