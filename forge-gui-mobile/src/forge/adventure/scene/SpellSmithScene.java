package forge.adventure.scene;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import com.badlogic.gdx.scenes.scene2d.ui.TextField;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.Array;
import com.github.tommyettinger.textra.TextraButton;
import com.github.tommyettinger.textra.TextraLabel;
import forge.Forge;
import forge.adventure.player.AdventurePlayer;
import forge.adventure.stage.GameHUD;
import forge.adventure.util.CanonicalPrintings;
import forge.adventure.util.CardUtil;
import forge.adventure.util.Controls;
import forge.adventure.util.Current;
import forge.adventure.util.Reward;
import forge.adventure.util.RewardActor;
import forge.card.ColorSet;
import forge.item.PaperCard;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Card Duplicator (custom; replaces the Spell Smith at the same town building).
 * Lists the cards the player owns fewer copies of than their copy limit and sells one more copy of the selected card
 * for gold: 5 times the card's value, adjusted by the player's gold modifier.
 * The class keeps its old name so every way of reaching the Spell Smith now opens the duplicator.
 */
public class SpellSmithScene extends UIScene {

    private static SpellSmithScene object;

    public static SpellSmithScene instance() {
        if (object == null)
            object = new SpellSmithScene();
        return object;
    }

    /** Price of one copy, as a multiple of the card's value. */
    public static final int PRICE_FACTOR = 5;

    private static final Color SELECTED_ROW = new Color(1f, 0.8f, 0.35f, 1f);
    private static final String[] COLOR_BUTTONS = {"BWhite", "BBlue", "BBlack", "BRed", "BGreen", "BColorless"};

    private enum SortMode { NAME, PRICE }

    /** One card name the player can duplicate. */
    private static final class Entry {
        final PaperCard card;
        final String name;
        final String searchName;
        final int limit;
        final int price;
        int owned;
        TextraButton row;
        TextraLabel ownedLabel;

        Entry(PaperCard card, int owned, int limit, int price) {
            this.card = card;
            this.name = card.getName();
            this.searchName = name.toLowerCase(Locale.ROOT);
            this.owned = owned;
            this.limit = limit;
            this.price = price;
        }
    }

    private final TextraButton duplicateButton, sortButton;
    private final TextField searchField;
    private final ScrollPane listScroll;
    private final Table listTable = new Table();
    private final ScrollPane rewardDummy;
    private final TextraLabel selectedName, selectedOwned, status;
    private final Map<String, TextraButton> colorButtons = new LinkedHashMap<>();
    private final Set<String> colorFilter = new HashSet<>();
    private final List<Entry> entries = new ArrayList<>();
    private final Array<Selectable> rowSelectables = new Array<>();

    private RewardActor rewardActor;
    private Entry selected;
    private SortMode sortMode = SortMode.NAME;
    private String lastQuery = "";
    private boolean justDuplicated;

    private static String msg(String key, String fallback) {
        return Forge.getLocalizer().getMessageorUseDefault(key, fallback);
    }

    private SpellSmithScene() {
        super(Forge.isLandscapeMode() ? "ui/spellsmith.json" : "ui/spellsmith_portrait.json");

        Controls.newAccountingLabel(ui.findActor("playerGold"), false);
        TextraLabel title = ui.findActor("title");
        if (title != null) {
            float center = title.getX() + title.getWidth() / 2f;
            title.setText("[%110]" + msg("lblCardDuplicator", "Card Duplicator"));
            title.setX(center - title.getWidth() / 2f);
        }

        searchField = ui.findActor("search");
        searchField.setMessageText(msg("lblDuplicatorSearch", "Search by name..."));

        sortButton = ui.findActor("sort");
        ui.onButtonPress("sort", () -> {
            sortMode = sortMode == SortMode.NAME ? SortMode.PRICE : SortMode.NAME;
            updateSortButton();
            sortEntries();
            refreshList();
        });

        for (String id : COLOR_BUTTONS) {
            TextraButton button = ui.findActor(id);
            if (button == null)
                continue;
            colorButtons.put(id, button);
            ui.onButtonPress(id, () -> {
                if (!colorFilter.remove(id))
                    colorFilter.add(id);
                button.setColor(colorFilter.contains(id) ? Color.RED : Color.WHITE);
                refreshList();
            });
        }

        listScroll = ui.findActor("cardList");
        listTable.top().left();
        listScroll.setActor(listTable);
        listScroll.setScrollingDisabled(true, false);
        listScroll.setFadeScrollBars(false);
        listScroll.setOverscroll(false, false);

        // the backdrop is a scroll pane too: keep it from taking the mouse wheel away from the list
        Actor detailPanel = ui.findActor("detailPanel");
        if (detailPanel != null)
            detailPanel.setTouchable(Touchable.disabled);

        rewardDummy = ui.findActor("RewardDummy");
        rewardDummy.setVisible(false);
        selectedName = ui.findActor("selectedName");
        selectedOwned = ui.findActor("selectedOwned");
        status = ui.findActor("status");

        duplicateButton = ui.findActor("duplicate");
        ui.onButtonPress("duplicate", this::duplicate);
        ui.onButtonPress("done", this::done);
    }

