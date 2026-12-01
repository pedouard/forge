package forge.adventure.player;

import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.scenes.scene2d.actions.Actions;
import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.Null;
import com.github.tommyettinger.textra.TextraLabel;
import com.google.common.collect.Lists;

import forge.Forge;
import forge.adventure.data.*;
import forge.adventure.pointofintrest.PointOfInterestChanges;
import forge.adventure.scene.AdventureDeckEditor;
import forge.adventure.scene.DeckEditScene;
import forge.adventure.stage.GameStage;
import forge.adventure.stage.MapStage;
import forge.adventure.stage.WorldStage;
import forge.adventure.util.*;
import forge.adventure.world.WorldSave;
import forge.card.ColorSet;
import forge.deck.CardPool;
import forge.deck.Deck;
import forge.deck.DeckFormat;
import forge.deck.DeckProxy;
import forge.deck.DeckSection;
import forge.item.InventoryItem;
import forge.item.PaperCard;
import forge.sound.SoundEffectType;
import forge.sound.SoundSystem;
import forge.util.ItemPool;

import java.io.Serializable;
import java.util.*;
import java.util.function.Predicate;

/**
 * Class that represents the player (not the player sprite)
 */
public class AdventurePlayer implements Serializable, SaveFileContent {
    public static final int MIN_DECK_COUNT = 10;
    // this is a purely arbitrary limit, could be higher or lower; just meant as some sort of reasonable limit for the user
    private int maxDeckCount = 20;
    // Player profile data.
    private String name;
    private int heroRace;
    private int avatarIndex;
    private boolean isFemale;
    private ColorSet colorIdentity = ColorSet.WUBRG;

    // Deck data
    private Deck deck;
    private final ArrayList<Deck> decks = new ArrayList<>(MIN_DECK_COUNT);
    private int selectedDeckIndex = 0;
    private final DifficultyData difficultyData = new DifficultyData();

    // Commander mode
    private AdventureModes adventureMode;
    private final Map<String, String> modifiers = new LinkedHashMap<>(); //Chosen modifier names and their settings.

    // Game data.
    private float worldPosX;
    private float worldPosY;
    private int gold = 0;
    private int maxLife = 20;
    private int life = 20;
    private int shards = 0;
    private EffectData blessing; //Blessing to apply for next battle.
    private final PlayerStatistic statistic = new PlayerStatistic();
    private final Map<String, Byte> questFlags = new HashMap<>();
    private final Map<String, Byte> characterFlags = new HashMap<>();
    private final Map<String, Byte> tutorialFlags = new HashMap<>();

    private final ArrayList<ItemData> inventoryItems = new ArrayList<>();
    private final Array<Deck> boostersOwned = new Array<>();
    private final HashMap<String, Long> equippedItems = new HashMap<>();
    private final ArrayList<HashMap<String, Long>> deckLoadouts = new ArrayList<>();
    //custom: Elo of each deck slot as {rating, games}, null = never played (1500, 0 games); kept in step with decks
    private final ArrayList<int[]> deckElo = new ArrayList<>();
    private final List<AdventureQuestData> quests = new ArrayList<>();
    private final List<AdventureQuestData> unseenFinishedQuests = new ArrayList<>();
    private final List<AdventureEventData> events = new ArrayList<>();
    private final Set<PaperCard> unsupportedCards = new HashSet<>();
    private final Predicate<PaperCard> isUnsupported = pc -> pc != null && pc.getRules() != null && pc.getRules().isUnsupported();
    private final Predicate<PaperCard> isValid = pc -> pc != null && pc.getRules() != null && !pc.getRules().isUnsupported();

    // Fantasy/Chaos mode settings.
    private boolean fantasyMode = false;
    private boolean announceFantasy = false;
    private boolean usingCustomDeck = false;
    private boolean announceCustom = false;
    private boolean announceExcludedStarterCards = false;

    // Signals
    final SignalList onLifeTotalChangeList = new SignalList();
    final SignalList onShardsChangeList = new SignalList();
    final SignalList onGoldChangeList = new SignalList();
    final SignalList onPlayerChangeList = new SignalList();
    final SignalList onEquipmentChange = new SignalList();
    final SignalList onBlessing = new SignalList();
    private PointOfInterestChanges currentLocationChanges;

    public AdventurePlayer() {
        clear();
    }

    public PlayerStatistic getStatistic() {
        return statistic;
    }

    public int getDeckCount() { return decks.size(); }

    public int getMaxDeckCount() { return maxDeckCount; }

    private void clearDecks() {
        decks.clear();
        for (int i = 0; i < MIN_DECK_COUNT; i++)
            decks.add(new Deck(Forge.getLocalizer().getMessage("lblEmptyDeck")));
        deck = decks.get(0);
        selectedDeckIndex = 0;
    }

    private void clear() {
        //Ensure sensitive gameplay data is properly reset between games.
        //Reset all properties HERE.
        fantasyMode = false;
        announceFantasy = false;
        announceExcludedStarterCards = false;
        usingCustomDeck = false;
        adventureMode = null;
        modifiers.clear();
        blessing = null;
        gold = 0;
        maxLife = 20;
        life = 20;
        shards = 0;
        maxDeckCount = 20;
        clearDecks();
        inventoryItems.clear();
        boostersOwned.clear();
        equippedItems.clear();
        deckLoadouts.clear();
        deckElo.clear();
        characterFlags.clear();
        questFlags.clear();
        quests.clear();
        unseenFinishedQuests.clear();
        events.clear();
        cards.clear();
        statistic.clear();
        newCards.clear();
        autoSellCards.clear();
        autoSellNames.clear();
        favoriteCards.clear();
        AdventureEventController.clear();
        AdventureQuestController.clear();
        unsupportedCards.clear();
    }

    static public AdventurePlayer current() {
        return WorldSave.getCurrentSave().getPlayer();
    }

    private final CardPool cards = new CardPool();

    public final ItemPool<PaperCard> newCards = new ItemPool<>(PaperCard.class);
    public final ItemPool<PaperCard> autoSellCards = new ItemPool<>(PaperCard.class);
    // Card names the player never wants: their spare copies are always flagged for auto-sell.
    private final Set<String> autoSellNames = new HashSet<>();
    public final Set<PaperCard> favoriteCards = new HashSet<>();

    public void create(String n, Deck startingDeck, boolean male, int race, int avatar, boolean isFantasy,
                       boolean isUsingCustomDeck, DifficultyData difficultyData, AdventureModes adventureMode) {
        clear();
        this.adventureMode = adventureMode;
        announceFantasy = fantasyMode = isFantasy; //Set Chaos mode first.
        announceCustom = usingCustomDeck = isUsingCustomDeck;

        this.maxDeckCount = Config.instance().getConfigData().maxNumberOfDecks; // Get the MAX_DECK_COUNT from the config file
        // Sanity Check make sure the number is not insane and make sure it is at least 20
        this.maxDeckCount = Math.max(Math.min(this.maxDeckCount, 99), 20);

        clearDecks(); // Reset the empty decks to now already have the commander in the command zone.
        announceExcludedStarterCards = CardUtil.keepAllowedPrints(startingDeck);
        CanonicalPrintings.invalidateAll();
        CanonicalPrintings.convert(startingDeck, null);
        deck = startingDeck;
        decks.set(0, deck);

        cards.addAllFlat(deck.getAllCardsInASinglePool(true, true).toFlatList());

        this.difficultyData.startingLife = difficultyData.startingLife;
        this.difficultyData.startingMoney = difficultyData.startingMoney;
        this.difficultyData.startingDifficulty = difficultyData.startingDifficulty;
        this.difficultyData.name = difficultyData.name;
        this.difficultyData.spawnRank = difficultyData.spawnRank;
        this.difficultyData.enemyLifeFactor = difficultyData.enemyLifeFactor;
        this.difficultyData.sellFactor = difficultyData.sellFactor;
        this.difficultyData.shardSellRatio = difficultyData.shardSellRatio;
        this.difficultyData.goldLoss = difficultyData.goldLoss;
        this.difficultyData.lifeLoss = difficultyData.lifeLoss;

        gold = difficultyData.startingMoney;
        name = n;
        heroRace = race;
        avatarIndex = avatar;
        isFemale = !male;

        setColorIdentity(DeckProxy.getColorIdentity(deck));

        life = maxLife = difficultyData.startingLife;
        shards = difficultyData.startingShards;

        for (String s : difficultyData.startItems) {
            ItemData i = ItemListData.getItem(s);
            if (i == null)
                continue;
            inventoryItems.add(i);
        }

        onGoldChangeList.emit();
        onLifeTotalChangeList.emit();
        onShardsChangeList.emit();
    }

    public void setSelectedDeckSlot(int slot) {
        setSelectedDeckSlot(slot, true);
    }

    public void setSelectedDeckSlot(int slot, boolean switchLoadout) {
        if (slot >= 0 && slot < getDeckCount()) {
            boolean bindLoadouts = Config.instance().getSettingData().bindEquipmentLoadoutsToDecks;
            if (switchLoadout && bindLoadouts && slot != selectedDeckIndex) {
                // Save current loadout to old deck
                ensureDeckLoadoutsSize();
                deckLoadouts.set(selectedDeckIndex, new HashMap<>(equippedItems));

                // Clear current equipment
                for (ItemData item : inventoryItems) {
                    if (item != null) {
                        item.isEquipped = false;
                    }
                }
                equippedItems.clear();

                // Restore loadout for new deck (if any)
                HashMap<String, Long> newLoadout = deckLoadouts.get(slot);
                if (newLoadout != null) {
                    for (Map.Entry<String, Long> entry : newLoadout.entrySet()) {
                        ItemData item = getItemFromInventory(entry.getValue());
                        if (item != null) {
                            item.isEquipped = true;
                            equippedItems.put(entry.getKey(), entry.getValue());
                        }
                    }
                }

                onEquipmentChange.emit();
            }

            selectedDeckIndex = slot;
            deck = decks.get(selectedDeckIndex);
            setColorIdentity(DeckProxy.getColorIdentity(deck));
        }
    }

