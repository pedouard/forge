package forge.itemmanager.filters;

/**
 * custom: a filter shown as a small chip (like "Sort: Name") in the compact Lamplight control row, instead of on a
 * line of its own.
 */
public interface ChipFilter {
    /** The width the chip needs for its current text. */
    float getChipWidth();

    void setLamplightStyle(boolean lamplight);
}
