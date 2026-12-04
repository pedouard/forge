package forge.adventure.scene;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.utils.Array;
import com.google.common.collect.ImmutableList;
import forge.Adventure;
import forge.Forge;
import forge.Graphics;
import forge.LobbyPlayer;
import forge.card.CardRenderer;
import forge.card.CardRenderer.CardStackPosition;
import forge.card.CardZoom;
import forge.adventure.character.EnemySprite;
import forge.adventure.character.PlayerSprite;
import forge.adventure.data.*;
import forge.adventure.player.AdventurePlayer;
import forge.adventure.stage.GameHUD;
import forge.adventure.stage.IAfterMatch;
import forge.adventure.util.AdventureEventController;
import forge.adventure.util.CardUtil;
import forge.adventure.util.Config;
import forge.adventure.util.Current;
import forge.adventure.util.EloRatings;
import forge.adventure.util.GeneticEnemyDecks;
import forge.adventure.util.Reward;
import forge.assets.FBufferedImage;
import forge.assets.FSkin;
import forge.card.CardDb;
import forge.card.ColorSet;
import forge.deck.*;
import forge.game.card.CardView;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.GameOutcome;
import forge.gamemodes.match.HostedMatch;
import forge.gamemodes.quest.QuestUtil;
import forge.localinstance.properties.ForgePreferences;
import forge.model.FModel;
import forge.gui.FThreads;
import forge.gui.interfaces.IGuiGame;
import forge.item.IPaperCard;
import forge.item.PaperCard;
import forge.player.GamePlayerUtil;
import forge.player.PlayerControllerHuman;
import forge.screens.FScreen;
import forge.screens.LoadingOverlay;
import forge.screens.TransitionScreen;
import forge.screens.match.MatchController;
import forge.screens.match.views.VAvatar;
import forge.sound.MusicPlaylist;
import forge.sound.SoundSystem;
import forge.toolbox.FButton;
import forge.toolbox.FCardPanel;
import forge.toolbox.FDisplayObject;
import forge.toolbox.FOptionPane;
import forge.trackable.TrackableCollection;
import forge.util.Aggregates;
import forge.util.Localizer;
import forge.util.ScreenUtil;
import org.apache.commons.lang3.tuple.Pair;

import java.util.*;

/**
 * DuelScene
 * Forge screen scene that contains the duel screen
 */
public class DuelScene extends ForgeScene {
    /** Custom tweak: starting life for both sides in every adventure encounter. */
    private static final int FIXED_STARTING_LIFE = 20;
    private static DuelScene object;

    public static DuelScene instance() {
        if (object == null)
            object = new DuelScene();
        return object;
    }

    //GameLobby lobby;
    HostedMatch hostedMatch;
    EnemySprite enemy;
    PlayerSprite player;
    RegisteredPlayer humanPlayer;
    private EffectData biomeEffect;
    private EffectData dungeonEffect;
    private boolean ignoreGlobalEffect;
    Deck playerDeck;
    boolean chaosBattle = false;
    boolean callbackExit = false;
    boolean arenaBattleChallenge = false;
    boolean isArena = false;
    AdventureEventData eventData;
    final int enemyAvatarKey = 90001;
    final int playerAvatarKey = 90000;
    FOptionPane bossDialogue;
    FOptionPane scoutDialogue;
    List<IPaperCard> playerExtras = new ArrayList<>();
    List<IPaperCard> AIExtras = new ArrayList<>();
    // Enemy decks generated off the GL thread; consumed (and cleared) by enter()
    private List<Deck> pregenDecks = null;
    private int pregenToken = 0;
    private volatile boolean pregenInFlight = false;
    //custom: Elo. The deck file the first enemy brings (null when generated), and the player's deck slot
    private volatile String enemyDeckPath;
    private int playerDeckSlot = -1;
    private static final HashMap<Integer, String> introKeysMap = new HashMap<>(64);
    private static final HashMap<Integer, String> insultKeysMap = new HashMap<>(64);
    private static final cardFDisplayObject cardDisplay = new cardFDisplayObject();
    private static final enemyAvatarBufferedImage enemyAvatar = new enemyAvatarBufferedImage();

    static {
        for (int i = 1; i <= 44; i++) {
            insultKeysMap.put(i, "AdvBossInsult" + i);
        }
        for (int i = 1; i <= 35; i++) {
            introKeysMap.put(i, "AdvBossIntro" + i);
        }
    }

    private static class cardFDisplayObject extends FDisplayObject {
        private CardView cardView;
        public void setCard(CardView card) { this.cardView = card; }
        @Override public boolean tap(float x, float y, int count) { if (cardView != null) CardZoom.show(cardView); return true; }
        @Override public boolean longPress(float x, float y) { if (cardView != null) CardZoom.show(cardView); return true; }
        @Override
        public void draw(Graphics g) {
            if (cardView == null) return;
            float h = getHeight();
            float w = h / FCardPanel.ASPECT_RATIO;
            float xPos = (getWidth() - w) / 2;
            CardRenderer.drawCard(g, cardView, xPos, 0, w, h, CardStackPosition.Top);
        }
    }

    private static class enemyAvatarBufferedImage extends FBufferedImage {
        public enemyAvatarBufferedImage() { super(120, 120); }
        @Override
        protected void draw(Graphics g, float w, float h) {
            TextureRegion region = FSkin.getAvatars().get(90001); // Read direct key pointer address
            if (region != null) {
                g.drawImage(region, 0, 0, w, h);
            }
        }
    }

    private DuelScene() {
    }


    @Override
    public void dispose() {
    }

    public boolean hasCallbackExit() {
        return callbackExit;
    }

    public EnemySprite getEnemy() {
        return enemy;
    }

