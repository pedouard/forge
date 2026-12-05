package forge.adventure.scene;

import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.Align;
import forge.Forge;
import forge.Graphics;
import forge.adventure.data.AdventureEventData;
import forge.adventure.data.ItemData;
import forge.adventure.player.AdventurePlayer;
import forge.adventure.util.AdventureEventController;
import forge.adventure.util.CanonicalPrintings;
import forge.adventure.util.CardUtil;
import forge.adventure.util.Config;
import forge.adventure.util.Current;
import forge.adventure.util.EloRatings;
import forge.assets.FImage;
import forge.assets.FSkinColor;
import forge.assets.FSkinFont;
import forge.assets.FSkinImage;
import forge.card.CardEdition;
import forge.card.CardRenderer;
import forge.card.CardZoom;
import forge.card.ColorSet;
import forge.card.MagicColor;
import forge.deck.*;
import forge.game.GameType;
import forge.gamemodes.limited.BoosterDraft;
import forge.gui.FThreads;
import forge.gui.card.CardPreferences;
import forge.item.InventoryItem;
import forge.item.PaperCard;
import forge.itemmanager.*;
import forge.itemmanager.filters.CardColorFilter;
import forge.itemmanager.filters.CardTypeFilter;
import forge.itemmanager.filters.ItemFilter;
import forge.menu.FDropDownMenu;
import forge.menu.FMenuItem;
import forge.menu.FPopupMenu;
import forge.model.FModel;
import forge.toolbox.*;
import forge.util.ItemPool;
import forge.util.Localizer;
import forge.util.Utils;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public class AdventureDeckEditor extends FDeckEditor {
    @Override
    public void drawBackground(Graphics g) {
        if (backDrop != null)
            g.drawPix(backDrop, 0, 0, Forge.getScreenWidth(), Forge.getScreenHeight());
        if (isLamplight()) //dim the scene behind the walnut panels, as in the mockup
            g.fillRect(Lamplight.C_SHADE, 0, 0, getWidth(), getHeight());
    }

    /** The Lamplight look (walnut panels, compact controls): Adventure in landscape. */
    static boolean isLamplight() {
        return Lamplight.on() && Forge.isLandscapeMode();
    }

    /** Page background: the old half-transparent theme fill, or nothing in the Lamplight look where panels draw it. */
    private static void fillPageBackground(Graphics g, float width, float height) {
        if (!isLamplight())
            g.fillRect(FSkinColor.get(FSkinColor.Colors.ADV_CLR_THEME).alphaColor(0.5f), 0, 0, width, height);
    }

    @Override
    protected boolean useLamplightTabs() {
        return isLamplight();
    }

    protected static class AdventureEditorConfig extends DeckEditorConfig {
        @Override
        public GameType getGameType() {
            return GameType.Adventure;
        }

        @Override
        public DeckFormat getDeckFormat() {
            return AdventurePlayer.current().isCommanderMode() ? DeckFormat.Commander : DeckFormat.Adventure;
        }

        @Override
        protected IDeckController getController() {
            return ADVENTURE_DECK_CONTROLLER;
        }

        @Override
        public boolean usePlayerInventory() {
            return true;
        }

        @Override
        protected DeckEditorPage[] getInitialPages() {
            if (AdventurePlayer.current().isCommanderMode())
                return new DeckEditorPage[]{
                        new CollectionCatalogPage(),
                        new AdventureDeckSectionPage(DeckSection.Commander, ItemManagerConfig.ADVENTURE_EDITOR_POOL),
                        new AdventureDeckSectionPage(DeckSection.Main, ItemManagerConfig.ADVENTURE_EDITOR_POOL),
                        new AdventureDeckSectionPage(DeckSection.Sideboard, ItemManagerConfig.ADVENTURE_SIDEBOARD),
                        new CollectionAutoSellPage()
                };
            else {
                return new DeckEditorPage[]{
                        new CollectionCatalogPage(),
                        new AdventureDeckSectionPage(DeckSection.Main, ItemManagerConfig.ADVENTURE_EDITOR_POOL),
                        new AdventureDeckSectionPage(DeckSection.Sideboard, ItemManagerConfig.ADVENTURE_SIDEBOARD),
                        new CollectionAutoSellPage()
                };
            }
        }

        @Override
        public ItemPool<PaperCard> getCardPool() {
            ItemPool<PaperCard> pool = new ItemPool<>(PaperCard.class);
            pool.addAll(Current.player().getCards());
            return pool;
        }

        @Override
        public List<CardEdition> getBasicLandSets(Deck currentDeck) {
            List<CardEdition> unlockedEditions = new ArrayList<>();

            // Loop through Landscapes and add them to unlockedEditions
            Map<String, CardEdition> editionsByName = new HashMap<>();
            for (CardEdition e : FModel.getMagicDb().getEditions()) {
                editionsByName.put(e.getName().toLowerCase(), e);
                editionsByName.put(e.getName().replace(":", "").toLowerCase(), e); //TODO: Proper item migration support. This is just there to fix one typo'd item name
                editionsByName.put(e.getName().replace("'", "").toLowerCase(), e);
            }
            // Older names of renamed items, still present in saved games
            editionsByName.put("thrones of eldraine", FModel.getMagicDb().getEditions().get("ELD"));
            editionsByName.put("magic 2021", FModel.getMagicDb().getEditions().get("M21"));
            editionsByName.put("sixth edition", FModel.getMagicDb().getEditions().get("6ED"));

            String sketchbookPrefix = "landscape sketchbook - ";
            for (ItemData itemData : AdventurePlayer.current().getItems()) {
                if (itemData == null)
                    continue;
                String itemName = itemData.name;
                if (!itemName.toLowerCase().startsWith(sketchbookPrefix)) {
                    continue;
                }

                // Extract the set name after the prefix
                String setName = itemName.substring(sketchbookPrefix.length()).trim();
                CardEdition edition = editionsByName.get(setName.toLowerCase());

                // Add the edition if found and it has basic lands
                if (edition != null && edition.hasBasicLands()) {
                    unlockedEditions.add(edition);
                }
            }

            // Add the default edition unless it's already unlocked above
            String defaultArtSetCode = Config.instance().getConfigData().defaultBasicLandSet;
            CardEdition defaultArtEdition = FModel.getMagicDb().getEditions().get(defaultArtSetCode);
            if (!unlockedEditions.contains(defaultArtEdition)) {
                unlockedEditions.add(defaultArtEdition);
            }

            return unlockedEditions;
        }
    }

    @Override
    public boolean isCommanderEditor() {
        if (isLimitedEditor())
            return false;
        return super.isCommanderEditor();
    }

    protected static class ShopConfig extends AdventureEditorConfig {
        @Override
        protected DeckEditorPage[] getInitialPages() {
            return new DeckEditorPage[]{
                    new StoreCatalogPage(),
                    new CollectionAutoSellPage()
            };
        }
        
        @Override
        public boolean hasCommander() {
            return false; // No commanders in the shop, even if player is in commander mode.
        }
    }

    protected static class DeckPreviewConfig extends AdventureEditorConfig {
        private final Deck deckToPreview;

        public DeckPreviewConfig(Deck deckToPreview) {
            this.deckToPreview = deckToPreview;
        }

        @Override
        public boolean usePlayerInventory() {
            return false;
        }

        @Override
        public boolean isLimited() {
            return true;
        }

        @Override
        public ItemPool<PaperCard> getCardPool() {
            return deckToPreview.getAllCardsInASinglePool(true, true);
        }

        @Override
        public boolean allowsCardReplacement() {
            return false;
        }

        @Override
        protected DeckEditorPage[] getInitialPages() {
            return new DeckEditorPage[]{new ContentPreviewPage(deckToPreview)};
        }
    }

    protected static class AdventureEventEditorConfig extends DeckEditorConfig {
        protected AdventureEventData event;
        private final AdventureEventDeckController controller;

        public AdventureEventEditorConfig(AdventureEventData event) {
            this.event = event;
            this.controller = new AdventureEventDeckController(event);
        }

        @Override
        public GameType getGameType() {
            return GameType.AdventureEvent;
        }

        @Override
        public DeckFormat getDeckFormat() {
            return event.format.getDeckFormat();
        }

        @Override
        public boolean isLimited() {
            return true;
        }

        @Override
        public boolean isDraft() {
            return event.getDraft() != null;
        }

        @Override
        protected IDeckController getController() {
            return this.controller;
        }

        @Override
        public List<CardEdition> getBasicLandSets(Deck currentDeck) {
            if (event.cardBlock != null) {
                if (event.cardBlock.getLandSet() != null)
                    return List.of(event.cardBlock.getLandSet());
                List<CardEdition> eventSets = new ArrayList<>(event.cardBlock.getSets());
                eventSets.removeIf(Predicate.not(CardEdition::hasBasicLands));
                if (!eventSets.isEmpty())
                    return eventSets;
            }
            return List.of(DeckProxy.getDefaultLandSet(event.registeredDeck));
        }

        @Override
        protected DeckEditorPage[] getInitialPages() {
            if (event.format == AdventureEventController.EventFormat.Draft) {
                switch (event.eventStatus) {
                    case Available:
                        return null;
                    case Started:
                    case Completed:
                    case Abandoned:
                    case Ready:
                        return new DeckEditorPage[]{
                                new AdventureDeckSectionPage(DeckSection.Main, ItemManagerConfig.DRAFT_POOL),
                                new AdventureDeckSectionPage(DeckSection.Sideboard, ItemManagerConfig.DRAFT_POOL)
                        };
                    case Entered:
                        if (event.getDraft() != null)
                            return new DeckEditorPage[]{
                                    new AdventureDraftPackPage(new AdventureCardManager()),
                                    new AdventureDeckSectionPage(DeckSection.Main, ItemManagerConfig.DRAFT_POOL),
                                    new AdventureDeckSectionPage(DeckSection.Sideboard, ItemManagerConfig.DRAFT_POOL)
                            };
                    default:
                        return new DeckEditorPage[]{
                                new AdventureDeckSectionPage(DeckSection.Main, ItemManagerConfig.ADVENTURE_EDITOR_POOL),
                                new AdventureDeckSectionPage(DeckSection.Sideboard, ItemManagerConfig.ADVENTURE_SIDEBOARD)
                        };

                }
            } else if (event.format == AdventureEventController.EventFormat.Jumpstart || event.format == AdventureEventController.EventFormat.Sealed) {
                return new DeckEditorPage[]{
                        new AdventureDeckSectionPage(DeckSection.Main, ItemManagerConfig.SEALED_POOL),
                        new AdventureDeckSectionPage(DeckSection.Sideboard, ItemManagerConfig.SEALED_POOL)};
            }
            return new DeckEditorPage[]{};
        }
    }

    private static class ContentPreviewPage extends CatalogPage {
        Deck contents;

        protected ContentPreviewPage(Deck cardsToShow) {
            super(new AdventureCardManager(), ItemManagerConfig.ADVENTURE_STORE_POOL, Forge.getLocalizer().getMessage("lblInventory"), CATALOG_ICON);
            contents = cardsToShow;
            cardManager.setBtnAdvancedSearchOptions(false);
        }

        @Override
        protected void buildMenu(final FDropDownMenu menu, final PaperCard card) {
            //No menus to show here, this page is only to be used for previewing the known contents of a sealed pack
        }

        @Override
        public ItemPool<PaperCard> getCardPool() {
            return contents.getAllCardsInASinglePool(true, true);
        }

        @Override
        public void refresh() {
            if (contents != null) cardManager.setPool(contents.getAllCardsInASinglePool(true, true));
        }

        @Override
        protected void onCardActivated(PaperCard card) {
            CardZoom.show(card);
        }

        @Override
        public void drawBackground(Graphics g) {
            fillPageBackground(g, getWidth(), getHeight());
        }
    }


    private static class StoreCatalogPage extends CatalogPage {
        protected StoreCatalogPage() {
            super(new AdventureCardManager(), ItemManagerConfig.ADVENTURE_STORE_POOL, Forge.getLocalizer().getMessage("lblInventory"), CATALOG_ICON);
            cardManager.setBtnAdvancedSearchOptions(true);
            scheduleRefresh();
        }

        @Override
        protected void initialize() {
            super.initialize();
            Current.player().onGoldChange(() -> ((AdventureDeckEditor) parentScreen).deckHeader.updateGold());
            cardManager.setPool(Current.player().getSellableCards());
            cardManager.setShowPriceInfo(true);
        }

        @Override
        protected void buildMenu(final FDropDownMenu menu, final PaperCard card) {
            Localizer localizer = Forge.getLocalizer();
            String label = localizer.getMessage("lblSellFor") + " " + Current.player().cardSellPrice(card);
            int sellable = cardManager.getItemCount(card);
            if (sellable <= 0)
                return;
            String prompt = card + " - " + label + " " + localizer.getMessage("lblHowMany");

            FMenuItem sellItem = new FMenuItem(label, SIDEBOARD_ICON, new MoveQuantityPrompt(prompt, sellable, result -> {
                int sold = Current.player().sellCard(card, result);
                removeCard(card, sold);
            }));
            if (cardIsFavorite(card))
                sellItem.setTextColor(255, 0, 0);
            menu.addItem(sellItem);
        }

        @Override
        public void buildDeckMenu(FPopupMenu menu) {
            super.buildDeckMenu(menu);
            FMenuItem sellCurrentFilters = new FMenuItem(Forge.getLocalizer().getMessage("lblSellCurrentFilters"), FSkinImage.QUEST_COINSTACK, e1 -> sellAllByFilter());
            sellCurrentFilters.setTextColor(255, 0, 0);
            menu.addItem(sellCurrentFilters);
        }

        @Override
        protected void onCardActivated(PaperCard card) {
            CardZoom.show(card); //This should probably be replaced with call to longPress, where to get x,y params?
        }

        @Override
        public void refresh() {
            cardManager.setPool(getCardPool());
        }

        @Override
        public ItemPool<PaperCard> getCardPool() {
            ItemPool<PaperCard> pool = Current.player().getSellableCards();
            pool.removeAll(Current.player().autoSellCards);
            return pool;
        }

        public void sellAllByFilter() {
            int value = 0;

            CardPool toSell = new CardPool();

            for (Map.Entry<PaperCard, Integer> entry : cardManager.getFilteredItems()) {
                if (cardIsFavorite(entry.getKey()))
                    continue;
                toSell.add(entry.getKey(), entry.getValue());
                value += Current.player().cardSellPrice(entry.getKey()) * entry.getValue();
            }

            if (toSell.isEmpty())
                return;

            FOptionPane.showConfirmDialog(Forge.getLocalizer().getMessage("lblSellAllConfirm", toSell.countAll(), value), Forge.getLocalizer().getMessage("lblSellCurrentFilters"), Forge.getLocalizer().getMessage("lblSell"), Forge.getLocalizer().getMessage("lblCancel"), false, result -> {
                if (result) {
                    Current.player().doBulkSell(toSell);
                    refresh();
                }
            });
        }

        @Override
        public void setCardFavorited(PaperCard card, boolean isFavorite) {
            AdventurePlayer player = Current.player();
            if (isFavorite)
                player.favoriteCards.add(card);
            else
                player.favoriteCards.remove(card);
        }

        @Override
        protected boolean cardIsFavorite(PaperCard card) {
            return Current.player().favoriteCards.contains(card);
        }

        @Override
        protected boolean allowFavoriteCards() {
            return true;
        }

        @Override
        public void drawBackground(Graphics g) {
            fillPageBackground(g, getWidth(), getHeight());
        }
    }

    private static class CollectionCatalogPage extends CatalogPage {
        protected CollectionCatalogPage() {
            super(new AdventureCardManager(), ItemManagerConfig.ADVENTURE_EDITOR_POOL, Forge.getLocalizer().getMessage("lblInventory"), CATALOG_ICON);
        }

        @Override
        protected void initialize() {
            super.initialize();
            cardManager.setBtnAdvancedSearchOptions(true);
            scheduleRefresh();
        }

        @Override
        public ItemPool<PaperCard> getCardPool() {
            ItemPool<PaperCard> pool = super.getCardPool();
            pool.removeAll(Current.player().autoSellCards);
            return pool;
        }

        @Override
        protected void setCommander(PaperCard card) {
            if (parentScreen instanceof AdventureDeckEditor editor && editor.refusesCommander(card))
                return;
            super.setCommander(card);
        }

        @Override
        protected void buildMenu(final FDropDownMenu menu, final PaperCard card) {
            super.buildMenu(menu, card);

            if (!(parentScreen instanceof AdventureDeckEditor adventureEditor) || adventureEditor.getAutoSellPage() == null)
                return;

            Localizer localizer = Forge.getLocalizer();
            String lblHowMany = localizer.getMessage("lblHowMany");

            CollectionAutoSellPage autoSellPage = adventureEditor.getAutoSellPage();
            int amountInCollection = Current.player().getCards().count(card); //Number we have, including ones in auto-sell and ones used in decks
            int copiesUsedInDecks = Current.player().getCopiesUsedInDecks(card); //Number currently in use by this or any other deck.
            int safeToSellCount = amountInCollection - copiesUsedInDecks; //Number we can sell without losing cards from a deck.
            int autoSellCount = Current.player().autoSellCards.count(card); //Number currently in auto-sell.
            int canMoveToAutoSell = safeToSellCount - autoSellCount; //Number that can be moved to auto-sell from here.

            if (card.getRules().isUnsupported()) {
                menu.clearItems();
                FMenuItem removeItem = new FMenuItem(localizer.getMessage("lblRemoveUnsupportedCard"), FSkinImage.HDDELETE, e ->
                        removeCard(card, safeToSellCount));
                menu.addItem(removeItem);
                return;
            }

            adventureEditor.addPreferredPrintingItem(menu, card);

            if (copiesUsedInDecks > 0) {
                String text = localizer.getMessage("lblCopiesInUse", copiesUsedInDecks);
                FMenuItem usedHint = new FMenuItem(text, FSkinImage.HDLIBRARY, n -> {
                });
                usedHint.setEnabled(false);
                menu.addItem(usedHint);
            }

            if (card.hasNoSellValue()) {
                String prompt = String.format("%s - %s %s", card, localizer.getMessage("lblRemove"), lblHowMany);
                FMenuItem removeItem = new FMenuItem(localizer.getMessage("lblRemove"), FSkinImage.HDDELETE, new MoveQuantityPrompt(prompt, safeToSellCount, amount -> {
                    int sold = Current.player().sellCard(card, amount);
                    removeCard(card, sold);
                }));
                menu.addItem(removeItem);
                return;
            }

            if (canMoveToAutoSell > 0) {
                String action = localizer.getMessage("lblToAutoSell", autoSellCount, safeToSellCount);
                String prompt = String.format("%s - %s %s", card, action, lblHowMany);
                //Auto-sell page adds to and removes from the player's auto-sell pool.
                //The auto-sell pool is part of the overall pool so there's no need to edit anything on our end either.
                FMenuItem moveToAutosell = new FMenuItem(action, Forge.hdbuttons ? FSkinImage.HDMINUS : FSkinImage.MINUS,
                        new MoveQuantityPrompt(prompt, canMoveToAutoSell, amount -> moveCard(card, autoSellPage, amount)));
                menu.addItem(moveToAutosell);
            }

            if (autoSellCount > 0) {
                String action = localizer.getMessage("lblFromAutoSell", autoSellCount, safeToSellCount);
                String prompt = String.format("%s - %s %s", card, action, lblHowMany);
                FMenuItem moveToCatalog = new FMenuItem(action, Forge.hdbuttons ? FSkinImage.HDPLUS : FSkinImage.PLUS,
                        new MoveQuantityPrompt(prompt, autoSellCount, amount -> autoSellPage.moveCard(card, this, amount)));
                menu.addItem(moveToCatalog);
            }

            addAutoSellNameItem(menu, card, adventureEditor);
        }

        @Override
        public void setCardFavorited(PaperCard card, boolean isFavorite) {
            AdventurePlayer player = Current.player();
            if (isFavorite)
                player.favoriteCards.add(card);
            else
                player.favoriteCards.remove(card);
        }

        @Override
        protected boolean cardIsFavorite(PaperCard card) {
            return Current.player().favoriteCards.contains(card);
        }

        @Override
        protected boolean allowFavoriteCards() {
            return true;
        }

        @Override
        public void buildDeckMenu(FPopupMenu menu) {
            super.buildDeckMenu(menu);
            if (!(parentScreen instanceof AdventureDeckEditor adventureEditor) || adventureEditor.getAutoSellPage() == null)
                return;
            menu.addItem(new FMenuItem(Forge.getLocalizer().getMessage("btnCopyCollectionToClipboard"), Forge.hdbuttons ? FSkinImage.HDEXPORT : FSkinImage.BLANK, e1 -> FDeckViewer.copyCollectionToClipboard(AdventurePlayer.current().getCards())));
            FMenuItem sellCurrentFilters = new FMenuItem(Forge.getLocalizer().getMessage("lblAutoSellCurrentFilters"), FSkinImage.QUEST_COINSTACK, e1 -> autoSellAllByFilter(adventureEditor.getAutoSellPage()));
            sellCurrentFilters.setTextColor(255, 0, 0);
            menu.addItem(sellCurrentFilters);
        }

        private void autoSellAllByFilter(CollectionAutoSellPage autoSellPage) {
            CardPool toMove = new CardPool();

            for (Map.Entry<PaperCard, Integer> entry : cardManager.getFilteredItems()) {
                if (cardIsFavorite(entry.getKey()))
                    continue;
                toMove.add(entry.getKey(), entry.getValue());
            }
            if (toMove.isEmpty())
                return;

            FOptionPane.showConfirmDialog(Forge.getLocalizer().getMessage("lblAutoSellCurrentFiltersConfirm", toMove.countAll()), Forge.getLocalizer().getMessage("lblAutoSellCurrentFilters"), Forge.getLocalizer().getMessage("lblAutoSell"), Forge.getLocalizer().getMessage("lblCancel"), false, result -> {
                if (result) {
                    moveCards(toMove, autoSellPage);
                }
            });
        }

        @Override
        public void drawBackground(Graphics g) {
            fillPageBackground(g, getWidth(), getHeight());
        }
    }

    /**
     * Adds the menu item that marks or unmarks the card's name as "always auto-sell".
     */
    private static void addAutoSellNameItem(FDropDownMenu menu, PaperCard card, AdventureDeckEditor editor) {
        if (card.hasNoSellValue())
            return;
        AdventurePlayer player = Current.player();
        boolean marked = player.isAutoSellName(card.getName());
        String label = Forge.getLocalizer().getMessage(marked ? "lblStopAutoSellCard" : "lblAlwaysAutoSellCard");
        menu.addItem(new FMenuItem(label, AUTO_SELL_ICON, e -> {
            player.setAutoSellName(card.getName(), !marked);
            editor.refresh();
        }));
    }

    protected static class CollectionAutoSellPage extends CatalogPage {
        private final String captionPrefix;

        protected CollectionAutoSellPage() {
            super(new AdventureCardManager(), ItemManagerConfig.ADVENTURE_EDITOR_POOL, Forge.getLocalizer().getMessage("lblAutoSell"), AUTO_SELL_ICON);
            this.captionPrefix = Forge.getLocalizer().getMessage("lblAutoSell");
        }

        @Override
        protected void updateCaption() {
            caption = captionPrefix + " (" + cardManager.getPool().countAll() + ")";
        }

        @Override
        protected void initialize() {
            super.initialize();
            cardManager.setBtnAdvancedSearchOptions(true);
            cardManager.setPool(getCardPool(), false); //Need to update this early for the caption.
            this.updateCaption();
        }

        @Override
        public ItemPool<PaperCard> getCardPool() {
            //No need to override addCard and removeCard, because autoSellCards IS the card pool here.
            //It'll be updated automatically as cards are added and removed from this page.
            return Current.player().getAutoSellCards();
        }

        @Override
        public void refresh() {
            super.refresh();
            //Used when executing an auto-sell.
            this.updateCaption();
        }

        protected boolean isShop() {
            return parentScreen.getEditorConfig() instanceof ShopConfig;
        }

        @Override
        protected void buildMenu(FDropDownMenu menu, PaperCard card) {
            super.buildMenu(menu, card);
            Localizer localizer = Forge.getLocalizer();
            AdventurePlayer player = Current.player();
            if (isShop()) {
                String label = localizer.getMessage("lblSellFor") + " " + player.cardSellPrice(card);
                int sellable = cardManager.getItemCount(card);
                if (sellable <= 0)
                    return;
                String prompt = card + " - " + label + " " + localizer.getMessage("lblHowMany");

                menu.addItem(new FMenuItem(label, SIDEBOARD_ICON, new MoveQuantityPrompt(prompt, sellable, result -> {
                    int sold = player.sellCard(card, result);
                    removeCard(card, sold);
                })
                ));
            }
            if (parentScreen instanceof AdventureDeckEditor adventureEditor && adventureEditor.getCatalogPage() != null) {
                CatalogPage catalogPage = adventureEditor.getCatalogPage();
                int autoSellCount = cardManager.getItemCount(card);
                int amountInCollection = player.getCards().count(card);
                int safeToSellCount = amountInCollection - player.getCopiesUsedInDecks(card);

                String action = localizer.getMessage("lblFromAutoSell", autoSellCount, safeToSellCount);
                String prompt = String.format("%s - %s %s", card, action, localizer.getMessage("lblHowMany"));
                FMenuItem moveToCatalog = new FMenuItem(action, CATALOG_ICON, new MoveQuantityPrompt(prompt, autoSellCount, amount -> moveCard(card, catalogPage, amount)));
                menu.addItem(moveToCatalog);
            }
            if (parentScreen instanceof AdventureDeckEditor adventureEditor)
                addAutoSellNameItem(menu, card, adventureEditor);
        }

        @Override
        protected void onCardActivated(PaperCard card) {
            if (isShop()) {
                Current.player().sellCard(card, 1);
                removeCard(card, 1);
            }
            //Move to deck? Back to catalog? Unclear.
        }

        @Override
        public void drawBackground(Graphics g) {
            fillPageBackground(g, getWidth(), getHeight());
        }
    }

    public AdventureEventData getCurrentEvent() {
        IDeckController controller = getDeckController();
        if (!(controller instanceof AdventureEventDeckController eventController))
            return null;
        return eventController.currentEvent;
    }

    @Override
    public BoosterDraft getDraft() {
        AdventureEventData currentEvent = getCurrentEvent();
        if (currentEvent == null)
            return null;
        return currentEvent.getDraft();
    }

    @Override
    public boolean isDrafting() {
        AdventureEventData currentEvent = getCurrentEvent();
        if (currentEvent == null)
            return false;
        return currentEvent.draft != null && !currentEvent.isDraftComplete;
    }

    public static AdventureEventData currentEvent; //TODO: Remove. Should just get this from the controller.

    public void setEvent(AdventureEventData event) {
        currentEvent = event;
    }

    @Override
    public void completeDraft() {
        super.completeDraft();
        AdventureEventData currentEvent = getCurrentEvent();
        if (currentEvent == null)
            return;
        currentEvent.isDraftComplete = true;
        Deck[] opponentDecks = currentEvent.getDraft().getComputerDecks();
        for (int i = 0; i < currentEvent.participants.length && i < opponentDecks.length; i++) {
            currentEvent.participants[i].setDeck(opponentDecks[i]);
        }
        currentEvent.rewardDeck = (Deck) currentEvent.registeredDeck.copyTo("Draft Deck");
        if (allowAddBasic()) {
            showAddBasicLandsDialog();
            //Might be annoying if you haven't pruned your deck yet, but best to remind player that
            //this probably needs to be done since it's there since it's not normally part of Adventure
        }
        if (currentEvent.eventStatus == AdventureEventController.EventStatus.Entered) {
            currentEvent.eventStatus = AdventureEventController.EventStatus.Ready;
        }
    }

    private static final FileHandle deckIcon = Config.instance().getFile("ui/maindeck.png");
    private static final FImage MAIN_DECK_ICON = deckIcon.exists() ? new FImage() {
        @Override
        public float getWidth() {
            return 100f;
        }

        @Override
        public float getHeight() {
            return 100f;
        }

        @Override
        public void draw(Graphics g, float x, float y, float w, float h) {
            g.drawImage(Forge.getAssets().getTexture(deckIcon), x, y, w, h);
        }
    } : Forge.hdbuttons ? FSkinImage.HDLIBRARY : FSkinImage.DECKLIST;
    private static final FileHandle sideIcon = Config.instance().getFile("ui/sideboard.png");
    private static final FImage SIDEBOARD_ICON = sideIcon.exists() ? new FImage() {
        @Override
        public float getWidth() {
            return 100f;
        }

        @Override
        public float getHeight() {
            return 100f;
        }

        @Override
        public void draw(Graphics g, float x, float y, float w, float h) {
            g.drawImage(Forge.getAssets().getTexture(sideIcon), x, y, w, h);
        }
    } : Forge.hdbuttons ? FSkinImage.HDSIDEBOARD : FSkinImage.FLASHBACK;

    private static final FileHandle binderIcon = Config.instance().getFile("ui/binder.png");
    private static final FImage CATALOG_ICON = binderIcon.exists() ? new FImage() {
        @Override
        public float getWidth() {
            return 100f;
        }

        @Override
        public float getHeight() {
            return 100f;
        }

        @Override
        public void draw(Graphics g, float x, float y, float w, float h) {
            g.drawImage(Forge.getAssets().getTexture(binderIcon), x, y, w, h);
        }
    } : FSkinImage.QUEST_BOX;

    private static final FImage AUTO_SELL_ICON = FSkinImage.HDEXILE; //to-maybe-do: Custom adventure icon for this? Adventure should really just have its own skin.

    public static FImage iconFromDeckSection(DeckSection deckSection) {
        if (deckSection == DeckSection.Main)
            return MAIN_DECK_ICON;
        if (deckSection == DeckSection.Sideboard)
            return FDeckEditor.SIDEBOARD_ICON;
        return FDeckEditor.iconFromDeckSection(deckSection);
    }

    private static ItemPool<InventoryItem> decksUsingMyCards = new ItemPool<>(InventoryItem.class);

    private static final List<DeckSection> LOCKED_SECTIONS = List.of(DeckSection.Main, DeckSection.Commander);

    /** The main deck and command zone when the editor opened, or null when the deck isn't locked. */
    private CardPool lockedCards;
    private boolean lockCheckPending;
    private FTextArea lockRules;

    private void lockDeckCards() {
        boolean locked = editsRunDeck() && Current.player().hasModifierRule(modifier -> modifier.lockDeckCards);
        lockedCards = locked ? lockedSectionsPool() : null;
        if (locked && lockRules == null) {
            lockRules = add(new FTextArea(false));
            lockRules.setFont(FSkinFont.get(12));
            lockRules.setAlignment(Align.center);
            lockRules.setCenterVertically(true);
        }
        if (locked)
            lockRules.setText(Current.player().getActiveModifiers().stream().filter(modifier -> modifier.lockDeckCards)
                    .map(modifier -> modifier.description == null ? modifier.name : modifier.name + ": " + modifier.description)
                    .collect(Collectors.joining("\n")));
        if (lockRules != null)
            lockRules.setVisible(locked);
        revalidate();
    }

    /** @return whether this editor shows the run's own deck, not an event deck, the shop or a preview */
    private boolean editsRunDeck() {
        return getCurrentEvent() == null && !(getEditorConfig() instanceof ShopConfig) && !(getEditorConfig() instanceof DeckPreviewConfig);
    }

    @Override
    protected void doLayout(float startY, float width, float height) {
        if (lockedCards != null) {
            float rulesHeight = lockRules.getPreferredHeight(width) + Utils.scale(6);
            lockRules.setBounds(0, startY, width, rulesHeight);
            startY += rulesHeight;
        }
        super.doLayout(startY, width, height);
    }

    private CardPool lockedSectionsPool() {
        CardPool pool = new CardPool();
        for (DeckSection section : LOCKED_SECTIONS) {
            if (getDeck().has(section))
                pool.addAll(getDeck().get(section));
        }
        return pool;
    }

    private static boolean isLockedSection(CardManagerPage page) {
        return page instanceof DeckSectionPage sectionPage && LOCKED_SECTIONS.contains(sectionPage.deckSection);
    }

    @Override
    protected int getMaxMovable(PaperCard card, CardManagerPage source, CardManagerPage destination, int numAvailable) {
        int max = super.getMaxMovable(card, source, destination, numAvailable);
        if (lockedCards == null || isLockedSection(source) == isLockedSection(destination))
            return max;
        //A card a modifier forbids could never be removed from a locked deck
        if (isLockedSection(destination))
            return Current.player().modifiersAllowCard(card) ? max : 0;
        String name = card.getName();
        return Math.min(max, lockedSectionsPool().countByName(name) - lockedCards.countByName(name));
    }

    /** @return true, after showing a message, when the card's color identity doesn't cover the locked deck */
    private boolean refusesCommander(PaperCard card) {
        if (lockedCards == null)
            return false;
        byte deckColors = MagicColor.COLORLESS;
        for (PaperCard deckCard : lockedSectionsPool().toFlatList())
            deckColors |= deckCard.getRules().getColorIdentity().getColor();
        //The deck's colors include the old commander, which moves to the main deck
        if (ColorSet.fromMask(deckColors).hasNoColorsExcept(card.getRules().getColorIdentity()))
            return false;
        FOptionPane.showMessageDialog(Forge.getLocalizer().getMessage("lblCommanderMustIncludeDeckColors"));
        return true;
    }

    /** Returns locked cards that a deck import removed. Runs on the next frame because a printing swap removes the old card before it adds the new one. */
    private void scheduleLockCheck() {
        if (lockedCards == null || lockCheckPending)
            return;
        lockCheckPending = true;
        FThreads.invokeInEdtLater(() -> {
            lockCheckPending = false;
            restoreLockedCards();
        });
    }

    private void restoreLockedCards() {
        DeckSectionPage main = getMainDeckPage();
        if (lockedCards == null || main == null)
            return;
        CardPool deckCards = lockedSectionsPool();
        int restored = 0;
        for (Map.Entry<PaperCard, Integer> entry : lockedCards) {
            String name = entry.getKey().getName();
            int missing = Math.min(entry.getValue(), lockedCards.countByName(name) - deckCards.countByName(name));
            if (missing <= 0)
                continue;
            deckCards.add(entry.getKey(), missing);
            restored += missing;
            CardPool sideboard = getDeck().get(DeckSection.Sideboard);
            if (sideboard != null) {
                for (Map.Entry<PaperCard, Integer> copy : sideboard.getFilteredPool(card -> card.getName().equals(name))) {
                    int amount = Math.min(missing, copy.getValue());
                    getSideboardPage().moveCard(copy.getKey(), main, amount);
                    missing -= amount;
                }
            }
            if (missing > 0)
                main.addCard(entry.getKey(), missing);
        }
        if (restored > 0)
            getCatalogPage().refresh();
    }

    /** No warning when a modifier removes the maximum deck size. */
    private boolean isOverAllowedMaxSize() {
        if (!editsRunDeck() || !Current.player().hasModifierRule(modifier -> modifier.noMaxDeckSize))
            return false;
        int partners = Math.max(0, getDeck().getCommanders().size() - 1);
        return getDeck().getMain().countAll() + partners > getEditorConfig().getDeckFormat().getMainRange().getMaximum();
    }

    @Override
    public void onActivate() {
        lockDeckCards();
        rebuildDecksUsingMyCards();
        deckHeader.updateGold();

//            if (currentEvent.registeredDeck!=null && !currentEvent.registeredDeck.isEmpty()){
//                //Use this deck instead of selected deck
//            }

        for (TabPage<FDeckEditor> page : tabPages) {
            if (page instanceof CollectionCatalogPage) {
                if (!Current.player().getUnsupportedCards().isEmpty())
                    GuiChoose.getChoices(Forge.getLocalizer().getMessage("lblRemoveAllUnsupportedCards"),
                            -1, -1, Current.player().getUnsupportedCards(), result -> Current.player().getUnsupportedCards().clear());
                break;
            }
        }
    }

    private static void rebuildDecksUsingMyCards() {
        decksUsingMyCards = new ItemPool<>(InventoryItem.class);
        for (int i = 0; i < Current.player().getDeckCount(); i++) {
            final Deck deck = Current.player().getDeck(i);
            CardPool main = deck.getMain();
            for (final Map.Entry<PaperCard, Integer> e : main) {
                decksUsingMyCards.add(e.getKey());
            }
            if (deck.has(DeckSection.Sideboard)) {
                for (final Map.Entry<PaperCard, Integer> e : deck.get(DeckSection.Sideboard)) {
                    // only add card if we haven't already encountered it in main
                    if (!main.contains(e.getKey())) {
                        decksUsingMyCards.add(e.getKey());
                    }
                }
            }
        }
    }

    /** Most basic lands one "Add more copies" can add; copies beyond the collection are made as unsellable ones. */
    private static final int MAX_BASIC_LANDS_AT_ONCE = 40;
    /** How long the copy counts shown in the deck lists are reused before being counted again. */
    private static final long COPY_COUNTS_LIFETIME_MS = 250;

    private final Map<String, Integer> ownedByName = new HashMap<>();
    private final Map<String, Integer> collectionByName = new HashMap<>();
    private final Map<DeckSection, Map<String, String>> copySuffixes = new HashMap<>();
    private long copyCountsTime = -1;

    private static boolean isBasicLand(PaperCard card) {
        return card.getRules().getType().isBasicLand();
    }

    private static int countCopies(List<Map.Entry<PaperCard, Integer>> copies) {
        int total = 0;
        for (Map.Entry<PaperCard, Integer> copy : copies)
            total += copy.getValue();
        return total;
    }

    /** @return the copies of the card's name in the pool, every printing, the card's own printing first */
    private static List<Map.Entry<PaperCard, Integer>> copiesByName(Iterable<Map.Entry<PaperCard, Integer>> pool, PaperCard card) {
        List<Map.Entry<PaperCard, Integer>> copies = new ArrayList<>();
        if (pool == null)
            return copies;
        String name = card.getName();
        for (Map.Entry<PaperCard, Integer> entry : pool) {
            if (entry.getValue() <= 0 || !entry.getKey().getName().equals(name))
                continue;
            Map.Entry<PaperCard, Integer> copy = new AbstractMap.SimpleEntry<>(entry.getKey(), entry.getValue());
            if (entry.getKey().equals(card))
                copies.add(0, copy);
            else
                copies.add(copy);
        }
        return copies;
    }

    /**
     * @return the collection copies of the card's name this deck can still take: the ones the collection page lists,
     * which are the owned copies minus the ones in this deck and in auto-sell. Copies in other decks count, the
     * collection being shared between decks.
     */
    private List<Map.Entry<PaperCard, Integer>> collectionCopies(PaperCard card) {
        return copiesByName(getCatalogPage().getCardPool(), card);
    }

    private List<Map.Entry<PaperCard, Integer>> sideboardCopies(PaperCard card) {
        return copiesByName(getDeck().get(DeckSection.Sideboard), card);
    }

    private int countInSection(DeckSection section, String name) {
        CardPool pool = getDeck().get(section);
        return pool == null ? 0 : pool.countByName(name);
    }

    private static int countOwned(String name) {
        int owned = 0;
        for (Map.Entry<PaperCard, Integer> entry : Current.player().getCards()) {
            if (entry.getKey().getName().equals(name))
                owned += entry.getValue();
        }
        return owned;
    }

    /** @return whether the deck page shows the copy counts and adds copies from the collection and the sideboard */
    private boolean showsCopyTools(DeckSection section) {
        return (section == DeckSection.Main || section == DeckSection.Sideboard) && editsRunDeck()
                && getEditorConfig().usePlayerInventory() && getCatalogPage() != null && getMainDeckPage() != null
                && getDeck() != null;
    }

    /** Adds the disabled line on top of the card menu that counts the copies of the card's name. */
    private void addCopiesHeader(FDropDownMenu menu, PaperCard card) {
        String name = card.getName();
        int canAdd = getMaxMovable(card, getCatalogPage(), getMainDeckPage(), countCopies(collectionCopies(card)));
        if (isLamplight()) {
            int allowed = getNumAllowedInDeck(card);
            boolean maxed = allowed != Integer.MAX_VALUE && getDeck().countByName(name) >= allowed;
            menu.addItem(new CopiesChipsItem(countOwned(name), countInSection(DeckSection.Main, name),
                    countInSection(DeckSection.Sideboard, name), canAdd, maxed));
            return;
        }
        String text = Forge.getLocalizer().getMessage("lblCopiesSummary", countOwned(name),
                countInSection(DeckSection.Main, name), countInSection(DeckSection.Sideboard, name), canAdd);
        FMenuItem header = new FMenuItem(text, FSkinImage.HDLIBRARY, e -> {
        });
        header.setEnabled(false);
        menu.addItem(header);
    }

    /**
     * Lamplight header of the card menu: the copy counts as small chips (Owned 3, Deck 3, Side 0), then a gold
     * Maxed chip when the deck holds as many copies as the format allows, or the copies that can still be added.
     * Tapping it does nothing and keeps the menu open.
     */
    private static class CopiesChipsItem extends FMenuItem {
        private final List<String> labels = new ArrayList<>();
        private final List<Lamplight.ChipStyle> styles = new ArrayList<>();

        private CopiesChipsItem(int owned, int inDeck, int inSideboard, int canAdd, boolean maxed) {
            super("", e -> { });
            setLamplight(true, 0.6f, false);
            Localizer localizer = Forge.getLocalizer();
            add(localizer.getMessage("lblOwned") + " " + owned, Lamplight.ChipStyle.PLAIN);
            add(localizer.getMessage("lblDeck") + " " + inDeck, Lamplight.ChipStyle.PLAIN);
            add(DeckSection.Sideboard.getLocalizedShortName() + " " + inSideboard, Lamplight.ChipStyle.PLAIN);
            if (maxed)
                add(localizer.getMessage("lblMaxed"), Lamplight.ChipStyle.MAXED);
            else if (canAdd > 0)
                add(localizer.getMessage("lblCopiesCanAdd", canAdd), Lamplight.ChipStyle.PLAIN);
        }

        private void add(String label, Lamplight.ChipStyle style) {
            labels.add(label);
            styles.add(style);
        }

        private float chipHeight() {
            return Math.round(getItemHeight() * 0.72f);
        }

        @Override
        public float getMinWidth() {
            float h = chipHeight();
            float width = 0;
            for (String label : labels)
                width += Lamplight.chipWidth(label, Lamplight.chipFont(), h) + ItemFilter.PADDING;
            return width - ItemFilter.PADDING;
        }

        @Override
        public boolean tap(float x, float y, int count) {
            return true;
        }

        @Override
        public void draw(Graphics g) {
            float h = chipHeight();
            float y = (getHeight() - h) / 2;
            float x = 0;
            for (int i = 0; i < labels.size(); i++) {
                x += Lamplight.drawChip(g, labels.get(i), Lamplight.chipFont(), styles.get(i), x, y, h) + ItemFilter.PADDING;
            }
        }
    }

    /** Called after this editor moved copies, so the counts are fresh at once. */
    private void copiesChanged() {
        copyCountsTime = -1;
        rebuildDecksUsingMyCards();
    }

    /** @return the text after the card name in the main deck and sideboard lists, e.g. " (4 owned, 1 in SB, +1 available)" */
    private String listCopiesSuffix(PaperCard card, DeckSectionPage page) {
        if (card == null || isBasicLand(card) || !showsCopyTools(page.deckSection))
            return null;
        long now = System.currentTimeMillis();
        if (copyCountsTime < 0 || now - copyCountsTime > COPY_COUNTS_LIFETIME_MS) {
            copyCountsTime = now;
            ownedByName.clear();
            collectionByName.clear();
            copySuffixes.clear();
            for (Map.Entry<PaperCard, Integer> entry : Current.player().getCards())
                ownedByName.merge(entry.getKey().getName(), entry.getValue(), Integer::sum);
            for (Map.Entry<PaperCard, Integer> entry : getCatalogPage().getCardPool())
                collectionByName.merge(entry.getKey().getName(), entry.getValue(), Integer::sum);
        }
        String name = card.getName();
        Map<String, String> suffixes = copySuffixes.computeIfAbsent(page.deckSection, section -> new HashMap<>());
        String suffix = suffixes.get(name);
        if (suffix != null)
            return suffix;
        Localizer localizer = Forge.getLocalizer();
        List<String> parts = new ArrayList<>();
        parts.add(localizer.getMessage("lblCopiesOwned", ownedByName.getOrDefault(name, 0)));
        DeckSection other = page.deckSection == DeckSection.Main ? DeckSection.Sideboard : DeckSection.Main;
        int inOther = countInSection(other, name);
        if (inOther > 0)
            parts.add(localizer.getMessage(other == DeckSection.Main ? "lblCopiesInDeck" : "lblCopiesInSideboard", inOther));
        int canAdd = getMaxMovable(card, getCatalogPage(), page, collectionByName.getOrDefault(name, 0));
        if (canAdd > 0)
            parts.add(localizer.getMessage("lblCopiesCanAdd", canAdd));
        suffix = " (" + String.join(", ", parts) + ")";
        suffixes.put(name, suffix);
        return suffix;
    }

    /**
     * Adds the item that picks the printing of a card. The choice is global: it becomes the preferred art of the card
     * name, and every copy in the collection and the decks switches to it.
     */
    private void addPreferredPrintingItem(FDropDownMenu menu, PaperCard card) {
        if (!editsRunDeck() || !CanonicalPrintings.isMerged(card))
            return;
        List<PaperCard> printings = CanonicalPrintings.printings(card);
        if (printings.size() < 2)
            return;
        PaperCard current = CanonicalPrintings.canonical(card).copyWithoutFlags().getUnFoiled();
        Localizer localizer = Forge.getLocalizer();
        menu.addItem(new FMenuItem(localizer.getMessage("lblChangePreferredArt"), Forge.hdbuttons ? FSkinImage.HDPREFERENCE : FSkinImage.SETTINGS, e -> {
            //current printing on top, so it is selected by default
            List<PaperCard> options = new ArrayList<>();
            options.add(current);
            for (PaperCard option : printings) {
                if (!option.equals(current))
                    options.add(option);
            }
            GuiChoose.oneOrNone(localizer.getMessage("lblSelectPreferredArt") + " " + card.getDisplayName(), options, result -> {
                if (result != null)
                    setPreferredPrinting(card.getName(), result);
            });
        }));
    }

    private void setPreferredPrinting(String cardName, PaperCard printing) {
        CardPreferences prefs = CardPreferences.getPrefs(printing);
        prefs.setPreferredArt(printing.getEdition(), printing.getArtIndex());
        CardPreferences.save();
        CanonicalPrintings.invalidate(cardName);
        Set<String> names = Set.of(cardName);
        Current.player().convertToCanonicalPrintings(names);
        if (lockedCards != null)
            CanonicalPrintings.convert(lockedCards, names);
        FThreads.invokeInEdtNowOrLater(() -> {
            rebuildDecksUsingMyCards();
            for (TabPage<FDeckEditor> page : tabPages) {
                if (page instanceof AdventureDeckSectionPage p)
                    p.reloadPool();
            }
            refresh();
        });
    }

    public void refresh() {
        FThreads.invokeInBackgroundThread(() -> {
            for (TabPage<FDeckEditor> page : tabPages) {
                if (page instanceof CollectionAutoSellPage p)
                    p.refresh();
                else if (page instanceof CatalogPage p)
                    p.scheduleRefresh();
                else if (page instanceof CardManagerPage p)
                    p.refresh();
            }
        });
    }


    protected AdventureDeckHeader deckHeader;
    protected FDraftLog draftLog;
    protected CollectionAutoSellPage autoSellPage;
    protected TextureRegion backDrop;

    public AdventureDeckEditor(boolean createAsShop, TextureRegion backdrop) {
        super(createAsShop ? new ShopConfig() : new AdventureEditorConfig(),
                createAsShop ? null : Current.player().getSelectedDeck());
        if (createAsShop)
            setHeaderText(Forge.getLocalizer().getMessage("lblSell"));
        backDrop = backdrop;
    }

    public AdventureDeckEditor(AdventureEventData event, TextureRegion backdrop) {
        super(new AdventureEventEditorConfig(event), event.registeredDeck);
        currentEvent = event;

        if (event.getDraft() != null && event.getDraft().shouldShowDraftLog()) {
            this.draftLog = new FDraftLog();
            event.getDraft().setLogEntry(this.draftLog);
            deckHeader.initDraftLog(this.draftLog, this);
        }
        backDrop = backdrop;
    }

    public AdventureDeckEditor(Deck deckToPreview) {
        super(new DeckPreviewConfig(deckToPreview), deckToPreview);
    }

    @Override
    protected DeckHeader initDeckHeader() {
        this.deckHeader = add(new AdventureDeckHeader());
        this.deckHeader.editor = this;
        return this.deckHeader;
    }

    @Override
    protected void addChosenBasicLands(CardPool landsToAdd) {
        if (isLimitedEditor())
            super.addChosenBasicLands(landsToAdd);

        //Take the basic lands from the player's collection if they have them. If they need more, create unsellable copies.
        CatalogPage catalog = getCatalogPage();
        if (catalog != null) { // TODO find out why this is null on some devices since it shouldn't be null
            CardPool requiredNewLands = new CardPool();
            CardPool landsToMove = new CardPool();
            ItemPool<PaperCard> availablePool = catalog.getCardPool();
            for (Map.Entry<PaperCard, Integer> entry : landsToAdd) {
                int needed = entry.getValue();
                PaperCard card = entry.getKey();
                int moveableSellable = Math.min(availablePool.count(card), needed);
                landsToMove.add(card, moveableSellable);
                needed -= moveableSellable;
                if (needed <= 0)
                    continue;
                // the copies made here are new cards for the player, so they follow the exclusions
                PaperCard allowed = CardUtil.allowedPrint(card);
                if (allowed == null)
                    continue;
                PaperCard unsellable = allowed.getNoSellVersion();
                //It'd probably be better to do some kind of fuzzy search that matches prints but ignores flags.
                //But for now, unsellable is the only one that should matter here.
                int moveableUnsellable = Math.min(availablePool.count(unsellable), needed);
                landsToMove.add(unsellable, needed); //We'll acquire the rest later.
                if (needed > moveableUnsellable)
                    requiredNewLands.add(unsellable, needed - moveableUnsellable);
            }
            if (!requiredNewLands.isEmpty())
                Current.player().addCards(requiredNewLands);
            catalog.refresh();
            catalog.moveCards(landsToMove, getMainDeckPage());
        }
    }

    @Override
    protected PaperCard supplyPrintForImporter(PaperCard missingCard) {
        PaperCard out = super.supplyPrintForImporter(missingCard);
        if (out != null)
            out = CardUtil.allowedPrint(out);
        return out == null ? null : out.getNoSellVersion();
    }

    @Override
    protected void cacheTabPages() {
        super.cacheTabPages();
        for (TabPage<FDeckEditor> page : tabPages) {
            if (page instanceof CollectionAutoSellPage)
                this.autoSellPage = (CollectionAutoSellPage) page;
        }
    }

    @Override
    protected boolean allowAddBasic() {
        if (getEditorConfig() instanceof DeckPreviewConfig)
            return false;
        AdventureEventData currentEvent = getCurrentEvent();
        if (currentEvent == null)
            return true;
        if (!currentEvent.eventRules.allowsAddBasicLands)
            return false;
        if (isDrafting())
            return false;
        if (currentEvent.eventStatus == AdventureEventController.EventStatus.Entered
                || currentEvent.eventStatus == AdventureEventController.EventStatus.Ready
                || currentEvent.eventStatus == AdventureEventController.EventStatus.Started)
            return true;
        return false;
    }

    private static final Function<Map.Entry<InventoryItem, Integer>, Comparable<?>> fnNewCompare = from -> Current.player().newCards.contains((PaperCard) from.getKey()) ? Integer.valueOf(1) : Integer.valueOf(0);
    private static final Function<Map.Entry<? extends InventoryItem, Integer>, Object> fnNewGet = from -> Current.player().newCards.contains((PaperCard) from.getKey()) ? "NEW" : "";
    private static final Function<Map.Entry<InventoryItem, Integer>, Comparable<?>> fnDeckCompare = from -> decksUsingMyCards.count(from.getKey());
    private static final Function<Map.Entry<? extends InventoryItem, Integer>, Object> fnDeckGet = from -> Integer.valueOf(decksUsingMyCards.count(from.getKey())).toString();
    private static final Function<Map.Entry<InventoryItem, Integer>, Comparable<?>> fnPriceCompare = from -> Current.player().cardSellPrice((PaperCard) from.getKey());
    private static final Function<Map.Entry<? extends InventoryItem, Integer>, Object> fnPriceGet = from -> Current.player().cardSellPrice((PaperCard) from.getKey());
    private static final Function<Map.Entry<InventoryItem, Integer>, Comparable<?>> fnFavoriteCompare = from -> Current.player().favoriteCards.contains((PaperCard) from.getKey());
    private static final Function<Map.Entry<? extends InventoryItem, Integer>, Object> fnFavoriteGet = from -> Current.player().favoriteCards.contains((PaperCard) from.getKey()) ? 1 : 0;

    @Override
    protected Map<ColumnDef, ItemColumn> getColOverrides(ItemManagerConfig config) {
        Map<ColumnDef, ItemColumn> colOverrides = new HashMap<>();
        //TODO: Feel like one InventoryItem entry to Comparable function should be sufficient for each of these. Maybe tinker with the signatures in ItemColumn...
        ItemColumn.addColOverride(config, colOverrides, ColumnDef.NEW, fnNewCompare, fnNewGet);
        ItemColumn.addColOverride(config, colOverrides, ColumnDef.DECKS, fnDeckCompare, fnDeckGet);
        ItemColumn.addColOverride(config, colOverrides, ColumnDef.PRICE, fnPriceCompare, fnPriceGet);
        ItemColumn.addColOverride(config, colOverrides, ColumnDef.FAVORITE, fnFavoriteCompare, fnFavoriteGet);
        return colOverrides;
    }

    @Override
    public Deck getDeck() {
        AdventureEventData currentEvent = getCurrentEvent();
        if (currentEvent == null)
            return Current.player().getSelectedDeck();
        else
            return currentEvent.registeredDeck;
    }

    private CollectionAutoSellPage getAutoSellPage() {
        return autoSellPage;
    }

    @Override
    public void onClose(final Consumer<Boolean> canCloseCallback) {
        if (canCloseCallback == null) {
            resolveClose(null, true);
            return;
        }

        Localizer localizer = Forge.getLocalizer();
        if (isDrafting()) {
            FOptionPane.showConfirmDialog(localizer.getMessage("lblEndAdventureEventConfirm"), localizer.getMessage("lblLeaveDraft"), localizer.getMessage("lblLeave"), localizer.getMessage("lblCancel"), false, result -> resolveClose(canCloseCallback, result == true));
            return;
        } else if (getEditorConfig().isLimited() || getDeck().isEmpty()) {
            resolveClose(canCloseCallback, true);
            return;
        }

        String deckError;
        if (!(getEditorConfig() instanceof ShopConfig))
        {
            deckError = getEditorConfig().getDeckFormat().getDeckConformanceProblem(getDeck());
            if (isOverAllowedMaxSize())
                deckError = null;

            if (deckError != null) {
                //Allow the player to close the editor with an invalid deck, but warn them that cards may be swapped out.
                String warning = localizer.getMessage("lblAdventureDeckError", deckError);
                FOptionPane.showConfirmDialog(warning, localizer.getMessage("lblInvalidDeck"), false, result -> resolveClose(canCloseCallback, result == true));
                return;
            }
        }

        resolveClose(canCloseCallback, true);
    }

    private void resolveClose(final Consumer<Boolean> canCloseCallback, boolean result) {
        if (result) {
            Current.player().newCards.clear();
            if (isDrafting())
                getCurrentEvent().eventStatus = AdventureEventController.EventStatus.Abandoned;
        }
        if (canCloseCallback != null)
            canCloseCallback.accept(result);
    }

    @Override
    protected void devAddCards(CardPool cards) {
        if (!getEditorConfig().usePlayerInventory()) {
            //Drafting.
            super.devAddCards(cards);
            return;
        }
        Current.player().addCards(cards);
        getCatalogPage().scheduleRefresh();
    }

    private static final HashMap<Integer, String> priceStringsMap = new HashMap<>(256);
    // container to draw the sellIconFile
    private static final FImage fImageSellIcon = new FImage() {
        @Override public float getWidth() { return 100f; }
        @Override public float getHeight() { return 100f; }
        @Override
        public void draw(Graphics g, float x, float y, float w, float h) {
            if (AdventureDeckHeader.sellIconFile != null) {
                g.drawImage(Forge.getAssets().getTexture(AdventureDeckHeader.sellIconFile), x, y, w, h);
            }
        }
    };
    protected static class AdventureCardManager extends CardManager {

        public AdventureCardManager() {
            super(false);
        }

        @Override
        protected void addDefaultFilters() {
            this.addFilter(new CardColorFilter(this));
            this.addFilter(new CardTypeFilter(this));
            this.addFilter(new forge.itemmanager.filters.EventFormatFilter(this)); //custom: event format legality (catalog)
        }

        /** Extra text after the card name, e.g. the copy counts in the deck lists. */
        private Function<PaperCard, String> infoSuffix;

        public void setInfoSuffix(Function<PaperCard, String> infoSuffix) {
            this.infoSuffix = infoSuffix;
        }

        @Override
        protected String getItemSuffix(Map.Entry<PaperCard, Integer> item) {
            PaperCard card = item.getKey();
            String parentSuffix = super.getItemSuffix(item);
            if (card.hasNoSellValue()) {
                String valueText = " [NO VALUE]";
                if (parentSuffix == null)
                    parentSuffix = valueText;
                else
                    parentSuffix = String.join(" ", valueText, parentSuffix);
            }
            String info = infoSuffix == null ? null : infoSuffix.apply(card);
            if (info == null)
                return parentSuffix;
            return parentSuffix == null ? info : parentSuffix + info;
        }

        @Override
        public ItemManager<PaperCard>.ItemRenderer getListItemRenderer(FList.CompactModeHandler compactModeHandler) {
            return new CardListItemRenderer(compactModeHandler) {
                @Override
                public void drawValue(Graphics g, Map.Entry<PaperCard, Integer> value, FSkinFont font, FSkinColor foreColor, FSkinColor backColor, boolean pressed, float x, float y, float w, float h) {
                    super.drawValue(g, value, font, foreColor, backColor, pressed, x, y, w, h);

                    if (showPriceInfo()) {
                        float totalHeight = h + 2 * FList.PADDING;
                        float cardArtWidth = totalHeight * CardRenderer.CARD_ART_RATIO;

                        int priceRawVal = Current.player().cardSellPrice(value.getKey());

                        String priceStr = priceStringsMap.get(priceRawVal);
                        if (priceStr == null) {
                            priceStr = String.valueOf(priceRawVal);
                            priceStringsMap.put(priceRawVal, priceStr);
                        }

                        float priceHeight = font.getLineHeight();
                        float drawY = y + totalHeight - priceHeight - FList.PADDING;

                        g.fillRect(backColor, x - FList.PADDING, drawY, cardArtWidth, priceHeight);
                        g.drawImage(FSkinImage.QUEST_COINSTACK, x, drawY, priceHeight, priceHeight);
                        float offset = priceHeight * 1.1f;

                        g.drawText(priceStr, font, foreColor, x + offset, drawY, cardArtWidth - offset - 2 * FList.PADDING, priceHeight, false, Align.left, true);
                    }
                }
            };
        }

    }

    protected static class AdventureDeckHeader extends DeckHeader {
        private static final FileHandle sellIconFile = Config.instance().getFile("ui/sell.png");
        public final FLabel lblGold;

        protected AdventureDeckHeader() {
            super();
            this.lblGold = new FLabel.Builder().text("0").icon(
                    Forge.getAssets().getTexture(sellIconFile) == null ? FSkinImage.QUEST_COINSTACK : fImageSellIcon
            ).font(FSkinFont.get(16)).insets(new Vector2(Utils.scale(5), 0)).build();
            this.add(lblGold);
            if (isLamplight()) //deck name in the title gold
                lblName.setTextColor(FSkinColor.getStandardColor(Lamplight.C_GOLD));
        }

        @Override
        protected List<FDisplayObject> layoutHeaderElements(float height, float availableWidth) {
            List<FDisplayObject> out = super.layoutHeaderElements(height, availableWidth);
            float remainingWidth = availableWidth - (float) out.stream().mapToDouble(FDisplayObject::getWidth).sum();
            float width = Math.max(remainingWidth / 4, Math.min(height * 4, remainingWidth));
            lblGold.setSize(width, height);
            out.add(lblGold);
            return out;
        }

        public void updateGold() {
            lblGold.setText(String.valueOf(Current.player().getGold()));
        }

        /** The editor, for the deck summary (colours and card count) of the Lamplight header. */
        private AdventureDeckEditor editor;

        private float side() {
            return ItemFilter.PADDING + Lamplight.inset();
        }

        @Override
        protected void doLayout(float width, float height) {
            if (!isLamplight()) {
                super.doLayout(width, height);
                return;
            }
            //inside the panel: the deck name on the left, gold and buttons on the right
            float top = ItemFilter.PADDING + Lamplight.line() * 2;
            float rowHeight = height - top - Lamplight.line();
            float x = width - side();
            for (FDisplayObject item : layoutHeaderElements(rowHeight, x - side())) {
                x -= item.getWidth();
                item.setPosition(x, top + (rowHeight - item.getHeight()) / 2);
            }
            lblName.setBounds(side(), top, x - side(), rowHeight);
        }

        /** Whether the panel continues into the control panel of the page below (any card list page). */
        private boolean joinsPageBelow() {
            return editor != null && editor.getSelectedPage() instanceof DeckEditorPage page && page.usesLamplightLayout();
        }

        @Override
        public void drawBackground(Graphics g) {
            if (isLamplight()) {
                float pad = ItemFilter.PADDING;
                Lamplight.drawPanel(g, pad, pad, getWidth() - 2 * pad, getHeight() - pad, true, !joinsPageBelow());
                return;
            }
            g.fillRect(FSkinColor.get(FSkinColor.Colors.ADV_CLR_THEME).alphaColor(0.5f), 0, 0, getWidth(), HEADER_HEIGHT);
        }

        @Override
        public void drawOverlay(Graphics g) {
            if (!isLamplight()) {
                super.drawOverlay(g);
                return;
            }
            drawDeckSummary(g);
        }

        /** Mana pips for the deck's colours and its card count, right after the deck name ("Black Vise (U)(B) 61 cards"). */
        private void drawDeckSummary(Graphics g) {
            if (editor == null || !editor.showsDeckSummary())
                return;
            Deck deck = editor.getDeck();
            if (deck == null)
                return;
            String name = lblName.getText();
            float left = lblName.getLeft() + lblName.getInsets().x + (name.isEmpty() ? 0 : lblName.getFont().getBounds(name).width);
            float right = lblName.getRight();
            float h = lblName.getHeight();
            float cy = lblName.getTop() + h / 2;
            float r = Math.round(h * 0.17f);
            float x = left + r * 2.5f;
            g.startClip(lblName.getLeft(), lblName.getTop(), Math.max(0, right - lblName.getLeft()), h);
            byte colors = MagicColor.COLORLESS;
            int count = 0;
            for (DeckSection section : new DeckSection[]{DeckSection.Main, DeckSection.Commander}) {
                CardPool pool = deck.get(section);
                if (pool == null)
                    continue;
                for (Map.Entry<PaperCard, Integer> entry : pool) {
                    colors |= entry.getKey().getRules().getColor().getColor();
                    count += entry.getValue();
                }
            }
            if (count > 0) {
                for (char letter : Lamplight.pipLetters(ColorSet.fromMask(colors)).toCharArray()) {
                    Lamplight.drawPip(g, letter, x + r, cy, r, true, false);
                    x += r * 2 + r * 0.4f;
                }
                x += r;
            }
            String cards = count + " " + Forge.getLocalizer().getMessage("lblCards").toLowerCase();
            g.drawText(cards, SUMMARY_FONT, Lamplight.C_INK_DIM, x, lblName.getTop(), Math.max(0, right - x), h, false, Align.left, true);
            //custom: the event formats the main deck is legal in (format events in the capital arenas)
            x += SUMMARY_FONT.getBounds(cards).width + r * 2;
            List<String> legal = legalFormats.get(deck);
            String formats = legal.isEmpty() ? "no event format" : String.join(", ", legal);
            g.drawText("·  " + formats, SUMMARY_FONT, legal.isEmpty() ? Lamplight.C_INK_DIM : Lamplight.C_GOLD,
                    x, lblName.getTop(), Math.max(0, right - x), h, false, Align.left, true);
            g.endClip();
        }

        private final forge.adventure.util.FormatLegality.Cache legalFormats = new forge.adventure.util.FormatLegality.Cache();
    }

    private static final FSkinFont SUMMARY_FONT = FSkinFont.get(11);

    /** Whether the header shows the deck's colours and card count: not for the shop or a deck preview. */
    private boolean showsDeckSummary() {
        return !(getEditorConfig() instanceof ShopConfig) && !(getEditorConfig() instanceof DeckPreviewConfig);
    }


    protected static class AdventureDraftPackPage extends DraftPackPage {
        public AdventureDraftPackPage(CardManager cardManager) {
            super(cardManager);
        }

        @Override
        public void drawBackground(Graphics g) {
            fillPageBackground(g, getWidth(), getHeight());
        }
    }

    protected static class AdventureDeckSectionPage extends DeckSectionPage {
        protected AdventureDeckSectionPage(DeckSection deckSection, ItemManagerConfig config) {
            super(new AdventureCardManager(), deckSection, config, deckSection.getLocalizedShortName(), iconFromDeckSection(deckSection));
            cardManager.setBtnAdvancedSearchOptions(deckSection == DeckSection.Main);
        }

        @Override
        public void drawBackground(Graphics g) {
            fillPageBackground(g, getWidth(), getHeight());
        }

        @Override
        protected void onCardActivated(PaperCard card) {
            if (parentScreen instanceof AdventureDeckEditor editor && editor.getMaxMovable(card, this, getCardSourcePage()) <= 0)
                return;
            super.onCardActivated(card);
        }

        @Override
        protected void setCommander(PaperCard card) {
            if (parentScreen instanceof AdventureDeckEditor editor && editor.refusesCommander(card))
                return;
            super.setCommander(card);
        }

        /** A locked commander can move to the main deck instead of the collection. The catalog then lists every commander. */
        /** Shows the deck section again after its cards changed printing. */
        void reloadPool() {
            Deck deck = parentScreen.getDeck();
            if (deck == null)
                return;
            cardManager.setPool(deck.getOrCreate(deckSection));
            updateCaption();
        }

        @Override
        protected void initialize() {
            super.initialize();
            if (cardManager instanceof AdventureCardManager adventureCardManager)
                adventureCardManager.setInfoSuffix(card -> parentScreen instanceof AdventureDeckEditor editor ? editor.listCopiesSuffix(card, this) : null);
        }

        @Override
        protected void buildMenu(final FDropDownMenu menu, final PaperCard card) {
            if (card != null && parentScreen instanceof AdventureDeckEditor editor && editor.showsCopyTools(deckSection)) {
                buildRunDeckMenu(menu, card, editor);
                editor.addPreferredPrintingItem(menu, card);
                return;
            }
            super.buildMenu(menu, card);
            if (parentScreen instanceof AdventureDeckEditor adventureEditor)
                adventureEditor.addPreferredPrintingItem(menu, card);
            if (deckSection != DeckSection.Commander || !(parentScreen instanceof AdventureDeckEditor editor) || editor.lockedCards == null)
                return;
            addMoveCardMenuItem(menu, this, editor.getMainDeckPage(), amount -> {
                moveCard(card, editor.getMainDeckPage(), amount);
                editor.getCatalogPage().refresh();
                editor.setSelectedPage(editor.getCatalogPage());
            });
        }

        /**
         * Card menu of the run deck's main deck and sideboard: copy counts on top, then adding copies by card name
         * from the collection or the sideboard, so no trip to the other pages is needed.
         */
        private void buildRunDeckMenu(FDropDownMenu menu, PaperCard card, AdventureDeckEditor editor) {
            editor.addCopiesHeader(menu, card);
            CardManagerPage cardSourcePage = getCardSourcePage();
            DeckSectionPage sideboardPage = editor.getSideboardPage();
            boolean belongsInMain = DeckSection.matchingSection(card) == DeckSection.Main;
            if (deckSection == DeckSection.Main) {
                if (belongsInMain)
                    addFromCollectionItem(menu, card, editor);
                if (belongsInMain && sideboardPage != null)
                    addFromSideboardItem(menu, card, editor, sideboardPage);
                addMoveCardMenuItem(menu, card, this, cardSourcePage);
                if (sideboardPage != null && canSideboard(card))
                    addMoveCardMenuItem(menu, card, this, sideboardPage);
            } else {
                DeckSectionPage destinationPage = editor.getPageForSection(DeckSection.matchingSection(card));
                if (destinationPage != null)
                    addMoveCardMenuItem(menu, card, this, destinationPage);
                if (canSideboard(card))
                    addFromCollectionItem(menu, card, editor);
                addMoveCardMenuItem(menu, card, this, cardSourcePage);
            }
            addReplaceVariantItems(menu, card);
            addCommanderItems(menu, card);
            addPerCardItems(menu, card);
        }

        private void addFromCollectionItem(FDropDownMenu menu, PaperCard card, AdventureDeckEditor editor) {
            Localizer localizer = Forge.getLocalizer();
            CatalogPage catalog = editor.getCatalogPage();
            int inCollection = countCopies(editor.collectionCopies(card));
            boolean extraBasics = deckSection == DeckSection.Main && isBasicLand(card) && editor.allowAddBasic();
            //basic lands are unlimited: copies the collection lacks are made as unsellable copies
            int max = editor.getMaxMovable(card, catalog, this, extraBasics ? MAX_BASIC_LANDS_AT_ONCE : inCollection);
            if (max <= 0)
                return;
            String label = extraBasics ? localizer.getMessage("lblAddBasicLandCopies") : localizer.getMessage("lblAddFromCollection", max);
            String prompt = String.format("%s - %s %s", card, label, localizer.getMessage("lblHowMany"));
            menu.addItem(new FMenuItem(label, Forge.hdbuttons ? FSkinImage.HDPLUS : FSkinImage.PLUS,
                    new MoveQuantityPrompt(prompt, max, amount -> addFromCollection(card, editor, amount, extraBasics))));
        }

        private void addFromCollection(PaperCard card, AdventureDeckEditor editor, int amount, boolean extraBasics) {
            CatalogPage catalog = editor.getCatalogPage();
            List<Map.Entry<PaperCard, Integer>> copies = editor.collectionCopies(card);
            //checked again: the collection or the deck may have changed while the quantity prompt was open
            int left = Math.min(amount, editor.getMaxMovable(card, catalog, this, extraBasics ? amount : countCopies(copies)));
            for (Map.Entry<PaperCard, Integer> copy : copies) {
                if (left <= 0)
                    break;
                int moved = Math.min(left, copy.getValue());
                addCard(copy.getKey(), moved);
                left -= moved;
            }
            catalog.refresh();
            if (left > 0 && extraBasics) {
                CardPool lands = new CardPool();
                lands.add(card, left);
                editor.addChosenBasicLands(lands);
            }
            editor.copiesChanged();
        }

        private void addFromSideboardItem(FDropDownMenu menu, PaperCard card, AdventureDeckEditor editor, DeckSectionPage sideboardPage) {
            int max = editor.getMaxMovable(card, sideboardPage, this, countCopies(editor.sideboardCopies(card)));
            if (max <= 0)
                return;
            Localizer localizer = Forge.getLocalizer();
            String label = localizer.getMessage("lblAddFromSideboardCount", max);
            String prompt = String.format("%s - %s %s", card, label, localizer.getMessage("lblHowMany"));
            menu.addItem(new FMenuItem(label, SIDEBOARD_ICON, new MoveQuantityPrompt(prompt, max, amount -> {
                List<Map.Entry<PaperCard, Integer>> copies = editor.sideboardCopies(card);
                int left = Math.min(amount, editor.getMaxMovable(card, sideboardPage, this, countCopies(copies)));
                for (Map.Entry<PaperCard, Integer> copy : copies) {
                    if (left <= 0)
                        break;
                    int moved = Math.min(left, copy.getValue());
                    sideboardPage.moveCard(copy.getKey(), this, moved);
                    left -= moved;
                }
                editor.copiesChanged();
            })));
        }

        @Override
        public void ejectCards() {
            if (deckSection == DeckSection.Commander && parentScreen instanceof AdventureDeckEditor editor && editor.lockedCards != null) {
                moveCards(cardManager.getPool(), editor.getMainDeckPage());
                return;
            }
            super.ejectCards();
        }
    }

    private static final AdventureDeckController ADVENTURE_DECK_CONTROLLER = new AdventureDeckController();

    /**
     * Barebones deck controller. Doesn't really need to do anything since Adventure Decks are updated in real time
     * while they're edited, and they're only saved when the adventure is saved.
     */
    private static class AdventureDeckController implements IDeckController {
        FDeckEditor editor;
        Deck currentDeck;

        @Override
        public void setEditor(FDeckEditor editor) {
            this.editor = editor;
            if (editor != null)
                editor.notifyNewControllerModel();
        }

        @Override
        public void setDeck(Deck deck) {
            this.currentDeck = deck;
            if (editor != null)
                editor.notifyNewControllerModel();
        }

        @Override
        public Deck getDeck() {
            return currentDeck;
        }

        @Override
        public void newDeck() {
            setDeck(new Deck("Adventure Deck"));
        }

        @Override
        public String getDeckDisplayName() {
            if (currentDeck == null)
                return "New Deck";
            //custom: the selected deck's Elo next to its name
            AdventurePlayer player = Current.player();
            if (player != null && currentDeck == player.getSelectedDeck()) {
                int slot = player.getSelectedDeckIndex();
                return currentDeck.getName() + "  ·  " + EloRatings.deckLabel(player.getDeckElo(slot), player.getDeckEloGames(slot));
            }
            return currentDeck.getName();
        }

        @Override
        public void notifyModelChanged() {
            if (editor instanceof AdventureDeckEditor adventureEditor)
                adventureEditor.scheduleLockCheck();
        }

        @Override
        public void exitWithoutSaving() {
        } //Too many external variables to just revert the deck. Not supported for now.
    }

    private static class AdventureEventDeckController implements IDeckController {
        FDeckEditor editor;
        AdventureEventData currentEvent;

        public AdventureEventDeckController(AdventureEventData currentEvent) {
            this.currentEvent = currentEvent;
        }

        @Override
        public void setEditor(FDeckEditor editor) {
            this.editor = editor;
            if (editor != null)
                editor.notifyNewControllerModel();
        }

        @Override
        public void setDeck(Deck deck) {
            this.newDeck();
        } //Deck is supplied by the event.

        @Override
        public void newDeck() {
            if (editor != null)
                editor.notifyNewControllerModel();
        }

        @Override
        public Deck getDeck() {
            return currentEvent.registeredDeck;
        }

        @Override
        public String getDeckDisplayName() {
            if (getDeck() == null)
                return "Uninitialized Deck";
            return getDeck().getName();
        }

        @Override
        public void notifyModelChanged() {
        } //

        @Override
        public void exitWithoutSaving() {
        } //Too many external variables to just revert the deck. Not supported for now.
    }

}
