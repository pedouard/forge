package forge.itemmanager.filters;

import forge.Forge;
import forge.adventure.util.FormatLegality;
import forge.assets.FSkinFont;
import forge.game.CatalogFormats;
import forge.game.GameFormat;
import forge.item.PaperCard;
import forge.itemmanager.ItemManager;
import forge.toolbox.FComboBox;
import forge.toolbox.FDisplayObject;

import java.util.function.Predicate;

/**
 * custom: keeps the cards legal in one of the Adventure event formats (Pauper, Pioneer, Modern, Legacy, Vintage).
 * Legality comes from the card catalog's bitsets (docs/custom/catalog.md), so it's the same answer as the event's
 * deck check and costs one bit test per card.
 */
public class EventFormatFilter extends ItemFilter<PaperCard> implements ChipFilter {
    private static final String ALL = "All";
    private final FComboBox<String> cbxFormats = new FComboBox<>(Forge.getLocalizer().getMessage("lblFormat") + ": ");
    private GameFormat format;
    private boolean preventHandling;

    public EventFormatFilter(ItemManager<? super PaperCard> itemManager0) {
        super(itemManager0);
        cbxFormats.setFont(FSkinFont.get(12));
        cbxFormats.addItem(ALL);
        for (String name : FormatLegality.EVENT_FORMATS)
            if (FormatLegality.format(name) != null)
                cbxFormats.addItem(name);
        cbxFormats.setSelectedIndex(0);
        cbxFormats.setChangedHandler(e -> {
            if (preventHandling)
                return;
            String name = cbxFormats.getSelectedItem();
            format = name == null || ALL.equals(name) ? null : FormatLegality.format(name);
            applyChange();
            itemManager.revalidate(); //the chip's width follows its text
        });
    }

    @Override
    public ItemFilter<PaperCard> createCopy() {
        EventFormatFilter copy = new EventFormatFilter(itemManager);
        copy.format = format;
        return copy;
    }

    @Override
    public boolean isEmpty() {
        return format == null;
    }

    @Override
    public void reset() {
        preventHandling = true;
        cbxFormats.setSelectedIndex(0);
        preventHandling = false;
        format = null;
    }

    @Override
    public float getChipWidth() {
        return cbxFormats.getChipWidth();
    }

    @Override
    public void setLamplightStyle(boolean lamplight) {
        cbxFormats.setLamplightStyle(lamplight);
        cbxFormats.setFont(lamplight ? forge.toolbox.Lamplight.chipFont() : FSkinFont.get(12));
    }

    @Override
    public float getPreferredWidth(float maxWidth, float height) {
        return Math.min(maxWidth, cbxFormats.getAutoSizeWidth() + height);
    }

    @Override
    public FDisplayObject getMainComponent() {
        return cbxFormats;
    }

    @Override
    protected void buildWidget(Widget widget) {
        widget.add(cbxFormats);
    }

    @Override
    protected void doWidgetLayout(float width, float height) {
        cbxFormats.setSize(width, height);
    }

    @Override
    protected Predicate<PaperCard> buildPredicate() {
        if (format == null)
            return card -> true;
        return CatalogFormats.predicate(format);
    }
}
