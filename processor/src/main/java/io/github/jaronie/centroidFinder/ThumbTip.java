package io.github.jaronie.centroidFinder;

/**
 * One thumb's tip for one frame.
 *
 * @param player      the player this tip belongs to, {@link Anchor#P1} or {@link Anchor#P2}
 * @param point       the tracked point, in FULL-FRAME coordinates -- this is what
 *                    reaches the CSV
 * @param localPoint  the same point in mask-local coordinates, kept for drawing
 *                    over a cropped mask and for debugging
 * @param regionSize  how many pixels were averaged into the point; a sudden
 *                    collapse here means the thumb is being covered
 * @param geodesicDistance steps through the mask from the anchor to the tip
 */
public record ThumbTip(String player, Coordinate point, Coordinate localPoint,
                       int regionSize, int geodesicDistance) {

    public ThumbTip {
        if (player == null) {
            throw new NullPointerException("Tip player cannot be null.");
        }
        if (point == null || localPoint == null) {
            throw new NullPointerException("Tip coordinates cannot be null.");
        }
        if (regionSize <= 0) {
            throw new IllegalArgumentException("Tip region cannot be empty.");
        }
        if (geodesicDistance < 0) {
            throw new IllegalArgumentException("Geodesic distance cannot be negative: " + geodesicDistance);
        }
    }
}
