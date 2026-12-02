package forge.game;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import forge.game.card.CardView;
import forge.game.player.PlayerView;

/**
 * The structured form of a log entry, so a UI can show a short coloured line instead of the message text.
 * Fields a kind does not use are null, empty or 0; the comments on each kind list the ones it sets.
 */
public record GameLogFact(Kind kind, PlayerView player, CardView card, List<CardView> cards,
                          List<GameEntityView> targets, int amount, int value) implements Serializable {
    private static final long serialVersionUID = 1L;

    public enum Kind {
        /** player = turn owner, amount = turn number */
        TURN,
        /** player = who cast or activated it, card = its host, targets */
        CAST, ACTIVATE, TRIGGER,
        /** card = host, value = 1 when it fizzled */
        RESOLVE,
        /** player, card */
        LAND,
        /** player = attacking player, cards = attackers, targets = [defender] */
        ATTACK,
        /** player = defending player, card = attacker, cards = blockers (empty when unblocked) */
        BLOCK,
        /** player = damaged player, card = source, amount, value: bit 1 combat, bit 2 infect */
        PLAYER_DAMAGE,
        /** card = damaged card, cards = [source], amount */
        CARD_DAMAGE,
        /** player, amount = old life, value = new life */
        LIFE,
        /** player = receiver, amount */
        POISON,
        /** card left the battlefield for the graveyard or exile, player = its controller there */
        DIES, EXILED,
        /** player, card = the card drawn */
        DRAW,
        /** player, amount = cards kept */
        MULLIGAN,
        /** game over lines: amount = seconds for DURATION, the turn number for LAST_TURN */
        OUTCOME, DURATION, LAST_TURN
    }

    public GameLogFact {
        cards = withoutNulls(cards);
        targets = withoutNulls(targets);
    }

    private static <T> List<T> withoutNulls(List<T> list) {
        if (list == null || list.isEmpty()) {
            return Collections.emptyList();
        }
        final List<T> copy = new ArrayList<>(list.size());
        for (T item : list) {
            if (item != null) {
                copy.add(item);
            }
        }
        return Collections.unmodifiableList(copy);
    }

    public static GameLogFact of(Kind kind, PlayerView player, CardView card) {
        return new GameLogFact(kind, player, card, null, null, 0, 0);
    }

    public static GameLogFact of(Kind kind, PlayerView player, CardView card, int amount, int value) {
        return new GameLogFact(kind, player, card, null, null, amount, value);
    }
}
