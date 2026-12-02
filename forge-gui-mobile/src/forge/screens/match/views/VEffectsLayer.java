package forge.screens.match.views;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.IntMap;
import com.google.common.collect.Multimap;
import com.google.common.eventbus.Subscribe;

import forge.Forge;
import forge.Graphics;
import forge.game.Game;
import forge.game.GameEntityView;
import forge.game.card.CardView;
import forge.game.card.CounterEnumType;
import forge.game.event.GameEvent;
import forge.game.event.GameEventAttackersDeclared;
import forge.game.event.GameEventBlockersDeclared;
import forge.game.event.GameEventCardChangeZone;
import forge.game.event.GameEventCardCounters;
import forge.game.event.GameEventCardDamaged;
import forge.game.event.GameEventPlayerDamaged;
import forge.game.event.GameEventPlayerLivesChanged;
import forge.game.event.GameEventSpellAbilityCast;
import forge.game.event.GameEventTurnBegan;
import forge.game.player.PlayerView;
import forge.game.spellability.StackItemView;
import forge.game.zone.ZoneType;
import forge.localinstance.properties.ForgePreferences.FPref;
import forge.model.FModel;
import forge.screens.match.MatchController;
import forge.screens.match.MatchScreen;
import forge.screens.match.fx.Burst;
import forge.screens.match.fx.CardGhost;
import forge.screens.match.fx.FloatText;
import forge.screens.match.fx.Fx;
import forge.screens.match.fx.FxAnchors;
import forge.screens.match.fx.FxEffect;
import forge.screens.match.fx.FxEffect.Anchor;
import forge.screens.match.fx.Streak;
import forge.screens.match.fx.TurnBanner;

/**
 * Game-feel effects drawn above the duel (MatchScreen.drawOverlay): life and damage numbers, hits, deaths,
 * cards flying between zones, spells shown while cast, turn banner, attack and block highlights.
 * Game events arrive on the game thread and are only queued; everything else runs on the render thread.
 * Effects are short (0.3-0.8 s), never take input and never hold the game; when too many arrive at once
 * (board wipes, big draws) they are merged or dropped.
 */
public final class VEffectsLayer {
    private VEffectsLayer() { }

    private static final int MAX_EFFECTS = 48;
    private static final int MAX_QUEUE = 256;
    private static final long STALE_NANOS = 1_500_000_000L; // events older than this are dropped, never replayed late
    private static final int MAX_BURST_GHOSTS = 4;           // draw 7 / mill 10: only the first few fly

    private static final class Pending {
        final GameEvent event;
        final long time = Fx.now();
        Pending(GameEvent event) { this.event = event; }
    }

    private static final ConcurrentLinkedQueue<Pending> queue = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger queued = new AtomicInteger();
    private static volatile boolean enabled = true;
    private static volatile boolean resetPending;
    private static WeakReference<Game> attached = new WeakReference<>(null);

    // render thread only
    private static final List<FxEffect> effects = new ArrayList<>();
    private static final IntMap<CardGhost> castGhosts = new IntMap<>();
    private static final IntMap<Rectangle> castFrom = new IntMap<>();
    private static boolean started; // after the first turn began: no flying cards for opening hands and mulligans
    private static int frames;
    private static Object burstKey;
    private static long burstTime;
    private static int burstCount;
    private static final Rectangle tmp = new Rectangle();
    private static long holdUntil; // effects of the event being handled wait for the spell still flying in
    private static long eventTime; // when the event being handled happened in the game
    private static long leaveTime; // when the current run of cards leaving the battlefield started

    /** False when the player turned the effects off in the settings. */
    public static boolean isEnabled() {
        return enabled;
    }

    /** True while a spell's card is flying in to its place on the table stack (VTableStack shows it once it lands). */
    public static boolean isArriving(int cardId) {
        if (!enabled) { return false; }
        CardGhost gh = castGhosts.get(cardId);
        return gh != null && gh.isArriving();
    }

