package io.github.jaronie.centroidFinder;

import java.util.List;

/**
 * Where one player's arm enters the crop: the set of mask pixels touching the
 * crop's border that belong to that arm.
 *
 * <p>An anchor is the fixed end of a thumb. The hands move constantly; the
 * point where a forearm crosses the edge of a tight crop barely does, which is
 * what makes it a usable reference for "this thumb, not the other one".
 *
 * <p>Pixels are in mask-local coordinates.
 *
 * @param player the player this arm belongs to, {@link #P1} or {@link #P2}
 * @param pixels the border-contact pixels, in mask-local coordinates
 */
public record Anchor(String player, List<Coordinate> pixels) {

    public static final String P1 = "P1";
    public static final String P2 = "P2";

    public Anchor {
        if (player == null) {
            throw new NullPointerException("Anchor player cannot be null.");
        }
        if (pixels == null) {
            throw new NullPointerException("Anchor pixels cannot be null.");
        }
        if (pixels.isEmpty()) {
            throw new IllegalArgumentException("Anchor " + player + " has no pixels.");
        }
        pixels = List.copyOf(pixels);
    }

    /** How many border pixels this arm covers. */
    public int size() {
        return pixels.size();
    }

    /** The middle of the arm's entry point, in mask-local coordinates. */
    public Coordinate centroid() {
        return GeodesicField.centroidOf(pixels);
    }
}
