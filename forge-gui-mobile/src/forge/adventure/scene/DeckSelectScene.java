package forge.adventure.scene;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.IntMap;
import com.github.tommyettinger.textra.TextraButton;
import com.github.tommyettinger.textra.TextraLabel;
import forge.Forge;
import forge.adventure.player.AdventurePlayer;
import forge.adventure.stage.GameHUD;
import forge.adventure.util.Controls;
import forge.adventure.util.Current;
import forge.adventure.util.EloRatings;
import forge.card.CardRules;
import forge.deck.CardPool;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.item.PaperCard;

public class DeckSelectScene extends UIScene {
    private final IntMap<TextraButton> buttons = new IntMap<>();
    private final IntMap<Label> labels = new IntMap<>();
    Color defColor;
    TextField textInput;
    Table layout;
    TextraLabel header;
    TextraButton back, edit, rename, add;
    int currentSlot = 0;
    ScrollPane scrollPane;
    Dialog renameDialog;
    TextraLabel detail;
    Table curveTable;

    private static DeckSelectScene object;

    public static DeckSelectScene instance() {
        if (object == null)
            object = new DeckSelectScene();
        return object;
    }

    public DeckSelectScene() {
        super(Forge.isLandscapeMode() ? "ui/deck_selector.json" : "ui/deck_selector_portrait.json");

        Window window = ui.findActor("deckSlots");
        Window detailWindow = ui.findActor("deckDetail");
        if (detailWindow != null) {
            detail = Controls.newTextraLabel("");
            detail.setWrap(true);
            curveTable = new Table();
            Table d = new Table();
            d.add(detail).width(detailWindow.getWidth() - 20).left().top().row();
            d.add(curveTable).left().padTop(2).padLeft(2);
            detailWindow.add(d).expand().top().left().pad(8);
        }
        Table root = new Table();
        layout = new Table();
        scrollPane = new ScrollPane(layout);
        header = Controls.newTextraLabel(detailWindow != null ? "[#E9A83C]" + Forge.getLocalizer().getMessage("lblSelectYourDeck")
                : Forge.getLocalizer().getMessage("lblSelectYourDeck"));
        root.row();
        root.add(header).colspan(2).left().padLeft(detailWindow != null ? 6 : 0).padBottom(2);
        root.row();
        root.add(scrollPane).expand().fill().width(window.getWidth() - 20);
        this.layoutDeckButtons();

        textInput = Controls.newTextField("");
        back = ui.findActor("return");
        edit = ui.findActor("edit");
        rename = ui.findActor("rename");
        add = ui.findActor("add");
        ui.onButtonPress("return", DeckSelectScene.this::back);
        ui.onButtonPress("edit", DeckSelectScene.this::edit);
        ui.onButtonPress("rename", () -> {
            textInput.setText(Current.player().getSelectedDeck().getName());
            showRenameDialog();
        });
        ui.onButtonPress("copy", DeckSelectScene.this::copy);
        ui.onButtonPress("delete", DeckSelectScene.this::promptDelete);
        ui.onButtonPress("add", DeckSelectScene.this::addDeck);
        defColor = ui.findActor("return").getColor();
        window.add(root);
    }

    private void refreshDeckButtons(){
        clearDeckButtons();
        layoutDeckButtons();
    }

    private void clearDeckButtons(){
        int count = AdventurePlayer.current().getDeckCount();
        for (int i = count; i >= 0; i--){
            clearDeckButton(i);
        }
        clearSelectable();
        layout.clearChildren();
        buttons.clear();
        labels.clear();
    }

    private void layoutDeckButtons() {
        if (isSingleDeck()) {
            addDeckButton(Current.player().getSelectedDeckIndex());
            return;
        }
        for (int i = 0; i < AdventurePlayer.current().getDeckCount(); i++)
            addDeckButton(i);
    }

    private static boolean isSingleDeck() {
        return Current.player().hasModifierRule(modifier -> modifier.singleDeck);
    }