    public void updateDifficulty(DifficultyData diff) {
        maxLife = diff.startingLife + getModifiersMaxLifeBonus();
        this.difficultyData.startingShards = diff.startingShards;
        this.difficultyData.startingLife = diff.startingLife;
        this.difficultyData.startingMoney = diff.startingMoney;
        this.difficultyData.startingDifficulty = diff.startingDifficulty;
        this.difficultyData.name = diff.name;
        this.difficultyData.spawnRank = diff.spawnRank;
        this.difficultyData.enemyLifeFactor = diff.enemyLifeFactor;
        this.difficultyData.sellFactor = diff.sellFactor;
        this.difficultyData.shardSellRatio = diff.shardSellRatio;
        this.difficultyData.goldLoss = diff.goldLoss;
        this.difficultyData.lifeLoss = diff.lifeLoss;
        resetToMaxLife();
    }

    //Getters
    public int getSelectedDeckIndex() {
        return selectedDeckIndex;
    }

    public Deck getSelectedDeck() {
        return deck;
    }

    public ArrayList<ItemData> getItems() {
        return inventoryItems;
    }

    public ItemData getItemFromInventory(Long id) {
        if (id == null)
            return null;
        for (ItemData data : inventoryItems) {
            if (data == null)
                continue;
            if (id.equals(data.longID))
                return data;
        }
        return null;
    }

    public ItemData getEquippedItem(Long id) {
        if (id == null)
            return null;
        for (ItemData data : inventoryItems) {
            if (data == null)
                continue;
            if (id.equals(data.longID) && data.isEquipped)
                return data;
        }
        return null;
    }

    public Array<Deck> getBoostersOwned() {
        return boostersOwned;
    }

    public Deck getDeck(int index) {
        return decks.get(index);
    }