    public void GameEnd() {
        //TODO: Progress towards applicable Adventure quests also needs to be reported here.
        if (eventData != null)
            eventData.nextOpponent = null;
        boolean winner = false;
        boolean decided = false; //custom: the match has a winner (no draw, not cut short)
        List<PaperCard> anteWonCards = Collections.emptyList();
        boolean anteChangedByExclusions = false;
        List<PaperCard> anteLostCards = Collections.emptyList();
        try {
            RegisteredPlayer matchWinner = hostedMatch.getGame().getMatch().getWinner();
            decided = matchWinner != null;
            winner = humanPlayer == matchWinner;

            //Persists expended (or potentially gained) shards back to Adventure
            if (eventData == null || eventData.eventRules.allowsShards) {
                List<PlayerControllerHuman> humans = hostedMatch.getHumanControllers();
                {
                    if (humans.size() == 1) {
                        Current.player().setShards(humans.get(0).getPlayer().getNumManaShards());
                    }
                }
            }

            // Mostly for ante handling, but also blacker lotus
            GameOutcome.AnteResult anteResult = hostedMatch.getAnteResult(humanPlayer);
            if (anteResult != null) {
                if (eventData != null) {
                    anteWonCards = new ArrayList<>(anteResult.wonCards);
                    //In an event. Apply the ante result to the current event deck.
                    eventData.registeredDeck.getOrCreate(DeckSection.Sideboard).add(anteResult.wonCards);
                    if(eventData.rewardDeck != null)
                        eventData.rewardDeck.getOrCreate(DeckSection.Sideboard).add(anteResult.wonCards);
                    for(PaperCard card : anteResult.lostCards) {
                        eventData.registeredDeck.removeAnteCard(card);
                        if(eventData.rewardDeck != null)
                            eventData.rewardDeck.removeAnteCard(card);
                    }
                    //Could also add the cards to the opponent's pool, but their games aren't simulated and they never edit their decks.
                }
                else {
                    List<PaperCard> won = anteResult.wonCards;
                    anteWonCards = enemy != null && enemy.ignoreExcludedSets
                            ? CardDb.withExclusionsLifted(() -> CardUtil.withAllowedPrints(won))
                            : CardUtil.withAllowedPrints(won);
                    anteChangedByExclusions = CardUtil.droppedOrMoved(won, anteWonCards);
                    for (PaperCard card : anteWonCards) {
                        Current.player().addCard(card);
                    }
                    for (PaperCard card : anteResult.lostCards) {
                        // We could clean this up by trying to combine all the lostCards into a mapping, but good enough for now
                        Current.player().removeLostCardFromPools(card);
                    }
                }
                anteLostCards = new ArrayList<>(anteResult.lostCards);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        //custom: every adventure duel moves the Elo of the deck the player brought (events use their own decks;
        //a draw or a match without a winner does not count, a concession counts as a loss)
        if (decided && eventData == null && playerDeckSlot >= 0) {
            try {
                int opponent = opponentElo();
                enemy.setDuelElo(opponent); //its rewards scale with it
                int before = Current.player().getDeckElo(playerDeckSlot);
                Current.player().recordDeckResult(playerDeckSlot, opponent, winner);
                System.out.printf("Elo: deck %d %d -> %d (%s vs %d)%n", playerDeckSlot, before,
                        Current.player().getDeckElo(playerDeckSlot), winner ? "won" : "lost", opponent);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        List<PaperCard> modifierLosses = winner || eventData != null ? Collections.emptyList() : loseModifierCards();
        if (!winner && eventData == null)
            Current.player().loseModifierMaxLife();
        String enemyName = enemy.getName();
        String insult = enemy.getBossInsult();
        boolean showMessages = enemy.getData().boss || (enemy.getData().copyPlayerDeck && Current.player().isUsingCustomDeck());
        Current.player().clearBlessing();

        boolean finalWinner = winner;
        boolean isBossLoss = (chaosBattle || showMessages) && !finalWinner;
        boolean hasAnteResults = !anteWonCards.isEmpty() || !anteLostCards.isEmpty() || anteChangedByExclusions;

        // No popups needed, preserve original behavior
        if (!hasAnteResults && !isBossLoss) {
            afterGameEnd(enemyName, finalWinner, modifierLosses);
            return;
        }

        // Build popup chain: ante results -> boss dialogue -> exit
        callbackExit = true;
        Runnable exitChain = () -> {
            afterGameEnd(enemyName, finalWinner, modifierLosses);
            exitDuelScene();
        };

        Runnable afterAnte;
        if (isBossLoss) {
            afterAnte = () -> {
                final FBufferedImage fb = getFBEnemyAvatar();
                int randomKey = Aggregates.randomInt(1, 44);
                String lookupKey = insultKeysMap.get(randomKey);

                String bossInsultMsg = insult != null ? insult : Forge.getLocalizer().getMessage(lookupKey);
                bossDialogue = createFOption(bossInsultMsg, enemy.getDisplayName(), fb, () -> {
                    exitChain.run();
                });
                FThreads.invokeInEdtNowOrLater(() -> bossDialogue.show());
            };
        } else {
            afterAnte = exitChain;
        }

        if (anteChangedByExclusions) {
            Runnable next = afterAnte;
            afterAnte = () -> FThreads.invokeInEdtNowOrLater(() -> FOptionPane.showMessageDialog(
                    Forge.getLocalizer().getMessage("lblRewardsChangedByExclusions"),
                    Forge.getLocalizer().getMessage("lblExcludedSets"), null, result -> next.run()));
        }
        if (hasAnteResults) {
            showAnteResults(anteWonCards, anteLostCards, afterAnte);
        } else {
            afterAnte.run();
        }
    }

    /** Takes the cards the run's modifiers cost for losing this fight out of the collection. */
    private static List<PaperCard> loseModifierCards() {
        List<PaperCard> lost = new ArrayList<>();
        for (ModifierData modifier : Current.player().getActiveModifiers())
            lost.addAll(modifier.lostCards(Current.player().getSelectedDeck()));
        for (PaperCard card : lost)
            Current.player().removeLostCardFromPools(card);
        return lost;
    }

    Runnable endRunnable = null;

    void afterGameEnd(String enemyName, boolean winner, List<PaperCard> lost) {
        Forge.advFreezePlayerControls = winner;
        endRunnable = () -> Gdx.app.postRunnable(() -> {
            GameHUD.getInstance().updateBGM();
            callbackExit = false;
            Forge.clearTransitionScreen();
            Forge.clearScreenStack();
            Forge.advFreezePlayerControls = false;
            Scene last = Forge.switchToLast();
            Current.player().getStatistic().setResult(enemyName, winner);

            if (last instanceof IAfterMatch) {
                ((IAfterMatch) last).setWinner(winner, isArena);
            }
            if (!lost.isEmpty()) {
                Array<Reward> rewards = new Array<>();
                for (PaperCard card : lost)
                    rewards.add(new Reward(card));
                RewardScene.instance().loadRewards(rewards, RewardScene.Type.Lost, null);
                Forge.switchScene(RewardScene.instance());
            }
        });
    }

    public void exitDuelScene() {
        TransitionScreen transitionScreen = new TransitionScreen(endRunnable, ScreenUtil.getInstance().getLastScreenTexture(), false, false);
        transitionScreen.afterMatch = !isArena;
        transitionScreen.afterEvent = eventData != null;
        Forge.setTransitionScreen(transitionScreen);
    }

    private FOptionPane createFOption(String message, String title, FBufferedImage icon, Runnable runnable) {
        return new FOptionPane(message, null, title, icon, null, ImmutableList.of(Forge.getLocalizer().getMessage("lblOK")), -1, result -> {
            if (runnable != null)
                runnable.run();
        }){
            // Override FOptionPane keydown so it will not soft lock..
            @Override
            public boolean keyDown(final int keyCode) {
                switch (keyCode) {
                    case Input.Keys.ESCAPE:
                    case Input.Keys.BACK:
                        FButton button = this.getButton(0);
                        if (button != null)
                            button.trigger();
                        return true;
                }
                return super.keyDown(keyCode);
            }
        };
    }

    private void showAnteResults(List<PaperCard> wonCards, List<PaperCard> lostCards, Runnable onDone) {
        // Show won cards one at a time, then lost cards, then continue
        showAnteCardsSequentially(wonCards, 0, true, () ->
            showAnteCardsSequentially(lostCards, 0, false, onDone));
    }

    private void showAnteCardsSequentially(List<PaperCard> cards, int index, boolean won, Runnable onDone) {
        if (index >= cards.size()) {
            onDone.run();
            return;
        }
        PaperCard card = cards.get(index);
        Runnable next = () -> showAnteCardsSequentially(cards, index + 1, won, onDone);
        showAnteCardPopup(won ? "Card Gained" : "Card Lost", card, won, next);
    }

    private void showAnteCardPopup(String title, PaperCard card, boolean won, Runnable onDone) {
        Localizer localizer = Forge.getLocalizer();
        CardView cardView = CardView.getCardForUi(card);

        cardDisplay.setCard(cardView);
        cardDisplay.setHeight(Forge.getScreenHeight() / 3f);

        int ownedCount = Current.player().getCollectionCards(true).count(card);
        String ownedInfo = won
                ? (ownedCount == 0 ? " (New!)" : " (Owned: " + ownedCount + ")")
                : (ownedCount > 0 ? " (Remaining: " + ownedCount + ")" : "");
        String message = card.getName() + ownedInfo;
        List<String> buttons;

        if (won && eventData == null) {
            int sellPrice = Current.player().cardSellPrice(card);
            buttons = sellPrice > 0
                    ? ImmutableList.of(localizer.getMessage("lblOK"), "Auto-Sell (" + sellPrice + " gold)")
                    : ImmutableList.of(localizer.getMessage("lblOK"));
        } else {
            buttons = ImmutableList.of(localizer.getMessage("lblOK"));
        }

        FOptionPane popup = new FOptionPane(message, null, title, null, cardDisplay, buttons, 0, result -> {
            // a card whose name is marked auto-sell was already flagged when it was added
            if (won && result == 1 && !Current.player().isAutoSellName(card.getName())) {
                Current.player().flagForAutoSell(card);
            }
            if (onDone != null) onDone.run();
        });
        FThreads.invokeInEdtNowOrLater(popup::show);
    }

    void addEffects(RegisteredPlayer player, Array<EffectData> effects) {
        if (effects == null) return;
        //Apply various combat effects.
        int lifeMod = 0;
        int changeStartCards = 0;
        int extraManaShards = 0;
        Array<IPaperCard> startCards = new Array<>();
        Array<IPaperCard> startCardsInCommandZone = new Array<>();

        for (EffectData data : effects) {
            lifeMod += data.lifeModifier;
            changeStartCards += data.changeStartCards;
            startCards.addAll(data.startBattleWithCards());
            startCardsInCommandZone.addAll(data.startBattleWithCardsInCommandZone());
            if (data.startBattleScript != null)
                player.addStartGameScript(Arrays.asList(data.startBattleScript));
            extraManaShards += data.extraManaShards;
        }
        player.addExtraCardsOnBattlefield(startCards);
        player.addExtraCardsInCommandZone(startCardsInCommandZone);
        if (lifeMod != 0)
            player.setStartingLife(Math.max(1, lifeMod + player.getStartingLife()));
        player.setStartingHand(Math.max(0, player.getStartingHand() + changeStartCards));
        player.setManaShards((player.getManaShards() + extraManaShards));
        player.setEnableETBCountersEffect(true); //enable etbcounters on starting cards like Ring of Three Wishes, etc...
    }

    /** The enemy's own opt-outs are applied when the duel starts, so callers pass only the place's layers and opt-out. */
    public void setEffectLayers(EffectData biomeEffect, EffectData dungeonEffect, boolean ignoreGlobalEffect) {
        this.biomeEffect = biomeEffect;
        this.dungeonEffect = dungeonEffect;
        this.ignoreGlobalEffect = ignoreGlobalEffect;
    }

    private static void addEffect(Array<EffectData> ownSide, Array<EffectData> otherSide, EffectData effect) {
        if (effect == null)
            return;
        ownSide.add(effect);
        if (effect.opponent != null)
            otherSide.add(effect.opponent);
    }

    /** True while enemy decks are being generated in the background (Forge.switchScene must keep the VS screen up). */
    public boolean isGeneratingDecks() {
        return pregenInFlight;
    }

    private boolean needsEnemyDeckGeneration() {
        if (chaosBattle) return false;
        //Sealed events build an opponent's deck the first time it is faced, see AdventureEventData.generateOpponentDeck.
        if (eventData != null && !arenaBattleChallenge) return eventData.needsOpponentDeck(eventData.nextOpponent);
        return arenaBattleChallenge || (eventData == null && !enemy.getData().copyPlayerDeck);
    }

    /**
     * Custom: whether this enemy plays one of Forge's AI-tested (Genetic AI) decks instead of its own. Only with the
     * setting on, never in events, never for enemies copying the player's deck and never in a boss fight (bosses
     * and the enemies fighting next to them keep their signature decks). Arena duels and the challenge item always
     * use them; otherwise once the player has climbed past all of the enemy's own decks: net wins against it (wins
     * minus losses) of at least its deck count, and at least 2.
     */
    private boolean wantsGeneticEnemyDeck(EnemyData e) {
        if (eventData != null)
            return false;
        if (enemy != null && enemy.getData() != null && enemy.getData().boss)
            return false;
        return wantsGeneticEnemyDeck(e, isArena);
    }

    /** Custom: the event-free part of wantsGeneticEnemyDeck, also used to show an enemy's Elo before the duel. */
    public static boolean wantsGeneticEnemyDeck(EnemyData e, boolean arena) {
        //custom: arena champions (arenaOnly) always play their own rated deck
        if (!AdventurePlayer.usesGeneticEnemyDecks() || e == null || e.copyPlayerDeck || e.boss || e.arenaOnly)
            return false;
        if (arena || Current.player().hasChallenge())
            return true;
        int ownDecks = e.deck == null ? 0 : e.deck.length;
        return Current.player().getNetWinsAgainst(e.getName()) >= Math.max(ownDecks, 2);
    }

    private static boolean useGeneticAIForEnemies() {
        return Config.instance().getConfigData().enableGeneticAI
                && (Current.player().isUsingCustomDeck() || Current.player().isHardorInsaneDifficulty());
    }

    /** Custom: hard arena duels hand out a random genetic deck, except to arena champions. */
    private static boolean arenaChallengeGeneticDeck(EnemyData e) {
        return Config.instance().getConfigData().enableGeneticAI && !e.arenaOnly;
    }

    /**
     * Custom: whether an enemy outside events brings a Genetic AI deck: in its colors (wantsGeneticEnemyDeck) or,
     * in hard arena duels, any one. Its sprite picks that deck once (EnemySprite.getGeneticDeck), so the Elo shown
     * before the duel is the deck it plays.
     */
    public static boolean usesGeneticDeck(EnemyData e, boolean arena) {
        if (e == null)
            return false;
        return wantsGeneticEnemyDeck(e, arena)
                || (arena && Current.player().isHardorInsaneDifficulty() && arenaChallengeGeneticDeck(e));
    }

    /** Custom: picks the genetic deck for usesGeneticDeck (null when none is available). */
    public static Deck pickGeneticDeck(EnemyData e, boolean arena) {
        if (wantsGeneticEnemyDeck(e, arena))
            return GeneticEnemyDecks.pick(e.colors);
        return GeneticEnemyDecks.pickAny();
    }

    /**
     * Custom: whether generateDeck(path, ...) plays that file: a .dck always, a .json template unless fantasy mode
     * or Forge's genetic AI option swap it for a random deck (see CardUtil.getDeck).
     */
    private static boolean playsDeckFile(EnemyData e, String path, boolean useGeneticAI) {
        if (path == null)
            return false;
        if (!EloRatings.isAverage(path))
            return true;
        return !Current.player().isFantasyMode() && !(useGeneticAI && e.life > 16);
    }

    /**
     * Custom: the elo.json key of the deck the enemy will bring to a duel outside events: its deck file, a
     * template path (Elo = average of sample decks) or "genetic:<name>" for its pinned Genetic AI deck; null for
     * a copied or random deck. Used for the Elo shown on the map and in the arena; generateEnemyDeck plays it.
     * mayLoad false: does not block on parsing the genetic deck list (map drawing).
     */
    public static String plannedEloKey(EnemySprite sprite, boolean arena, boolean mayLoad) {
        EnemyData e = sprite == null ? null : sprite.getData();
        if (e == null || e.copyPlayerDeck)
            return null;
        if (usesGeneticDeck(e, arena)) {
            Deck genetic = sprite.getGeneticDeck(arena, mayLoad);
            if (genetic != null || !mayLoad)
                return EloRatings.geneticKey(genetic);
            //no genetic deck at all: generateEnemyDeck falls back to the enemy's own decks
        }
        boolean challenge = arena && Current.player().isHardorInsaneDifficulty(); //see arenaBattleChallenge
        boolean useGeneticAI = !challenge && useGeneticAIForEnemies();
        if (!challenge && e.usesLDADeck(useGeneticAI))
            return null;
        String path = sprite.getDuelDeckPath();
        return playsDeckFile(e, path, useGeneticAI) ? path : null;
    }

    private Deck generateEnemyDeck(EnemyData e) {
        //custom: the first enemy plays the deck its sprite picked (the Elo shown before the duel) and remembers it
        boolean first = enemy != null && e == enemy.getData();
        if (wantsGeneticEnemyDeck(e)) {
            Deck genetic = first ? enemy.getGeneticDeck(isArena, true) : GeneticEnemyDecks.pick(e.colors);
            if (genetic != null)
                return playGenetic(genetic, first);
        }
        String path = first ? enemy.getDuelDeckPath() : null;
        if (arenaBattleChallenge) {
            if (arenaChallengeGeneticDeck(e)) {
                Deck genetic = first ? enemy.getGeneticDeck(isArena, true) : GeneticEnemyDecks.pickAny();
                return genetic == null ? null : playGenetic(genetic, first);
            }
            if (first && playsDeckFile(e, path, false)) enemyDeckPath = path;
            return e.generateDeck(path, Current.player().isFantasyMode(), false);
        }
        boolean useGeneticAI = useGeneticAIForEnemies();
        if (first && !e.usesLDADeck(useGeneticAI) && playsDeckFile(e, path, useGeneticAI)) enemyDeckPath = path;
        return e.generateDeck(path, Current.player().isFantasyMode(), useGeneticAI);
    }

    /** Custom: a genetic deck for the duel; the first enemy's is its sprite's pinned deck, rated "genetic:<name>". */
    private Deck playGenetic(Deck genetic, boolean first) {
        if (!first)
            return genetic;
        enemyDeckPath = EloRatings.geneticKey(genetic);
        return (Deck) genetic.copyTo(genetic.getName());
    }

    /** Custom: the opponent's Elo for this duel: its deck's rating, or an estimate when that deck is not rated. */
    private int opponentElo() {
        EnemyData e = enemy.getData();
        if (e.copyPlayerDeck && !chaosBattle) //a mirror match against the player's own deck
            return Current.player().getDeckElo(playerDeckSlot);
        Integer rated = EloRatings.of(enemyDeckPath);
        return rated != null ? rated : EloRatings.estimate(e);
    }

    private String opponentEloText() {
        EnemyData e = enemy.getData();
        //a template's average and an estimate read "Elo ~1480"
        boolean exact = (e.copyPlayerDeck && !chaosBattle)
                || (EloRatings.of(enemyDeckPath) != null && !EloRatings.isAverage(enemyDeckPath));
        return EloRatings.label((exact ? "" : "~") + opponentElo());
    }

    private void startDeckPregeneration() {
        final int token = ++pregenToken;
        pregenInFlight = true;
        new Thread(() -> {
            List<Deck> decks = new ArrayList<>();
            try {
                if (eventData != null && !arenaBattleChallenge) {
                    //The opponent's deck is stored on the event participant, there is nothing to hand back in the list.
                    eventData.generateOpponentDeck(eventData.nextOpponent);
                } else {
                    EnemyData e = enemy.getData();
                    for (int i = 0; i < 9 && e != null; i++) {
                        decks.add(!arenaBattleChallenge && e.copyPlayerDeck ? null : generateEnemyDeck(e));
                        e = e.nextEnemy;
                    }
                }
            } catch (Throwable t) {
                t.printStackTrace();
                decks = new ArrayList<>(); // empty: enter() falls back to inline generation
            }
            final List<Deck> result = decks;
            Gdx.app.postRunnable(() -> {
                if (token != pregenToken) return; // scene was left while generating
                pregenDecks = result;
                enter();
            });
        }, "AdventureDeckGen").start();
    }

    private Deck pregenDeck(List<Deck> list, int i) {
        return list != null && i < list.size() ? list.get(i) : null;
    }

    @Override
    public void enter() {
        Adventure.getInstance().renderTransitionScreen = false;
        Localizer localizer = Forge.getLocalizer();
        SoundSystem.instance.stopBackgroundMusic();

        if (pregenDecks == null && needsEnemyDeckGeneration()) {
            startDeckPregeneration();
            return; // VS screen stays up; we re-enter when decks are ready
        }
        final boolean resumedAfterPregen = pregenDecks != null;
        final List<Deck> pregen = pregenDecks;
        pregenDecks = null;
        pregenInFlight = false;
        GameType mainGameType;
        boolean isDeckMissing = false;
        String isDeckMissingMsg = "";
        if (eventData != null && eventData.eventRules != null) {
            mainGameType = eventData.eventRules.gameType;
        } else if (AdventurePlayer.current().isCommanderMode()){
            mainGameType = GameType.Commander;
        } else {
            mainGameType = GameType.Adventure;
        }
        Set<GameType> appliedVariants = EnumSet.of(mainGameType);

        AdventurePlayer advPlayer = Current.player();

        List<RegisteredPlayer> players = new ArrayList<>();

        int playerCount = 1;
        EnemyData currentEnemy = enemy.getData();
        for (int i = 0; i < 8 && currentEnemy != null; i++) {
            playerCount++;
            currentEnemy = currentEnemy.nextEnemy;
        }

        Array<EffectData> playerEffects = new Array<>();
        Array<EffectData> oppEffects = new Array<>();
        // custom: fair duels. The player's items and blessings (and the opponent blocks they carry) stay out of the
        // match; places (global, modifiers, biome, dungeon) and the enemy's own effects and equipment still apply.
        final boolean fairDuels = AdventurePlayer.isFairDuels();

        if (!fairDuels && (eventData == null || eventData.eventRules.allowsItems)) {
            //Collect and add items effects first.
            for (Long id : advPlayer.getEquippedItems()) {
                ItemData item = Current.player().getEquippedItem(id);
                if (item != null && item.effect != null) {
                    playerEffects.add(item.effect);
                    if (item.effect.opponent != null) oppEffects.add(item.effect.opponent);
                } else {
                    System.err.printf("Item %s not found.%n", id);
                }
            }
        }
        if (!fairDuels && (eventData == null || eventData.eventRules.allowsBlessings)) {
            //Collect and add player blessings.
            if (advPlayer.getBlessing() != null) {
                playerEffects.add(advPlayer.getBlessing());
                if (advPlayer.getBlessing().opponent != null) oppEffects.add(advPlayer.getBlessing().opponent);
            }
        }
        //Every layer is written for the enemies, as dungeon effects always were, so its opponent block goes to the player.
        if (!ignoreGlobalEffect && !enemy.ignoreGlobalEffect)
            addEffect(oppEffects, playerEffects, Config.instance().getConfigData().globalEffect);
        if (eventData == null) {
            for (ModifierData modifier : advPlayer.getActiveModifiers())
                addEffect(oppEffects, playerEffects, modifier.effect);
        }
        if (!enemy.ignoreBiomeEffect)
            addEffect(oppEffects, playerEffects, biomeEffect);
        if (!enemy.ignoreDungeonEffect)
            addEffect(oppEffects, playerEffects, dungeonEffect);
        if (eventData == null || eventData.eventRules.allowsBlessings)
            addEffect(oppEffects, playerEffects, enemy.effect);

        applyAdventureDeckRules(mainGameType.getDeckFormat(), allowsIllegalCommander(playerEffects));
        humanPlayer = RegisteredPlayer.forVariants(playerCount, appliedVariants, playerDeck, null, false, null, null);
        LobbyPlayer playerObject = GamePlayerUtil.getGuiPlayer();
        FSkin.getAvatars().put(playerAvatarKey, advPlayer.avatar());
        playerObject.setAvatarIndex(playerAvatarKey);
        humanPlayer.setPlayer(playerObject);
        humanPlayer.setTeamNumber(0);
        humanPlayer.setStartingLife(FIXED_STARTING_LIFE); // custom: every encounter starts at 20 (effects apply on top; with fair duels, only places' and enemies')
        if (eventData == null || eventData.eventRules.allowsShards)
            humanPlayer.setManaShards(advPlayer.getShards());

        Map<DeckProxy, Pair<List<String>, List<String>>> deckProxyMapMap = null;
        DeckProxy deckProxy = null;
        if (chaosBattle) {
            deckProxyMapMap = DeckProxy.getAllQuestChallenges();
            deckProxy = Aggregates.random(deckProxyMapMap.keySet());
            //playerextras
            List<IPaperCard> playerCards = new ArrayList<>();
            for (String s : deckProxyMapMap.get(deckProxy).getLeft()) {
                playerCards.add(QuestUtil.readExtraCard(s));
            }
            humanPlayer.addExtraCardsOnBattlefield(playerCards);
        }

        addEffects(humanPlayer, playerEffects);

        currentEnemy = enemy.getData();
        boolean bossBattle = currentEnemy.boss;
        // custom: scouting items show the enemy decks before the match starts
        final boolean scouting = advPlayer.hasScouting() && (eventData == null || eventData.eventRules.allowsItems);
        final StringBuilder scoutReport = new StringBuilder();
        for (int i = 0; i < playerCount && currentEnemy != null; i++) {
            Deck deck;

            if (this.chaosBattle) { //random challenge for chaos mode
                if (deckProxyMapMap == null)
                    continue;
                //aiextras
                List<IPaperCard> aiCards = new ArrayList<>();
                for (String s : deckProxyMapMap.get(deckProxy).getRight()) {
                    aiCards.add(QuestUtil.readExtraCard(s));
                }
                this.AIExtras = aiCards;
                deck = deckProxy.getDeck();
            } else if (this.arenaBattleChallenge) {
                deck = pregenDeck(pregen, i);
                if (deck == null) deck = generateEnemyDeck(currentEnemy);
            } else if (this.eventData != null) {
                deck = eventData.nextOpponent.getDeck();
            } else {
                if (currentEnemy.copyPlayerDeck) {
                    deck = this.playerDeck;
                } else {
                    deck = pregenDeck(pregen, i);
                    if (deck == null) deck = generateEnemyDeck(currentEnemy);
                }
            }
            if (deck == null) {
                isDeckMissing = true;
                // custom: the genetic fallback also applies with the AI-tested decks setting, picking a deck in the enemy's colors
                Deck fallback = null;
                if (this.eventData == null && (Config.instance().getConfigData().enableGeneticAI || AdventurePlayer.usesGeneticEnemyDecks()))
                    fallback = GeneticEnemyDecks.pick(currentEnemy.colors);
                isDeckMissingMsg = localizer.getMessage("advDeckMissingForEnemy", currentEnemy.getDisplayName())
                        + (fallback != null ? localizer.getMessage("advGeneticAiDeckWillBeUsed") : localizer.getMessage("advPlayerDeckWillBeUsed"));
                System.err.println(isDeckMissingMsg);
                deck = fallback != null ? fallback : this.playerDeck;
            }
            //A copy of the player's deck keeps the player's commander, already checked by applyAdventureDeckRules.
            if (deck != this.playerDeck && mainGameType.getDeckFormat().hasCommander() && !allowsIllegalCommander(oppEffects))
                deck = withoutIllegalCommanders(deck, mainGameType.getDeckFormat());
            RegisteredPlayer aiPlayer = RegisteredPlayer.forVariants(playerCount, appliedVariants, deck, null, false, null, null);

            LobbyPlayer enemyPlayer = GamePlayerUtil.createAiPlayer(currentEnemy.getName(), selectAI(currentEnemy.ai, bossBattle && eventData == null));
            enemyPlayer.setName(enemy.getDisplayName()); //Override name if defined in the map.(only supported for 1 enemy atm)
            TextureRegion enemyAvatar = enemy.getAvatar(i);
            enemyAvatar.flip(true, false); //flip facing left
            FSkin.getAvatars().put(enemyAvatarKey + i, enemyAvatar);
            enemyPlayer.setAvatarIndex(enemyAvatarKey + i);
            aiPlayer.setPlayer(enemyPlayer);
            aiPlayer.setTeamNumber(currentEnemy.teamNumber);
            aiPlayer.setStartingLife(FIXED_STARTING_LIFE); // custom: every encounter starts at 20 (items/blessings still apply on top)

            Array<EffectData> equipmentEffects = new Array<>();
            if (eventData != null && eventData.eventRules.allowsItems) {
                if (currentEnemy.equipment != null) {
                    for (String oppItem : currentEnemy.equipment) {
                        ItemData item = ItemListData.getItem(oppItem);
                        if (item == null)
                            continue;
                        equipmentEffects.add(item.effect);
                        if (item.effect.opponent != null)
                            playerEffects.add(item.effect.opponent);
                    }
                }
            }
            addEffects(aiPlayer, oppEffects);
            addEffects(aiPlayer, equipmentEffects);

            //add extra cards for challenger mode
            if (chaosBattle) {
                aiPlayer.addExtraCardsOnBattlefield(AIExtras);
            }

            players.add(aiPlayer);

            if (eventData == null) {
                Current.setLatestDeck(deck);
            }
            if (scouting && deck != null)
                scoutReport.append(scoutingReport(currentEnemy.getDisplayName(), deck));

            currentEnemy = currentEnemy.nextEnemy;
        }

        players.add(humanPlayer);

        if(eventData != null && eventData.draft != null) {
            for(RegisteredPlayer p : players)
                p.assignConspiracies();
        }

        final Map<RegisteredPlayer, IGuiGame> guiMap = new HashMap<>();
        guiMap.put(humanPlayer, MatchController.instance);

        hostedMatch = MatchController.hostMatch();

        GameRules rules;

        if (eventData != null) {
            rules = new GameRules(eventData.eventRules.gameType);
            rules.setGamesPerMatch(eventData.eventRules.gamesPerMatch);
            bossBattle = false;
        } else {
            rules = new GameRules(GameType.Adventure);
            rules.setGamesPerMatch(enemy.getData().gamesPerMatch);
        }
        rules.setPlayForAnte(FModel.getPreferences().getPrefBoolean(ForgePreferences.FPref.UI_ANTE));
        rules.setMatchAnteRarity(FModel.getPreferences().getPrefBoolean(ForgePreferences.FPref.UI_ANTE_MATCH_RARITY));
        rules.setAnteIncludeBasicLands(FModel.getPreferences().getPrefBoolean(ForgePreferences.FPref.UI_ANTE_INCLUDE_BASIC_LANDS));
        rules.setManaBurn(false);
        rules.setWarnAboutAICards(false);

        //hostedMatch.setEndGameHook(() -> DuelScene.this.GameEnd());
        final String scoutMsg = scoutReport.length() > 0 ? scoutReport.toString().trim() : null;
        final boolean showIntro = chaosBattle || isDeckMissing || enemy.getData().boss
            || (enemy.getData().copyPlayerDeck && Current.player().isUsingCustomDeck()) || scoutMsg != null;
        //custom: both sides' Elo on the match screen avatars (not in events, the enemy's only in one on one duels)
        if (eventData == null) {
            final String playerElo = EloRatings.label(advPlayer.getDeckElo(playerDeckSlot));
            final String enemyElo = enemy.getData().nextEnemy == null ? opponentEloText() : null;
            System.out.printf("Elo: %s brings %s (%s)%n", enemy.getName(), enemyDeckPath, opponentEloText());
            VAvatar.setBadges(p -> p.isAI() ? enemyElo : playerElo);
        } else {
            VAvatar.setBadges(null);
        }
        MatchController.setIntroShowing(showIntro);
        hostedMatch.startMatch(rules, appliedVariants, players, guiMap, bossBattle ? MusicPlaylist.BOSS : MusicPlaylist.MATCH);
        MatchController.instance.setGameView(hostedMatch.getGameView());
        boolean showMessages = enemy.getData().boss || (enemy.getData().copyPlayerDeck && Current.player().isUsingCustomDeck());
        // the dungeon or plane already said so when it lifts the exclusions itself
        boolean enemyNotice = enemy.ignoreExcludedSets && !CardDb.areExclusionsLifted()
                && FModel.getMagicDb().getCommonCards().hasPrintExclusion();
        Runnable showEnemyNotice = () -> FOptionPane.showMessageDialog(localizer.getMessage("lblEnemyIgnoresExcludedSets"),
                localizer.getMessage("lblExcludedSets"));
        LoadingOverlay matchOverlay;
        final Runnable introFinished = () -> {
            MatchController.setIntroShowing(false);
            if (enemyNotice)
                showEnemyNotice.run();
        };
        //The scouting report comes after any boss intro, and the match waits for both.
        final Runnable showScoutReport = () -> {
            scoutDialogue = createFOption(scoutMsg, "Scouting report", getFBEnemyAvatar(), introFinished);
            FThreads.invokeInEdtNowOrLater(() -> scoutDialogue.show());
        };
        if (chaosBattle || showMessages || isDeckMissing) {
            final FBufferedImage fb = getFBEnemyAvatar();
            final Runnable introDone = scoutMsg != null ? showScoutReport : introFinished;
            String Intro = enemy.getBossIntro();
            if (Intro != null) {
                bossDialogue = createFOption((Intro), enemy.getDisplayName(), fb, introDone);
            } else {
                int randomKey = Aggregates.randomInt(1, 35);
                String lookupKey = introKeysMap.get(randomKey);

                bossDialogue = createFOption(isDeckMissing ? isDeckMissingMsg : localizer.getMessage(lookupKey),
                        enemy.getDisplayName(), fb, introDone);
            }
            matchOverlay = new LoadingOverlay(() -> FThreads.delayInEDT(300, () -> FThreads.invokeInEdtNowOrLater(() ->
                    bossDialogue.show())), false, true);
        } else if (scoutMsg != null) {
            matchOverlay = new LoadingOverlay(() -> FThreads.delayInEDT(300, showScoutReport), false, true);
        } else if (enemyNotice) {
            matchOverlay = new LoadingOverlay(() -> FThreads.delayInEDT(300, showEnemyNotice), false, true);
        } else {
            matchOverlay = new LoadingOverlay(null);
        }
        for (final Player p : hostedMatch.getGame().getPlayers()) {
            if (p.getController() instanceof PlayerControllerHuman) {
                final PlayerControllerHuman humanController = (PlayerControllerHuman) p.getController();
                humanController.setGui(MatchController.instance);
                MatchController.instance.setOriginalGameController(p.getView(), humanController);
                MatchController.instance.openView(new TrackableCollection<>(p.getView()));
            }
        }
        super.enter();
        matchOverlay.show();
        if (resumedAfterPregen)
            Forge.clearTransitionScreen(true); // Forge.switchScene skipped this while we were generating
    }

    private static final String PLACEHOLDER_MAIN = "Wastes";
    private static final String PLACEHOLDER_COMMANDER = "Atogatog";
    private static final String PLACEHOLDER_ATTRACTION = "Coin-Operated Pony";
    private static final String PLACEHOLDER_CONTRAPTION = "Automatic Fidget Spinner";

    private static boolean allowsIllegalCommander(Array<EffectData> effects) {
        for (EffectData effect : effects) {
            if (effect.allowIllegalCommander)
                return true;
        }
        return false;
    }

    private static final int SCOUT_CARD_COUNT = 12;

    /** Custom: a short report of an enemy deck for scouting items: its colors and its most played spells. */
    private static String scoutingReport(String enemyName, Deck deck) {
        int colorMask = 0;
        int lands = 0;
        List<Map.Entry<PaperCard, Integer>> spells = new ArrayList<>();
        Map<String, Integer> byName = new HashMap<>();
        Map<String, PaperCard> cardByName = new HashMap<>();
        List<PaperCard> commanders = deck.getCommanders();
        for (Map.Entry<PaperCard, Integer> e : deck.getMain()) {
            PaperCard card = e.getKey();
            if (card.getRules().getType().isLand()) {
                lands += e.getValue();
                continue;
            }
            colorMask |= card.getRules().getColor().getColor();
            byName.merge(card.getName(), e.getValue(), Integer::sum);
            cardByName.putIfAbsent(card.getName(), card);
        }
        for (PaperCard commander : commanders)
            colorMask |= commander.getRules().getColorIdentity().getColor();
        for (Map.Entry<String, Integer> e : byName.entrySet())
            spells.add(new AbstractMap.SimpleEntry<>(cardByName.get(e.getKey()), e.getValue()));
        //Most copies first, then the rarer and more expensive cards: those are the ones to watch out for.
        spells.sort(Comparator.<Map.Entry<PaperCard, Integer>>comparingInt(Map.Entry::getValue).reversed()
                .thenComparing(e -> e.getKey().getRarity().ordinal(), Comparator.reverseOrder())
                .thenComparing(e -> e.getKey().getRules().getManaCost().getCMC(), Comparator.reverseOrder()));

        ColorSet colors = ColorSet.fromMask(colorMask);
        List<String> colorNames = new ArrayList<>();
        if (colors.hasWhite()) colorNames.add("White");
        if (colors.hasBlue()) colorNames.add("Blue");
        if (colors.hasBlack()) colorNames.add("Black");
        if (colors.hasRed()) colorNames.add("Red");
        if (colors.hasGreen()) colorNames.add("Green");

        StringBuilder sb = new StringBuilder();
        sb.append(enemyName).append(" (").append(deck.getMain().countAll()).append(" cards, ").append(lands).append(" lands)\n");
        sb.append("Colors: ").append(colorNames.isEmpty() ? "Colorless" : String.join(", ", colorNames)).append("\n");
        if (!commanders.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (PaperCard commander : commanders)
                names.add(commander.getName());
            sb.append("Commander: ").append(String.join(", ", names)).append("\n");
        }
        sb.append("Main cards:\n");
        for (int i = 0; i < spells.size() && i < SCOUT_CARD_COUNT; i++)
            sb.append(spells.get(i).getValue()).append("x ").append(spells.get(i).getKey().getName()).append("\n");
        if (spells.size() > SCOUT_CARD_COUNT)
            sb.append("... and ").append(spells.size() - SCOUT_CARD_COUNT).append(" more\n");
        return sb.append("\n").toString();
    }

    private static Deck withoutIllegalCommanders(Deck deck, DeckFormat format) {
        List<PaperCard> illegal = new ArrayList<>();
        for (PaperCard commander : deck.getCommanders()) {
            if (!format.isLegalCommander(commander.getRules()))
                illegal.add(commander);
        }
        if (illegal.isEmpty())
            return deck;
        //Edit a copy, because the deck can be one that is reused.
        Deck copy = new Deck(deck);
        copy.get(DeckSection.Commander).removeAllFlat(illegal);
        copy.getMain().add(illegal);
        return copy;
    }

    private void applyAdventureDeckRules(DeckFormat format, boolean allowIllegalCommander) {
        if(FModel.getPreferences().getPrefBoolean(ForgePreferences.FPref.DEV_MODE_ENABLED)
                && !FModel.getPreferences().getPrefBoolean(ForgePreferences.FPref.ENFORCE_DECK_LEGALITY))
            return;

        //Can't just keep the player from entering a battle if their deck is invalid. So instead we'll just edit their deck.
        CardPool mainSection = playerDeck.getMain(), attractions = playerDeck.get(DeckSection.Attractions), contraptions = playerDeck.get(DeckSection.Contraptions);

        if (eventData == null)
            removeCardsModifiersDisallow();

        if(format.hasCommander()) {
            applyAdventureCommandZoneRules(playerDeck, format, allowIllegalCommander);
        }

        removeExcessCopies(mainSection, format);
        removeExcessCopies(attractions, format);
        removeExcessCopies(contraptions, format);

        int mainSize = mainSection.countAll();

        int maxDeckSize = format == DeckFormat.Adventure ? Integer.MAX_VALUE : format.getMainRange().getMaximum();
        int minDeckSize = format == DeckFormat.Adventure ? Config.instance().getConfigData().minDeckSize : format.getMainRange().getMinimum();

        if(format.hasCommander() && playerDeck.has(DeckSection.Commander)) {
            //If they have a partner commander, it counts toward the 99.
            int commandExtras = Math.max(0, playerDeck.get(DeckSection.Commander).countAll() - 1);
            mainSize += commandExtras;
            maxDeckSize = applyCommanderSizeRule(playerDeck.getCommanders(), maxDeckSize);
        }
        if (eventData == null && Current.player().hasModifierRule(modifier -> modifier.noMaxDeckSize))
            maxDeckSize = Integer.MAX_VALUE;

        int excessCards = mainSize - maxDeckSize;
        if (excessCards > 0) {
            List<PaperCard> removals = Aggregates.random(mainSection.toFlatList(), excessCards);
            mainSection.removeAllFlat(removals);
        }

        int missingCards = minDeckSize - mainSize;
        if (missingCards > 0) //Replace unknown cards for a Wastes.
            mainSection.add(PLACEHOLDER_MAIN, missingCards);

        if(attractions != null && !attractions.isEmpty()) {
            int missingAttractions = 10 - attractions.countAll(); //TODO: These shouldn't be hard coded but DeckFormat's gonna need some reorganizing to fetch this dynamically
            if(missingAttractions > 0)
                attractions.add(PLACEHOLDER_ATTRACTION, missingAttractions);
        }
        if(contraptions != null && !contraptions.isEmpty()) {
            int missingContraptions = 15 - contraptions.countAll();
            if(missingContraptions > 0)
                contraptions.add(PLACEHOLDER_CONTRAPTION, missingContraptions);
        }
    }

    /** The rules after this replace a removed commander and fill the deck up to its minimum size. */
    private void removeCardsModifiersDisallow() {
        for (DeckSection section : List.of(DeckSection.Main, DeckSection.Commander)) {
            CardPool pool = playerDeck.get(section);
            if (pool != null)
                pool.retainIf(Current.player()::modifiersAllowCard);
        }
    }

    private static void removeExcessCopies(CardPool section, DeckFormat format) {
        if(section == null)
            return;
        Map<String, List<PaperCard>> removals = new HashMap<>();
        for(Map.Entry<PaperCard, Integer> e : section) {
            PaperCard card = e.getKey();
            String cardName = card.getCardName();
            if(removals.containsKey(cardName))
                continue; //Already processed.
            int amount = section.countByName(cardName);
            int limit = format.getMaxCardCopies(card);
            if(amount > limit) {
                removals.put(cardName, getItemsToRemove(section, cardName, amount - limit));
            }
        }
        for(List<PaperCard> list : removals.values())
            section.removeAllFlat(list);
    }

    private static List<PaperCard> getItemsToRemove(CardPool section, String cardName, int copies) {
        List<PaperCard> matchedList = new ArrayList<>();
        List<PaperCard> flatList = section.toFlatList();

        for (int i = 0; i < flatList.size(); i++) {
            PaperCard card = flatList.get(i);
            if (card != null && card.getCardName().equals(cardName)) {
                matchedList.add(card);
            }
        }

        Collections.shuffle(matchedList);
        if (matchedList.size() > copies) {
            return matchedList.subList(0, copies);
        }
        return matchedList;
    }

    //Applies DeckRule:Size:AdjustMax$ from any commander that has one (e.g. Whtz, the Bibliophile).
    private static int applyCommanderSizeRule(List<PaperCard> commanders, int maxDeckSize) {
        for(PaperCard commander : commanders) {
            for(DeckRule rule : DeckRule.parseAll(commander)) {
                if(!(rule instanceof DeckRuleSize) || !rule.isActiveFor(DeckSection.Commander))
                    continue;
                DeckRuleSize sizeRule = (DeckRuleSize) rule;
                if(sizeRule.removesMaxDeckSize())
                    maxDeckSize = Integer.MAX_VALUE;
                else if(maxDeckSize != Integer.MAX_VALUE)
                    maxDeckSize += sizeRule.getMaxDelta();
            }
        }
        return maxDeckSize;
    }

    private static void applyAdventureCommandZoneRules(Deck playerDeck, DeckFormat format, boolean allowIllegalCommander) {
        CardPool commandPool = playerDeck.getOrCreate(DeckSection.Commander);

        //1. Validate command section.
        List<PaperCard> removals = new ArrayList<>();
        List<PaperCard> commanders = playerDeck.getCommanders(); //ordered flat list
        boolean enforceLegality = !allowIllegalCommander && FModel.getPreferences().getPrefBoolean(ForgePreferences.FPref.ENFORCE_DECK_LEGALITY);
        if (commanders.size() > 2) {
            removals.addAll(commanders.subList(2, commanders.size()));
            commanders = commanders.subList(0, 2);
        }
        if (!commanders.isEmpty()) {
            PaperCard mainCommander = commanders.get(0);
            if (!format.isAllowedCommander(mainCommander.getRules(), enforceLegality))
                removals.add(mainCommander);
            if (commanders.size() > 1) {
                PaperCard partnerCommander = commanders.get(1);
                if (removals.contains(mainCommander)) {
                    if (!format.isAllowedCommander(partnerCommander.getRules(), enforceLegality))
                        removals.add(partnerCommander); //Main is invalid but partner is valid.
                } else if (!format.isAllowedPartnership(playerDeck, mainCommander.getRules(), partnerCommander.getRules(), enforceLegality))
                    removals.add(partnerCommander); //Invalid partnership.
            }
        }
        commandPool.removeAllFlat(removals);
        CardPool mainPool = playerDeck.getMain();
        mainPool.add(removals); //Dump all the removed cards into the main pool.

        //2. If you're missing a commander, install a terrible one.
        if(commandPool.isEmpty()) {
            commandPool.add(PLACEHOLDER_COMMANDER, 1);
        }

        //3. Validate quantities across command zone and main section
        //In other words if it's your commander, make sure there isn't a copy in your main deck.
        for(Map.Entry<PaperCard, Integer> e : commandPool) {
            PaperCard card = e.getKey();
            int limit = format.getMaxCardCopies(card);
            int amountMain = mainPool.countByName(card);
            if(amountMain > 0) {
                int amountCommand = commandPool.countByName(card);
                int toRemove = Math.max(0, (amountMain + amountCommand) - limit);
                if(toRemove > 0) {
                    mainPool.removeAllFlat(getItemsToRemove(mainPool, card.getCardName(), toRemove));
                }
            }
        }

        //4. Filter for color identity.
        byte cmdCI = 0;
        int wildColors = 0; //For Prismatic Piper and friends.
        List<DeckRuleColorIdentity> ciRules = new ArrayList<>();
        for(PaperCard commander : playerDeck.getCommanders()) {
            cmdCI |= commander.getRules().getColorIdentity().getColor();
            wildColors += commander.getRules().getAddsWildCardColor() ? 1 : 0;
            for(DeckRule rule : DeckRule.parseAll(commander)) {
                if(rule instanceof DeckRuleColorIdentity && rule.isActiveFor(DeckSection.Commander))
                    ciRules.add((DeckRuleColorIdentity) rule);
            }
        }
        for(Map.Entry<PaperCard, Integer> e : mainPool) {
            PaperCard card = e.getKey();
            if(DeckFormat.allowsOffColorIdentity(ciRules, card.getRules())
                    || DeckFormat.approvesAdditionalColor(ciRules, card.getRules(), cmdCI))
                continue; //Exempted or covered by the commander's DeckRule:ColorIdentity.
            ColorSet missingColors = card.getRules().getColorIdentity().getMissingColors(cmdCI);
            if (missingColors.countColors() > 0) {
                if (missingColors.countColors() <= wildColors) {
                    wildColors -= missingColors.countColors();
                    cmdCI |= missingColors.getColor();
                } else {
                    mainPool.removeAll(card);
                }
            }
        }
    }

    @Override
    public FScreen getScreen() {
        return MatchController.getView();
    }

    @Override
    public boolean leave() {
        pregenToken++;
        pregenInFlight = false;
        pregenDecks = null;
        VAvatar.setBadges(null); //custom: the Elo badges belong to this duel only
        Adventure.getInstance().renderTransitionScreen = true;
        return super.leave();
    }

    public void initDuels(PlayerSprite playerSprite, EnemySprite enemySprite) {
        initDuels(playerSprite, enemySprite, false, null);
    }

    public void initDuels(PlayerSprite playerSprite, EnemySprite enemySprite, boolean isArena, AdventureEventData eventData) {
        this.player = playerSprite;
        this.enemy = enemySprite;
        //Discard the previous opponent's cached portrait before the next duel.
        enemyAvatar.clear();
        this.isArena = isArena;
        this.eventData = eventData;
        //Each caller sets the layers of its own place after this call.
        setEffectLayers(null, null, false);
        if (eventData != null && eventData.eventRules == null)
            eventData.eventRules = new AdventureEventData.AdventureEventRules(AdventureEventController.EventFormat.Constructed, 1.0f);
        this.arenaBattleChallenge = isArena && Current.player().isHardorInsaneDifficulty();
        if (eventData != null && eventData.registeredDeck != null)
            this.playerDeck = (Deck) eventData.registeredDeck.copyTo("EventDeckCopy");
        else
            this.playerDeck = (Deck) Current.player().getSelectedDeck().copyTo("PlayerDeckCopy");
        this.chaosBattle = this.enemy.getData().copyPlayerDeck && Current.player().isFantasyMode();
        this.enemyDeckPath = null; //custom: Elo
        this.playerDeckSlot = eventData == null ? Current.player().getSelectedDeckIndex() : -1;
        this.AIExtras.clear();
        this.playerExtras.clear();
    }

    /**
     * Decide the opponent's AI profile. An enemy that names a profile in its data gets that one ("boss" included).
     * Otherwise bosses (and the minions that fight next to them) use the Boss profile, arena opponents the Hardest one
     * and everybody else the Hard one.
     */
    private String selectAI(String ai, boolean boss) {
        String AI = ""; //Use user settings if it's null.
        if (ai != null) {
            AI = switch (ai.toLowerCase()) { //We use this way to ensure capitalization is exact.
                //We don't want misspellings here.
                case "default" -> "Default";
                case "reckless" -> "Reckless";
                case "cautious" -> "Cautious";
                case "experimental" -> "Experimental";
                case "hard" -> "Hard";
                case "hardest" -> "Hardest";
                case "boss" -> bossProfile();
                default -> ""; //User settings.
            };
        }
        // custom: enemies without their own AI play the Hard profile; bosses the Boss one, arena opponents the Hardest one
        if (AI.isEmpty())
            AI = boss ? bossProfile() : isArena ? "Hardest" : "Hard";
        // custom: a challenge item makes every regular opponent play the hardest profile
        if (eventData == null && Current.player().hasChallenge() && !BOSS_PROFILE.equals(AI))
            AI = "Hardest";
        return AI;
    }

    private static final String BOSS_PROFILE = "Boss";

    /**
     * Custom: the Boss AI profile (Hardest plus a deeper search that also sees the player's hand and library), or
     * Hardest when the installed resources do not have it yet.
     */
    private static String bossProfile() {
        return forge.ai.AiProfileUtil.getAvailableProfiles().contains(BOSS_PROFILE) ? BOSS_PROFILE : "Hardest";
    }

    /** Whether the current duel is an arena duel. */
    public boolean isArenaDuel() {
        return isArena;
    }

    private FBufferedImage getFBEnemyAvatar() {
        return enemyAvatar;
    }
}
