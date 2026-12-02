package forge.screens.match.views;

import java.util.ArrayList;
import java.util.List;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.Align;

import forge.Graphics;
import forge.assets.FSkinFont;
import forge.card.CardRenderer;
import forge.card.CardRenderer.CardStackPosition;
import forge.game.GameView;
import forge.game.card.CardView;
import forge.game.player.PlayerView;
import forge.game.spellability.StackItemView;
import forge.screens.match.CardFlightOverlay;
import forge.screens.match.MatchController;
import forge.screens.match.MatchScreen;
import forge.screens.match.TargetingOverlay;
import forge.toolbox.FDisplayObject;
import forge.util.Utils;
import forge.util.collect.FCollectionView;

/**
 * Custom: the stack in the duel table layout. The spells and abilities waiting to resolve lie as overlapping cards near
 * the centre-right of the table: the top item whole and readable, the older ones peeking out above it with their name
 * bars. Each has an edge in its controller's turn colour and a tag naming its target; the top item also draws its
 * targeting arrows. Tapping it opens the usual stack list (VStack), which in this layout no longer opens by itself.
 * It covers the field area given by MatchScreen, but only takes touches on the cards.
 */
public class VTableStack extends FDisplayObject {
    private static final int MAX_SHOWN = 5;             //the top item and up to four older ones
    private static final float CARD_RATIO = 0.56f;      //top card height as a share of one player's half
    private static final float PEEK = 0.15f;            //how much of an older card shows, as a share of the card height
    private static final float MARGIN = Utils.scale(10);
    private static final float EDGE = Utils.scale(2.5f);
    private static final Color MINE = new Color(0x5AB6F0FF);   //the turn colours of the phase bar
    private static final Color THEIRS = new Color(0xE2564CFF);
    private static final Color GOLD = Color.valueOf("E9A83C");
    private static final Color TAG = new Color(0.08f, 0.09f, 0.1f, 0.88f);
    private static final FSkinFont TAG_FONT = FSkinFont.get(9);

    private final List<StackItemView> shown = new ArrayList<>(); //top item first
    private final Rectangle cards = new Rectangle(); //area the cards take, in this object's coordinates
    private int hidden; //older items not drawn
    private float cardW, cardH, peek;
    private boolean wasSelectable;
    private boolean topHidden; //the top item's card is still flying in (VEffectsLayer): no card, tag or arrows yet
    private static VTableStack current; //the one on screen, for the duel effects

    /**
     * Where the card of the stack item with this source card is shown, in screen coordinates.
     * @return false when it is not shown (not on the stack, the stack list is open, or the layout is off)
     */
    public static boolean getCardRect(int cardId, Rectangle out) {
        final VTableStack ts = current;
        if (ts == null || !isActive()) { return false; }
        for (int i = 0; i < ts.shown.size(); i++) {
            final StackItemView item = ts.shown.get(i);
            final CardView card = item.isAbility() || item.isTrigger() ? null : item.getSourceCard(); // spells only: an ability's card is a permanent
            if (card != null && card.getId() == cardId) {
                out.set(ts.screenPos.x + ts.cards.x, ts.screenPos.y + ts.cards.y + ts.peek * (ts.shown.size() - 1 - i), ts.cardW, ts.cardH);
                return true;
            }
        }
        return false;
    }

    /** Where a spell's card lies when nothing else is on the stack, in screen coordinates; false if unknown. */
    public static boolean getHomeRect(Rectangle out) {
        final VTableStack ts = current;
        final MatchScreen view = MatchController.getView();
        if (ts == null || view == null || !isActive() || ts.getWidth() <= 0) { return false; }
        final VPlayerPanel top = view.getTopPlayerPanel();
        final float half = top != null && top.getHeight() > 0 ? top.getHeight() : ts.getHeight() / 2;
        final float h = Math.round(half * CARD_RATIO), w = Math.round(h / forge.toolbox.FCardPanel.ASPECT_RATIO);
        final float divider = top != null ? top.getBottom() : ts.getHeight() / 2;
        final float y = Math.max(MARGIN, Math.min(ts.getHeight() - h - MARGIN, divider - h / 2));
        out.set(ts.screenPos.x + ts.getWidth() - w - 2 * MARGIN, ts.screenPos.y + y, w, h);
        return true;
    }