    // the table layout's piles, card back row and hand fan, for cards flying between zones
    private static final Rectangle zoneRect = new Rectangle();
    private static Rectangle tableZone(PlayerView p, ZoneType zone) {
        VPlayerPanel pp = MatchScreen.getPlayerPanel(p);
        return pp != null && pp.getTableZoneRect(zone, zoneRect) ? zoneRect : null;
    }

    private static boolean isTable() {
        return VPlayerPanel.isTableLayout();
    }

    /** Subscribes to a new game's events; repeated calls for the same game are ignored. */
    public static synchronized void attach(Game game) {
        enabled = FModel.getPreferences().getPrefBoolean(FPref.UI_DUEL_EFFECTS);
        FxAnchors.zoneLocator = VEffectsLayer::tableZone;
        if (game == null || attached.get() == game) { return; }
        attached = new WeakReference<>(game);
        queue.clear();
        queued.set(0);
        resetPending = true;
        game.subscribeToEvents(new Listener(game));
    }

    /** Receives game events on the game thread and queues the interesting ones. */
    public static final class Listener {
        private final WeakReference<Game> game;
        Listener(Game game) { this.game = new WeakReference<>(game); }

        @Subscribe
        public void receive(GameEvent ev) {
            if (!enabled || game.get() != attached.get() || !wanted(ev)) { return; }
            if (queued.get() >= MAX_QUEUE) { return; }
            queue.add(new Pending(ev));
            queued.incrementAndGet();
            Gdx.graphics.requestRendering();
        }

        private static boolean wanted(GameEvent ev) {
            return ev instanceof GameEventPlayerLivesChanged || ev instanceof GameEventPlayerDamaged
                    || ev instanceof GameEventCardDamaged || ev instanceof GameEventCardChangeZone
                    || ev instanceof GameEventSpellAbilityCast || ev instanceof GameEventTurnBegan
                    || ev instanceof GameEventAttackersDeclared || ev instanceof GameEventBlockersDeclared
                    || ev instanceof GameEventCardCounters;
        }
    }

    /** Called by MatchScreen.drawOverlay every frame, after the cards are drawn. */
    public static void draw(Graphics g) {
        if ((frames++ & 31) == 0) {
            enabled = FModel.getPreferences().getPrefBoolean(FPref.UI_DUEL_EFFECTS);
        }
        if (resetPending) {
            resetPending = false;
            effects.clear();
            castGhosts.clear();
            castFrom.clear();
            FxAnchors.clear();
            started = false;
        }
        if (!enabled) {
            if (!effects.isEmpty()) { effects.clear(); castGhosts.clear(); }
            queue.clear();
            queued.set(0);
            return;
        }
        FxAnchors.track();
        final long now = Fx.now();
        Pending p;
        while ((p = queue.poll()) != null) {
            queued.decrementAndGet();
            if (now - p.time > STALE_NANOS) { continue; }
            try {
                eventTime = p.time;
                holdUntil = spellArrival(p.event, now);
                handle(p.event);
            } catch (RuntimeException e) {
                // a view changed under us: skip this one effect
            }
        }
        holdUntil = 0;
        if (effects.isEmpty()) { return; }
        // the banner at the bottom (a spell shown over it stays readable), then ghosts, hits, numbers on top
        for (int pass = 0; pass < 4; pass++) { drawPass(g, now, pass); }
        Gdx.graphics.requestRendering();
    }

    private static int layer(FxEffect e) {
        if (e instanceof TurnBanner) { return 0; }
        if (e instanceof CardGhost) { return 1; }
        if (e instanceof FloatText) { return 3; }
        return 2;
    }

