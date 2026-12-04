package forge.adventure.stage;


import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.Array;
import forge.Forge;
import forge.StaticData;
import forge.adventure.character.PlayerSprite;
import forge.adventure.data.*;
import forge.adventure.pointofintrest.PointOfInterest;
import forge.adventure.scene.InnScene;
import forge.adventure.scene.InventoryScene;
import forge.adventure.util.AdventureEventController;
import forge.adventure.util.CardUtil;
import forge.adventure.util.Config;
import forge.adventure.util.Current;
import forge.adventure.util.Paths;
import forge.adventure.world.WorldSave;
import forge.card.CardEdition;
import forge.card.ColorSet;
import forge.deck.CardPool;
import forge.deck.Deck;
import forge.deck.DeckProxy;
import forge.game.GameType;
import forge.gui.FThreads;
import forge.item.PaperCard;
import forge.model.CardBlock;
import forge.model.FModel;
import forge.player.GamePlayerUtil;
import forge.screens.CoverScreen;
import forge.util.Aggregates;
import forge.util.ScreenUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ConsoleCommandInterpreter {
    private static ConsoleCommandInterpreter instance;
    Command root = new Command();
    private final ArrayList<String> matchTokenList = new ArrayList<>(32);
    private final StringBuilder completionBuilder = new StringBuilder(128);
    private static final String[] emptyStringArray = new String[0];

    static class Command {
        HashMap<String, Command> children = new HashMap<>();
        Function<String[], String> function;
    }

    public String complete(String text) {
        String[] words = splitOnSpace(text);
        Command currentCommand = root;

        completionBuilder.setLength(0);

        for (String name : words) {
            if (!currentCommand.children.containsKey(name)) {
                for (String key : currentCommand.children.keySet()) {
                    if (key.startsWith(name)) {
                        // append directly
                        completionBuilder.append(key).append(" ");
                        return completionBuilder.toString();
                    }
                }
                break;
            }
            completionBuilder.append(name).append(" ");
            currentCommand = currentCommand.children.get(name);
        }
        return text;
    }

    private String[] splitOnSpace(String text) {
        matchTokenList.clear();

        Pattern regex = Pattern.compile("[^\\s\"']+|\"([^\"]*)\"|'([^']*)'");
        Matcher regexMatcher = regex.matcher(text);
        while (regexMatcher.find()) {
            if (regexMatcher.group(1) != null) {
                matchTokenList.add(regexMatcher.group(1));
            } else if (regexMatcher.group(2) != null) {
                matchTokenList.add(regexMatcher.group(2));
            } else {
                matchTokenList.add(regexMatcher.group());
            }
        }

        // reuse
        return matchTokenList.toArray(emptyStringArray);
    }

    private static ModifierData findModifier(String name) {
        ModifierData[] modifiers = Config.instance().getConfigData().modifiers;
        if (modifiers == null)
            return null;
        for (ModifierData modifier : modifiers) {
            if (modifier.name.equalsIgnoreCase(name))
                return modifier;
        }
        return null;
    }

    /**
     * Custom: "exportgen N DIR" writes N sample decks for every generated deck template (.json) used in this
     * plane's enemies.json, built like a duel builds them (EnemyData.generateDeck, so CardUtil.getDeck with the
     * enemy's colors), as DIR/<template path, / as __, no .json>__<k>.dck, plus DIR/map.csv (File,Template). The
     * sim rates them; tools/elo-export.ps1 turns their mean into the template's Elo. Runs in the background.
     */
    private static String exportGeneratedDecks(String[] s) {
        if (s.length < 2) return "Usage: exportgen <decks per template> <output dir>";
        final int n;
        try { n = Integer.parseInt(s[0]); } catch (NumberFormatException e) { return "Not a number: " + s[0]; }
        final java.io.File dir = new java.io.File(s[1]);
        Map<String, EnemyData> templates = new java.util.TreeMap<>();
        for (EnemyData e : new Array.ArrayIterator<>(WorldData.getAllEnemies())) {
            if (e.deck == null) continue;
            for (String path : e.deck)
                if (path != null && path.endsWith(".json"))
                    templates.putIfAbsent(path, e);
        }
        if (!dir.isDirectory() && !dir.mkdirs()) return "Cannot create " + dir;
        Thread t = new Thread(() -> {
            StringBuilder map = new StringBuilder("File,Template\n");
            int written = 0, failed = 0;
            for (Map.Entry<String, EnemyData> entry : templates.entrySet()) {
                String template = entry.getKey();
                String stem = template.substring(0, template.length() - ".json".length()).replace("/", "__");
                for (int k = 1; k <= n; k++) {
                    try {
                        //a template enemy's duel: no fantasy mode, no genetic AI option (they swap in random decks)
                        Deck deck = entry.getValue().generateDeck(template, false, false);
                        String file = stem + "__" + k + ".dck";
                        deck.setName(stem + "__" + k);
                        forge.deck.io.DeckSerializer.writeDeck(deck, new java.io.File(dir, file));
                        map.append(file).append(',').append(template).append('\n');
                        written++;
                    } catch (Exception ex) {
                        failed++;
                        System.err.println("exportgen: " + template + " #" + k + ": " + ex);
                    }
                }
            }
            try {
                java.nio.file.Files.write(new java.io.File(dir, "map.csv").toPath(),
                        map.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (java.io.IOException ex) {
                System.err.println("exportgen: cannot write map.csv: " + ex);
            }
            System.out.printf("exportgen done: %d templates, %d decks written, %d failed, in %s%n",
                    templates.size(), written, failed, dir);
        }, "ExportGeneratedDecks");
        t.setDaemon(true);
        t.start();
        return "exportgen: " + templates.size() + " templates x " + n + " decks -> " + dir + " (background)";
    }

    public String command(String text) {
        String[] words = splitOnSpace(text);
        Command currentCommand = root;
        int i;

        for (i = 0; i < words.length; i++) {
            String name = words[i];
            if (!currentCommand.children.containsKey(name)) break;
            currentCommand = currentCommand.children.get(name);
        }
        if (currentCommand.function == null) {
            return "Command not found. Available commands:\n" + String.join(" ", Arrays.copyOfRange(words, 0, i)) + "\n" + String.join("\n", currentCommand.children.keySet());
        }
        String[] parameters = Arrays.copyOfRange(words, i, words.length);
        // this removes apostrophe...
        /*for (int j = 0; j < parameters.length; j++)
            parameters[j] = parameters[j].replaceAll("[\"']", "");*/
        return currentCommand.function.apply(parameters);
    }

    void registerCommand(String[] path, Function<String[], String> function) {
        if (path.length == 0) return;
        Command currentCommand = root;

        for (String name : path) {
            if (!currentCommand.children.containsKey(name))
                currentCommand.children.put(name, new Command());
            currentCommand = currentCommand.children.get(name);
        }
        currentCommand.function = function;
    }

    public static ConsoleCommandInterpreter getInstance() {
        if (instance == null)
            instance = new ConsoleCommandInterpreter();
        return instance;
    }

    GameStage currentGameStage() {
        return MapStage.getInstance().isInMap() ? MapStage.getInstance() : WorldStage.getInstance();
    }

    PlayerSprite currentSprite() {
        return currentGameStage().getPlayerSprite();
    }

    private ConsoleCommandInterpreter() {
        registerCommand(new String[]{"teleport", "to"}, s -> {
            if (s.length < 2)
                return "Command needs 2 parameters";
            try {
                int x = Integer.parseInt(s[0]);
                int y = Integer.parseInt(s[1]);
                WorldStage.getInstance().setPosition(new Vector2(x, y));
                WorldStage.getInstance().player.playEffect(Paths.EFFECT_TELEPORT, 10);
                return "teleport to (" + s[0] + "," + s[1] + ")";
            } catch (Exception e) {
                return "Exception occurred, Invalid input";
            }
        });
        registerCommand(new String[]{"teleport", "to", "poi"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: PoI name.";
            PointOfInterest poi = Current.world().findPointsOfInterest(s[0]);
            if (poi == null)
                return "PoI " + s[0] + " not found";

            Forge.advFreezePlayerControls = true;
            FThreads.invokeInEdtNowOrLater(() -> Forge.setTransitionScreen(new CoverScreen(() -> {
                Forge.advFreezePlayerControls = false;
                WorldStage.getInstance().setPosition(new Vector2(poi.getPosition().x - 16f, poi.getPosition().y + 16f));
                WorldStage.getInstance().loadPOI(poi);
                Forge.clearTransitionScreen();
            }, ScreenUtil.getInstance().takeScreenshot())));
            return "Teleported to " + s[0] + "(" + poi.getPosition() + ")";
        });
        //custom: world progression testing aids
        registerCommand(new String[]{"set", "flag"}, s -> {
            if (s.length < 2) return "Command needs 2 parameters: quest flag and value.";
            try {
                Current.player().setQuestFlag(s[0], Integer.parseInt(s[1]));
                return s[0] + " = " + Current.player().getQuestFlag(s[0]);
            } catch (Exception e) {
                return "Invalid value";
            }
        });
        registerCommand(new String[]{"progress"}, s -> {
            forge.adventure.world.WorldProgress p = forge.adventure.world.WorldProgress.get();
            return "enabled " + p.enabled() + ", midlands " + p.isOpen(2) + ", frontier " + p.isOpen(3)
                    + ", bosses " + Current.player().getQuestFlag("wpBosses") + ", castles " + Current.player().getQuestFlag("Ch1CastlesComplete")
                    + ", gates " + p.gates().size() + ", player ring " + p.ringAtPixel(currentSprite().getX(), currentSprite().getY());
        });
        registerCommand(new String[]{"dump", "map"}, s -> {
            //testing aid: writes the whole world minimap (with wards, veil and vaults) to a PNG file
            if (s.length < 1) return "Command needs 1 parameter: file path.";
            com.badlogic.gdx.graphics.PixmapIO.writePNG(com.badlogic.gdx.Gdx.files.absolute(s[0]), Current.world().getDisplayMiniMap());
            return "Wrote " + s[0];
        });
        registerCommand(new String[]{"goto", "vault"}, s -> {
            //step in front of the n-th Power 9 vault (0-8), or list them
            List<PointOfInterest> vaults = new ArrayList<>();
            for (PointOfInterest poi : Current.world().getAllPointOfInterest())
                if (forge.adventure.world.WorldProgress.isVault(poi.getData()))
                    vaults.add(poi);
            if (s.length < 1) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < vaults.size(); i++)
                    sb.append(i).append(' ').append(vaults.get(i).getData().name).append(' ').append(vaults.get(i).getPosition()).append(vaults.get(i).getActive() ? " open" : " sealed").append('\n');
                return sb.toString();
            }
            PointOfInterest poi = vaults.get(Integer.parseInt(s[0]));
            WorldStage.getInstance().setPosition(new Vector2(poi.getPosition().x + 4f, poi.getPosition().y - 30f));
            return "At " + poi.getData().name;
        });
        registerCommand(new String[]{"goto", "gate"}, s -> {
            //step just inside the n-th ward gate
            List<int[]> gates = forge.adventure.world.WorldProgress.get().gates();
            if (gates.isEmpty()) return "No gates";
            int[] g = gates.get(Math.min(gates.size() - 1, s.length < 1 ? 0 : Integer.parseInt(s[0])));
            int ts = Current.world().getTileSize();
            float cx = Current.world().getWidthInPixels() / 2f, cy = Current.world().getHeightInPixels() / 2f;
            Vector2 in = new Vector2(cx - g[0] * ts, cy - g[1] * ts).setLength(ts * 4f);
            WorldStage.getInstance().setPosition(new Vector2(g[0] * ts + in.x, g[1] * ts + in.y));
            return "Gate " + g[0] + "," + g[1] + " ring " + g[2] + " of " + gates.size();
        });
        registerCommand(new String[]{"duel"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: enemy name.";
            if (WorldStage.getInstance().spawnAtPlayer(s[0]))
                return "Duel " + s[0];
            return "Can not find enemy " + s[0];
        });
        registerCommand(new String[]{"loot"}, s -> {
            //testing aid: opens a loot screen with n random cards from the player's collection plus some gold
            int n = 4;
            try { if (s.length > 0) n = Integer.parseInt(s[0]); } catch (NumberFormatException ignored) { }
            List<PaperCard> pool = new ArrayList<>(Current.player().getCards().toFlatList());
            if (pool.isEmpty()) return "No cards to show.";
            Array<forge.adventure.util.Reward> rewards = new Array<>();
            for (int i = 0; i < n; i++)
                rewards.add(new forge.adventure.util.Reward(Aggregates.random(pool)));
            rewards.add(new forge.adventure.util.Reward(forge.adventure.util.Reward.Type.Gold, 18));
            FThreads.invokeInEdtNowOrLater(() -> {
                forge.adventure.scene.RewardScene.instance().loadRewards(rewards, forge.adventure.scene.RewardScene.Type.Loot, null);
                Forge.switchScene(forge.adventure.scene.RewardScene.instance());
            });
            return "Loot " + n;
        });
        registerCommand(new String[]{"shop"}, s -> {
            //testing aid: opens the n-th shop of the town the player is in
            if (!MapStage.getInstance().isInMap()) return "Not in a town.";
            int n = 0;
            try { if (s.length > 0) n = Integer.parseInt(s[0]); } catch (NumberFormatException ignored) { }
            int i = 0;
            for (forge.adventure.character.MapActor a : new com.badlogic.gdx.utils.Array.ArrayIterator<>(MapStage.getInstance().actors)) {
                if (a instanceof forge.adventure.character.ShopActor) {
                    if (i++ == n) {
                        forge.adventure.character.ShopActor shop = (forge.adventure.character.ShopActor) a;
                        FThreads.invokeInEdtNowOrLater(shop::onPlayerCollide);
                        return "Shop " + shop.getName();
                    }
                }
            }
            return "Only " + i + " shops here.";
        });
        registerCommand(new String[]{"spawn", "enemy"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: enemy name.";

            if (WorldStage.getInstance().spawn(s[0]))
                return "Spawn " + s[0];
            return "Can not find enemy " + s[0];
        });
        registerCommand(new String[]{"arena"}, s -> { //custom: open the current town's arena (testing)
            MapStage map = MapStage.getInstance();
            if (map == null || map.arenaJson == null) return "No arena on this map";
            ArenaData arenaData = forge.adventure.util.JSONStringLoader.parse(ArenaData.class, map.arenaJson, "");
            forge.adventure.scene.ArenaScene.instance().loadArenaData(arenaData, 0L);
            Forge.switchScene(forge.adventure.scene.ArenaScene.instance());
            return "arena opened";
        });
        registerCommand(new String[]{"exportgen"}, s -> exportGeneratedDecks(s)); //custom: Elo of generated decks
        registerCommand(new String[]{"formatcheck"}, s -> { //custom: are the format events' opponent decks legal?
            StringBuilder out = new StringBuilder();
            for (forge.adventure.data.FormatEventData ev : forge.adventure.data.FormatEventData.all()) {
                int bad = 0;
                for (forge.adventure.data.FormatEventData.Opponent op : ev.opponents) {
                    Deck d = forge.adventure.util.CardUtil.getDeck(op.deck, true, false, op.colors, false, false);
                    List<String> p = forge.adventure.util.FormatLegality.problems(d, forge.adventure.util.FormatLegality.format(ev.format));
                    if (!p.isEmpty()) {
                        bad++;
                        System.out.println("formatcheck " + ev.format + " " + op.deck + ": " + String.join("; ", p));
                    }
                }
                out.append(ev.format).append(": ").append(ev.opponents.size()).append(" decks, ").append(bad).append(" not legal\n");
            }
            System.out.print(out);
            return out.toString();
        });
        registerCommand(new String[]{"formatdeck"}, s -> { //custom: testing aid, an event deck into the selected deck slot
            if (s.length < 1) return "Command needs 1-2 parameters: format [index].";
            for (forge.adventure.data.FormatEventData ev : forge.adventure.data.FormatEventData.all()) {
                if (!ev.format.equalsIgnoreCase(s[0])) continue;
                int i = 0;
                try { if (s.length > 1) i = Integer.parseInt(s[1]); } catch (NumberFormatException ignored) { }
                forge.adventure.data.FormatEventData.Opponent op = ev.opponents.get(Math.floorMod(i, ev.opponents.size()));
                Deck d = forge.adventure.util.CardUtil.getDeck(op.deck, false, false, op.colors, false, false);
                Deck selected = Current.player().getSelectedDeck();
                selected.getMain().clear();
                selected.getMain().addAll(d.getMain());
                Current.player().addCards(d.getMain());
                return "Selected deck is now " + op.name + " (" + selected.getMain().countAll() + " cards)";
            }
            return "No event for " + s[0];
        });
        registerCommand(new String[]{"give", "gold"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Amount.";
            int amount;
            try {
                amount = Integer.parseInt(s[0]);
            } catch (Exception e) {
                return "Can not convert " + s[0] + " to number";
            }
            Current.player().giveGold(amount);
            return "Added " + amount + " gold";
        });
        registerCommand(new String[]{"give", "quest"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: QuestID";
            int ID;
            try {
                ID = Integer.parseInt(s[0]);
            } catch (Exception e) {
                return "Can not convert " + s[0] + " to number";
            }
            Current.player().addQuest(ID, false);
            return "Quest generated";
        });
        registerCommand(new String[]{"give", "shards"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Amount.";
            int amount;
            try {
                amount = Integer.parseInt(s[0]);
            } catch (Exception e) {
                return "Can not convert " + s[0] + " to number";
            }
            Current.player().addShards(amount);
            return "Added " + amount + " shards";
        });
        registerCommand(new String[]{"give", "life"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Amount.";
            int amount;
            try {
                amount = Integer.parseInt(s[0]);
            } catch (Exception e) {
                return "Can not convert " + s[0] + " to number";
            }
            Current.player().addMaxLife(amount);
            return "Added " + amount + " max life";
        });
        registerCommand(new String[]{"leave"}, s -> {
            if (!MapStage.getInstance().isInMap()) return "not on a map";
            MapStage.getInstance().exitDungeon(false, false);
            return "Got out";
        });
        registerCommand(new String[]{"debug", "collision"}, s -> {
            currentGameStage().debugCollision(true);
            return "Debug collision ON";
        });
        registerCommand(new String[]{"give", "card"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Card name.";
            PaperCard card = StaticData.instance().fetchCard(s[0]);
            if (card == null) return "Cannot find card: " + s[0];
            if (s.length >= 2) {
                try {
                    int amount = Integer.parseInt(s[1]);
                    Current.player().addCard(card, amount);
                    return String.format("Added %d cards: %s", amount, card.getName());
                } catch (NumberFormatException ignored) {
                }
            }
            Current.player().addCard(card);
            return "Added card: " + card.getName();
        });
        registerCommand(new String[]{"give", "nosell", "card"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Card name.";
            PaperCard card = StaticData.instance().fetchCard(s[0]);
            if (card == null) return "Cannot find card: " + s[0];
            if (s.length >= 2) {
                try {
                    int amount = Integer.parseInt(s[1]);
                    Current.player().addCard(card.getNoSellVersion(), amount);
                    return String.format("Added %d cards: %s", amount, card.getName());
                } catch (NumberFormatException ignored) {
                }
            }
            Current.player().addCard(card.getNoSellVersion());
            return "Added card: " + card.getName();
        });
        registerCommand(new String[]{"give", "print"}, s -> {
            if (s.length < 2) return "Command needs 2 parameters: Edition code, collector number.";
            CardEdition edition = StaticData.instance().getCardEdition(s[0]);
            if (edition == null) return "Cannot find edition: " + s[0];
            CardEdition.EditionEntry cis = edition.getCardFromCollectorNumber(s[1]);
            if (cis == null)
                return String.format("Set '%s' does not have a card with collector number '%s'.", edition.getName(), s[1]);
            PaperCard card = StaticData.instance().fetchCard(cis.name(), edition.getCode(), cis.collectorNumber());
            if (card == null) {
                //Found in the set, not supported.
                return String.format("Failed to fetch (%s, %s, %s) - Not currently supported.", cis.name(), edition.getCode(), cis.collectorNumber());
            }
            if (s.length >= 3) {
                try {
                    int amount = Integer.parseInt(s[2]);
                    Current.player().addCard(card, amount);
                    return String.format("Added %d cards: %s", amount, card.getName());
                } catch (NumberFormatException ignored) {
                }
            }
            Current.player().addCard(card);
            return "Added card: " + card.getName();
        });
        registerCommand(new String[]{"give", "set"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Edition code.";
            CardEdition edition = StaticData.instance().getCardEdition(s[0]);
            if (edition == null) return "Cannot find edition: " + s[0];

            for (CardEdition.EditionEntry entry : edition.getObtainableCards()) {
                PaperCard card = StaticData.instance().fetchCard(entry.name(), edition.getCode(), entry.collectorNumber());

                if (card != null) {
                    Current.player().addCard(card.getNoSellVersion(), 4);
                } else {
                    System.out.println("Card " + entry.name() + " (" + entry.collectorNumber() + ") does not exist.");
                }
            }

            return "Added all cards from: " + edition.getCode();
        });
        registerCommand(new String[]{"give", "boosters"}, s -> {
            if (s.length < 1)
                return "Command needs at least 1 parameter: Edition code.";
            CardEdition edition = StaticData.instance().getCardEdition(s[0]);
            if (edition == null)
                return "Cannot find edition: " + s[0];
            if (!edition.hasBoosterTemplate())
                return edition.getCode() + " doesn't have a booster template.";

            int amount = 1;
            if (s.length >= 2) {
                try {
                    amount = Integer.parseInt(s[1]);
                } catch (NumberFormatException ignored) {
                }
            }

            for (int i = 0; i < amount; i++) {
                Current.player().addBooster(AdventureEventController.instance().generateBooster(edition.getCode()));
            }

            return "Added " + amount + " " + edition.getCode() + " booster(s)";
        });
        registerCommand(new String[]{"clearnosell"}, s -> {
            CardPool cards = Current.player().getCards();
            for (PaperCard c : cards.getFilteredPool(c -> c.getMarkedFlags().noSellValue).toFlatList()) {
                cards.remove(c);
            }
            return "Removed all no-sell flagged cards.";
        });
        registerCommand(new String[]{"sanitize", "editions"}, s -> {
            ConfigData configData = Config.instance().getConfigData();
            if (configData.allowedEditions == null || configData.allowedEditions.length == 0)
                return "No allowedEditions configured for this plane.";
            int replaced = CardUtil.sanitizeCardPool(Current.player().getCards());
            for (int i = 0; i < Current.player().getDeckCount(); i++) {
                Deck d = Current.player().getDeck(i);
                for (java.util.Map.Entry<forge.deck.DeckSection, CardPool> section : d) {
                    replaced += CardUtil.sanitizeCardPool(section.getValue());
                }
            }
            if (replaced == 0)
                return "All cards already from allowed editions.";
            return "Replaced " + replaced + " card(s) with allowed edition printings.";
        });
        registerCommand(new String[]{"give", "item"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Item name.";
            if (Current.player().addItem(s[0])) {
                if (s[0].contains("Key"))
                    GameHUD.getInstance().updateKeys();
                return "Added item " + s[0] + ".";
            }
            return "Cannot find item " + s[0];
        });
        registerCommand(new String[]{"goto", "enemy"}, s -> { //custom: step onto the nearest enemy of a map (testing)
            if (!MapStage.getInstance().isInMap()) return "Only in a map";
            PlayerSprite player = currentSprite();
            forge.adventure.character.EnemySprite nearest = null;
            float best = Float.MAX_VALUE;
            for (forge.adventure.character.MapActor a : new Array.ArrayIterator<>(MapStage.getInstance().actors)) {
                if (!(a instanceof forge.adventure.character.EnemySprite)) continue;
                float d = Vector2.dst2(a.getX(), a.getY(), player.getX(), player.getY());
                if (d < best) { best = d; nearest = (forge.adventure.character.EnemySprite) a; }
            }
            if (nearest == null) return "No enemy here";
            player.setPosition(nearest.getX(), nearest.getY());
            return "Stepped onto " + nearest.getName() + " (Elo " + nearest.getEloText(false, true) + ")";
        });
        registerCommand(new String[]{"equip"}, s -> { //custom: equip or unequip an owned item (testing)
            if (s.length < 1) return "Command needs 1 parameter: Item name.";
            for (ItemData item : Current.player().getItems()) {
                if (item.name.equalsIgnoreCase(s[0]) && item.equipmentSlot != null && !item.equipmentSlot.isEmpty()) {
                    Current.player().equip(item);
                    return (item.isEquipped ? "Equipped " : "Unequipped ") + item.name;
                }
            }
            return "No equippable item " + s[0];
        });
        registerCommand(new String[]{"fullHeal"}, s -> {
            Current.player().fullHeal();
            currentSprite().playEffect(Paths.EFFECT_HEAL);
            return "Player fully healed. Health set to " + Current.player().getLife() + ".";
        });
        registerCommand(new String[]{"listPOI"}, s -> {
            ArrayList<String> poiNames = new ArrayList<>();
            List<BiomeData> biomeData = WorldSave.getCurrentSave().getWorld().getData().GetBiomes();
            for (BiomeData data : biomeData) {
                for (PointOfInterestData poi : data.getPointsOfInterest())
                    poiNames.add(poi.name + " - " + poi.type);
            }
            System.out.println("POI Names - Types\n" + String.join("\n", poiNames));
            return "POI lists dumped to stdout.";
        });
        registerCommand(new String[]{"modifier", "list"}, s -> {
            ModifierData[] modifiers = Config.instance().getConfigData().modifiers;
            if (modifiers == null || modifiers.length == 0)
                return "This plane has no modifiers.";
            StringBuilder text = new StringBuilder();
            for (ModifierData modifier : modifiers) {
                String value = Current.player().getModifiers().get(modifier.name);
                text.append(modifier.name).append(": ");
                if (value == null)
                    text.append("off");
                else
                    text.append(value.isEmpty() ? "on" : "on (" + modifier.describeValue(value) + ")");
                text.append("\n");
            }
            return text.toString().trim();
        });
        registerCommand(new String[]{"modifier", "on"}, s -> {
            if (s.length < 1)
                return "Command needs a modifier name and an optional setting. Example:\n\"modifier on \"Rarity limit\" Uncommon\"";
            ModifierData modifier = findModifier(s[0]);
            if (modifier == null)
                return "No modifier named " + s[0] + ". Use \"modifier list\".";
            String value = modifier.defaultValue(Current.player().getColorIdentity());
            if (s.length > 1) {
                value = modifier.parseValue(s[1]);
                if (value == null)
                    return s[1] + " is not a setting of " + modifier.name + ".";
            }
            Map<String, String> chosen = new LinkedHashMap<>(Current.player().getModifiers());
            chosen.put(modifier.name, value);
            Current.player().setModifiers(chosen);
            return modifier.name + " is on.";
        });
        registerCommand(new String[]{"modifier", "off"}, s -> {
            if (s.length < 1)
                return "Command needs 1 parameter: Modifier name.";
            ModifierData modifier = findModifier(s[0]);
            if (modifier == null)
                return "No modifier named " + s[0] + ". Use \"modifier list\".";
            Map<String, String> chosen = new LinkedHashMap<>(Current.player().getModifiers());
            chosen.remove(modifier.name);
            Current.player().setModifiers(chosen);
            return modifier.name + " is off.";
        });
        registerCommand(new String[]{"setColorID"}, s -> {
            if (s.length < 1)
                return "Please specify color ID: Valid choices: B, G, R, U, W, C. Example:\n\"setColorID G\"";
            Current.player().setColorIdentity(s[0]);
            return "Player color identity set to " + Current.player().getColorIdentity() + ".";
        });
        registerCommand(new String[]{"rename"}, s -> {
            if (s.length < 1 || s[0] == null || s[0].trim().isEmpty())
                return "Command needs 1 parameter: Name.";
            String newName = s[0].trim();
            Current.player().setName(newName);
            GamePlayerUtil.getGuiPlayer().setName(newName);
            return "Renamed player to " + newName;
        });
        registerCommand(new String[]{"resetQuests"}, s -> {
            Current.player().resetQuestFlags();
            return "All global quest flags have been reset.";
        });
        registerCommand(new String[]{"resetMapQuests"}, s -> {
            if (!MapStage.getInstance().isInMap()) return "Only supported inside a map.";
            MapStage.getInstance().resetQuestFlags();
            return "All local quest flags have been reset.";
        });
        registerCommand(new String[]{"dumpEnemyDeckColors"}, s -> {
            for (EnemyData E : new Array.ArrayIterator<>(WorldData.getAllEnemies())) {
                Deck D = E.generateDeck(Current.player().isFantasyMode(), Current.player().isUsingCustomDeck() || Current.player().isHardorInsaneDifficulty());
                DeckProxy DP = new DeckProxy(D, "Constructed", GameType.Constructed, null);
                ColorSet colorSet = DP.getColor();
                System.out.printf("%s: Colors: %s (%s%s%s%s%s%s)\n", D.getName(), DP.getColor(),
                        (colorSet.hasBlack() ? "B" : ""),
                        (colorSet.hasGreen() ? "G" : ""),
                        (colorSet.hasRed() ? "R" : ""),
                        (colorSet.hasBlue() ? "U" : ""),
                        (colorSet.hasWhite() ? "W" : ""),
                        (colorSet.isColorless() ? "C" : "")
                );
            }
            return "Enemy deck color list dumped to stdout.";
        });
        registerCommand(new String[]{"dumpEnemyDeckList"}, s -> {
            for (EnemyData E : new Array.ArrayIterator<>(WorldData.getAllEnemies())) {
                Deck D = E.generateDeck(Current.player().isFantasyMode(), Current.player().isUsingCustomDeck() || Current.player().isHardorInsaneDifficulty());
                DeckProxy DP = new DeckProxy(D, "Constructed", GameType.Constructed, null);
                System.out.printf("Deck: %s\n%s\n\n", D.getName(), DP.getDeck().getMain().toCardList("\n")
                );
            }
            return "Enemy deck list dumped to stdout.";
        });
        registerCommand(new String[]{"dumpEnemyColorIdentity"}, s -> {
            for (EnemyData E : new Array.ArrayIterator<>(WorldData.getAllEnemies())) {
                Deck D = E.generateDeck(Current.player().isFantasyMode(), Current.player().isUsingCustomDeck() || Current.player().isHardorInsaneDifficulty());
                DeckProxy DP = new DeckProxy(D, "Constructed", GameType.Constructed, null);
                System.out.printf("%s Colors: %s | Deck Colors: %s (%s)%s\n", E.name, E.colors, DP.getColorIdentity().toEnumSet().toString(), DP.getName()
                        , E.boss ? " - BOSS" : "");
            }
            return "Enemy color Identity dumped to stdout.";
        });
        registerCommand(new String[]{"heal", "amount"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Amount";
            int N;
            try {
                N = Integer.parseInt(s[0]);
            } catch (Exception e) {
                return "Can not convert " + s[0] + " to integer";
            }
            Current.player().heal(N);
            currentSprite().playEffect(Paths.EFFECT_HEAL);
            return "Player healed to " + Current.player().getLife() + "/" + Current.player().getMaxLife();
        });
        registerCommand(new String[]{"heal", "percent"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Amount";
            float value;
            try {
                value = Float.parseFloat(s[0]);
            } catch (Exception e) {
                return "Can not convert " + s[0] + " to integer";
            }
            Current.player().heal(value);
            currentSprite().playEffect(Paths.EFFECT_HEAL);
            return "Player healed to " + Current.player().getLife() + "/" + Current.player().getMaxLife();
        });
        registerCommand(new String[]{"heal", "full"}, s -> {
            Current.player().fullHeal();
            currentSprite().playEffect(Paths.EFFECT_HEAL);
            return "Player healed to " + Current.player().getLife() + "/" + Current.player().getMaxLife();
        });

        registerCommand(new String[]{"getShards", "amount"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Amount";
            int value;
            try {
                value = Integer.parseInt(s[0]);
            } catch (Exception e) {
                return "Can not convert " + s[0] + " to integer";
            }
            Current.player().addShards(value);
            return "Player now has " + Current.player().getShards() + " shards";
        });
        registerCommand(new String[]{"debug", "map"}, s -> {
            GameHUD.getInstance().setDebug(true);
            return "Debug map ON";
        });
        registerCommand(new String[]{"debug", "off"}, s -> {
            GameHUD.getInstance().setDebug(false);
            currentGameStage().debugCollision(false);
            return "Debug map and collision OFF";
        });
        registerCommand(new String[]{"remove", "enemy", "all"}, s -> {
            if (!MapStage.getInstance().isInMap()) {
                WorldStage ws = WorldStage.getInstance();
                int enemiesCount = ws.enemies.size();
                for (int i = 0; i < enemiesCount; i++) {
                    ws.removeNearestEnemy();
                }
            } else {
                MapStage.getInstance().removeAllEnemies();
            }
            return "Removed all enemies";
        });

        registerCommand(new String[]{"hide"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Amount";
            float value;
            try {
                value = Float.parseFloat(s[0]);
            } catch (Exception e) {
                return "Can not convert " + s[0] + " to float";
            }
            currentGameStage().hideFor(value);
            return "Hiding";
        });

        registerCommand(new String[]{"fly"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Amount";
            float value;
            try {
                value = Float.parseFloat(s[0]);
            } catch (Exception e) {
                return "Can not convert " + s[0] + " to float";
            }
            currentGameStage().flyFor(value);
            return "Flying";
        });
        registerCommand(new String[]{"sprint"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Amount";
            float value;
            try {
                value = Float.parseFloat(s[0]);
            } catch (Exception e) {
                return "Can not convert " + s[0] + " to float";
            }
            currentGameStage().sprintFor(value);
            return "removed all enemies";
        });
        registerCommand(new String[]{"remove", "enemy", "nearest"}, s -> {
            WorldStage.getInstance().removeNearestEnemy();
            return "removed all enemies";
        });
        registerCommand(new String[]{"remove", "enemy"}, s -> {
            if (s.length < 1) return "Command needs 1 parameter: Enemy map ID.";
            int id;
            try {
                id = Integer.parseInt(s[0]);
            } catch (Exception e) {
                return "Cannot convert " + s[0] + " to number";
            }
            if (!MapStage.getInstance().isInMap())
                return "Only supported for PoI";
            MapStage.getInstance().deleteObject(id);
            return "Removed enemy " + s[0];
        });
        // this is for test purposes unless you want to crack your items
        registerCommand(new String[]{"crack"}, s -> {
            ItemData itemData = Current.player().getRandomEquippedItem();
            String value = Current.player().isHardorInsaneDifficulty() ? "items" : "armor";
            String message = "Ok, no equipped " + value + " to crack... :)";
            if (itemData != null) {
                itemData.isCracked = true;
                Current.player().equip(itemData); //Unequipped the itemData
                InventoryScene.instance().clearItemDescription();
                message = itemData.name + " " + Forge.getLocalizer().getMessage("lblCracked");
            }
            return message;
        });
        registerCommand(new String[]{"set", "event"}, s -> {
            if(s.length < 1) return "Command needs 1 parameter: Block name or edition code. ";
            String blockName = s[0];
            if(MapStage.getInstance().findLocalInn() == null)
                return "Must be used within a town with an inn.";
            CardBlock eventCardBlock = FModel.getBlocks().find(b -> b.getName().equalsIgnoreCase(blockName));
            if(eventCardBlock == null) {
                CardEdition edition = FModel.getMagicDb().getEditions().find(e -> e.getCode().equalsIgnoreCase(blockName) || e.getName().equalsIgnoreCase(blockName));
                if(edition == null)
                    return "Unable to find edition or block: " + blockName;
                eventCardBlock = Aggregates.random(AdventureEventData.getValidDraftBlocks(List.of(edition)));
                if(eventCardBlock == null)
                    return "Unable to find a valid event block that exclusively contains edition " + edition.getName();
            }
            AdventureEventController.EventFormat eventFormat = s.length > 1 ? AdventureEventController.EventFormat.smartValueOf(s[1])
                    : eventCardBlock.getName().contains("Jumpstart") ? AdventureEventController.EventFormat.Jumpstart : AdventureEventController.EventFormat.Draft;
            if(eventFormat == null)
                return "Unknown event format: " + s[1];
            InnScene.replaceLocalEvent(eventFormat, eventCardBlock);
            return "Replaced local event with " + eventFormat.name() + " - " + eventCardBlock.getName();
        });
        registerCommand(new String[]{"reset", "map"}, s -> {
            if(!MapStage.getInstance().isInMap()) {
                return "Can only be used in maps.";
            }

            MapStage.getInstance().clearOnExit();
            
            return "Exit the map to reset it.";
        });
    }
}
