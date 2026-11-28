package forge.itemmanager.filters;

import java.util.ArrayList;
import java.util.List;

import com.badlogic.gdx.utils.Align;

import forge.Graphics;
import forge.assets.FImage;
import forge.item.InventoryItem;
import forge.itemmanager.ItemManager;
import forge.toolbox.FEvent;
import forge.toolbox.FEvent.FEventHandler;
import forge.toolbox.FEvent.FEventType;
import forge.toolbox.FLabel;
import forge.toolbox.Lamplight;


public abstract class ToggleButtonsFilter<T extends InventoryItem> extends ItemFilter<T> {
    /** Width of a Lamplight toggle (pip or small type chip) relative to the row height. */
    private static final float LAMPLIGHT_BUTTON_WIDTH = 0.74f;

    protected boolean lockFiltering;
    private final List<FLabel> buttons = new ArrayList<>();

    protected ToggleButtonsFilter(ItemManager<? super T> itemManager0) {
        super(itemManager0);
    }

    protected ToggleButton addToggleButton(Widget widget, FImage icon) {
        final ToggleButton button = new ToggleButton(icon);

        this.buttons.add(button);
        widget.add(button);
        return button;
    }

    private boolean isLamplight() {
        return itemManager.isLamplightLayout();
    }

    @Override
    public float getPreferredWidth(float maxWidth, float height) {
        if (isLamplight()) {
            return Math.round(height * LAMPLIGHT_BUTTON_WIDTH) * buttons.size();
        }
        float actualPreferredWidth = (height - FLabel.BORDER_THICKNESS) * buttons.size() + FLabel.BORDER_THICKNESS;
        if(actualPreferredWidth * 0.8 > maxWidth)
            //Layout is trying to crush us down too much; tell it we won't fit.
            return actualPreferredWidth;
        return Math.min(actualPreferredWidth, maxWidth);
    }

    @Override
    protected void doWidgetLayout(float width, float height) {
        if (isLamplight()) {
            float buttonWidth = width / Math.max(1, buttons.size());
            float x = 0;
            for (FLabel btn : buttons) {
                btn.setBounds(x, 0, buttonWidth, height);
                x += buttonWidth;
            }
            return;
        }
        float buttonWidth = (width + FLabel.BORDER_THICKNESS * (buttons.size() - 1)) / buttons.size();
        float buttonHeight = height;

        float x = 0;
        for (FLabel btn : buttons) {
            btn.setBounds(x, 0, buttonWidth, buttonHeight);
            x += buttonWidth - FLabel.BORDER_THICKNESS;
        }
    }

    @Override
    public final boolean isEmpty() {
        for (FLabel button : buttons) { //consider filter empty if any button isn't selected
            if (!button.isSelected()) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void reset() {
        for (FLabel button : buttons) {
            button.setSelected(true);
        }
    }

    public class ToggleButton extends FLabel {
        private FEventHandler longPressHandler;
        /** Mana letter (W U B R G C M) drawn as a flat pip in the Lamplight look, or 0 to draw the icon. */
        private char pipLetter;

        private ToggleButton(FImage icon) {
            super(new FLabel.Builder()
                .icon(icon).iconScaleFactor(1f)
                .align(Align.center)
                .selectable(true).selected(true));
            setCommand(() -> {
                if (lockFiltering) { return; }
                applyChange();
            });
        }

        public void setLongPressHandler(FEventHandler longPressHandler0) {
            longPressHandler = longPressHandler0;
        }

        public void setPipLetter(char pipLetter0) {
            pipLetter = pipLetter0;
        }

        @Override
        public void draw(Graphics g) {
            if (!isLamplight()) {
                super.draw(g);
                return;
            }
            float w = getWidth();
            float h = getHeight();
            boolean on = isSelected();
            boolean hover = isHovered();
            if (pipLetter != 0) {
                float r = Math.min(w, h) * 0.4f;
                Lamplight.drawPip(g, pipLetter, w / 2, h / 2, r, on, hover);
                return;
            }
            //type toggle: a small square chip with the type glyph, dimmed when off
            float size = Math.min(w, h) * 0.84f;
            float x = (w - size) / 2;
            float y = (h - size) / 2;
            if (on) {
                g.fillRect(Lamplight.C_PANEL_HI, x, y, size, size);
            }
            Lamplight.border(g, on || hover ? (hover ? Lamplight.C_BRASS : Lamplight.C_BRASS_DIM) : Lamplight.C_PANEL_HI, x, y, size, size);
            FImage icon = getIcon();
            if (icon != null) {
                float iconSize = size * 0.68f;
                float oldAlpha = g.getfloatAlphaComposite();
                if (!on) {
                    g.setAlphaComposite(oldAlpha * 0.3f);
                }
                g.drawImage(icon, x + (size - iconSize) / 2, y + (size - iconSize) / 2, iconSize, iconSize);
                if (!on) {
                    g.setAlphaComposite(oldAlpha);
                }
            }
        }

        @Override
        public boolean longPress(float x, float y) {
            if (longPressHandler != null) {
                longPressHandler.handleEvent(new FEvent(this, FEventType.LONG_PRESS));
                return true;
            }
            return false;
        }

        @Override
        public boolean tap(float x, float y, int count) {
            if (count == 2 && longPressHandler != null) {
                setSelected(true);
                longPressHandler.handleEvent(new FEvent(this, FEventType.LONG_PRESS));
                return true;
            }
            return super.tap(x, y, count);
        }
    }
}
