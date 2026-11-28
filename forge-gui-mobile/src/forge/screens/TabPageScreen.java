package forge.screens;

import com.badlogic.gdx.utils.Align;

import forge.Forge;
import forge.Graphics;
import forge.assets.FImage;
import forge.assets.FSkinColor;
import forge.assets.FSkinColor.Colors;
import forge.assets.FSkinFont;
import forge.localinstance.properties.ForgePreferences.FPref;
import forge.menu.FPopupMenu;
import forge.model.FModel;
import forge.toolbox.FContainer;
import forge.toolbox.FDisplayObject;
import forge.toolbox.FEvent.FEventHandler;
import forge.toolbox.FLabel;
import forge.toolbox.FScrollPane;
import forge.toolbox.Lamplight;
import forge.util.Utils;

import java.util.ArrayList;
import java.util.List;

public class TabPageScreen<T extends TabPageScreen<T>> extends FScreen {
    public static boolean COMPACT_TABS = FModel.getPreferences().getPrefBoolean(FPref.UI_COMPACT_TABS);

    protected final TabHeader<T> tabHeader;
    protected final List<TabPage<T>> tabPages;
    private TabPage<T> selectedPage;

    @SuppressWarnings("unchecked")
    public TabPageScreen(TabPage<T>... tabPages0) {
        this(tabPages0, true);
    }
    public TabPageScreen(FEventHandler backButton,TabPage<T>... tabPages0) {
        this(tabPages0, backButton);
    }

    public TabPageScreen(TabPage<T>[] tabPages0, boolean showBackButton) {
        this(new TabHeader<>(tabPages0, showBackButton));
    }
    public TabPageScreen(TabPage<T>[] tabPages0, FEventHandler backButton) {
        this(new TabHeader<>(tabPages0, backButton));
    }
    public TabPageScreen(TabHeader<T> tabHeader0) {
        super(tabHeader0);
        tabHeader = tabHeader0;
        tabPages = tabHeader.tabPages;
        initialize();
    }

    public TabPageScreen(String headerCaption, FPopupMenu menu, TabPage<T>[] tabPages0) {
        super(headerCaption, menu);
        tabHeader = add(new TabHeader<>(tabPages0, false));
        tabHeader.showBottomBorder = false;
        tabPages = tabHeader.tabPages;
        initialize();
    }

    public TabPageScreen(String headerCaption, FPopupMenu menu, TabPage<T>[] tabPages0, boolean alwaysRenderHorizontal) {
        super(headerCaption, menu);
        tabHeader = add(new TabHeader<>(tabPages0, false));
        tabHeader.showBottomBorder = false;
        tabHeader.alwaysRenderHorizontal = alwaysRenderHorizontal;
        tabPages = tabHeader.tabPages;
        initialize();
    }

    @SuppressWarnings("unchecked")
    private void initialize() {
        int index = 0;
        for (TabPage<T> tabPage : tabPages) {
            tabPage.index = index++;
            tabPage.parentScreen = (T)this;
            add(tabPage);
            tabPage.setVisible(false);
            tabPage.onAdd();
        }
        setSelectedPage(tabPages.get(0));
    }

    @SuppressWarnings("unchecked")
    public void addTabPage(TabPage<T> tabPage) {
        tabHeader.addTab(tabPage);
        tabPage.index = tabPages.size();
        tabPage.parentScreen = (T) this;
        add(tabPage);
        tabPage.setVisible(false);
        tabPage.onAdd();
        this.revalidate();
    }

    public TabPage<T> getSelectedPage() {
        return selectedPage;
    }
    public void setSelectedPage(TabPage<T> tabPage0) {
        if (selectedPage == tabPage0) { return; }

        if (selectedPage != null) {
            selectedPage.setVisible(false);
            selectedPage.onDeactivate();
        }
        selectedPage = tabPage0;
        if (selectedPage != null) {
            selectedPage.setVisible(true);
            if (canActivateTabPage()) {
                scrollSelectedTabIntoView();
                selectedPage.onActivate();
            }
        }
    }