    private static void drawPass(Graphics g, long now, int pass) {
        for (int i = 0; i < effects.size(); ) {
            FxEffect e = effects.get(i);
            if (layer(e) != pass) { i++; continue; }
            boolean alive;
            try {
                alive = e.draw(g, now);
            } catch (RuntimeException ex) {
                alive = false;
            }
            if (alive) {
                i++;
            } else {
                removeAt(i);
            }
        }
    }

    // ------------------------------------------------------------------ events

    // The game resolves a spell long before its card has flown to the middle of the table (the AI passes at once):
    // what it does (damage, deaths) waits until the card is there, so cause is shown before effect.
    private static long spellArrival(GameEvent ev, long now) {
        if (ev instanceof GameEventSpellAbilityCast || ev instanceof GameEventTurnBegan) { return 0; }
        long at = 0;
        for (CardGhost gh : castGhosts.values()) { at = Math.max(at, gh.arrivesAt()); }
        return at <= now ? 0 : Math.min(at, now + Fx.nanos(0.6f));
    }

    private static void handle(GameEvent ev) {
        if (ev instanceof GameEventTurnBegan e) {
            turnBegan(e);
        } else if (ev instanceof GameEventPlayerLivesChanged e) {
            lifeChanged(e.player(), e.newLives() - e.oldLives());
        } else if (ev instanceof GameEventPlayerDamaged e) {
            if (e.source() != null && e.amount() > 0) {
                add(new Streak(source(e.source()), FxEffect.avatar(e.target()), e.combat() ? colorOf(e.source().getController()) : Fx.GOLD,
                        false, 0f, 0.38f, null), false);
            }
        } else if (ev instanceof GameEventCardDamaged e) {
            cardDamaged(e.card(), e.source(), e.amount());
        } else if (ev instanceof GameEventCardChangeZone e) {
            zoneChanged(e);
        } else if (ev instanceof GameEventSpellAbilityCast e) {
            cast(e);
        } else if (ev instanceof GameEventAttackersDeclared e) {
            attackers(e.attackersMap());
        } else if (ev instanceof GameEventBlockersDeclared e) {
            blockers(e.blockers());
        } else if (ev instanceof GameEventCardCounters e) {
            counters(e);
        }
    }

    private static boolean isLocal(PlayerView p) {
        return p != null && MatchController.instance.isLocalPlayer(p);
    }

    private static Color colorOf(PlayerView p) {
        return isLocal(p) ? Fx.USER : Fx.OPPONENT;
    }

    private static void turnBegan(GameEventTurnBegan e) {
        started = true;
        PlayerView p = e.turnOwner();
        String title = isLocal(p) ? Forge.getLocalizer().getMessageorUseDefault("lblFxYourTurn", "Your turn")
                : Forge.getLocalizer().getMessageorUseDefault("lblFxPlayersTurn", "{0}'s turn").replace("{0}", p.getName());
        String sub = Forge.getLocalizer().getMessageorUseDefault("lblFxTurnNumber", "Turn {0}").replace("{0}", String.valueOf(e.turnNumber()));
        TurnBanner banner = new TurnBanner(title, sub, colorOf(p), 0.9f);
        // the last spell of the previous turn may still be shown where the banner goes: let it leave first
        long clear = 0;
        for (CardGhost gh : castGhosts.values()) { clear = Math.max(clear, gh.clearsAt()); }
        banner.notBefore(Math.min(clear, Fx.now() + Fx.nanos(0.8f)));
        add(banner, true);
    }

    private static void lifeChanged(PlayerView p, int delta) {
        if (p == null || delta == 0) { return; }
        Color c = delta < 0 ? Fx.DAMAGE : Fx.HEAL;
        String key = "life" + p.getId() + (delta < 0 ? "-" : "+");
        if (!mergeNumber(key, delta)) {
            add(new FloatText(FxEffect.life(p), key, delta, null, c, Fx.BIG_FONT, 0.85f).beside(), true);
        }
        add(new Burst(FxEffect.avatar(p), Burst.Kind.HIT, c, 0f, 0.4f, "lifehit" + p.getId()), true);
    }