    public void done() {
        GameHUD.getInstance().getTouchpad().setVisible(false);
        clearPreview();
        Forge.switchToLast();
    }

    @Override
    public void enter() {
        selected = null;
        justDuplicated = false;
        searchField.setText("");
        lastQuery = "";
        clearPreview();
        updateSortButton();
        buildEntries();
        refreshList();
        refreshDetail();
        super.enter();
        stage.setScrollFocus(listScroll);
        listScroll.setScrollY(0);
    }

    @Override
    public void act(float delta) {
        super.act(delta);
        // follows the search box whichever way its text changed (typing, or the on-screen keyboard for gamepads)
        String query = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
        if (!query.equals(lastQuery)) {
            lastQuery = query;
            refreshList();
        }
    }

    /** Price in gold of one more copy of the card. */
    public static int duplicatePrice(PaperCard card) {
        return Math.round(PRICE_FACTOR * CardUtil.getCardPrice(card) * Current.player().goldModifier());
    }

    /** Collects one entry per card name the player can still use more copies of. */
    private void buildEntries() {
        entries.clear();
        AdventurePlayer player = Current.player();
        Map<String, PaperCard> byName = new HashMap<>();
        for (Map.Entry<PaperCard, Integer> owned : player.getCards()) {
            PaperCard card = owned.getKey();
            if (card == null || card.getRules() == null || card.getRules().isUnsupported())
                continue;
            if (card.hasNoSellValue())
                continue; // copies from events/starter decks have no value to price a copy on
            PaperCard known = byName.get(card.getName());
            if (known == null || (known.isFoil() && !card.isFoil()))
                byName.put(card.getName(), card);
        }
        for (PaperCard card : byName.values()) {
            String name = card.getName();
            if (player.isAutoSellName(name))
                continue;
            int limit = AdventurePlayer.getCopyLimit(card);
            if (limit == Integer.MAX_VALUE)
                continue; // basic lands and "any number" cards: nothing to duplicate
            int owned = player.countOwnedByName(name);
            if (owned >= limit)
                continue;
            PaperCard copy = CanonicalPrintings.canonical(card.isFoil() ? card.getUnFoiled() : card);
            if (CardUtil.getCardPrice(copy) <= 0)
                continue;
            entries.add(new Entry(copy, owned, limit, duplicatePrice(copy)));
        }
        sortEntries();
        for (Entry entry : entries)
            createRow(entry);
    }

    private void sortEntries() {
        Comparator<Entry> byName = Comparator.comparing(e -> e.name, String.CASE_INSENSITIVE_ORDER);
        if (sortMode == SortMode.PRICE)
            entries.sort(Comparator.comparingInt((Entry e) -> e.price).reversed().thenComparing(byName));
        else
            entries.sort(byName);
    }

    private void updateSortButton() {
        String label = sortMode == SortMode.NAME ? msg("lblName", "Name") : msg("lblPrice", "Price");
        sortButton.setText("[%80]" + msg("lblSort", "Sort") + ": " + label);
    }

