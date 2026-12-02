package forge.screens.match.fx;

import java.util.function.BiFunction;

import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.IntMap;

import forge.game.GameView;
import forge.game.card.CardView;
import forge.game.player.PlayerView;
import forge.game.spellability.StackItemView;
import forge.game.zone.ZoneType;
import forge.screens.match.MatchController;
import forge.screens.match.MatchScreen;
import forge.screens.match.views.VCardDisplayArea.CardAreaPanel;
import forge.screens.match.views.VPlayerPanel;
import forge.screens.match.views.VTableStack;
import forge.toolbox.FCardPanel;
import forge.toolbox.FDisplayObject;
import forge.util.collect.FCollectionView;

/**
 * Where things are on screen, looked up every frame so effects follow any layout.
 * Card rects are remembered for a while after a card leaves, so a dying creature can still flash where it was.
 */
public final class FxAnchors {
    private FxAnchors() { }

    /**
     * Optional override for zone positions (e.g. library/graveyard/exile piles drawn by the table layout).
     * Return the pile's screen rect, or null to fall back to the open zone display, the zone tab, then the avatar.
     */
    public static volatile BiFunction<PlayerView, ZoneType, Rectangle> zoneLocator;

    private static final class Seen {
        final Rectangle rect = new Rectangle();
        long frame;
        // the last few places it was shown at and since when: a card that died is shown where it was when it died,
        // not where the board slid it while the other casualties were being removed
        final Rectangle[] past = { new Rectangle(), new Rectangle(), new Rectangle(), new Rectangle() };
        final long[] pastSince = new long[4];
        long since;
        boolean stack; // last seen as a spell on the table stack, not as a permanent or in the hand

        void moveTo(Rectangle r, long now) {
            if (since != 0 && r.equals(rect)) { return; }
            if (since != 0 && now - since < SETTLE_NANOS) { // still sliding: keep the place it slid from
                rect.set(r);
                return;
            }
            for (int i = past.length - 1; i > 0; i--) {
                past[i].set(past[i - 1]);
                pastSince[i] = pastSince[i - 1];
            }
            past[0].set(rect);
            pastSince[0] = since;
            rect.set(r);
            since = now;
        }
    }
    private static final Rectangle TMP = new Rectangle();
    private static final IntMap<Seen> cards = new IntMap<>();
    private static long frame;
    private static final long FORGET_FRAMES = 600;
    private static final long SETTLE_NANOS = 100_000_000L;

    /** Records where every battlefield card and the local hand cards are this frame. */
    public static void track() {
        frame++;
        final long now = Fx.now();
        try {
            for (VPlayerPanel pp : MatchScreen.getPlayerPanels().values()) {
                PlayerView p = pp.getPlayer();
                trackZone(p.getCards(ZoneType.Battlefield), now);
                if (MatchController.instance.isLocalPlayer(p)) {
                    trackZone(p.getCards(ZoneType.Hand), now);
                }
            }
            trackStack(now);
        } catch (RuntimeException ignored) {
            // views change on the game thread; a missed frame is harmless
        }
        if ((frame & 255) == 0) {
            IntMap.Keys keys = cards.keys();
            while (keys.hasNext) {
                if (frame - cards.get(keys.next()).frame > FORGET_FRAMES) { keys.remove(); }
            }
        }
    }

    private static void trackZone(FCollectionView<CardView> zone, long now) {
        if (zone == null) { return; }
        for (int i = 0; i < zone.size(); i++) {
            CardView c = zone.get(i);
            CardAreaPanel panel = c == null ? null : CardAreaPanel.peek(c);
            if (panel == null || panel.screenPos.width <= 0 || panel.getDisplayArea() == null || !panel.getDisplayArea().isVisible()) {
                continue;
            }
            cardRect(panel, TMP);
            note(c.getId(), TMP, now, false);
        }
    }

    // the table layout shows spells as cards on the table: a spell's card is known there while it waits
    private static void trackStack(long now) {
        if (!VTableStack.isActive()) { return; }
        GameView game = MatchController.instance.getGameView();
        FCollectionView<StackItemView> stack = game == null ? null : game.getStack();
        if (stack == null) { return; }
        for (int i = 0; i < stack.size(); i++) {
            StackItemView item = stack.get(i);
            if (item.isAbility() || item.isTrigger()) { continue; } // its card is a permanent, tracked where it lies
            CardView c = item.getSourceCard();
            if (c == null || !VTableStack.getCardRect(c.getId(), TMP)) { continue; }
            note(c.getId(), TMP, now, true);
        }
    }

    private static void note(int id, Rectangle r, long now, boolean onStack) {
        Seen s = cards.get(id);
        if (s == null) {
            s = new Seen();
            cards.put(id, s);
        }
        s.moveTo(r, now);
        s.frame = frame;
        s.stack = onStack;
    }