    private static void cardDamaged(CardView card, CardView source, int amount) {
        if (card == null || amount <= 0) { return; }
        int id = card.getId();
        String key = "dmg" + id;
        Anchor at = cardOrPlace(id);
        if (!mergeNumber(key, -amount)) {
            add(new FloatText(at, key, -amount, null, Fx.DAMAGE, Fx.NUMBER_FONT, 0.75f), true);
        }
        add(new Burst(at, Burst.Kind.HIT, Fx.DAMAGE, 0f, 0.3f, "hit" + id), false);
        if (source != null && source.getId() != id) {
            boolean combat = isOnBattlefield(source) && card.getController() != source.getController() && !hasCastGhost(source);
            add(new Streak(source(source), at, combat ? colorOf(source.getController()) : Fx.GOLD,
                    false, 0f, 0.38f, null), false);
        }
    }

    // follows the card while it is on screen; once it is gone, stays where it was when the event happened
    private static Anchor cardOrPlace(int id) {
        final Rectangle was = new Rectangle();
        final boolean known = FxAnchors.cardAt(id, eventTime, was);
        return out -> {
            if (FxAnchors.cardLive(id, out)) { return true; }
            out.set(was);
            return known;
        };
    }

    private static boolean isOnBattlefield(CardView c) {
        return FxAnchors.permanentLive(c.getId());
    }

    private static boolean hasCastGhost(CardView c) {
        return castGhosts.get(c.getId()) != null;
    }

    private static void zoneChanged(GameEventCardChangeZone e) {
        CardView card = e.card();
        if (card == null) { return; }
        ZoneType from = e.from() == null ? null : e.from().zoneType();
        ZoneType to = e.to() == null ? null : e.to().zoneType();
        int id = card.getId();
        if (from == ZoneType.Battlefield) {
            // a board wipe: shards for the first few, a plain flash for the rest, nothing past ten
            int n = countBurst("leave");
            if (n >= 10) { return; }
            if (n == 0) { leaveTime = eventTime; }
            // where it was when the first of them left, before the rest of the board slid over
            Anchor where = FxAnchors.cardAt(id, leaveTime, tmp) ? FxEffect.fixed(tmp) : FxEffect.card(id);
            if (to == ZoneType.Graveyard || to == null) {
                add(new Burst(where, n < 3 ? Burst.Kind.SHATTER : Burst.Kind.HIT, Fx.DAMAGE, 0f, 0.45f, "leave" + id), false);
            } else if (to == ZoneType.Exile) {
                add(new Burst(where, Burst.Kind.DISSOLVE, Fx.EXILE, 0f, 0.45f, "leave" + id), false);
            }
            return;
        }
        if (to == ZoneType.Battlefield) {
            CardGhost gh = castGhosts.remove(id);
            if (gh != null) { gh.landed(); }
            // the AI just put this onto the battlefield: pulse it once the entry flight has landed
            if (started && !isLocal(card.getController()) && countBurst("enter") < MAX_BURST_GHOSTS) {
                add(new Burst(FxEffect.card(id), Burst.Kind.PULSE, Fx.GOLD, 0.28f, 0.75f, "new" + id), false);
            }
            return;
        }
        if (!started) { return; }
        PlayerView fromP = e.from() == null ? card.getOwner() : e.from().player();
        PlayerView toP = e.to() == null ? card.getOwner() : e.to().player();
        if (to == ZoneType.Stack) {
            // remember where it came from; it is shown once really cast (targets and costs chosen), see cast()
            if (castFrom.size > 32) { castFrom.clear(); }
            if (spellOrigin(card, from, fromP)) { castFrom.put(id, new Rectangle(tmp)); }
            return;
        }
        if (!isPile(to)) { return; }
        Anchor dest = FxEffect.zone(toP, to);
        if (from == ZoneType.Stack) {
            CardGhost gh = castGhosts.get(id);
            if (gh != null && gh.isOnStack()) {
                gh.retarget(dest);
                return;
            }
            float h = FxAnchors.cardHeight();
            if (isTable() && FxAnchors.card(id, tmp)) {
                // the table stack showed it: it goes from its card there to the pile, shrinking to the pile's size
                add(new CardGhost(card, true, null, tmp, dest, 0f, true, 0f, null), false);
                return;
            }
            if (!FxAnchors.spotlight(tmp)) { return; }
            tmp.set(tmp.x - h / 2.8f, tmp.y - h / 2, h / 1.4f, h);
            add(new CardGhost(card, true, null, tmp, dest, isTable() ? 0f : h * 0.45f, true, 0f, null), false);
            return;
        }
        if (!isPile(from)) { return; }
        // several cards moving the same way at once (draw 7, mill): stagger the first few, skip the rest
        int burstCount = countBurst(fromP.getId() + ":" + from + ">" + to);
        if (burstCount >= MAX_BURST_GHOSTS) { return; }

        float h = FxAnchors.cardHeight();
        boolean table = isTable(); // piles and the card back row are cards already: fly from one card to the other
        if (!(from == ZoneType.Hand && FxAnchors.card(id, tmp)) && !FxAnchors.zone(fromP, from, tmp)) { return; }
        if (!(from == ZoneType.Hand && tmp.height > h * 0.5f) && !(table && isCardShaped(tmp))) { // a tab: start as a small card on it
            float sh = h * 0.55f;
            tmp.set(tmp.x + tmp.width / 2 - sh / 2.8f, tmp.y + tmp.height / 2 - sh / 2, sh / 1.4f, sh);
        }
        boolean faceUp = MatchController.instance.mayView(card) && !(to == ZoneType.Library);
        boolean intoHand = to == ZoneType.Hand && isLocal(toP);
        Anchor target = intoHand ? handSlot(id, toP) : dest;
        add(new CardGhost(card, faceUp, faceUp ? null : MatchController.getPlayerSleeve(card.getOwner()), tmp, target,
                intoHand || table ? 0f : h * 0.45f, !intoHand, burstCount * 0.08f, null), false);
    }