    private void addDeck(){
        if (isSingleDeck() || Current.player().getDeckCount() >= Current.player().getMaxDeckCount()){
            showDialog(createGenericDialog(Forge.getLocalizer().getMessage("lblAddDeck"), Forge.getLocalizer().getMessage("lblMaxDeckCountReached"),
                    Forge.getLocalizer().getMessage("lblOK"), null, this::removeDialog, null));
            return;
        }

        Current.player().addDeck();
        refreshDeckButtons();
        select(Current.player().getSelectedDeckIndex());
    }

    private void copy() {
        if (Current.player().isEmptyDeck(currentSlot)) return;
        int index = Current.player().copyDeck();
        if (index == -1) {
            showDialog(createGenericDialog(Forge.getLocalizer().getMessage("lblCopy"), Forge.getLocalizer().getMessage("lblNoAvailableSlots"),
                Forge.getLocalizer().getMessage("lblOK"),
                null, this::removeDialog, null));
        }
        else {
            updateDeckButton(index);
            select(index);
            scrollPane.scrollTo(buttons.get(index).getX(), buttons.get(index).getY(), 0, 0);
        }
    }

    private void promptDelete() {
        if (Current.player().hasModifierRule(modifier -> modifier.lockDeckCards)) {
            showDialog(createGenericDialog(Forge.getLocalizer().getMessage("lblDelete"), Forge.getLocalizer().getMessage("lblDeckCardsLocked"),
                    Forge.getLocalizer().getMessage("lblOK"), null, this::removeDialog, null));
            return;
        }
        Dialog deleteDialog = createGenericDialog(Forge.getLocalizer().getMessage("lblDelete"), Forge.getLocalizer().getMessage("lblAreYouSureProceedDelete"),
            Forge.getLocalizer().getMessage("lblOK"),
            Forge.getLocalizer().getMessage("lblAbort"), this::clearOrDelete, this::removeDialog);

        showDialog(deleteDialog);
    }

    /**
     * Clears or deletes the currently selected deck.
     */
    private void clearOrDelete(){
        if (currentSlot >= AdventurePlayer.MIN_DECK_COUNT && !isSingleDeck()){
            Current.player().deleteDeck();
        }
        else {
            Current.player().clearDeck();
        }

        refreshDeckButtons();
        select(isSingleDeck() ? currentSlot : 0);
        removeDialog();
    }

    private void clear() {
        Current.player().clearDeck();
        updateDeckButton(currentSlot);
        removeDialog();
    }

    private void updateDeckButton(int index) {
        if (!buttons.containsKey(index)) addDeckButton(index);
        setRowText(buttons.get(index), index, index == currentSlot);
        buttons.get(index).getTextraLabel().layout();
        buttons.get(index).layout();
    }

    private void showRenameDialog() {
        if (renameDialog == null) {
            renameDialog = createGenericDialog(Forge.getLocalizer().getMessage("lblRenameDeck"), null,
                    Forge.getLocalizer().getMessage("lblOK"),
                    Forge.getLocalizer().getMessage("lblAbort"), () -> {
                        this.rename();
                        removeDialog();
                    }, this::removeDialog);
            renameDialog.getContentTable().add(Controls.newLabel(Forge.getLocalizer().getMessage("lblNewNameDeck"))).colspan(2);
            renameDialog.getContentTable().row();
            renameDialog.getContentTable().add(Controls.newLabel(Forge.getLocalizer().getMessage("lblName") + ": ")).align(Align.left);
            renameDialog.getContentTable().add(textInput).fillX().expandX();
            renameDialog.getContentTable().row();
        }
        showDialog(renameDialog);
    }

    /**
     * Not sure if this is strictly necessary in Java but wouldn't want to leak before clearing the layout table.
     */
    private void clearDeckButton(int i){
        if (buttons.containsKey(i)) {
            TextraButton button = buttons.remove(i);
            button.clearListeners();
            button.clearActions();
        }
    }