    protected boolean canActivateTabPage() {
        return Forge.getCurrentScreen() == this;
    }

    /**
     * Whether the landscape tab column uses the Lamplight look: walnut panel, compact text tabs with their counts,
     * a gold edge on the selected tab and a gold Done button. Off by default; the Adventure deck editor opts in.
     */
    protected boolean useLamplightTabs() {
        return false;
    }

    protected boolean showCompactTabs() {
        return COMPACT_TABS || getHeader() != tabHeader; //always show compact tabs if not in primary header
    }

    @Override
    public void onActivate() {
        if (selectedPage != null) {
            scrollSelectedTabIntoView(); //ensure selected tab in view when screen activated
            selectedPage.onActivate();
        }
    }

    private void scrollSelectedTabIntoView() {
        if (tabHeader.isScrollable) { //scroll tab into view if needed, leaving half of the previous/next tab visible if possible
            tabHeader.scroller.scrollIntoView(selectedPage.tab, selectedPage.tab.getWidth() / 2);
        }
    }

    @Override
    protected void doLayout(float startY, float width, float height) {
        if (getHeader() != tabHeader) { //show tabs at bottom if not in main header
            float tabHeight = tabHeader.getPreferredHeight();
            tabHeader.setBounds(0, height - tabHeight, width, tabHeight);
            height -= tabHeight;
        }
        height -= startY;
        for (TabPage<T> tabPage : tabPages) {
            tabPage.setBounds(0, startY, width, height);
        }
    }

    protected static class TabHeader<T extends TabPageScreen<T>> extends Header {
        private static final float HEIGHT = Math.round(Utils.AVG_FINGER_HEIGHT * 1.4f);
        private static final float COMPACT_HEIGHT = Math.round(Utils.AVG_FINGER_HEIGHT * 0.8f);
        private static final float BACK_BUTTON_WIDTH = Math.round(HEIGHT / 2);
        private static final FSkinColor SEPARATOR_COLOR = getBackColor().stepColor(-40);
        private static final float LAMP_TAB_HEIGHT = Math.round(Utils.AVG_FINGER_HEIGHT * 0.62f);
        private static final float LAMP_DONE_HEIGHT = Math.round(Utils.AVG_FINGER_HEIGHT * 0.68f);
        private static final float LAMP_GAP = Utils.scale(3);
        private static final FSkinFont LAMP_DONE_FONT = FSkinFont.get(14);
        private static final FSkinFont LAMP_KEY_FONT = FSkinFont.get(9);

        private final List<TabPage<T>> tabPages = new ArrayList<>();
        public final FLabel btnBack;
        private boolean isScrollable;
        private FDisplayObject finalVisibleTab;
        private boolean showBottomBorder = true;
        private boolean alwaysRenderHorizontal = false;

        private final FScrollPane scroller = add(new FScrollPane() {
            @Override
            protected ScrollBounds layoutAndGetScrollBounds(float visibleWidth, float visibleHeight) {
                int tabCount = 0;
                for (FDisplayObject child : getChildren()) {
                    if (child.isVisible()) {
                        tabCount++;
                        finalVisibleTab = child;
                    }
                }

                if (isLamplight()) {
                    //compact text tabs with a small gap between them
                    float y = 0;
                    for (FDisplayObject child : getChildren()) {
                        if (child.isVisible()) {
                            child.setBounds(0, y, visibleWidth, LAMP_TAB_HEIGHT);
                            y += LAMP_TAB_HEIGHT + LAMP_GAP;
                        }
                    }
                    return new ScrollBounds(visibleWidth, Math.max(0, y - LAMP_GAP));
                }
                if (Forge.isLandscapeMode() && !alwaysRenderHorizontal) {
                    //render vertically in Landscape mode
                    float y = 0;
                    for (FDisplayObject child : getChildren()) {
                        if (child.isVisible()) {
                            child.setBounds(0, y, visibleWidth, HEIGHT);
                            y += HEIGHT;
                        }
                    }
                    return new ScrollBounds(visibleWidth, y);
                }

                float x = 0;
                float tabWidth;
                isScrollable = (tabCount > 3); //support up to 3 tabs without scrolling
                if (isScrollable) {
                    tabWidth = visibleWidth / 2.5f; //support half of the third tab to make scrolling more obvious
                }
                else {
                    tabWidth = visibleWidth / tabCount;
                }
                for (FDisplayObject child : getChildren()) {
                    if (child.isVisible()) {
                        child.setBounds(x, 0, tabWidth, visibleHeight);
                        x += tabWidth;
                    }
                }
                return new ScrollBounds(isScrollable ? x : visibleWidth, visibleHeight);
            }
        });

