package forge.catalog;

import forge.card.CardRarity;
import forge.item.IPaperCard;
import forge.item.PaperCard;

/** One printing of a card in the {@link Catalog}: a card as printed in one set, with its art and rarity. */
public final class Printing {
    private final int id;
    private final CatalogCard card;
    private final CatalogSet set;
    private final PaperCard paperCard;

    Printing(int id, CatalogCard card, CatalogSet set, PaperCard paperCard) {
        this.id = id;
        this.card = card;
        this.set = set;
        this.paperCard = paperCard;
    }

    /** Dense id: 0 to the catalog's printing count - 1. */
    public int getId() {
        return id;
    }

    public CatalogCard getCard() {
        return card;
    }

    /** The set, or null for printings of an edition Forge doesn't know (the UNKNOWN set). */
    public CatalogSet getSet() {
        return set;
    }

    public String getSetCode() {
        return paperCard.getEdition();
    }

    public String getCollectorNumber() {
        return paperCard.getCollectorNumber();
    }

    public int getArtIndex() {
        return paperCard.getArtIndex();
    }

    public CardRarity getRarity() {
        return paperCard.getRarity();
    }

    public String getArtist() {
        return paperCard.getArtist();
    }

    /** The functional variant (Unfinity attractions, some flavor-name printings), or empty for the regular card. */
    public String getFunctionalVariant() {
        String variant = paperCard.getFunctionalVariant();
        return variant == null ? IPaperCard.NO_FUNCTIONAL_VARIANT : variant;
    }

    /** The name printed on the card: the card's name, or a flavor name. */
    public String getDisplayName() {
        return paperCard.getDisplayName();
    }

    /** The {@link PaperCard} this printing stands for (not foil, no flags), for code that takes a PaperCard. */
    public PaperCard getPaperCard() {
        return paperCard;
    }

    @Override
    public String toString() {
        return card.getName() + "|" + getSetCode() + "|" + getCollectorNumber();
    }
}
