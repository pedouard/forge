package forge.catalog;

import forge.card.CardEdition;

import java.util.Collections;
import java.util.Date;
import java.util.List;

/** A set (edition) in the {@link Catalog}, with its printings. */
public final class CatalogSet {
    private final CardEdition edition;
    private List<Printing> printings = Collections.emptyList();

    CatalogSet(CardEdition edition) {
        this.edition = edition;
    }

    void setPrintings(List<Printing> printings) {
        this.printings = Collections.unmodifiableList(printings);
    }

    public String getCode() {
        return edition.getCode();
    }

    public String getName() {
        return edition.getName();
    }

    public CardEdition.Type getType() {
        return edition.getType();
    }

    /** The release date, or null when the edition file has none. */
    public Date getDate() {
        return edition.getDate();
    }

    public CardEdition getEdition() {
        return edition;
    }

    public List<Printing> getPrintings() {
        return printings;
    }

    @Override
    public String toString() {
        return getCode();
    }
}