    /** The card itself inside its panel (panels are padded, and wider than an untapped card), or its art tile. */
    private static void cardRect(FCardPanel panel, Rectangle out) {
        if (panel instanceof CardAreaPanel cap && cap.getTileRect(out)) { return; }
        Rectangle r = panel.screenPos;
        float pad = FCardPanel.PADDING;
        float h = r.height - 2 * pad;
        float w = h / FCardPanel.ASPECT_RATIO;
        if (panel.isTapped()) {
            out.set(r.x + pad, r.y + pad + h - w, h, w);
        } else {
            out.set(r.x + pad, r.y + pad, Math.min(w, r.width - 2 * pad), h);
        }
    }

    /** Last known on-screen rect of a card (by id), or false if it was not seen lately. */
    public static boolean card(int cardId, Rectangle out) {
        Seen s = cards.get(cardId);
        if (s == null || frame - s.frame > FORGET_FRAMES) { return false; }
        out.set(s.rect);
        return true;
    }

    /** Where a card was shown at the given time (Fx.now() based), as far as the short history goes. */
    public static boolean cardAt(int cardId, long time, Rectangle out) {
        Seen s = cards.get(cardId);
        if (s == null || frame - s.frame > FORGET_FRAMES) { return false; }
        if (s.since <= time) {
            out.set(s.rect);
            return true;
        }
        out.set(s.rect);
        for (int i = 0; i < s.past.length; i++) {
            if (s.pastSince[i] == 0 || s.past[i].width <= 0) { break; }
            out.set(s.past[i]);
            if (s.pastSince[i] <= time) { break; }
        }
        return true;
    }

    /** True if the card was on screen this frame or the previous one. */
    public static boolean cardLive(int cardId, Rectangle out) {
        Seen s = cards.get(cardId);
        if (s == null || frame - s.frame > 1) { return false; }
        out.set(s.rect);
        return true;
    }

    /** True if the card was on screen as a permanent (or in the hand) this frame or the previous one, not as a spell. */
    public static boolean permanentLive(int cardId) {
        Seen s = cards.get(cardId);
        return s != null && !s.stack && frame - s.frame <= 1;
    }

    public static void clear() {
        cards.clear();
    }

    private static boolean usable(FDisplayObject o) {
        return o != null && o.isVisible() && o.screenPos.width > 0 && o.screenPos.height > 0;
    }

    public static boolean avatar(PlayerView p, Rectangle out) {
        VPlayerPanel pp = p == null ? null : MatchScreen.getPlayerPanel(p);
        if (pp == null || !usable(pp.getAvatar())) { return false; }
        out.set(pp.getAvatar().screenPos);
        return true;
    }

    /** The life total, or the avatar if the life label is not on screen. */
    public static boolean life(PlayerView p, Rectangle out) {
        VPlayerPanel pp = p == null ? null : MatchScreen.getPlayerPanel(p);
        if (pp != null && usable(pp.getLifeDisplay())) {
            out.set(pp.getLifeDisplay().screenPos);
            return true;
        }
        return avatar(p, out);
    }

    /** A player's zone: layout override, the open zone display, the zone tab, then the avatar. */
    public static boolean zone(PlayerView p, ZoneType zone, Rectangle out) {
        if (p == null || zone == null) { return false; }
        if (zone == ZoneType.Stack) { return VTableStack.getHomeRect(out) || spotlight(out); }
        BiFunction<PlayerView, ZoneType, Rectangle> locator = zoneLocator;
        if (locator != null) {
            Rectangle r = locator.apply(p, zone);
            if (r != null && r.width > 0) {
                out.set(r);
                return true;
            }
        }
        VPlayerPanel pp = MatchScreen.getPlayerPanel(p);
        if (pp == null) { return false; }
        VPlayerPanel.InfoTab sel = pp.getSelectedTab();
        if (sel instanceof VPlayerPanel.InfoTabZone z && z.zoneType == zone && usable(sel.getDisplayArea())) {
            out.set(sel.getDisplayArea().screenPos);
            return true;
        }
        for (VPlayerPanel.InfoTab tab : pp.getTabs()) {
            if (tab instanceof VPlayerPanel.InfoTabZone z && z.zoneType == zone && usable(tab)) {
                out.set(tab.screenPos);
                return true;
            }
        }
        return avatar(p, out);
    }

    /** Where a spell's card lies on the table stack (table layout), else where a new one would go; false without the table. */
    public static boolean stackSlot(int cardId, Rectangle out) {
        return VTableStack.getCardRect(cardId, out) || VTableStack.getHomeRect(out);
    }

    /** Where a spell is shown while it is cast: centred on the line between the two battlefields. */
    public static boolean spotlight(Rectangle out) {
        MatchScreen screen = MatchController.getView();
        if (screen == null) { return false; }
        VPlayerPanel bottom = screen.getBottomPlayerPanel();
        Rectangle f = bottom == null ? null : bottom.getField().screenPos;
        if (f == null || f.width <= 0) {
            out.set(screen.getWidth() / 2, screen.getHeight() / 2, 0, 0);
        } else {
            out.set(f.x + f.width / 2, f.y, 0, 0);
        }
        return true;
    }

    /** Typical battlefield card height, to size effects that are not tied to one card. */
    public static float cardHeight() {
        MatchScreen screen = MatchController.getView();
        float h = screen == null ? 0 : screen.getHeight() * 0.16f;
        return Math.max(h, Fx.dp(60));
    }
}