    /** How many events of this kind arrived just before this one (0 for the first of a burst). */
    private static int countBurst(Object key) {
        long now = Fx.now();
        if (key.equals(burstKey) && now - burstTime < Fx.nanos(0.3f)) {
            burstCount++;
        } else {
            burstKey = key;
            burstCount = 0;
        }
        burstTime = now;
        return burstCount;
    }

    private static boolean isCardShaped(Rectangle r) {
        return r.width > 0 && r.height > r.width * 1.2f;
    }

    private static boolean isPile(ZoneType z) {
        return z == ZoneType.Library || z == ZoneType.Hand || z == ZoneType.Graveyard || z == ZoneType.Exile;
    }

    // a card drawn into the local hand flies to its own slot once the hand shows it
    private static Anchor handSlot(int id, PlayerView p) {
        return out -> FxAnchors.cardLive(id, out) || FxAnchors.zone(p, ZoneType.Hand, out);
    }

    // where a spell starts its flight: its spot in the local hand, else the zone it came from; a card-sized rect in tmp
    private static boolean spellOrigin(CardView card, ZoneType from, PlayerView fromP) {
        float h = FxAnchors.cardHeight();
        if (!(from == ZoneType.Hand && FxAnchors.card(card.getId(), tmp))
                && !FxAnchors.zone(fromP, from == null ? ZoneType.Hand : from, tmp)
                && !FxAnchors.avatar(card.getController(), tmp)) {
            return false;
        }
        if (isTable() && isCardShaped(tmp)) { return true; } // a card in the hand fan or the card back row
        if (tmp.height < h * 0.5f || tmp.width > tmp.height) { // a tab, pile or avatar: start as a small card on it
            float sh = h * 0.6f;
            tmp.set(tmp.x + tmp.width / 2 - sh / 2.8f, tmp.y + tmp.height / 2 - sh / 2, sh / 1.4f, sh);
        }
        return true;
    }