    private void createRow(Entry entry) {
        TextraButton row = Controls.newTextButton("[%85]" + entry.name);
        row.getTextraLabel().setAlignment(Align.left);
        row.getCell(row.getTextraLabel()).expandX().fillX().left().padLeft(4);
        entry.ownedLabel = Controls.newTextraLabel("");
        updateRowOwned(entry);
        row.add(entry.ownedLabel).width(40).padRight(4);
        TextraLabel price = Controls.newTextraLabel("[%80][+goldcoin] " + entry.price);
        price.setAlignment(Align.right);
        row.add(price).width(60).padRight(6);
        row.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                select(entry);
            }
        });
        entry.row = row;
    }

    private void updateRowOwned(Entry entry) {
        entry.ownedLabel.setText("[%80]" + entry.owned + "/" + entry.limit);
    }

    private boolean matchesFilters(Entry entry) {
        if (!lastQuery.isEmpty() && !entry.searchName.contains(lastQuery))
            return false;
        if (colorFilter.isEmpty())
            return true;
        ColorSet color = entry.card.getRules().getColor();
        for (String id : colorFilter) {
            switch (id) {
                case "BWhite": if (color.hasWhite()) return true; break;
                case "BBlue": if (color.hasBlue()) return true; break;
                case "BBlack": if (color.hasBlack()) return true; break;
                case "BRed": if (color.hasRed()) return true; break;
                case "BGreen": if (color.hasGreen()) return true; break;
                case "BColorless": if (color.isColorless()) return true; break;
                default: break;
            }
        }
        return false;
    }

    /** Shows the entries matching the search box and color filters. */
    private void refreshList() {
        listTable.clearChildren();
        ui.selectActors.removeAll(rowSelectables, true);
        rowSelectables.clear();
        float rowWidth = listScroll.getWidth() - 16f;
        int shown = 0;
        for (Entry entry : entries) {
            if (!matchesFilters(entry))
                continue;
            entry.row.setColor(entry == selected ? SELECTED_ROW : Color.WHITE);
            listTable.add(entry.row).width(rowWidth).height(18).padBottom(1).left();
            listTable.row();
            Selectable selectable = new Selectable(entry.row);
            rowSelectables.add(selectable);
            ui.selectActors.add(selectable);
            shown++;
        }
        if (shown == 0) {
            String text = entries.isEmpty()
                    ? msg("lblDuplicatorNothing", "No card in your collection can be duplicated.")
                    : msg("lblDuplicatorNoMatch", "No matching cards.");
            TextraLabel empty = Controls.newTextraLabel("[BLACK][%85]" + text);
            listTable.add(empty).pad(6).left();
        }
        listTable.invalidateHierarchy();
        listScroll.layout();
    }

    private void select(Entry entry) {
        selected = entry;
        justDuplicated = false;
        for (Entry e : entries)
            if (e.row != null)
                e.row.setColor(e == selected ? SELECTED_ROW : Color.WHITE);
        showPreview(entry.card);
        refreshDetail();
    }

    private void showPreview(PaperCard card) {
        clearPreview();
        rewardActor = new RewardActor(new Reward(card), false, null, false);
        rewardActor.setBounds(rewardDummy.getX(), rewardDummy.getY(), rewardDummy.getWidth(), rewardDummy.getHeight());
        stage.addActor(rewardActor);
    }

    private void clearPreview() {
        if (rewardActor != null) {
            rewardActor.removeTooltip();
            rewardActor.remove();
            rewardActor = null;
        }
    }

    private static String shorten(String name, int max) {
        return name.length() <= max ? name : name.substring(0, max - 3) + "...";
    }

    /** Updates the selected card's labels and the duplicate button. */
    private void refreshDetail() {
        AdventurePlayer player = Current.player();
        String duplicate = msg("lblDuplicateCopy", "Duplicate");
        if (selected == null) {
            selectedName.setText("");
            selectedOwned.setText("");
            status.setText("[BLACK][%80]" + msg("lblDuplicatorSelect", "Select a card to copy."));
            duplicateButton.setText(duplicate);
            duplicateButton.setDisabled(true);
            return;
        }
        selectedName.setText("[BLACK][%85]" + shorten(selected.name, 26));
        selectedOwned.setText("[BLACK][%80]" + msg("lblOwned", "Owned") + ": " + selected.owned + " / " + selected.limit);
        duplicateButton.setText(duplicate + " [+goldcoin] " + selected.price);

        String reason = null;
        if (selected.owned >= selected.limit)
            reason = msg("lblDuplicatorAtLimit", "Copy limit reached");
        else if (player.isAutoSellName(selected.name))
            reason = msg("lblDuplicatorAutoSell", "Marked always auto-sell");
        else if (player.getGold() < selected.price)
            reason = msg("lblDuplicatorNoGold", "Not enough gold");

        if (reason != null)
            status.setText("[RED][%80]" + reason);
        else if (justDuplicated)
            status.setText("[FOREST][%80]" + msg("lblDuplicatorDone", "Copy added to your collection!"));
        else
            status.setText("");
        duplicateButton.setDisabled(reason != null);
    }

    private void duplicate() {
        Entry entry = selected;
        if (entry == null)
            return;
        AdventurePlayer player = Current.player();
        entry.owned = player.countOwnedByName(entry.name);
        if (entry.owned >= entry.limit || player.isAutoSellName(entry.name) || player.getGold() < entry.price) {
            refreshDetail();
            return;
        }
        player.takeGold(entry.price); // plays the coin sound
        player.addCard(entry.card, 1);
        entry.owned = player.countOwnedByName(entry.name);
        justDuplicated = true;
        if (entry.owned >= entry.limit) {
            entries.remove(entry);
            refreshList();
        } else {
            updateRowOwned(entry);
        }
        refreshDetail();
    }
}
