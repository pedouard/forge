package forge.game.event;

import forge.game.GameLogEntryType;
import forge.game.GameLogFact;
import forge.game.card.Card;
import forge.game.card.CardView;

//custom: fact carries the structured form of the line (see GameLogFact), null for plain text
public record GameEventAddLog(GameLogEntryType type, String message, CardView sourceCard, GameLogFact fact) implements GameEvent {

    public GameEventAddLog(GameLogEntryType type, String message) {
        this(type, message, (CardView) null);
    }

    public GameEventAddLog(GameLogEntryType type, String message, Card card) {
        this(type, message, card != null ? CardView.get(card) : null);
    }

    public GameEventAddLog(GameLogEntryType type, String message, CardView sourceCard) { //custom
        this(type, message, sourceCard, null);
    }

    @Override
    public <T> T visit(IGameEventVisitor<T> visitor) {
        return visitor.visit(this);
    }
}
