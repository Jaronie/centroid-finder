package io.github.jaronie.centroidFinder;

/**
 * Decides where each player's anchor is in one frame.
 *
 * <p>An anchor is the reference region the geodesic field grows from, and the
 * tip is the point farthest from it, so an anchor has to sit at the END OF THE
 * HAND OPPOSITE THE THUMB -- the wrist. Everything downstream only needs that
 * property; how it is found is this interface's business.
 *
 * <p>There are two ways of finding it and they fail differently, which is why
 * this is an interface rather than one method:
 *
 * <ul>
 *   <li>{@link AnchorLocator} takes the region where an arm crosses the crop
 *       border. Very stable when it works, but it requires the arm to leave
 *       the crop, so it fails outright on a sleeved player, on a hand held
 *       fully inside the frame, and whenever the crop is drawn too loosely.</li>
 *   <li>{@link ExtremityAnchorLocator} derives the anchor from the shape
 *       itself, so nothing has to leave the frame.</li>
 * </ul>
 */
@FunctionalInterface
public interface AnchorStrategy {

    /**
     * @param mask   the frame's binary mask
     * @param p1Seed P1's seed, in mask-local coordinates
     * @param p2Seed P2's seed, in mask-local coordinates
     * @return one anchor per player
     * @throws IllegalArgumentException if the seeds cannot be used
     * @throws IllegalStateException    if the frame has no usable anchors
     */
    AnchorLocator.Anchors locate(BinaryMask mask, Coordinate p1Seed, Coordinate p2Seed);
}