    private TextraButton addDeckButton(int i) {
        TextraButton button = Controls.newTextButton("-");
        button.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                try {
                    if (!button.isDisabled())
                        select(i);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        });
        button.addListener(new ClickListener() {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                if (getTapCount() == 2 && !button.isDisabled()) { //double click opens the editor
                    select(i);
                    edit();
                }
            }
        });

        setRowText(button, i, false);
        if (lamplight()) {
            layout.add(button).height(22).fill(true, false).expand(true, false).align(Align.left).expandX().padTop(1).padBottom(1);
        } else {
            String name = Forge.getLocalizer().getMessage("lblDeck") + ": " + (i + 1);
            Label label = Controls.newLabel(name);
            layout.add(label).pad(2);
            labels.put(i, label);
            layout.add(button).fill(true, false).expand(true, false).align(Align.left).expandX().pad(2);
        }

        buttons.put(i, button);
        addToSelectable(new Selectable(button));
        layout.row();
        return button;
    }

    /** Lamplight landscape deck list: compact rows (name, mana symbols, card count) beside a detail panel. */
    private boolean lamplight() {
        return Forge.isLandscapeMode() && detail != null;
    }

    private void setRowText(TextraButton button, int slot, boolean selected) {
        Deck deck = Current.player().getDeck(slot);
        if (!lamplight()) {
            button.setText(selected ? "[#E9A83C]◆ " + deck.getName() + " ◆" : deck.getName());
            return;
        }
        String name = deck.getName() == null || deck.getName().isEmpty() ? "-" : deck.getName();
        int count = deck.getMain() == null ? 0 : deck.getMain().countAll();
        String colors = count == 0 ? "" : Controls.colorIdToTypingString(mainColors(deck));
        String ink = selected ? "[#E9A83C]" : count == 0 ? "[#6C717A]" : "[#ECEEF1]";
        //name, mana symbols and card count are three labels side by side: inline images sharing a line with text of
        //another size sink below its baseline, alone in their own label they are centred on the row like the text
        TextraLabel[] extra = rowExtras.get(button);
        if (extra == null) {
            extra = new TextraLabel[]{Controls.newTextraLabel(""), Controls.newTextraLabel(""), Controls.newTextraLabel("")};
            rowExtras.put(button, extra);
            //name on the left; symbols and card count in right-aligned columns, so they line up from row to row.
            //All three are plain labels (the button's own label sits higher), sized to their text and centred on the row.
            button.clearChildren();
            button.add(extra[2]).left().padLeft(4).expandX();
            button.add(extra[0]).right().padRight(10);
            button.add(extra[1]).right().width(44).padRight(8);
            extra[1].setAlignment(Align.right);
        }
        extra[2].setText("[%90]" + ink + (selected ? "▸ " : "   ") + name);
        extra[0].setText("[%85]" + colors);
        extra[1].setText("[%90][#A7ADB6]" + count + " cards"); //same size as the name, so both share a baseline
        button.invalidateHierarchy();
    }

    private final java.util.Map<TextraButton, TextraLabel[]> rowExtras = new java.util.HashMap<>();

    /** Colours of the main deck's spells (cost colours, no sideboard, no lands), for the deck's mana symbols. */
    private static forge.card.ColorSet mainColors(Deck deck) {
        int mask = 0;
        if (deck.getMain() != null) {
            for (java.util.Map.Entry<PaperCard, Integer> e : deck.getMain()) {
                CardRules rules = e.getKey().getRules();
                if (!rules.getType().isLand())
                    mask |= rules.getColor().getColor();
            }
        }
        return forge.card.ColorSet.fromMask(mask);
    }

    private void updateDetail(int slot) {
        if (detail == null) return;
        Deck deck = Current.player().getDeck(slot);
        CardPool main = deck.getMain();
        int total = main == null ? 0 : main.countAll();
        int side = deck.has(DeckSection.Sideboard) ? deck.get(DeckSection.Sideboard).countAll() : 0;
        int lands = 0, creatures = 0, spells = 0, cmcSum = 0, nonLand = 0;
        int[] curve = new int[7];
        if (main != null) {
            for (java.util.Map.Entry<PaperCard, Integer> e : main) {
                CardRules rules = e.getKey().getRules();
                int n = e.getValue();
                if (rules.getType().isLand()) { lands += n; continue; }
                if (rules.getType().isCreature()) creatures += n; else spells += n;
                int cmc = rules.getManaCost().getCMC();
                cmcSum += cmc * n;
                nonLand += n;
                curve[Math.min(6, cmc)] += n;
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[%125][#E9A83C]").append(deck.getName()).append("[]  ");
        if (total > 0) sb.append(Controls.colorIdToTypingString(mainColors(deck)));
        sb.append("[%]");
        //custom: the deck's Elo from the adventure duels it played
        sb.append("\n[%90][#E9A83C]").append(EloRatings.deckLabel(Current.player().getDeckElo(slot), Current.player().getDeckEloGames(slot))).append("[]");
        sb.append("\n[%90][#A7ADB6]").append(total).append(" cards · ").append(side).append(" in sideboard[]");
        //custom: the event formats the main deck is legal in (format events in the capital arenas)
        java.util.List<String> legal = forge.adventure.util.FormatLegality.legalEventFormats(deck);
        sb.append(legal.isEmpty() ? "\n[%90][#A7ADB6]Not legal in any event format[]\n"
                : "\n[%90][#A7ADB6]Legal in [#E9A83C]" + String.join(", ", legal) + "[]\n");
        sb.append("[%90][#ECEEF1]").append(creatures).append(" creatures · ").append(spells).append(" other spells · ").append(lands).append(" lands[]\n");
        if (nonLand > 0)
            sb.append("[%90][#A7ADB6]Average mana value ").append(String.format(java.util.Locale.US, "%.1f", cmcSum / (float) nonLand)).append("[]\n");
        sb.append("\n[%85][#E9A83C]Mana curve[]");
        detail.setText(sb.toString());
        detail.layout();
        //mana curve: one bar per mana value, 6+ grouped
        curveTable.clearChildren();
        int max = 1;
        for (int c : curve) max = Math.max(max, c);
        for (int c = 0; c < 7; c++) {
            Table col = new Table();
            float h = 2 + 52f * curve[c] / max;
            Image bar = new Image(Controls.getSkin().newDrawable("white-pixel", new Color(0.91f, 0.66f, 0.24f, curve[c] == 0 ? 0.25f : 0.9f)));
            col.add(Controls.newTextraLabel("[%70][#A7ADB6]" + (curve[c] == 0 ? "" : String.valueOf(curve[c])))).row();
            col.add(bar).width(18).height(h).bottom().row();
            col.add(Controls.newTextraLabel("[%70][#A7ADB6]" + (c == 6 ? "6+" : String.valueOf(c))));
            curveTable.add(col).bottom().padLeft(3).padRight(3);
        }
    }


    public boolean select(int slot) {
        currentSlot = slot;

        IntMap.Keys keys = buttons.keys();
        while (keys.hasNext) {
            int key = keys.next();
            TextraButton button = buttons.get(key);
            if (button != null) {
                button.setColor(defColor);
                setRowText(button, key, false);
            }
        }

        if (buttons.containsKey(slot)) {
            //Lamplight: the selected deck is marked in gold instead of tinting the whole button dark red
            setRowText(buttons.get(slot), slot, true);
        }
        Current.player().setSelectedDeckSlot(slot);
        updateDetail(slot);

        return true;
    }


    @Override
    public void enter() {
        refreshDeckButtons();
        GameHUD.getInstance().updateBGM();
        select(Current.player().getSelectedDeckIndex());
        performTouch(scrollPane); //can use mouse wheel if available to scroll after selection
        super.enter();
    }


    private void rename() {
        String text = textInput.getText();
        Current.player().renameDeck(text);
        updateDeckButton(currentSlot);
    }

    private void edit() {
        TextureRegion textureRegion;
        if (Forge.lastPreview != null)
            textureRegion = new TextureRegion(Forge.lastPreview);
        else
            textureRegion = getUIBackground();
        DeckEditScene editScene = DeckEditScene.getInstance(textureRegion);
        editScene.loadEvent(null);
        Forge.switchScene(editScene);
    }
}