    /** @return true when the table stack stands in for the stack list: the duel table layout is on */
    public static boolean isActive() {
        return VPlayerPanel.isTableLayout();
    }

    //reads the stack and places the cards; true if there is something to show
    private boolean update() {
        shown.clear();
        hidden = 0;
        final MatchScreen view = MatchController.getView();
        final GameView game = MatchController.instance.getGameView();
        if (!isActive() || view == null || game == null || view.getStack().isVisible()) { return false; } //the open list shows it
        final FCollectionView<StackItemView> stack = game.getStack();
        if (stack == null || stack.isEmpty()) { return false; }
        for (int i = 0; i < stack.size(); i++) { //index 0 is the top of the stack
            if (shown.size() < MAX_SHOWN) { shown.add(stack.get(i)); } else { hidden++; }
        }
        final VPlayerPanel top = view.getTopPlayerPanel();
        final float half = top != null && top.getHeight() > 0 ? top.getHeight() : getHeight() / 2;
        cardH = Math.round(half * CARD_RATIO);
        cardW = Math.round(cardH / forge.toolbox.FCardPanel.ASPECT_RATIO);
        peek = Math.round(cardH * PEEK);
        final float h = cardH + peek * (shown.size() - 1);
        //centred on the divider between the halves, clear of the piles in the corners above and below
        final float divider = top != null ? top.getBottom() : getHeight() / 2;
        final float y = Math.max(MARGIN, Math.min(getHeight() - h - MARGIN, divider - (h - cardH) - cardH / 2));
        cards.set(getWidth() - cardW - 2 * MARGIN, y, cardW, h);
        return true;
    }

    @Override
    public void draw(Graphics g) {
        current = this;
        topHidden = false;
        if (!update()) {
            wasSelectable = false;
            return;
        }
        final PlayerView me = MatchController.getView().getBottomPlayerPanel().getPlayer();
        boolean selectable = false;
        //oldest first, so each newer card lies over the one before it
        for (int i = shown.size() - 1; i >= 0; i--) {
            final StackItemView item = shown.get(i);
            final boolean isTop = i == 0;
            final float y = cards.y + peek * (shown.size() - 1 - i);
            final float h = isTop ? cardH : peek;
            final CardView card = item.getSourceCard();
            if (card != null && VEffectsLayer.isArriving(card.getId())) { //its cast flight lands here, then it shows
                topHidden |= isTop;
                continue;
            }
            if (card != null) {
                CardRenderer.drawCard(g, card, cards.x, y, cardW, cardH, isTop ? CardStackPosition.Top : CardStackPosition.BehindVert);
                if (isTop) { //a permanent spell's entry flight starts from here
                    CardFlightOverlay.noteStackRect(card.getId(), screenPos.x + cards.x, screenPos.y + y, cardW, cardH);
                }
            }
            final PlayerView owner = item.getActivatingPlayer();
            final Color edge = owner == null ? GOLD : owner.equals(me) ? MINE : THEIRS;
            drawFrame(g, edge, cards.x, y, cardW, h, EDGE);
            final String target = getTargetName(item);
            if (target != null) { //left of the card, level with its name bar
                drawTag(g, target, edge, y + peek / 2);
            }
            if (MatchController.instance.isSelectable(item)) {
                selectable = true;
                drawFrame(g, GOLD, cards.x - 2 * EDGE, y - 2 * EDGE, cardW + 4 * EDGE, h + 4 * EDGE, EDGE);
            }
        }
        if (hidden > 0) { //older items that don't fit, above the oldest one shown
            drawTag(g, "+" + hidden, GOLD, cards.y - Utils.scale(2) - TAG_FONT.getLineHeight() / 2);
        }
        //a stack item is to be picked (a counterspell's target, say): the list is where it is picked
        if (selectable && !wasSelectable) {
            MatchController.getView().getStack().show();
        }
        wasSelectable = selectable;
    }

    //a square outline of thickness t inside x, y, w, h
    private static void drawFrame(Graphics g, Color color, float x, float y, float w, float h, float t) {
        g.fillRect(color, x, y, w, t);
        g.fillRect(color, x, y + h - t, w, t);
        g.fillRect(color, x, y + t, t, h - 2 * t);
        g.fillRect(color, x + w - t, y + t, t, h - 2 * t);
    }