        public TabHeader(TabPage<T>[] tabPages, boolean showBackButton) {
            if (showBackButton) {
                btnBack = add(new FLabel.Builder().icon(new BackIcon(BACK_BUTTON_WIDTH, BACK_BUTTON_WIDTH)).pressedColor(getBtnPressedColor()).align(Align.center).command(e -> Forge.back()).build());
            }
            else {
                btnBack = null;
            }

            for (TabPage<T> tabPage : tabPages) {
                this.tabPages.add(tabPage);
                this.scroller.add(tabPage.tab);
            }
        }
        public TabHeader(TabPage<T>[] tabPages, FEventHandler backButton) {
            if(backButton==null) {
                btnBack = add(new FLabel.Builder().icon(new BackIcon(BACK_BUTTON_WIDTH, BACK_BUTTON_WIDTH)).pressedColor(getBtnPressedColor()).align(Align.center).command(e -> Forge.back()).build());
            }
            else
            {
                btnBack = add(new FLabel.Builder().icon(new BackIcon(BACK_BUTTON_WIDTH, BACK_BUTTON_WIDTH)).pressedColor(getBtnPressedColor()).align(Align.center).command(backButton).build());
            }

            for (TabPage<T> tabPage : tabPages) {
                this.tabPages.add(tabPage);
                this.scroller.add(tabPage.tab);
            }
        }

        public void addTab(TabPage<T> tabPage) {
            this.tabPages.add(tabPage);
            this.scroller.add(tabPage.tab);
            this.scroller.revalidate();
        }

        protected boolean showBackButtonInLandscapeMode() {
            return btnBack != null;
        }

        @Override
        public float getPreferredHeight() {
            return tabPages.get(0).parentScreen.showCompactTabs() ? COMPACT_HEIGHT : HEIGHT;
        }

        /** Lamplight tab column: only for screens that opt in, in landscape. */
        private boolean isLamplight() {
            if (alwaysRenderHorizontal || !Forge.isLandscapeMode() || tabPages.isEmpty()) {
                return false;
            }
            TabPageScreen<T> screen = tabPages.get(0).parentScreen;
            return screen != null && screen.useLamplightTabs();
        }

        @Override
        public void drawBackground(Graphics g) {
            if (isLamplight()) {
                float pad = LAMP_GAP;
                Lamplight.drawPanel(g, pad, pad, getWidth() - 2 * pad, getHeight() - 2 * pad);
                if (btnBack != null && btnBack.isVisible()) { //the Done button face, under its label
                    Lamplight.drawPrimaryButton(g, btnBack.getLeft(), btnBack.getTop(), btnBack.getWidth(), btnBack.getHeight(), btnBack.isPressed(), btnBack.isHovered());
                }
                return;
            }
            g.fillRect(Forge.isMobileAdventureMode ? FSkinColor.get(Colors.ADV_CLR_THEME).alphaColor(0.7f) : getBackColor(), 0, 0, getWidth(), getHeight());
        }

