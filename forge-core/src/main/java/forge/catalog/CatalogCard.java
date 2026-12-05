package forge.catalog;

import forge.card.CardRules;
import forge.card.CardType;
import forge.card.ColorSet;
import forge.card.ICardFace;

import java.util.Collections;
import java.util.List;

/** One card in the {@link Catalog}: a set of rules, whatever set it was printed in. */
public final class CatalogCard {
    private final int id;
    private final CardRules rules;
    private final int manaValue;
    private List<Printing> printings = Collections.emptyList();
    private Printing representative;

    CatalogCard(int id, CardRules rules) {
        this.id = id;
        this.rules = rules;
        this.manaValue = rules.getManaCost() == null ? 0 : rules.getManaCost().getCMC();
    }

    void setPrintings(List<Printing> printings, Printing representative) {
        this.printings = Collections.unmodifiableList(printings);
        this.representative = representative;
    }

    /** Dense id: 0 to the catalog's card count - 1. Bitsets and columns are indexed by it. */
    public int getId() {
        return id;
    }

    public String getName() {
        return rules.getName();
    }

    public CardRules getRules() {
        return rules;
    }

    public List<ICardFace> getFaces() {
        return rules.getAllFaces();
    }

    public ColorSet getColor() {
        return rules.getColor();
    }

    public ColorSet getColorIdentity() {
        return rules.getColorIdentity();
    }

    public int getManaValue() {
        return manaValue;
    }

    public CardType getType() {
        return rules.getType();
    }

    public List<Printing> getPrintings() {
        return printings;
    }

    /** The printing that stands for the card when any printing will do (CardDb's unique card). */
    public Printing getRepresentative() {
        return representative;
    }

    @Override
    public String toString() {
        return getName();
    }
}
