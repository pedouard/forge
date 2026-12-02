package forge.game;

import java.io.Serializable;

import forge.game.card.CardView;

//custom: fact = the structured form of the entry for compact log views, null when only the text is known
public record GameLogEntry(GameLogEntryType type, String message, CardView sourceCard, GameLogFact fact) implements Serializable {
    GameLogEntry(final GameLogEntryType type, final String message) {
        this(type, message, null, null); //custom
    }

    public GameLogEntry(final GameLogEntryType type, final String message, final CardView sourceCard) { //custom
        this(type, message, sourceCard, null);
    }

    @Override
    public String toString() {
        return type.getCaption() + ": " + message;
    }
}
