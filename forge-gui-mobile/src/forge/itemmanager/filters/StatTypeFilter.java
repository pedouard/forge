package forge.itemmanager.filters;

import java.util.HashMap;
import java.util.Map;

import forge.assets.FSkin;
import forge.item.InventoryItem;
import forge.item.ItemPredicate;
import forge.itemmanager.ItemManager;
import forge.itemmanager.SFilterUtil;
import forge.itemmanager.SItemManagerUtil;
import forge.itemmanager.SItemManagerUtil.StatTypes;
import forge.toolbox.FLabel;

public abstract class StatTypeFilter<T extends InventoryItem> extends ToggleButtonsFilter<T> {
    protected final Map<SItemManagerUtil.StatTypes, FLabel> buttonMap;

    public StatTypeFilter(ItemManager<? super T> itemManager0) {
        super(itemManager0);
        buttonMap = new HashMap<>();
    }

    protected void addToggleButton(Widget widget, final StatTypes st) {
        final ToggleButton button = addToggleButton(widget, FSkin.getImages().get(st.skinProp));
        buttonMap.put(st, button);
        button.setPipLetter(pipLetter(st));

        //hook so long-pressing a button toggles itself on and toggles off all other buttons
        button.setLongPressHandler(e -> {
            lockFiltering = true;
            SFilterUtil.showOnlyStat(st, button, buttonMap);
            lockFiltering = false;
            applyChange();
        });
    }

    /** The mana letter of a colour toggle, drawn as a flat pip in the Lamplight look; 0 for other toggles. */
    private static char pipLetter(StatTypes st) {
        switch (st) {
            case WHITE: case DECK_WHITE: return 'W';
            case BLUE: case DECK_BLUE: return 'U';
            case BLACK: case DECK_BLACK: return 'B';
            case RED: case DECK_RED: return 'R';
            case GREEN: case DECK_GREEN: return 'G';
            case COLORLESS: case DECK_COLORLESS: return 'C';
            case MULTICOLOR: case DECK_MULTICOLOR: return 'M';
            default: return 0;
        }
    }

    @Override
    protected <U extends InventoryItem> boolean showUnsupportedItem(U item) {
        FLabel btnPackOrDeck = buttonMap.get(StatTypes.PACK_OR_DECK); //support special pack/deck case
        if (btnPackOrDeck != null && btnPackOrDeck.isSelected()) {
            return ItemPredicate.IS_PACK_OR_DECK.test(item);
        }
        return false;
    }
}