    private static void castStarted(CardView card) {
        int id = card.getId();
        if (castGhosts.get(id) != null) { return; }
        Rectangle from = castFrom.remove(id);
        if (from == null) {
            if (!spellOrigin(card, ZoneType.Hand, card.getController())) { return; }
            from = tmp;
        }
        boolean mine = isLocal(card.getController());
        if (isTable()) {
            // the table stack shows spells as cards: the card flies to its place there and becomes that card, so it is
            // never shown twice. It stays a moment if the spell resolves before it landed, longer for the AI's
            Anchor slot = out -> FxAnchors.stackSlot(id, out);
            CardGhost gh = new CardGhost(card, true, null, from, slot, 0f, mine ? 0.15f : 0.5f, 0f, colorOf(card.getController()), false);
            if (add(gh, true)) { castGhosts.put(id, gh); }
            if (!mine) { // the opponent's spell: draw the eye to the side of the table where it lands
                add(new Burst(slot, Burst.Kind.PULSE, Fx.OPPONENT, 0.2f, 0.6f, "cast" + id), false);
            }
            return;
        }
        float h = FxAnchors.cardHeight();
        float maxH = MatchController.getView() == null ? h * 2 : MatchController.getView().getHeight() * 0.36f;
        float spotH = Math.min(maxH, mine ? h * 1.25f : h * 1.9f);
        // the AI's spells stay up a little longer: those are the ones the player needs to read
        CardGhost gh = new CardGhost(card, true, null, from, spotH, mine ? 0.15f : 0.45f, mine ? 0.6f : 1.1f, colorOf(card.getController()));
        if (add(gh, true)) { castGhosts.put(id, gh); }
    }
    private static void cast(GameEventSpellAbilityCast e) {
        if (e.sa() == null) { return; }
        CardView host = e.sa().getHostCard();
        StackItemView si = e.si();
        if (host == null) { return; }
        if (e.sa().isSpell()) {
            castStarted(host);
            CardGhost gh = castGhosts.get(host.getId());
            if (gh == null || si == null) { return; }
            for (CardView c : si.getTargetCards()) { gh.addTarget(FxEffect.card(c.getId())); }
            for (PlayerView p : si.getTargetPlayers()) { gh.addTarget(FxEffect.avatar(p)); }
            return;
        }
        // an activated or triggered ability: ring its source and point at its targets
        int id = host.getId();
        add(new Burst(FxEffect.card(id), Burst.Kind.RING, Fx.GOLD, 0f, 0.45f, "ability" + id), false);
        if (si == null) { return; }
        int n = 0;
        for (CardView c : si.getTargetCards()) {
            if (n++ < 4) { add(new Streak(FxEffect.card(id), FxEffect.card(c.getId()), Fx.GOLD, true, 0f, 0.55f, null), false); }
        }
        for (PlayerView p : si.getTargetPlayers()) {
            if (n++ < 4) { add(new Streak(FxEffect.card(id), FxEffect.avatar(p), Fx.GOLD, true, 0f, 0.55f, null), false); }
        }
    }

    // the match screen already draws attack and block arrows: just make the creatures beat once in their side's colour
    private static void attackers(Multimap<GameEntityView, CardView> map) {
        for (Map.Entry<GameEntityView, CardView> en : map.entries()) {
            CardView attacker = en.getValue();
            if (attacker == null) { continue; }
            Color c = colorOf(attacker.getController());
            int id = attacker.getId();
            add(new Burst(FxEffect.card(id), Burst.Kind.PULSE, c, 0f, 0.6f, "atk" + id), false);
        }
    }