        @Override
        public void drawOverlay(Graphics g) {
            if (isLamplight()) {
                if (btnBack != null && btnBack.isVisible()) {
                    //"Done" and an ESC hint (ESC closes the editor too), centred together on the gold face
                    String done = Forge.getLocalizer().getMessage("lblDone");
                    float keyHeight = btnBack.getHeight() * 0.42f;
                    float keyWidth = Lamplight.keyHintWidth("ESC", LAMP_KEY_FONT, keyHeight);
                    float textWidth = LAMP_DONE_FONT.getBounds(done).width;
                    float gap = keyHeight * 0.5f;
                    boolean showKey = textWidth + gap + keyWidth < btnBack.getWidth() - 2 * Lamplight.inset();
                    float groupWidth = textWidth + (showKey ? gap + keyWidth : 0);
                    float x = btnBack.getLeft() + (btnBack.getWidth() - groupWidth) / 2;
                    float dy = btnBack.isPressed() ? Utils.scale(1) : 0;
                    g.drawText(done, LAMP_DONE_FONT, Lamplight.C_GOLD_INK, x, btnBack.getTop() + dy, textWidth + 1, btnBack.getHeight(), false, Align.left, true);
                    if (showKey) {
                        Lamplight.drawKeyHint(g, "ESC", LAMP_KEY_FONT, x + textWidth + gap, btnBack.getTop() + dy + (btnBack.getHeight() - keyHeight) / 2, keyHeight);
                    }
                }
                return;
            }
            if (Forge.isLandscapeMode()) {
                //in landscape mode, draw left border for header
                g.drawLine(LINE_THICKNESS, getLineColor(), 0, 0, 0, getHeight());
                if (showBackButtonInLandscapeMode()) { //draw top border for back button
                    float y = btnBack.getTop() - LINE_THICKNESS / 2;
                    g.drawLine(LINE_THICKNESS, SEPARATOR_COLOR, 0, y, getWidth(), y);
                }
                return;
            }

            //draw right border for back button
            if (btnBack != null) {
                float x = btnBack.getWidth() - LINE_THICKNESS / 2;
                g.drawLine(LINE_THICKNESS, SEPARATOR_COLOR, x, 0, x, getHeight());
            }

            //draw bottom border for header
            if (showBottomBorder) {
                float y = getHeight() - LINE_THICKNESS / 2;
                g.drawLine(LINE_THICKNESS, getLineColor(), 0, y, getWidth(), y);
            }
        }

        @Override
        protected void doLayout(float width, float height) {
            if (isLamplight()) {
                //inside the panel: tabs from the top, the gold Done button at the bottom
                float edge = LAMP_GAP + Lamplight.inset();
                float innerWidth = width - 2 * edge;
                float bottom = height - edge;
                if (btnBack != null) {
                    btnBack.setIcon(null); //face, label and ESC hint are drawn by this header
                    btnBack.setText("");
                    btnBack.setBounds(edge, bottom - LAMP_DONE_HEIGHT, innerWidth, LAMP_DONE_HEIGHT);
                    bottom -= LAMP_DONE_HEIGHT + LAMP_GAP * 2;
                }
                scroller.setBounds(edge, edge, innerWidth, Math.max(0, bottom - edge));
                return;
            }
            float x = 0;
            if (btnBack != null) {
                if (Forge.isLandscapeMode()) { //show back button at bottom for landscape mode
                    if (showBackButtonInLandscapeMode()) {
                        float backButtonHeight = HEIGHT * 0.7f;
                        btnBack.setBounds(0, height - backButtonHeight, width, backButtonHeight);
                        height -= backButtonHeight;
                    }
                }
                else {
                    btnBack.setIconScaleAuto(tabPages.get(0).parentScreen.showCompactTabs());
                    btnBack.setSize(BACK_BUTTON_WIDTH, height);
                    x += BACK_BUTTON_WIDTH;
                }
            }
            scroller.setBounds(x, 0, width - x, height);
        }

        @Override
        public float doLandscapeLayout(float screenWidth, float screenHeight) {
            float width = HEIGHT * (isLamplight() ? 1.7f : 1.25f); //Lamplight tabs carry text and a count
            setBounds(screenWidth - width, 0, width, screenHeight);
            return width;
        }
    }

