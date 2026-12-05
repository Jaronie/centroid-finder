package io.github.jaronie.centroidFinder;

import java.util.List;

/**
 * Finds a thumb's tip: the point in the mask farthest from that thumb's own
 * anchor, measured through the shape.
 *
 * <p>Each anchor finds its own thumb even when both hands are a single
 * connected blob. Reaching the opponent's tip from this arm means crossing the
 * bridge where the hands touch and travelling back down the other hand, which
 * is farther than walking up this arm's own thumb -- so the maximum of the
 * geodesic field from one anchor lands on that anchor's thumb.
 *
 * <p>The reported point is the centroid of a tip <em>region</em>, not the
 * single farthest pixel. One extreme pixel moves several pixels per frame on
 * nothing more than mask noise along the silhouette; the average of the pixels
 * near the extreme is stable, and it is what the tracker's jump rejection in
 * wave 2 has to be able to trust.
 */
public final class ThumbTipFinder {

    /** Default steps below the geodesic maximum still counted as the tip. */
    public static final int DEFAULT_TIP_RADIUS = 6;

    private final int tipRadius;

    public ThumbTipFinder() {
        this(DEFAULT_TIP_RADIUS);
    }

    /**
     * @param tipRadius how much of the end of the thumb is averaged into the
     *                  reported point, in steps through the mask below the
     *                  geodesic maximum. Zero reports the single farthest pixel.
     * @throws IllegalArgumentException if tipRadius is negative
     */
    public ThumbTipFinder(int tipRadius) {
        if (tipRadius < 0) {
            throw new IllegalArgumentException("Tip radius cannot be negative: " + tipRadius);
        }
        this.tipRadius = tipRadius;
    }

    public int tipRadius() {
        return tipRadius;
    }

    /**
     * Finds the tip belonging to one anchor.
     *
     * @param mask   the binarized, cropped frame
     * @param anchor the arm to measure from
     * @return the tip, with its point in full-frame coordinates
     * @throws NullPointerException  if either argument is null
     * @throws IllegalStateException if the anchor's pixels are not on the mask's
     *                               foreground -- a mask and an anchor from
     *                               different frames, or a crop that moved
     */
    public ThumbTip find(BinaryMask mask, Anchor anchor) {
        if (mask == null) {
            throw new NullPointerException("Mask cannot be null.");
        }
        if (anchor == null) {
            throw new NullPointerException("Anchor cannot be null.");
        }
        return fromField(mask, fieldFor(mask, anchor), anchor.player(), GeodesicField.PixelFilter.ANY);
    }

    /**
     * Finds both tips from an already-attributed pair of anchors.
     *
     * <p>Each anchor searches only the pixels it <em>owns</em>: those it reaches
     * in no more steps than the other anchor needs. Without that split, a tight
     * crop gives the wrong answer in the most ordinary case there is. Both arms
     * run off the edge of the crop, so from P1's anchor the single farthest
     * point through the shape is the far edge of P2's arm -- farther than P1's
     * own thumb, and not a thumb at all. Ownership puts the opponent's arm out
     * of reach, which is the same rule the design already relies on: a thumb
     * belongs to the arm it is attached to.
     *
     * <p>The ownership boundary falls naturally at the bridge where the hands
     * touch, so a merged blob yields two different answers rather than one
     * answer twice.
     *
     * @throws NullPointerException  if either argument is null
     * @throws IllegalStateException if an anchor is not on this mask, or owns
     *                               nothing -- an arm has left the frame
     */
    public Tips find(BinaryMask mask, AnchorLocator.Anchors anchors) {
        if (mask == null) {
            throw new NullPointerException("Mask cannot be null.");
        }
        if (anchors == null) {
            throw new NullPointerException("Anchors cannot be null.");
        }

        GeodesicField p1Field = fieldFor(mask, anchors.p1());
        GeodesicField p2Field = fieldFor(mask, anchors.p2());

        // A tie goes to both: the boundary pixels between the hands are a
        // couple of pixels wide and sit far from either tip, so including them
        // on both sides costs nothing and avoids an arbitrary rule.
        GeodesicField.PixelFilter ownedByP1 = (x, y) -> owns(p1Field, p2Field, x, y);
        GeodesicField.PixelFilter ownedByP2 = (x, y) -> owns(p2Field, p1Field, x, y);

        return new Tips(
                fromField(mask, p1Field, anchors.p1().player(), ownedByP1),
                fromField(mask, p2Field, anchors.p2().player(), ownedByP2));
    }

    /** Whether this anchor reaches the pixel in no more steps than the other. */
    private static boolean owns(GeodesicField mine, GeodesicField theirs, int x, int y) {
        int myDistance = mine.distanceAt(x, y);
        if (myDistance == GeodesicField.UNREACHABLE) {
            return false;
        }
        int theirDistance = theirs.distanceAt(x, y);
        return theirDistance == GeodesicField.UNREACHABLE || myDistance <= theirDistance;
    }

    /** Both players' tips for one frame. */
    public record Tips(ThumbTip p1, ThumbTip p2) {
        public Tips {
            if (p1 == null || p2 == null) {
                throw new NullPointerException("Both tips are required.");
            }
        }
    }

    private static GeodesicField fieldFor(BinaryMask mask, Anchor anchor) {
        try {
            return GeodesicField.from(mask, anchor.pixels());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    "Anchor " + anchor.player() + " does not lie on this mask's foreground.", e);
        }
    }

    private ThumbTip fromField(BinaryMask mask, GeodesicField field, String player,
                               GeodesicField.PixelFilter owned) {
        Coordinate farthest = field.farthestWhere(owned);
        if (farthest == null) {
            throw new IllegalStateException("Anchor " + player
                    + " owns no pixels; the other arm has swallowed the whole mask.");
        }
        List<Coordinate> region = field.tipRegion(tipRadius, farthest, owned);
        Coordinate local = GeodesicField.centroidOf(region);
        return new ThumbTip(player, mask.toFullFrame(local), local, region.size(),
                field.distanceAt(farthest));
    }
}