    private static void blockers(Map<GameEntityView, Multimap<CardView, CardView>> map) {
        for (Multimap<CardView, CardView> m : map.values()) {
            for (Map.Entry<CardView, CardView> en : m.entries()) {
                CardView attacker = en.getKey(), blocker = en.getValue();
                if (attacker == null || blocker == null || attacker.getId() == blocker.getId()) { continue; } // unblocked
                Color c = colorOf(blocker.getController());
                add(new Burst(FxEffect.card(blocker.getId()), Burst.Kind.PULSE, c, 0f, 0.6f, "blk" + blocker.getId()), false);
            }
        }
    }

    private static void counters(GameEventCardCounters e) {
        if (e.card() == null || e.type() == null) { return; }
        int d = e.newValue() - e.oldValue();
        if (d == 0) { return; }
        int id = e.card().getId();
        String label;
        Color c = d > 0 ? Fx.GOLD : Fx.TEXT;
        if (e.type().is(CounterEnumType.P1P1)) {
            label = (d > 0 ? "+" : "-") + Math.abs(d) + "/" + (d > 0 ? "+" : "-") + Math.abs(d);
        } else if (e.type().is(CounterEnumType.M1M1)) {
            label = (d > 0 ? "-" : "+") + Math.abs(d) + "/" + (d > 0 ? "-" : "+") + Math.abs(d);
            c = d > 0 ? Fx.DAMAGE : Fx.TEXT;
        } else {
            label = (d > 0 ? "+" : "") + d + " " + e.type().getName();
        }
        add(new FloatText(FxEffect.card(id), null, label, c, Fx.NUMBER_FONT, 0.75f), false);
    }

    // a damage source: the spell shown in the middle, the permanent, or its controller
    private static Anchor source(CardView src) {
        final int id = src.getId();
        final PlayerView controller = src.getController();
        return out -> {
            CardGhost gh = castGhosts.get(id);
            if (gh != null && gh.isOnStack()) {
                gh.center(out);
                return true;
            }
            return FxAnchors.card(id, out) || FxAnchors.avatar(controller, out);
        };
    }

    // ------------------------------------------------------------------ bookkeeping

    private static boolean mergeNumber(Object key, int delta) {
        long now = Fx.now();
        for (int i = effects.size() - 1; i >= 0; i--) {
            FxEffect e = effects.get(i);
            if (e instanceof FloatText ft && key.equals(e.key()) && e.ageNanos(now) < Fx.nanos(0.5f)) {
                ft.merge(delta);
                return true;
            }
        }
        return false;
    }

    /** Adds an effect; a keyed one replaces the older one with the same key. Returns false if it was dropped. */
    private static boolean add(FxEffect e, boolean important) {
        if (holdUntil > 0 && !(e instanceof CardGhost cg && cg.isOnStack()) && !(e instanceof TurnBanner)) {
            // the streak leaves the spell as it arrives; hits and numbers land when the streak does
            e.notBefore(e instanceof Streak ? holdUntil : holdUntil + Fx.nanos(0.2f));
        }
        Object key = e.key();
        if (key != null) {
            for (int i = effects.size() - 1; i >= 0; i--) {
                FxEffect old = effects.get(i);
                if (old.getClass() == e.getClass() && key.equals(old.key())) {
                    removeAt(i);
                    break;
                }
            }
        }
        if (effects.size() >= MAX_EFFECTS) {
            if (!important) { return false; }
            for (int i = 0; i < effects.size(); i++) { // make room by dropping the oldest minor effect
                if (!(effects.get(i) instanceof FloatText) && !(effects.get(i) instanceof TurnBanner)) {
                    removeAt(i);
                    break;
                }
            }
        }
        effects.add(e);
        return true;
    }

    private static void removeAt(int i) {
        FxEffect e = effects.remove(i);
        if (e instanceof CardGhost gh && castGhosts.get(gh.cardId()) == gh) { castGhosts.remove(gh.cardId()); }
    }
}