    //a short dark label with a coloured stripe, ending just left of the cards and centred on y
    private void drawTag(Graphics g, String text, Color edge, float y) {
        final float pad = Utils.scale(4);
        final float th = TAG_FONT.getLineHeight();
        final float tw = Math.min(TAG_FONT.getBounds(text).width, cardW * 1.2f);
        final float w = tw + 3 * pad, h = th + pad;
        final float x = cards.x - Utils.scale(3) - w;
        final float top = y - h / 2;
        g.fillRoundRect(TAG, x, top, w, h, Utils.scale(4));
        g.fillRect(edge, x + w - pad / 2, top, pad / 2, h); //the controller's colour, on the side facing the card
        g.drawText(text, TAG_FONT, Color.WHITE, x + pad, top, tw, h, false, Align.left, true);
    }

    //the first card or player the item (or one of its modes) targets, with "+n" when there are more
    private static String getTargetName(StackItemView item) {
        String first = null;
        int count = 0;
        for (StackItemView sub = item; sub != null; sub = sub.getSubInstance()) {
            final FCollectionView<CardView> cards = sub.getTargetCards();
            if (cards != null) {
                for (CardView c : cards) {
                    if (first == null) { first = c.getName(); }
                    count++;
                }
            }
            final FCollectionView<PlayerView> players = sub.getTargetPlayers();
            if (players != null) {
                for (PlayerView p : players) {
                    if (first == null) { first = p.getName(); }
                    count++;
                }
            }
            final FCollectionView<StackItemView> spells = sub.getTargetStackItems();
            if (spells != null) {
                for (StackItemView s : spells) {
                    if (first == null) { first = s.getSourceCard() != null ? s.getSourceCard().getName() : "spell"; }
                    count++;
                }
            }
        }
        return first == null ? null : count > 1 ? first + " +" + (count - 1) : first;
    }

    @Override
    protected void drawOnContainer(Graphics g) {
        //the top item's arrows, from where the arrows of a card start (in screen coordinates, like the stack list's)
        if (shown.isEmpty() || !isVisible() || topHidden) { return; }
        final StackItemView item = shown.get(0);
        final PlayerView activator = item.getActivatingPlayer();
        final float topY = cards.y + peek * (shown.size() - 1);
        final Vector2 from = new Vector2(screenPos.x + cards.x + cardW * forge.toolbox.FCardPanel.TARGET_ORIGIN_FACTOR_X,
                screenPos.y + topY + cardH * forge.toolbox.FCardPanel.TARGET_ORIGIN_FACTOR_Y);
        for (StackItemView sub = item; sub != null; sub = sub.getSubInstance()) {
            final FCollectionView<CardView> targets = sub.getTargetCards();
            if (targets != null) {
                for (CardView c : targets) {
                    VStack.drawTargetArrow(g, from, VStack.getTargetArrowEnd(c), connection(activator, c.getController()));
                }
            }
            final FCollectionView<PlayerView> players = sub.getTargetPlayers();
            if (players != null) {
                for (PlayerView p : players) {
                    final VPlayerPanel panel = MatchScreen.getPlayerPanel(p);
                    if (panel != null) {
                        TargetingOverlay.drawPlayerArrow(g, from, panel.getTargetingArrowOrigin(), connection(activator, p), panel.isCompactRight());
                    }
                }
            }
        }
    }

    private static TargetingOverlay.ArcConnection connection(PlayerView activator, PlayerView target) {
        return activator != null && target != null && activator.isOpponentOf(target)
                ? TargetingOverlay.ArcConnection.FoesStackTargeting : TargetingOverlay.ArcConnection.FriendsStackTargeting;
    }

    @Override
    public void buildTouchListeners(float screenX, float screenY, List<FDisplayObject> listeners) {
        //the object spans the field, but only its cards take the pointer
        if (shown.isEmpty() || !cards.contains(screenX - screenPos.x, screenY - screenPos.y)) { return; }
        super.buildTouchListeners(screenX, screenY, listeners);
    }

    @Override
    public boolean tap(float x, float y, int count) {
        if (shown.isEmpty()) { return false; }
        MatchController.getView().getStack().show(); //the usual list, with its menus and details
        return true;
    }
}