    public static abstract class TabPage<T extends TabPageScreen<T>> extends FContainer {
        private static FSkinColor getSelTabColor() {
            if (Forge.isMobileAdventureMode)
                return FSkinColor.get(Colors.ADV_CLR_ACTIVE);
            return FSkinColor.get(Colors.CLR_ACTIVE);
        }
        private static FSkinColor getTabForeColor() {
            if (Forge.isMobileAdventureMode)
                return FSkinColor.get(Colors.ADV_CLR_TEXT);
            return FSkinColor.get(Colors.CLR_TEXT);
        }
        private static final FSkinFont TAB_FONT = FSkinFont.get(12);
        private static final FSkinFont LAMP_TAB_FONT = FSkinFont.get(13);
        private static final FSkinFont LAMP_COUNT_FONT = FSkinFont.get(11);

        protected T parentScreen;
        protected String caption;
        protected FImage icon;
        private int index;
        private final Tab tab;

        protected TabPage(String caption0, FImage icon0) {
            caption = caption0;
            icon = icon0;
            tab = new Tab();
        }

        public void showTab() {
            tab.setVisible(true);
        }
        public void hideTab() {
            tab.setVisible(false);
        }
        public boolean isTabVisible() {
            return tab.isVisible();
        }

        public String getCaption() {
            return caption;
        }

        public FImage getIcon() {
            return icon;
        }

        /**
         * Called when this tab is added to its TabPageScreen.
         * Can perform initialization using parentScreen here.
         */
        protected void onAdd() {}

        /**
         * Called when this tab is switched to, or its parent screen becomes visible.
         */
        protected void onActivate() {}

        /**
         * Called when a different tab is selected and this one becomes inactive.
         */
        protected void onDeactivate() {}

        @Override
        public boolean fling(float velocityX, float velocityY) {
            //switch to next/previous tab page when flung left or right
            if (Math.abs(velocityX) > Math.abs(velocityY)) {
                if (velocityX < 0) {
                    if (index < parentScreen.tabPages.size() - 1) {
                        parentScreen.setSelectedPage(parentScreen.tabPages.get(index + 1));
                    }
                }
                else if (index > 0) {
                    parentScreen.setSelectedPage(parentScreen.tabPages.get(index - 1));
                }
                return true;
            }
            return false;
        }

        protected class Tab extends FDisplayObject {
            @Override
            public boolean tap(float x, float y, int count) {
                parentScreen.setSelectedPage(TabPage.this);
                return true;
            }

            public void setVisible(boolean b0) {
                if (isVisible() == b0) { return; }
                super.setVisible(b0);
                parentScreen.getHeader().revalidate(); //revalidate header to account for tab visiblility change

                if (!b0 && parentScreen.getSelectedPage() == TabPage.this) {
                    //select next page if this page is hidden
                    for (int i = index + 1; i < parentScreen.tabPages.size(); i++) {
                        if (parentScreen.tabPages.get(i).tab.isVisible()) {
                            parentScreen.setSelectedPage(parentScreen.tabPages.get(i));
                            return;
                        }
                    }
                    //select previous page if selecting next page is not possible
                    for (int i = index - 1; i >= 0; i--) {
                        if (parentScreen.tabPages.get(i).tab.isVisible()) {
                            parentScreen.setSelectedPage(parentScreen.tabPages.get(i));
                            return;
                        }
                    }
                    parentScreen.setSelectedPage(null);
                }
            }

