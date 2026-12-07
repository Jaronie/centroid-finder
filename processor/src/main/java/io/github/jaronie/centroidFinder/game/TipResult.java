package io.github.jaronie.centroidFinder.game;

import io.github.jaronie.centroidFinder.image.Coordinate;

/**
 * One player's tip for one frame, as it will be written to the CSV: a
 * full-frame position and how that position was arrived at.
 *
 * @param player the player, {@link Player#P1} or {@link Player#P2}
 * @param point  the tip in full-frame coordinates, or (-1,-1) when missing
 * @param source how the tip was resolved
 */
public record TipResult(String player, Coordinate point, TipSource source) {

    /** The coordinate written for a tip that was not found, per section 3.1. */
    public static final Coordinate NONE = new Coordinate(-1, -1);

    public TipResult {
        if (player == null) {
            throw new NullPointerException("Tip player cannot be null.");
        }
        if (point == null) {
            throw new NullPointerException("Tip point cannot be null.");
        }
        if (source == null) {
            throw new NullPointerException("Tip source cannot be null.");
        }
        boolean absent = point.equals(NONE);
        if (absent != (source == TipSource.MISSING)) {
            throw new IllegalArgumentException(
                    "A MISSING tip must be (-1,-1) and only a MISSING tip may be: " + point + " / " + source);
        }
    }

    /** A tip that could not be resolved at all. */
    public static TipResult missing(String player) {
        return new TipResult(player, NONE, TipSource.MISSING);
    }

    public boolean isMissing() {
        return source == TipSource.MISSING;
    }
}