    public CardPool getCards() {
        return cards;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Boolean isFemale() {
        return isFemale;
    }
    
    public float getWorldPosX() {
        return worldPosX;
    }

    public float getWorldPosY() {
        return worldPosY;
    }

    public int getGold() {
        return gold;
    }

    public int getLife() {
        return life;
    }

    public AdventureModes getAdventureMode(){
        return adventureMode;
    }

    /** @return the chosen modifiers by name, each with its setting */
    public Map<String, String> getModifiers() {
        return Collections.unmodifiableMap(modifiers);
    }

    public void setModifiers(Map<String, String> chosen) {
        int oldMaxLifeBonus = getModifiersMaxLifeBonus();
        modifiers.clear();
        modifiers.putAll(chosen);
        gold = Math.min(gold, getMaxGold());
        onGoldChangeList.emit();
        changeMaxLifeAndLife(getModifiersMaxLifeBonus() - oldMaxLifeBonus);
    }

    private int getModifiersMaxLifeBonus() {
        return getActiveModifiers().stream().mapToInt(modifier -> modifier.maxLifeBonus).sum();
    }

    /** Takes the max life the chosen modifiers cost for losing a fight. */
    public void loseModifierMaxLife() {
        changeMaxLifeAndLife(-getActiveModifiers().stream().mapToInt(modifier -> modifier.maxLifeLostOnDefeat).sum());
    }

    /** Changes max life and life by the same amount, keeping both at 1 or more. */
    private void changeMaxLifeAndLife(int amount) {
        if (amount == 0)
            return;
        maxLife = Math.max(1, maxLife + amount);
        life = Math.max(1, life + amount);
        onLifeTotalChangeList.emit();
    }

    /** @return the most gold the chosen modifiers let the player hold, or Integer.MAX_VALUE when none sets a limit */
    private int getMaxGold() {
        return getActiveModifiers().stream().filter(modifier -> modifier.maxGold >= 0)
                .mapToInt(modifier -> modifier.maxGold).min().orElse(Integer.MAX_VALUE);
    }

    /** @return how much more gold the player can gain, or Integer.MAX_VALUE when no modifier limits it */
    public int getGoldRoom() {
        int max = getMaxGold();
        return max == Integer.MAX_VALUE ? max : Math.max(0, max - gold);
    }

    /** @return whether any chosen modifier has the rule */
    public boolean hasModifierRule(Predicate<ModifierData> rule) {
        return getActiveModifiers().stream().anyMatch(rule);
    }

    /** @return whether every chosen RarityLimit and ColorLimit modifier allows the card */
    public boolean modifiersAllowCard(PaperCard card) {
        return getActiveModifiers().stream().allMatch(modifier -> modifier.allowedCards(modifiers.get(modifier.name)).test(card));
    }

    /** @return the plane's modifiers that this run has turned on, in the plane's order */
    public List<ModifierData> getActiveModifiers() {
        List<ModifierData> active = new ArrayList<>();
        ModifierData[] all = Config.instance().getConfigData().modifiers;
        if (all == null)
            return active;
        for (ModifierData modifier : all) {
            if (modifiers.containsKey(modifier.name))
                active.add(modifier);
        }
        return active;
    }

    /** @return each chosen modifier with its setting and description, or its duel effect when it has no description */
    public String getModifiersDescription() {
        StringBuilder text = new StringBuilder();
        for (ModifierData modifier : getActiveModifiers()) {
            String value = modifier.describeValue(modifiers.get(modifier.name));
            text.append(modifier.name);
            if (!value.isEmpty())
                text.append(" (").append(value).append(")");
            text.append("\n");
            if (modifier.description != null)
                text.append(modifier.description).append("\n");
            else if (modifier.effect != null)
                text.append(modifier.effect.getEnemySideDescription());
        }
        return text.toString();
    }

    public boolean isCommanderMode() {
        return adventureMode != null && adventureMode.isCommanderLike();
    }

    public int getMaxLife() {
        return maxLife;
    }

    public int getShards() {
        return shards;
    }

    public @Null EffectData getBlessing() {
        return blessing;
    }

    public Collection<Long> getEquippedItems() {
        return equippedItems.values();
    }

    public ColorSet getColorIdentity() {
        return colorIdentity;
    }

    public String getColorIdentityLong() {
        return colorIdentity.toString();
    }

    public Collection<PaperCard> getUnsupportedCards() {
        return unsupportedCards;
    }


    //Setters
    public void setWorldPosX(float worldPosX) {
        this.worldPosX = worldPosX;
    }

    public void setWorldPosY(float worldPosY) {
        this.worldPosY = worldPosY;
    }

    public void setColorIdentity(String C) {
        colorIdentity = ColorSet.fromNames(C.toCharArray());
    }

    public void setColorIdentity(ColorSet set) {
        this.colorIdentity = set;
    }

    @Override
    public void load(SaveFileData data) {
        boolean migration = false;
        clear(); // Reset player data.
        this.statistic.load(data.readSubData("statistic"));
        this.difficultyData.startingLife = data.readInt("startingLife");
        // Support for old typo
        if (data.containsKey("staringMoney")) {
            this.difficultyData.startingMoney = data.readInt("staringMoney");
        } else {
            this.difficultyData.startingMoney = data.readInt("startingMoney");
        }
        this.difficultyData.startingDifficulty = data.readBool("startingDifficulty");
        this.difficultyData.name = data.readString("difficultyName");
        this.difficultyData.enemyLifeFactor = data.readFloat("enemyLifeFactor");
        this.difficultyData.sellFactor = data.readFloat("sellFactor");
        if (this.difficultyData.sellFactor == 0)
            this.difficultyData.sellFactor = 0.2f;

        //BEGIN SPECIAL CASES
        //Previously these were not being read from or written to save files, causing defaults to appear after reload
        //Pull from config if appropriate
        DifficultyData configuredDifficulty = null;
        for (DifficultyData candidate : Config.instance().getConfigData().difficulties) {
            if (candidate.name.equals(this.difficultyData.name)) {
                configuredDifficulty = candidate;
                break;
            }
        }

        if (configuredDifficulty != null && (this.difficultyData.shardSellRatio == data.readFloat("shardSellRatio") || data.readFloat("shardSellRatio") == 0))
            this.difficultyData.shardSellRatio = configuredDifficulty.shardSellRatio;
        else
            this.difficultyData.shardSellRatio = data.readFloat("shardSellRatio");
        if (configuredDifficulty != null && !data.containsKey("goldLoss"))
            this.difficultyData.goldLoss = configuredDifficulty.goldLoss;
        else
            this.difficultyData.goldLoss = data.readFloat("goldLoss");
        if (configuredDifficulty != null && !data.containsKey("lifeLoss"))
            this.difficultyData.lifeLoss = configuredDifficulty.lifeLoss;
        else
            this.difficultyData.lifeLoss = data.readFloat("lifeLoss");
        if (configuredDifficulty != null && !data.containsKey("spawnRank"))
            this.difficultyData.spawnRank = configuredDifficulty.spawnRank;
        else
            this.difficultyData.spawnRank = data.readInt("spawnRank");
        if (configuredDifficulty != null && !data.containsKey("rewardMaxFactor"))
            this.difficultyData.rewardMaxFactor = configuredDifficulty.rewardMaxFactor;
        else
            this.difficultyData.rewardMaxFactor = data.readFloat("rewardMaxFactor");
        // END SPECIAL CASES

        name = data.readString("name");
        heroRace = data.readInt("heroRace");
        avatarIndex = data.readInt("avatarIndex");
        isFemale = data.readBool("isFemale");

        String _mode = data.readString("adventure_mode");
        if (_mode == null)
            adventureMode = AdventureModes.Standard;
        else
            adventureMode = AdventureModes.valueOf(_mode);

        if (data.containsKey("colorIdentity")) {
            String temp = data.readString("colorIdentity");
            if (temp != null)
                setColorIdentity(temp);
            else
                colorIdentity = ColorSet.WUBRG;
        } else
            colorIdentity = ColorSet.WUBRG;

        gold = data.readInt("gold");
        maxLife = data.readInt("maxLife");
        life = data.readInt("life");
        shards = data.containsKey("shards") ? data.readInt("shards") : 0;
        worldPosX = data.readFloat("worldPosX");
        worldPosY = data.readFloat("worldPosY");

        if (data.containsKey("blessing")) {
            EffectData temp = (EffectData) data.readObject("blessing");
            if (temp != null)
                blessing = temp;
        }

        if (data.containsKey("inventory")) {
            try {
                ItemData[] inv = (ItemData[]) data.readObject("inventory");
                for (int i = 0; i < inv.length; i++) {
                    ItemData itemData = inv[i];
                    if (itemData != null) {
                        inventoryItems.add(itemData);
                    }
                }
            } catch (Exception ignored) {
                migration = true;
                // migrate from string..
                try {
                    String[] inv = (String[]) data.readObject("inventory");
                    // Prevent items with wrong names from getting through. Hell breaks loose if it causes null pointers.
                    // This only needs to be done on load.
                    for (int j = 0; j < inv.length; j++) {
                        String i = inv[j];
                        ItemData itemData = ItemListData.getItem(i);
                        if (itemData != null) {
                            inventoryItems.add(itemData);
                        } else {
                            System.err.printf("Cannot find item name %s\n", i);
                            // Allow official© permission for the player to get a refund. We will allow it this time.
                            // TODO: Divine retribution if the player refunds too much. Use the orbital laser cannon.
                            System.out.println("Developers have blessed you! You are allowed to cheat the cost of the item back!");
                        }
                    }
                } catch (Exception e) {
                    //shouldn't crash if coming from string...
                    e.printStackTrace();
                }
            }
        }
        if (data.containsKey("equippedSlots") && data.containsKey("equippedItems")) {
            try {
                String[] slots = (String[]) data.readObject("equippedSlots");
                Long[] items = (Long[]) data.readObject("equippedItems");

                assert (slots.length == items.length);
                // Prevent items with wrong names. If it triggered in inventory, it'll trigger here as well.
                for (int i = 0; i < slots.length; i++) {
                    ItemData itemData = getItemFromInventory(items[i]);
                    if (itemData != null) {
                        if (itemData.longID == null)
                            itemData = itemData.clone();
                        if (itemData.longID != null) {
                            itemData.isEquipped = true;
                            equippedItems.put(slots[i], itemData.longID);
                        } else {
                            itemData.isEquipped = false;
                            System.err.println("Missing ID: " + itemData.name);
                        }
                    }
                }
            } catch (Exception ignored) {}
        }
        if (data.containsKey("boosters")) {
            Deck[] decks = (Deck[]) data.readObject("boosters");
            if (decks != null) {
                for (Deck d : decks) {
                    if (d != null && !d.isEmpty()) {
                        boostersOwned.add(d);
                    } else {
                        System.err.printf("Null or empty booster %s\n", d);
                        System.out.println("You have an empty booster pack in your inventory.");
                    }
                }
            } else {
                System.err.println("Deck[] is null! [boosters]");
            }
        }

        deck = new Deck(data.readString("deckName"));
        CardPool deckCards = CardPool.fromCardList(Lists.newArrayList((String[]) data.readObject("deckCards")));
        deck.getMain().addAll(deckCards.getFilteredPool(isValid));
        unsupportedCards.addAll(deckCards.getFilteredPool(isUnsupported).toFlatList());
        if (data.containsKey("sideBoardCards")) {
            CardPool sideBoardCards = CardPool.fromCardList(Lists.newArrayList((String[]) data.readObject("sideBoardCards")));
            deck.getOrCreate(DeckSection.Sideboard).addAll(sideBoardCards.getFilteredPool(isValid));
            unsupportedCards.addAll(sideBoardCards.getFilteredPool(isUnsupported).toFlatList());
        }
        if (data.containsKey("attractionDeckCards")) {
            CardPool attractionDeckCards = CardPool.fromCardList(List.of((String[]) data.readObject("attractionDeckCards")));
            deck.getOrCreate(DeckSection.Attractions).addAll(attractionDeckCards.getFilteredPool(isValid));
            unsupportedCards.addAll(attractionDeckCards.getFilteredPool(isUnsupported).toFlatList());
        }
        if (data.containsKey("contraptionDeckCards")) {//TODO: Generalize this. Can't we just serialize the whole deck?
            CardPool contraptionDeckCards = CardPool.fromCardList(List.of((String[]) data.readObject("contraptionDeckCards")));
            deck.getOrCreate(DeckSection.Contraptions).addAll(contraptionDeckCards.getFilteredPool(isValid));
            unsupportedCards.addAll(contraptionDeckCards.getFilteredPool(isUnsupported).toFlatList());
        }
        if (data.containsKey("commanderCards")) {
            CardPool commanderCards = CardPool.fromCardList(List.of((String[]) data.readObject("commanderCards")));
            deck.getOrCreate(DeckSection.Commander).addAll(commanderCards.getFilteredPool(isValid));
            unsupportedCards.addAll(commanderCards.getFilteredPool(isUnsupported).toFlatList());
        }
        if (data.containsKey("modifierNames") && data.containsKey("modifierValues")) {
            String[] names = (String[]) data.readObject("modifierNames");
            String[] values = (String[]) data.readObject("modifierValues");
            for (int i = 0; i < names.length; i++) {
                modifiers.put(names[i], values[i]);
            }
        }
        if (data.containsKey("characterFlagsKey") && data.containsKey("characterFlagsValue")) {
            String[] keys = (String[]) data.readObject("characterFlagsKey");
            Byte[] values = (Byte[]) data.readObject("characterFlagsValue");
            assert (keys.length == values.length);
            for (int i = 0; i < keys.length; i++) {
                characterFlags.put(keys[i], values[i]);
            }
        }

        if (data.containsKey("questFlagsKey") && data.containsKey("questFlagsValue")) {
            String[] keys = (String[]) data.readObject("questFlagsKey");
            Byte[] values = (Byte[]) data.readObject("questFlagsValue");
            assert (keys.length == values.length);
            for (int i = 0; i < keys.length; i++) {
                questFlags.put(keys[i], values[i]);
            }
        }
        if (data.containsKey("quests")) {
            quests.clear();
            Object[] q = (Object[]) data.readObject("quests");
            if (q != null) {
                for (Object itsReallyAQuest : q)
                    quests.add((AdventureQuestData) itsReallyAQuest);
            }
        }
        if (data.containsKey("unseenFinishedQuests")) {
            Object[] q = (Object[]) data.readObject("unseenFinishedQuests");
            if (q != null) {
                for (Object quest : q)
                    unseenFinishedQuests.add((AdventureQuestData) quest);
            }
        }
        if (data.containsKey("events")) {
            events.clear();
            Object[] q = (Object[]) data.readObject("events");
            if (q != null) {
                for (Object itsReallyAnEvent : q) {
                    events.add((AdventureEventData) itsReallyAnEvent);
                }
            }
        }

        // Set max deck count to either the value in the config or the current player deck count and then ensure it is bound by 20 and 99
        this.maxDeckCount = Math.min(Math.max(Math.max(data.containsKey("deckCount") ? data.readInt("deckCount") : 20, Config.instance().getConfigData().maxNumberOfDecks), 20), 99);


        // Load decks
        // Check if this save has dynamic deck count, use set-count load if not
        boolean hasDynamicDeckCount = data.containsKey("deckCount");
        if (hasDynamicDeckCount) {
            int dynamicDeckCount = data.readInt("deckCount");
            // In case the save had previously saved more decks than the current version allows (in case of the max being lowered)
            dynamicDeckCount = Math.min(maxDeckCount, dynamicDeckCount);
            for (int i = 0; i < dynamicDeckCount; i++){
                // The first x elements are pre-created
                if (i < MIN_DECK_COUNT) {
                    decks.set(i, new Deck(data.readString("deck_name_" + i)));
                }
                else {
                    decks.add(new Deck(data.readString("deck_name_" + i)));
                }
                CardPool mainCards = CardPool.fromCardList(Lists.newArrayList((String[]) data.readObject("deck_" + i)));
                decks.get(i).getMain().addAll(mainCards.getFilteredPool(isValid));
                unsupportedCards.addAll(mainCards.getFilteredPool(isUnsupported).toFlatList());
                if (data.containsKey("sideBoardCards_" + i)) {
                    CardPool sideBoardCards = CardPool.fromCardList(Lists.newArrayList((String[]) data.readObject("sideBoardCards_" + i)));
                    decks.get(i).getOrCreate(DeckSection.Sideboard).addAll(sideBoardCards.getFilteredPool(isValid));
                    unsupportedCards.addAll(sideBoardCards.getFilteredPool(isUnsupported).toFlatList());
                }
                if (data.containsKey("attractionDeckCards_" + i)) {
                    CardPool attractionCards = CardPool.fromCardList(Lists.newArrayList((String[]) data.readObject("attractionDeckCards_" + i)));
                    decks.get(i).getOrCreate(DeckSection.Attractions).addAll(attractionCards.getFilteredPool(isValid));
                    unsupportedCards.addAll(attractionCards.getFilteredPool(isUnsupported).toFlatList());
                }
                if (data.containsKey("contraptionDeckCards_" + i)) {
                    CardPool contraptionCards = CardPool.fromCardList(Lists.newArrayList((String[]) data.readObject("contraptionDeckCards_" + i)));
                    decks.get(i).getOrCreate(DeckSection.Contraptions).addAll(contraptionCards.getFilteredPool(isValid));
                    unsupportedCards.addAll(contraptionCards.getFilteredPool(isUnsupported).toFlatList());
                }
                if (data.containsKey("commanderCards_" + i)) {
                    CardPool commanderCards = CardPool.fromCardList(List.of((String[]) data.readObject("commanderCards_" + i)));
                    decks.get(i).getOrCreate(DeckSection.Commander).addAll(commanderCards.getFilteredPool(isValid));
                    unsupportedCards.addAll(commanderCards.getFilteredPool(isUnsupported).toFlatList());
                }
            }
            // In case we allow removing decks from the deck selection GUI, populate up to the minimum
            for (int i = dynamicDeckCount++; i < MIN_DECK_COUNT; i++) {
                decks.set(i, new Deck(Forge.getLocalizer().getMessage("lblEmptyDeck")));
            }
        // Legacy load
        } else {
            for (int i = 0; i < MIN_DECK_COUNT; i++) {
                if (!data.containsKey("deck_name_" + i)) {
                    if (i == 0) decks.set(i, deck);
                    else decks.set(i, new Deck(Forge.getLocalizer().getMessage("lblEmptyDeck")));
                    continue;
                }
                decks.set(i, new Deck(data.readString("deck_name_" + i)));
                CardPool mainCards = CardPool.fromCardList(Lists.newArrayList((String[]) data.readObject("deck_" + i)));
                decks.get(i).getMain().addAll(mainCards.getFilteredPool(isValid));
                unsupportedCards.addAll(mainCards.getFilteredPool(isUnsupported).toFlatList());
                if (data.containsKey("sideBoardCards_" + i)) {
                    CardPool sideBoardCards = CardPool.fromCardList(Lists.newArrayList((String[]) data.readObject("sideBoardCards_" + i)));
                    decks.get(i).getOrCreate(DeckSection.Sideboard).addAll(sideBoardCards.getFilteredPool(isValid));
                    unsupportedCards.addAll(sideBoardCards.getFilteredPool(isUnsupported).toFlatList());
                }
                if (data.containsKey("commanderCards_" + i)) {
                    CardPool commanderCards = CardPool.fromCardList(List.of((String[]) data.readObject("commanderCards_" + i)));
                    decks.get(i).getOrCreate(DeckSection.Commander).addAll(commanderCards.getFilteredPool(isValid));
                    unsupportedCards.addAll(commanderCards.getFilteredPool(isUnsupported).toFlatList());
                }
            }
        }

        // Load deck loadouts (equipment tied to each deck)
        for (int i = 0; i < getDeckCount(); i++) {
            HashMap<String, Long> loadout = null;
            if (data.containsKey("deckLoadout_slots_" + i) && data.containsKey("deckLoadout_items_" + i)) {
                try {
                    String[] loadoutSlots = (String[]) data.readObject("deckLoadout_slots_" + i);
                    Long[] loadoutItems = (Long[]) data.readObject("deckLoadout_items_" + i);
                    if (loadoutSlots.length == loadoutItems.length) {
                        loadout = new HashMap<>();
                        for (int j = 0; j < loadoutSlots.length; j++) {
                            loadout.put(loadoutSlots[j], loadoutItems[j]);
                        }
                    }
                } catch (Exception ignored) {}
            }
            deckLoadouts.add(loadout);
        }

        //custom: deck Elo, absent in older saves (and for decks never played): 1500 with 0 games
        deckElo.clear();
        for (int i = 0; i < getDeckCount(); i++) {
            int[] elo = null;
            if (data.containsKey("deckElo_" + i) && data.containsKey("deckEloGames_" + i))
                elo = new int[]{data.readInt("deckElo_" + i), data.readInt("deckEloGames_" + i)};
            deckElo.add(elo);
        }

        // Use false to skip loadout switching during load (equippedItems already loaded correctly above)
        setSelectedDeckSlot(data.readInt("selectedDeckIndex"), false);
        CardPool cardPool = CardPool.fromCardList(Lists.newArrayList((String[]) data.readObject("cards")));
        cards.addAll(cardPool.getFilteredPool(isValid));
        unsupportedCards.addAll(cardPool.getFilteredPool(isUnsupported).toFlatList());

        if (data.containsKey("newCards")) {
            InventoryItem[] items = (InventoryItem[]) data.readObject("newCards");
            for (InventoryItem item : items) {
                if (item instanceof PaperCard pc) {
                    if (isUnsupported.test(pc))
                        unsupportedCards.add(pc);
                    else
                        newCards.add(pc);
                }
            }
        }
        if (data.containsKey("noSellCards")) {
            // Legacy list of unsellable cards. Now done via CardRequest flags. Convert the corresponding cards.
            PaperCard[] items = (PaperCard[]) data.readObject("noSellCards");
            CardPool noSellPool = new CardPool();
            for (PaperCard pc : items) {
                if (isUnsupported.test(pc))
                    unsupportedCards.add(pc);
                else
                    noSellPool.add(pc);
            }
            for (Map.Entry<PaperCard, Integer> noSellEntry : noSellPool) {
                PaperCard item = noSellEntry.getKey();
                if (item == null)
                    continue;
                int totalCopies = cards.count(item);
                int noSellCopies = Math.min(noSellEntry.getValue(), totalCopies);
                if (!cards.remove(item, noSellCopies)) {
                    System.err.printf("Failed to update noSellValue flag - %s%n", item);
                    continue;
                }

                int remainingSellableCopies = totalCopies - noSellCopies;

                PaperCard noSellVersion = item.getNoSellVersion();
                cards.add(noSellVersion, noSellCopies);

                System.out.printf("Converted legacy noSellCards item - %s (%d / %d copies)%n", item, noSellCopies, totalCopies);

                // Also go through their decks and update cards there.
                for (Deck deck : decks) {
                    int inUse = 0;
                    for (Map.Entry<DeckSection, CardPool> section : deck) {
                        CardPool pool = section.getValue();
                        inUse += pool.count(item);
                        if(inUse > remainingSellableCopies) {
                            int toConvert = inUse - remainingSellableCopies;
                            pool.remove(item, toConvert);
                            pool.add(noSellVersion, toConvert);
                            System.out.printf("- Converted %d copies in deck - %s/%s%n", toConvert, deck.getName(), section.getKey());
                        }
                    }
                }

            }
        }
        if (data.containsKey("autoSellCards")) {
            PaperCard[] items = (PaperCard[]) data.readObject("autoSellCards");
            for (PaperCard pc : items) {
                if (isUnsupported.test(pc))
                    unsupportedCards.add(pc);
                else
                    autoSellCards.add(pc);
            }
        }
        if (data.containsKey("autoSellNames")) {
            String[] names = (String[]) data.readObject("autoSellNames");
            if (names != null)
                autoSellNames.addAll(Arrays.asList(names));
        }
        if (data.containsKey("favoriteCards")) {
            PaperCard[] items = (PaperCard[]) data.readObject("favoriteCards");
            for (PaperCard pc : items) {
                if (isUnsupported.test(pc))
                    unsupportedCards.add(pc);
                else
                    favoriteCards.add(pc);
            }
        }

        fantasyMode = data.containsKey("fantasyMode") && data.readBool("fantasyMode");
        announceFantasy = data.containsKey("announceFantasy") && data.readBool("announceFantasy");
        usingCustomDeck = data.containsKey("usingCustomDeck") && data.readBool("usingCustomDeck");
        announceCustom = data.containsKey("announceCustom") && data.readBool("announceCustom");
        announceExcludedStarterCards = data.containsKey("announceExcludedStarterCards") && data.readBool("announceExcludedStarterCards");
        if (migration) {
            getCurrentGameStage().setExtraAnnouncement(Forge.getLocalizer().getMessage("lblDataMigrationMsg"));
        }

        // One printing per card name: older saves hold many printings of the same card, merged here for good
        CanonicalPrintings.invalidateAll();
        convertToCanonicalPrintings(null);
        // Copies beyond what is worth owning (e.g. a 5th copy) are sold on the next shop visit
        flagUnwantedCopiesInCollection();

        RewardData.invalidateCardPool();
        onLifeTotalChangeList.emit();
        onShardsChangeList.emit();
        onGoldChangeList.emit();
        onBlessing.emit();
    }

    @Override
    public SaveFileData save() {
        SaveFileData data = new SaveFileData();

        data.store("statistic", this.statistic.save());
        data.store("startingLife", this.difficultyData.startingLife);
        data.store("startingMoney", this.difficultyData.startingMoney);
        data.store("startingDifficulty", this.difficultyData.startingDifficulty);
        data.store("difficultyName", this.difficultyData.name);
        data.store("enemyLifeFactor", this.difficultyData.enemyLifeFactor);
        data.store("sellFactor", this.difficultyData.sellFactor);
        data.store("shardSellRatio", this.difficultyData.shardSellRatio);
        data.store("goldLoss", this.difficultyData.goldLoss);
        data.store("lifeLoss", this.difficultyData.lifeLoss);
        data.store("spawnRank", this.difficultyData.spawnRank);
        data.store("rewardMaxFactor", this.difficultyData.rewardMaxFactor);

        data.store("name", name);
        data.store("heroRace", heroRace);
        data.store("avatarIndex", avatarIndex);
        data.store("isFemale", isFemale);
        data.store("colorIdentity", colorIdentity.getColor());

        data.store("adventure_mode", adventureMode.toString());

        data.store("fantasyMode", fantasyMode);
        data.store("announceFantasy", announceFantasy);
        data.store("usingCustomDeck", usingCustomDeck);
        data.store("announceCustom", announceCustom);
        data.store("announceExcludedStarterCards", announceExcludedStarterCards);

        data.store("worldPosX", worldPosX);
        data.store("worldPosY", worldPosY);
        data.store("gold", gold);
        data.store("life", life);
        data.store("maxLife", maxLife);
        data.store("shards", shards);
        data.store("deckName", deck.getName());

        data.storeObject("inventory", inventoryItems.toArray(new ItemData[0]));

        ArrayList<String> slots = new ArrayList<>();
        ArrayList<Long> items = new ArrayList<>();
        for (Map.Entry<String, Long> entry : equippedItems.entrySet()) {
            slots.add(entry.getKey());
            items.add(entry.getValue());
        }
        data.storeObject("equippedSlots", slots.toArray(new String[0]));
        data.storeObject("equippedItems", items.toArray(new Long[0]));

        data.storeObject("boosters", boostersOwned.toArray(Deck.class));

        data.storeObject("blessing", blessing);

        // Save character flags.
        ArrayList<String> characterFlagsKey = new ArrayList<>();
        ArrayList<Byte> characterFlagsValue = new ArrayList<>();
        for (Map.Entry<String, Byte> entry : characterFlags.entrySet()) {
            characterFlagsKey.add(entry.getKey());
            characterFlagsValue.add(entry.getValue());
        }
        data.storeObject("modifierNames", modifiers.keySet().toArray(new String[0]));
        data.storeObject("modifierValues", modifiers.values().toArray(new String[0]));
        data.storeObject("characterFlagsKey", characterFlagsKey.toArray(new String[0]));
        data.storeObject("characterFlagsValue", characterFlagsValue.toArray(new Byte[0]));

        // Save quest flags.
        ArrayList<String> questFlagsKey = new ArrayList<>();
        ArrayList<Byte> questFlagsValue = new ArrayList<>();
        for (Map.Entry<String, Byte> entry : questFlags.entrySet()) {
            questFlagsKey.add(entry.getKey());
            questFlagsValue.add(entry.getValue());
        }
        data.storeObject("questFlagsKey", questFlagsKey.toArray(new String[0]));
        data.storeObject("questFlagsValue", questFlagsValue.toArray(new Byte[0]));
        data.storeObject("quests", quests.toArray());
        data.storeObject("unseenFinishedQuests", unseenFinishedQuests.toArray());
        data.storeObject("events", events.toArray());

        data.storeObject("deckCards", deck.getMain().toCardList("\n").split("\n"));
        if (deck.get(DeckSection.Sideboard) != null)
            data.storeObject("sideBoardCards", deck.get(DeckSection.Sideboard).toCardList("\n").split("\n"));
        if (deck.get(DeckSection.Attractions) != null)
            data.storeObject("attractionDeckCards", deck.get(DeckSection.Attractions).toCardList("\n").split("\n"));
        if (deck.get(DeckSection.Contraptions) != null)
            data.storeObject("contraptionDeckCards", deck.get(DeckSection.Contraptions).toCardList("\n").split("\n"));
        if (deck.get(DeckSection.Commander) != null)
            data.storeObject("commanderCards", deck.get(DeckSection.Commander).toCardList("\n").split("\n"));

        // save decks dynamically
        data.store("deckCount", getDeckCount());
        for (int i = 0; i < getDeckCount(); i++) {
            data.store("deck_name_" + i, decks.get(i).getName());
            data.storeObject("deck_" + i, decks.get(i).getMain().toCardList("\n").split("\n"));
            if (decks.get(i).get(DeckSection.Sideboard) != null)
                data.storeObject("sideBoardCards_" + i, decks.get(i).get(DeckSection.Sideboard).toCardList("\n").split("\n"));
            if (decks.get(i).get(DeckSection.Attractions) != null)
                data.storeObject("attractionDeckCards_" + i, decks.get(i).get(DeckSection.Attractions).toCardList("\n").split("\n"));
            if (decks.get(i).get(DeckSection.Contraptions) != null)
                data.storeObject("contraptionDeckCards_" + i, decks.get(i).get(DeckSection.Contraptions).toCardList("\n").split("\n"));
            if (decks.get(i).get(DeckSection.Commander) != null)
                data.storeObject("commanderCards_" + i, decks.get(i).get(DeckSection.Commander).toCardList("\n").split("\n"));
        }

        // Save deck loadouts (equipment tied to each deck)
        // First, save current equipment to current deck's loadout
        ensureDeckLoadoutsSize();
        deckLoadouts.set(selectedDeckIndex, new HashMap<>(equippedItems));
        for (int i = 0; i < getDeckCount(); i++) {
            HashMap<String, Long> loadout = i < deckLoadouts.size() ? deckLoadouts.get(i) : null;
            if (loadout != null) {
                ArrayList<String> loadoutSlots = new ArrayList<>();
                ArrayList<Long> loadoutItems = new ArrayList<>();
                for (Map.Entry<String, Long> entry : loadout.entrySet()) {
                    loadoutSlots.add(entry.getKey());
                    loadoutItems.add(entry.getValue());
                }
                data.storeObject("deckLoadout_slots_" + i, loadoutSlots.toArray(new String[0]));
                data.storeObject("deckLoadout_items_" + i, loadoutItems.toArray(new Long[0]));
            }
        }

        //custom: deck Elo, only for decks that have played
        for (int i = 0; i < getDeckCount(); i++) {
            int[] elo = i < deckElo.size() ? deckElo.get(i) : null;
            if (elo != null) {
                data.store("deckElo_" + i, elo[0]);
                data.store("deckEloGames_" + i, elo[1]);
            }
        }

        data.store("selectedDeckIndex", selectedDeckIndex);
        data.storeObject("cards", cards.toCardList("\n").split("\n"));

        data.storeObject("newCards", newCards.toFlatList().toArray(new PaperCard[0]));
        data.storeObject("autoSellCards", autoSellCards.toFlatList().toArray(new PaperCard[0]));
        data.storeObject("autoSellNames", autoSellNames.toArray(new String[0]));
        data.storeObject("favoriteCards", favoriteCards.toArray(new PaperCard[0]));

        return data;
    }

    public String spriteName() {
        return HeroListData.instance().getHero(heroRace, isFemale);
    }

    public FileHandle sprite() {
        return Config.instance().getFile(HeroListData.instance().getHero(heroRace, isFemale));
    }

    public TextureRegion avatar() {
        return HeroListData.instance().getAvatar(heroRace, isFemale, avatarIndex);
    }

    public String raceName() {
        return HeroListData.instance().getRaces().get(Current.player().heroRace);
    }

    public GameStage getCurrentGameStage() {
        if (MapStage.getInstance().isInMap())
            return MapStage.getInstance();
        return WorldStage.getInstance();
    }

    public void addStatusMessage(String iconName, String message, Integer itemCount, float x, float y) {
        String symbol = itemCount == null || itemCount < 0 ? "" : " +";
        String icon = iconName == null ? "" : "[+" + iconName + "]";
        String count = itemCount == null ? "" : String.valueOf(itemCount);
        TextraLabel actor = Controls.newTextraLabel("[%95]" + icon + "[WHITE]" + symbol + count + " " + message);
        actor.setPosition(x, y);
        actor.addAction(Actions.sequence(
                Actions.parallel(Actions.moveBy(0f, 5f, 3f), Actions.fadeIn(2f)),
                Actions.hide(),
                Actions.removeActor())
        );
        getCurrentGameStage().addActor(actor);
    }

    public void addCard(PaperCard card) {
        addCard(card, 1);
    }

    public void addCard(PaperCard card, int amount) {
        card = CanonicalPrintings.canonical(card);
        cards.add(card, amount);
        newCards.add(card, amount);
        flagUnwantedCopies(card);
    }

    public void addCards(ItemPool<PaperCard> cardPool) {
        for (Map.Entry<PaperCard, Integer> entry : cardPool) {
            PaperCard card = CanonicalPrintings.canonical(entry.getKey());
            cards.add(card, entry.getValue());
            newCards.add(card, entry.getValue());
            flagUnwantedCopies(card);
        }
    }

    /** Copies of a card worth owning when its rules set no other limit. */
    public static final int DEFAULT_COPY_LIMIT = 4;

    /**
     * The most copies of this card worth owning, from the deck construction rules:
     * unlimited for basic lands and "any number" cards, the card's own number when it sets one
     * (e.g. 7 for Seven Dwarves, 9 for Nazgul), otherwise 4.
     */
    public static int getCopyLimit(PaperCard card) {
        if (DeckFormat.canHaveAnyNumberOf(card))
            return Integer.MAX_VALUE;
        Integer specific = DeckFormat.canHaveSpecificNumberInDeck(card);
        if (specific != null && specific > 0)
            return specific;
        return DEFAULT_COPY_LIMIT;
    }

    /**
     * Copies owned of this card name, across all printings, including copies flagged for auto-sell.
     */
    public int countOwnedByName(String name) {
        return name == null ? 0 : cards.countByName(name);
    }

    /**
     * Whether the player already owns as many copies of this card as are worth owning.
     */
    public boolean isCopyLimitReached(PaperCard card) {
        if (card == null)
            return false;
        int limit = getCopyLimit(card);
        return limit != Integer.MAX_VALUE && countOwnedByName(card.getName()) >= limit;
    }

    /**
     * Flags one more copy of this card for auto-sell, as long as one of that name is not flagged yet.
     */
    public void flagForAutoSell(PaperCard card) {
        card = CanonicalPrintings.canonical(card);
        if (cards.countByName(card.getName()) > countFlaggedByName(card.getName()))
            flagCopies(Collections.singletonList(card), 1);
    }

    /**
     * Whether the player marked this card name as "always auto-sell".
     */
    public boolean isAutoSellName(String name) {
        return name != null && autoSellNames.contains(name);
    }

    public Set<String> getAutoSellNames() {
        return Collections.unmodifiableSet(autoSellNames);
    }

    /**
     * Marks or unmarks a card name as "always auto-sell".
     * Marking flags every spare copy of that name (copies not needed by any deck) for auto-sell,
     * and later copies of that name are flagged as they enter the collection.
     * Unmarking returns all flagged copies of that name to the collection.
     */
    public void setAutoSellName(String name, boolean on) {
        if (name == null)
            return;
        if (on) {
            autoSellNames.add(name);
            for (Map.Entry<PaperCard, Integer> entry : cards) {
                if (name.equals(entry.getKey().getName())) {
                    flagUnwantedCopies(entry.getKey());
                    break; // flagging works on the whole name
                }
            }
        } else {
            autoSellNames.remove(name);
            autoSellCards.removeIf(pc -> name.equals(pc.getName()));
        }
    }

    /**
     * How many copies of a card name to keep out of auto-sell, or -1 to leave that name alone.
     * A name marked "always auto-sell" keeps only the copies its decks use; any other card keeps
     * at least its copy limit (see {@link #getCopyLimit}) and never fewer than its decks use.
     */
    private int copiesToKeep(PaperCard card, int usedInDecks) {
        if (isAutoSellName(card.getName()))
            return usedInDecks;
        int limit = getCopyLimit(card);
        if (limit == Integer.MAX_VALUE)
            return -1;
        return Math.max(limit, usedInDecks);
    }

    /**
     * Flags for auto-sell the copies of this card's name the player has no use for:
     * owned - copies to keep - copies already flagged, never negative (see {@link #copiesToKeep}).
     * Counts are by card name across all printings. Cards without sell value are never flagged.
     */
    private void flagUnwantedCopies(PaperCard card) {
        String name = card.getName();
        int keep = copiesToKeep(card, getCopiesUsedInDecksByName(name));
        if (keep < 0)
            return;
        int extra = cards.countByName(name) - keep - countFlaggedByName(name);
        if (extra <= 0)
            return;
        List<PaperCard> printings = new ArrayList<>();
        printings.add(card);
        for (Map.Entry<PaperCard, Integer> entry : cards) {
            if (name.equals(entry.getKey().getName()) && !entry.getKey().equals(card))
                printings.add(entry.getKey());
        }
        flagCopies(printings, extra);
    }

    /**
     * Flags up to {@code amount} copies of these printings for auto-sell, never more copies of a printing
     * than are owned and never a printing without sell value.
     */
    private void flagCopies(List<PaperCard> printings, int amount) {
        for (PaperCard pc : printings) {
            if (amount <= 0)
                break;
            if (pc.hasNoSellValue())
                continue;
            int n = Math.min(amount, cards.count(pc) - autoSellCards.count(pc));
            if (n > 0) {
                autoSellCards.add(pc, n);
                amount -= n;
            }
        }
    }

    private int countFlaggedByName(String name) {
        return autoSellCards.countAll(pc -> name.equals(pc.getName()));
    }

    /**
     * The most copies of this card name, across printings, used by a single deck.
     */
    private int getCopiesUsedInDecksByName(String name) {
        int copiesUsed = 0;
        for (Deck d : decks)
            copiesUsed = Math.max(copiesUsed, d.countByName(name));
        return copiesUsed;
    }

    /**
     * Flags the unwanted copies (see {@link #flagUnwantedCopies}) of every card in the collection, e.g. on load.
     * Counts every name in one pass instead of searching the collection for each name.
     */
    public void flagUnwantedCopiesInCollection() {
        Map<String, List<PaperCard>> printings = new HashMap<>();
        Map<String, Integer> owned = new HashMap<>();
        for (Map.Entry<PaperCard, Integer> entry : cards) {
            String name = entry.getKey().getName();
            printings.computeIfAbsent(name, k -> new ArrayList<>()).add(entry.getKey());
            owned.merge(name, entry.getValue(), Integer::sum);
        }
        Map<String, Integer> flagged = new HashMap<>();
        for (Map.Entry<PaperCard, Integer> entry : autoSellCards)
            flagged.merge(entry.getKey().getName(), entry.getValue(), Integer::sum);
        Map<String, Integer> used = new HashMap<>();
        for (Deck d : decks) {
            Map<String, Integer> inDeck = new HashMap<>();
            for (Map.Entry<DeckSection, CardPool> section : d) {
                for (Map.Entry<PaperCard, Integer> entry : section.getValue())
                    inDeck.merge(entry.getKey().getName(), entry.getValue(), Integer::sum);
            }
            for (Map.Entry<String, Integer> entry : inDeck.entrySet())
                used.merge(entry.getKey(), entry.getValue(), Math::max);
        }
        for (Map.Entry<String, List<PaperCard>> entry : printings.entrySet()) {
            String name = entry.getKey();
            int keep = copiesToKeep(entry.getValue().get(0), used.getOrDefault(name, 0));
            if (keep < 0)
                continue;
            int extra = owned.get(name) - keep - flagged.getOrDefault(name, 0);
            if (extra > 0)
                flagCopies(entry.getValue(), extra);
        }
    }

    /**
     * Converts the collection, every deck and the new, auto-sell and favorite cards to the canonical printings.
     * @param names the card names to convert, or null for all of them
     */
    public void convertToCanonicalPrintings(Set<String> names) {
        CanonicalPrintings.convert(cards, names);
        CanonicalPrintings.convert(newCards, names);
        CanonicalPrintings.convert(autoSellCards, names);
        CanonicalPrintings.convert(favoriteCards, names);
        for (Deck d : decks)
            CanonicalPrintings.convert(d, names);
        if (deck != null && decks.stream().noneMatch(d -> d == deck))
            CanonicalPrintings.convert(deck, names);
    }

    public void addReward(Reward reward) {
        switch (reward.getType()) {
            case Card:
                PaperCard rewardCard = CanonicalPrintings.canonical(reward.getCard());
                cards.add(rewardCard);
                newCards.add(rewardCard);
                int flaggedBefore = autoSellCards.countAll();
                if (reward.isAutoSell())
                    flagForAutoSell(rewardCard);
                flagUnwantedCopies(rewardCard);
                if (autoSellCards.countAll() != flaggedBefore)
                    refreshEditor();
                break;
            case Gold:
                addGold(reward.getCount());
                break;
            case Item:
                if (reward.getItem() != null)
                    addItem(reward.getItem().name);
                break;
            case CardPack:
                if (reward.getDeck() != null) {
                    boostersOwned.add(reward.getDeck());
                }
                break;
            case Life:
                addMaxLife(reward.getCount());
                break;
            case Shards:
                addShards(reward.getCount());
                break;
        }
    }

    private void refreshEditor() {
        AdventureDeckEditor editor = ((AdventureDeckEditor) DeckEditScene.getInstance(null).getScreen());
        if (editor != null)
            editor.refresh();
    }

    private void addGold(int goldCount) {
        gold = Math.min(gold + goldCount, getMaxGold());
        onGoldChangeList.emit();
    }

    public void onShardsChange(Runnable o) {
        onShardsChangeList.add(o);
        o.run();
    }

    public void onLifeChange(Runnable o) {
        onLifeTotalChangeList.add(o);
        o.run();
    }

    public void onPlayerChanged(Runnable o) {
        onPlayerChangeList.add(o);
        o.run();
    }

    public void onEquipmentChanged(Runnable o) {
        onEquipmentChange.add(o);
        o.run();
    }

    public void onGoldChange(Runnable o) {
        onGoldChangeList.add(o);
        o.run();
    }

    public void onBlessing(Runnable o) {
        onBlessing.add(o);
        o.run();
    }

    public boolean fullHeal() {
        if (life < maxLife) {
            resetToMaxLife();
            return true;
        }
        return false;
    }

    public void resetToMaxLife() {
        life = maxLife;
        onLifeTotalChangeList.emit();
    }

    public boolean potionOfFalseLife() {
        if (gold >= falseLifeCost() && life == maxLife) {
            life = maxLife + 2;
            gold -= falseLifeCost();
            onLifeTotalChangeList.emit();
            onGoldChangeList.emit();
            return true;
        } else {
            System.out.println("Can't afford cost of false life " + falseLifeCost());
            System.out.println("Only has this much gold " + gold);
        }
        return false;
    }

    public int falseLifeCost() {
        int ret = 200 + (int) (50 * getStatistic().winLossRatio());
        return ret < 0 ? 250 : ret;
    }

    public void heal(int amount) {
        life = Math.min(life + amount, maxLife);
        onLifeTotalChangeList.emit();
    }

    public void heal(float percent) {
        life = Math.min(life + (int) (maxLife * percent), maxLife);
        onLifeTotalChangeList.emit();
    }

    public boolean defeated() {
        // custom: no gold loss on defeat or death (the difficulty's goldLoss is ignored, it is stored in older saves)
        life = (int) (life - (maxLife * difficultyData.lifeLoss));
        onLifeTotalChangeList.emit();
        onGoldChangeList.emit();
        return life < 1;
        // If true, the player would have had 0 or less, and thus is actually "defeated" if the caller cares about it
    }

    public void win() {
        Current.player().addShards(1);
    }

    public void addMaxLife(int count) {
        maxLife += count;
        life += count;
        onLifeTotalChangeList.emit();
    }

    public void giveGold(int price) {
        takeGold(-price);
    }

    public void takeGold(int price) {
        gold = Math.min(gold - price, getMaxGold());
        onGoldChangeList.emit();
        //play sfx
        SoundSystem.instance.play(SoundEffectType.CoinsDrop, false);
    }

    public void addShards(int number) {
        takeShards(-number);
    }

    public void takeShards(int number) {
        shards -= number;
        onShardsChangeList.emit();
        //play sfx
        SoundSystem.instance.play(SoundEffectType.TakeShard, false);
    }

    public void setShards(int number) {
        boolean changed = shards != number;
        if (changed) {
            shards = number;
            onShardsChangeList.emit();
        }
    }

    public void addBlessing(EffectData bless) {
        blessing = bless;
        onBlessing.emit();
    }

    public void clearBlessing() {
        blessing = null;
        onBlessing.emit();
    }

    public boolean hasBlessing(String name) { //Checks for a named blessing.
        //It is not necessary to name all blessings, only the ones you'd want to check for.
        if (blessing == null) return false;
        return blessing.name.equals(name);
    }

    public boolean isFantasyMode() {
        return fantasyMode;
    }

    public boolean isUsingCustomDeck() {
        return usingCustomDeck;
    }

    public boolean hasAnnounceFantasy() {
        return announceFantasy;
    }

    public void clearAnnounceFantasy() {
        announceFantasy = false;
    }

    public boolean hasAnnounceCustom() {
        return announceCustom;
    }

    public void clearAnnounceCustom() {
        announceCustom = false;
    }

    public boolean hasAnnounceExcludedStarterCards() {
        return announceExcludedStarterCards;
    }

    public void clearAnnounceExcludedStarterCards() {
        announceExcludedStarterCards = false;
    }

    public boolean hasColorView() {
        for (Long id : equippedItems.values()) {
            ItemData data = getEquippedItem(id);
            if (data != null && data.effect != null && data.effect.colorView) return true;
        }
        if (blessing != null) {
            return blessing.colorView;
        }
        return false;
    }

    public ItemData getRandomEquippedItem() {
        Array<ItemData> items = new Array<>();
        for (Long id : equippedItems.values()) {
            ItemData item = getEquippedItem(id);
            if (item == null)
                continue;
            if (isHardorInsaneDifficulty()) {
                items.add(item);
            } else {
                switch (item.equipmentSlot) {
                    // limit to these for easy and normal
                    case "Boots", "Body", "Neck" -> items.add(item);
                }
            }
        }
        return items.random();
    }

    public boolean hasEquippedItem() {
        for (Long id : equippedItems.values()) {
            ItemData item = getEquippedItem(id);
            if (item == null)
                continue;
            if (isHardorInsaneDifficulty()) {
                return true;
            } else {
                switch (item.equipmentSlot) {
                    // limit to these for easy and normal
                    case "Boots", "Body", "Neck" -> {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public ItemData getEquippedAbility1() {
        for (Long id : equippedItems.values()) {
            ItemData data = getEquippedItem(id);
            if (data != null && "Ability1".equalsIgnoreCase(data.equipmentSlot)) {
                return data;
            }
        }
        return null;
    }

    public ItemData getEquippedAbility2() {
        for (Long id : equippedItems.values()) {
            ItemData data = getEquippedItem(id);
            if (data != null && "Ability2".equalsIgnoreCase(data.equipmentSlot)) {
                return data;
            }
        }
        return null;
    }

    public int bonusDeckCards() {
        int result = 0;
        for (Long id : equippedItems.values()) {
            ItemData data = getEquippedItem(id);
            if (data != null && data.effect != null && data.effect.cardRewardBonus > 0)
                result += data.effect.cardRewardBonus;
        }
        if (blessing != null) {
            if (blessing.cardRewardBonus > 0) result += blessing.cardRewardBonus;
        }
        // custom: a challenge item adds one card on top of the usual cap
        return Math.min(result, 3) + (hasChallenge() ? 1 : 0);
    }

    // ---- custom: fair item effects (never change a duel) ----

    /** Equipped item effects plus the current blessing, the sources of map/economy effects. */
    private List<EffectData> activeEffects() {
        List<EffectData> effects = new ArrayList<>();
        for (Long id : equippedItems.values()) {
            ItemData data = getEquippedItem(id);
            if (data != null && data.effect != null)
                effects.add(data.effect);
        }
        if (blessing != null)
            effects.add(blessing);
        return effects;
    }

    /** Fair duels setting: the player's items and blessings don't affect matches. */
    public static boolean isFairDuels() {
        return Config.instance().getSettingData().fairDuels;
    }

    /** Custom: whether tougher enemies may use Forge's AI-tested (Genetic AI) decks. */
    public static boolean usesGeneticEnemyDecks() {
        return Config.instance().getSettingData().geneticEnemyDecks;
    }

    /** Multiplier on enemy chase speed and notice range, 1 without stealth items (never below 0.5). */
    public float stealthFactor() {
        float factor = 1f;
        for (EffectData e : activeEffects())
            if (e.stealth > 0f && e.stealth < 1f)
                factor *= e.stealth;
        return Math.max(factor, 0.5f);
    }

    /** Life regained per walking interval on the world map. */
    public int walkHealAmount() {
        int amount = 0;
        for (EffectData e : activeEffects())
            amount += Math.max(0, e.walkHeal);
        return amount;
    }

    /** Extra card sell value as a fraction, at most +50%. */
    public float sellBonus() {
        float bonus = 0f;
        for (EffectData e : activeEffects())
            if (e.sellBonus > 0f)
                bonus += e.sellBonus;
        return Math.min(bonus, 0.5f);
    }

    /** Extra gold after a won duel, from items. */
    public int goldPerWinBonus() {
        int bonus = 0;
        for (EffectData e : activeEffects())
            bonus += Math.max(0, e.goldPerWin);
        return bonus;
    }

    /** Gold fee of the once-per-visit shop restock, 0 when no item grants it (the cheapest one wins). */
    public int shopRerollFee() {
        int fee = 0;
        for (EffectData e : activeEffects())
            if (e.shopReroll > 0 && (fee == 0 || e.shopReroll < fee))
                fee = e.shopReroll;
        return fee;
    }

    public boolean hasScouting() {
        for (EffectData e : activeEffects())
            if (e.scouting) return true;
        return false;
    }

    public boolean hasChallenge() {
        for (EffectData e : activeEffects())
            if (e.challenge) return true;
        return false;
    }

    private transient float walkHealTimer = 0f;

    /** Called while the player walks on the world map; heals walkHealAmount every interval, never above max life. */
    public void walkTick(float delta) {
        int amount = walkHealAmount();
        if (amount <= 0) {
            walkHealTimer = 0f;
            return;
        }
        walkHealTimer += delta;
        if (walkHealTimer < EffectData.WALK_HEAL_INTERVAL)
            return;
        walkHealTimer -= EffectData.WALK_HEAL_INTERVAL;
        if (life < maxLife)
            heal(amount);
    }

    public DifficultyData getDifficulty() {
        return difficultyData;
    }

    public boolean isHardorInsaneDifficulty() {
        return "Hard".equalsIgnoreCase(difficultyData.name) || "Insane".equalsIgnoreCase(difficultyData.name);
    }

    public void renameDeck(String text) {
        deck = (Deck) deck.copyTo(text);
        decks.set(selectedDeckIndex, deck);
    }

    public int cardSellPrice(PaperCard card) {
        if (card.hasNoSellValue()) {
            return 0;
        }

        int basePrice = (int) (CardUtil.getCardPrice(card) * difficultyData.sellFactor);

        if (card.isFoil()) {
            basePrice += basePrice * 20 / 100;
        }
        float bonus = sellBonus(); // custom: merchant items
        if (bonus > 0f)
            basePrice = Math.round(basePrice * (1f + bonus));

        float townPriceModifier = currentLocationChanges == null ? 1f : currentLocationChanges.getTownPriceModifier();
        return Math.min((int) (basePrice * (2.0f - townPriceModifier)), getGoldRoom());
    }

    /**
     * Sells a number of copies of a card.
     * @return the number of copies successfully sold.
     */
    public int sellCard(PaperCard card, Integer amount) {
        if (amount == null || amount < 1)
            return 0;

        int amountToSell = Math.min(amount, cards.count(card));
        int earned = performSale(card, amountToSell);

        if(earned > 0)
            giveGold(earned);
        return amountToSell;
    }

    /**
     * Sells all cards in the given card pool and adds the resulting amount of gold.
     * The given card pool will be emptied.
     */
    public void doBulkSell(ItemPool<PaperCard> cards) {
        int profit = 0;
        for (PaperCard cardToSell : cards.toFlatList()) {
            profit += AdventurePlayer.current().performSale(cardToSell, 1);
            cards.remove(cardToSell);
        }
        giveGold(profit); //do this as one transaction so as not to get multiple copies of sound effect
    }

    /**
     * Removes a number of copies of a card from the player's inventory and returns the amount of gold they sold for.
     * Does *not* update the player's gold. Can be used as part of bulk-sell operations that update the amount all at once.
     */
    private int performSale(PaperCard card, int amount) {
        int amountToSell = Math.min(amount, cards.count(card));
        if(!cards.remove(card, amountToSell))
            return 0; //Failed to sell?
        return cardSellPrice(card) * amountToSell;
    }

    public void removeItem(String name) {
        inventoryItems.stream().filter(itemData -> name.equalsIgnoreCase(itemData.name)).findFirst().ifPresent(this::removeItem);
    }

    public void removeItem(ItemData item) {
        if (item == null)
            return;
        inventoryItems.remove(item);
        if (getEquippedItems().contains(item.longID) && !inventoryItems.contains(item)) {
            item.isEquipped = false;
            getEquippedItems().remove(item.longID);
        }
    }

    public void equip(ItemData item) {
        Long itemID = equippedItems.get(item.equipmentSlot);
        if (itemID != null && itemID.equals(item.longID)) {
            item.isEquipped = false;
            equippedItems.remove(item.equipmentSlot);
        } else {
            item.isEquipped = true;
            equippedItems.put(item.equipmentSlot, item.longID);
        }
        onEquipmentChange.emit();
    }

    public Long itemInSlot(String key) {
        return equippedItems.get(key);
    }

    public float equipmentSpeed() {
        float factor = 1.0f;
        for (Long id : equippedItems.values()) {
            ItemData data = getEquippedItem(id);
            if (data != null && data.effect != null && data.effect.moveSpeed > 0.0)  //Avoid negative speeds. It would be silly.
                factor *= data.effect.moveSpeed;
        }
        if (blessing != null) { //If a blessing gives speed, take it into account.
            if (blessing.moveSpeed > 0.0)
                factor *= blessing.moveSpeed;
        }
        return factor;
    }

    public float goldModifier(boolean sale) {
        float factor = 1.0f;
        for (Long id: equippedItems.values()) {
            ItemData data = getEquippedItem(id);
            if (data != null && data.effect != null && data.effect.goldModifier > 0.0)  //Avoid negative modifiers.
                factor *= data.effect.goldModifier;
        }
        if (blessing != null) { //If a blessing gives speed, take it into account.
            if (blessing.goldModifier > 0.0)
                factor *= blessing.goldModifier;
        }
        if (sale) return Math.max(1.0f + (1.0f - factor), 2.5f);
        return Math.max(factor, 0.25f);
    }

    public float goldModifier() {
        return goldModifier(false);
    }

    public boolean hasItem(String name) {
        return inventoryItems.stream().anyMatch(itemData -> name.equalsIgnoreCase(itemData.name));
    }

    public int countItem(String name) {
        return (int) inventoryItems.stream().filter(Objects::nonNull).filter(i -> i.name.equals(name)).count();
    }

    public boolean addItem(String name) {
        return addItem(name, true);
    }
    public boolean addItem(String name, boolean updateEvent) {
        ItemData item = ItemListData.getItem(name);
        if (item == null)
            return false;
        if (item.unique && hasItem(name))
            return false;
        inventoryItems.add(item);
        if (updateEvent)
            AdventureQuestController.instance().updateItemReceived(item);
        return true;
    }

    public boolean canObtainItem(ItemData item) {
        return item != null && !(item.unique && hasItem(item.name));
    }

    public void removeAllQuestItems(){
        inventoryItems.removeIf(data -> data != null && data.questItem);
    }

    public boolean addBooster(Deck booster) {
        if (booster == null || booster.isEmpty())
            return false;
        boostersOwned.add(booster);
        return true;
    }

    public void removeBooster(Deck booster) {
        boostersOwned.removeValue(booster, true);
    }

    //Permanent character flags
    public void setCharacterFlag(String key, int value) {
        if (value != 0)
            characterFlags.put(key, (byte) value);
        else
            characterFlags.remove(key);
        AdventureQuestController.instance().updateQuestsCharacterFlag(key, value);
    }

    public void advanceCharacterFlag(String key) {
        if (characterFlags.get(key) != null) {
            characterFlags.put(key, (byte) (characterFlags.get(key) + 1));
        } else {
            characterFlags.put(key, (byte) 1);
        }
    }

    public boolean checkCharacterFlag(String key) {
        return characterFlags.get(key) != null;
    }

    public int getCharacterFlag(String key) {
        return (int) characterFlags.getOrDefault(key, (byte) 0);
    }

    // Quest functions.
    public void setQuestFlag(String key, int value) {
        if (value != 0)
            questFlags.put(key, (byte) value);
        else
            questFlags.remove(key);
        AdventureQuestController.instance().updateQuestsQuestFlag(key, value);
    }

    public void advanceQuestFlag(String key) {
        if (questFlags.get(key) != null) {
            questFlags.put(key, (byte) (questFlags.get(key) + 1));
        } else {
            questFlags.put(key, (byte) 1);
        }
    }

    public boolean checkQuestFlag(String key) {
        return questFlags.get(key) != null;
    }

    public int getQuestFlag(String key) {
        return (int) questFlags.getOrDefault(key, (byte) 0);
    }

    /**
     * Character flags that exist only to stop a quest from being offered twice. Data checks them
     * with checkCharacterFlag, so they survive a quest wipe unless cleared here: "noQuest" is the
     * New Game+ "skip the main quest" choice and hides the intro mage's main quest option, and
     * "dungeonMasterQuestGiven" gates the lair-clearing quest offered in dungeons.
     */
    private static final String[] QUEST_GATE_CHARACTER_FLAGS = {"noQuest", "dungeonMasterQuestGiven"};

    /** Forget all global quest progress so every quest can be offered again (New Game+, resetQuests) */
    public void resetQuestFlags() {
        questFlags.clear();
        for (String flag : QUEST_GATE_CHARACTER_FLAGS) {
            setCharacterFlag(flag, 0);
        }
    }

    public void addQuest(String questID, boolean isNewGame) {
        int id = Integer.parseInt(questID);
        addQuest(id, isNewGame);
    }

    public void addQuest(int questID, boolean isNewGame) {
        AdventureQuestData toAdd = AdventureQuestController.instance().generateQuest(questID);

        if (toAdd != null) {
            addQuest(toAdd, isNewGame);
        }
    }

    public void addQuest(AdventureQuestData q, boolean isNewGame) {
        //TODO: add a config flag for this
        boolean noTrackedQuests = true;
        for (AdventureQuestData existing : quests) {
            if (noTrackedQuests && existing.isTracked) {
                noTrackedQuests = false;
                break;
            }
        }
        quests.add(q);
        if (noTrackedQuests || q.autoTrack)
            AdventureQuestController.trackQuest(q);
        q.activateNextStages();
        if (!isNewGame)
            AdventureQuestController.instance().showQuestDialogs(MapStage.getInstance());
    }

    public List<AdventureQuestData> getQuests() {
        return quests;
    }

    public void addEvent(AdventureEventData e) {
        events.add(e);
    }

    public List<AdventureEventData> getEvents() {
        return events;
    }

    /**
     * Custom: enemies use their strongest deck when this returns true (arena duels; later also challenge items).
     */
    public boolean wantsStrongestEnemyDecks() {
        return forge.adventure.scene.DuelScene.instance().isArenaDuel() || hasChallenge();
    }

    public int getEnemyDeckNumber(String enemyName, int maxDecks) {
        if (maxDecks <= 1)
            return 0;
        if (wantsStrongestEnemyDecks())
            return maxDecks - 1;
        // custom: faster progression, every net win against this enemy unlocks its next (harder) deck
        return Math.min(getNetWinsAgainst(enemyName), maxDecks - 1);
    }

    /** Custom: wins minus losses against the named enemy, never below 0. */
    public int getNetWinsAgainst(String enemyName) {
        var record = statistic.getWinLossRecord().get(enemyName);
        if (record == null)
            return 0;
        return Math.max(record.getKey() - record.getValue(), 0);
    }

    public void removeQuest(AdventureQuestData quest) {
        quests.remove(quest);
    }

    public List<AdventureQuestData> getUnseenFinishedQuests() {
        return unseenFinishedQuests;
    }

    /**
     * Clears a deck by replacing the current selected deck with a new deck
     */
    public void clearDeck() {
        deck = decks.set(selectedDeckIndex, new Deck(Forge.getLocalizer().getMessage("lblEmptyDeck")));
        ensureDeckLoadoutsSize();
        deckLoadouts.set(selectedDeckIndex, null);
        resetDeckElo(selectedDeckIndex); //custom: a cleared slot starts over
    }

    /**
     * Actually removes the deck from the list of decks.
     */
    public void deleteDeck(){
        int oldIndex = selectedDeckIndex;
        this.setSelectedDeckSlot(0);
        decks.remove(oldIndex);
        if (oldIndex < deckLoadouts.size()) {
            deckLoadouts.remove(oldIndex);
        }
        if (oldIndex < deckElo.size()) //custom: the Elo moves with the decks after it
            deckElo.remove(oldIndex);
    }

    public void addDeck(){
        decks.add(new Deck(Forge.getLocalizer().getMessage("lblEmptyDeck")));
        deckLoadouts.add(null);
        resetDeckElo(decks.size() - 1); //custom
    }

    /**
     * Attempts to copy a deck to an empty slot.
     *
     * @return int - index of new copy slot, or -1 if no slot was available
     */
    public int copyDeck() {
        int i = findEmptyDeckSlot();
        if (i < 0)
            return -1;
        decks.set(i, (Deck) deck.copyTo(deck.getName() + " (" + Forge.getLocalizer().getMessage("lblCopy") + ")"));
        // Copy loadout from source deck to new slot
        ensureDeckLoadoutsSize();
        HashMap<String, Long> sourceLoadout = selectedDeckIndex < deckLoadouts.size() ? deckLoadouts.get(selectedDeckIndex) : null;
        deckLoadouts.set(i, sourceLoadout != null ? new HashMap<>(sourceLoadout) : null);
        resetDeckElo(i); //custom: the copy has not played yet
        return i;
    }

    /**
     * Puts a deck into the first empty deck slot.
     *
     * @return int - index of the slot used, or -1 if no slot was available
     */
    public int addDeckToEmptySlot(Deck newDeck) {
        int i = findEmptyDeckSlot();
        if (i < 0)
            return -1;
        CanonicalPrintings.convert(newDeck, null);
        decks.set(i, newDeck);
        resetDeckElo(i); //custom
        // The player may have the empty slot selected, so refresh the selected deck from it
        if (i == selectedDeckIndex)
            setSelectedDeckSlot(i, false);
        return i;
    }

    /** Adds deck slots up to the maximum while searching, so a returned index is always valid. */
    private int findEmptyDeckSlot() {
        if (hasModifierRule(modifier -> modifier.singleDeck))
            return isEmptyDeck(selectedDeckIndex) ? selectedDeckIndex : -1;
        for (int i = 0; i < maxDeckCount; i++) {
            if (i >= getDeckCount()) addDeck();
            if (isEmptyDeck(i))
                return i;
        }
        return -1;
    }

    private void ensureDeckLoadoutsSize() {
        while (deckLoadouts.size() < getDeckCount()) {
            deckLoadouts.add(null);
        }
    }

    /** Custom: the Elo of a deck slot, 1500 for a slot that has not played (or does not exist). */
    public int getDeckElo(int slot) {
        int[] elo = slot >= 0 && slot < deckElo.size() && slot < getDeckCount() ? deckElo.get(slot) : null;
        return elo == null ? EloRatings.START : elo[0];
    }

    /** Custom: rated adventure duels played with a deck slot. */
    public int getDeckEloGames(int slot) {
        int[] elo = slot >= 0 && slot < deckElo.size() && slot < getDeckCount() ? deckElo.get(slot) : null;
        return elo == null ? 0 : elo[1];
    }

    /** Custom: one adventure duel played with a deck slot, against an opponent rated (or estimated) opponentElo. */
    public void recordDeckResult(int slot, int opponentElo, boolean won) {
        if (slot < 0 || slot >= getDeckCount())
            return;
        ensureDeckEloSize();
        deckElo.set(slot, new int[]{EloRatings.updated(getDeckElo(slot), opponentElo, won ? 1 : 0), getDeckEloGames(slot) + 1});
    }

    private void resetDeckElo(int slot) {
        ensureDeckEloSize();
        if (slot >= 0 && slot < deckElo.size())
            deckElo.set(slot, null);
    }

    private void ensureDeckEloSize() {
        while (deckElo.size() < getDeckCount())
            deckElo.add(null);
    }

    public boolean isEmptyDeck(int deckIndex) {
        return decks.get(deckIndex).isEmpty() && decks.get(deckIndex).getName().equals(Forge.getLocalizer().getMessage("lblEmptyDeck"));
    }

    public void removeEvent(AdventureEventData completedEvent) {
        events.remove(completedEvent);
    }

    public ItemPool<PaperCard> getAutoSellCards() {
        return autoSellCards;
    }

    /**
     * Gets a list of cards that can be safely sold without taking copies out of the player's decks.
     */
    public ItemPool<PaperCard> getSellableCards() {
        ItemPool<PaperCard> sellableCards = new ItemPool<>(PaperCard.class);
        sellableCards.addAllFlat(cards.toFlatList());

        // Nosell cards used to be filtered out here. Instead we're going to replace their value with 0

        // 1a. Potentially return here if we want to give config option to sell cards from decks
        // but would need to update the decks on sell, not just the catalog

        // 2. Count max cards across all decks in excess of unsellable
        Map<PaperCard, Integer> maxCardCounts = new HashMap<>();

        for (Deck deck : decks) {
            for (final Map.Entry<PaperCard, Integer> cp : deck.getAllCardsInASinglePool(true, true)) {
                int count = cp.getValue();
                if (count > maxCardCounts.getOrDefault(cp.getKey(), 0)) {
                    maxCardCounts.put(cp.getKey(), count);
                }
            }
        }

        // 3. Remove the highest use count of each card, remainder can be sold safely
        for (PaperCard card : maxCardCounts.keySet()) {
            sellableCards.remove(card, maxCardCounts.get(card));
        }

        return sellableCards;
    }

    /**
     * Gets the number of copies of this card that the player needs to keep for their decks to remain valid.
     * Copies are shared between decks, so if one deck uses 1 copy and another deck uses 2, the player needs 2 copies.
     */
    public int getCopiesUsedInDecks(PaperCard card) {
        int copiesUsed = 0;
        for(Deck deck : decks) {
            copiesUsed = Math.max(copiesUsed, deck.count(card));
        }
        return copiesUsed;
    }

    public void removeLostCardFromPools(PaperCard card) {
        if (card.isVeryBasicLand() && !card.isFoil()) {
            return;
        }

        int leftInPool = Current.player().getCards().count(card) - 1;

        for (final Deck deck : decks) {
            int cntInDeck = deck.count(card);
            int nToRemoveFromThisDeck = cntInDeck - leftInPool;
            if (nToRemoveFromThisDeck <= 0) {
                continue;
            }

            for(DeckSection section : DeckSection.values()) {
                if (section == DeckSection.Main || deck.get(section) == null) {
                    continue;
                }
                int cntInSection = deck.get(section).count(card);
                int nToRemoveFromSection = Math.min(cntInSection, nToRemoveFromThisDeck);
                if (nToRemoveFromSection > 0) {
                    deck.get(section).remove(card, nToRemoveFromSection);
                    nToRemoveFromThisDeck -= nToRemoveFromSection;
                    if (nToRemoveFromThisDeck <= 0) {
                        break;
                    }
                }
            }

            if (nToRemoveFromThisDeck <= 0) {
                continue;
            }

            deck.getMain().remove(card, nToRemoveFromThisDeck);
        }
        Current.player().getCards().remove(card, 1);
    }

    public CardPool getCollectionCards(boolean allCards) {
        CardPool collectionCards = new CardPool();
        collectionCards.addAll(cards);
        if (!allCards) {
            collectionCards.removeAll(autoSellCards);
        }

        return collectionCards;
    }

    public void loadChanges(PointOfInterestChanges changes) {
        this.currentLocationChanges = changes;
    }
}