            /** Lamplight tab: a walnut button with the caption left and its count right; the selected one gets a gold edge. */
            private void drawLamplight(Graphics g) {
                float w = getWidth();
                float h = getHeight();
                boolean selected = parentScreen.getSelectedPage() == TabPage.this;
                Lamplight.drawButton(g, 0, 0, w, h, false, isHovered());
                if (selected) {
                    g.fillRect(Lamplight.C_GOLD, 0, 0, Math.max(2f, Utils.scale(2)), h);
                }
                String name = caption;
                String count = null;
                int open = caption.lastIndexOf(" (");
                if (open > 0 && caption.endsWith(")")) { //"Main (61)" -> "Main", "61"
                    name = caption.substring(0, open);
                    count = caption.substring(open + 2, caption.length() - 1);
                }
                float padding = h * 0.3f;
                float countWidth = count == null ? 0 : LAMP_COUNT_FONT.getBounds(count).width + padding;
                float nameWidth = w - 2 * padding - countWidth;
                FSkinFont font = LAMP_TAB_FONT;
                while (font.getBounds(name).width > nameWidth && font.canShrink()) {
                    font = font.shrink();
                }
                g.drawText(name, font, selected ? Lamplight.C_GOLD : Lamplight.C_INK, padding, 0, nameWidth, h, false, Align.left, true);
                if (count != null) {
                    g.drawText(count, LAMP_COUNT_FONT, Lamplight.C_INK_DIM, w - padding - countWidth, 0, countWidth, h, false, Align.right, true);
                }
            }

            @Override
            public void draw(Graphics g) {
                if (parentScreen.tabHeader.isLamplight()) {
                    drawLamplight(g);
                    return;
                }
                boolean isLandscapeMode = Forge.isLandscapeMode();

                float w = getWidth();
                float h = getHeight();
                float padding = h * 0.1f;
                if (parentScreen.getSelectedPage() == TabPage.this) {
                    g.fillRect(getSelTabColor(), Header.LINE_THICKNESS / 2, 0, w - Header.LINE_THICKNESS, h);
                }
                w -= 2 * padding;

                //draw caption and icon
                if (parentScreen.showCompactTabs() && !isLandscapeMode) {
                    h -= 2 * padding;
                    if (icon == null) {
                        g.drawText(caption, TAB_FONT, getTabForeColor(), padding, padding, w, h, false, Align.center, true);
                    }
                    else {
                        //center combination of icon and text
                        float iconWidth = h * icon.getWidth() / icon.getHeight();
                        float iconOffset = iconWidth + padding;

                        float x = padding;
                        float y = padding;
                        float dx;
                        FSkinFont font = TAB_FONT;
                        while (true) {
                            dx = (w - iconOffset - font.getMultiLineBounds(caption).width) / 2;
                            if (dx > 0) {
                                x += dx;
                                break;
                            }
                            if (!font.canShrink()) {
                                break;
                            }
                            font = font.shrink();
                        }

                        g.drawImage(icon, x, y, iconWidth, h);

                        x += iconOffset;
                        w -= iconOffset;
                        g.startClip(x, y, w, h);
                        g.drawText(caption, font, getTabForeColor(), x, y, w, h, false, Align.left, true);
                        g.endClip();
                    }
                } else {
                    float y = h - padding - TAB_FONT.getCapHeight();
                    g.drawText(caption, TAB_FONT, getTabForeColor(), padding, y - padding, w, h - y + padding, false, Align.center, true);

                    if (icon != null) {
                        float iconHeight = y - 2 * padding;
                        float iconWidth = iconHeight * icon.getWidth() / icon.getHeight();
                        if (iconWidth > w) {
                            iconHeight *= w / iconWidth;
                            iconWidth = w;
                        }
                        float mod = isHovered() ? iconWidth/8f : 0;
                        g.drawImage(icon, (padding + (w - iconWidth) / 2)-mod/2, ((y - iconHeight) / 2)-mod/2, iconWidth+mod, iconHeight+mod);
                    }
                }

                //draw right/bottom border if needed
                if (parentScreen.tabHeader.finalVisibleTab != this || isLandscapeMode) {
                    if (isLandscapeMode) {
                        float y = getHeight() - Header.LINE_THICKNESS / 2;
                        g.drawLine(Header.LINE_THICKNESS, TabHeader.SEPARATOR_COLOR, 0, y, getWidth(), y);
                    }
                    else {
                        float x = getWidth() - Header.LINE_THICKNESS / 2;
                        g.drawLine(Header.LINE_THICKNESS, TabHeader.SEPARATOR_COLOR, x, 0, x, getHeight());
                    }
                }
            }
        }
    }
}
