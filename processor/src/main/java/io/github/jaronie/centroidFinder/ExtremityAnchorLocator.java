package io.github.jaronie.centroidFinder;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds each player's anchor from the shape of the hands, not from the crop
 * border.
 *
 * <p>{@link AnchorLocator} needs each arm to leave the crop, which is a
 * demand on the footage rather than on the algorithm, and on the recorded
 * clips it is the main reason frames produce nothing: a sleeved player's skin
 * stops at the wrist, a hand can sit wholly inside the frame, and a crop drawn
 * a little too loosely leaves an arm's end inside it. When only one border
 * region is found the whole frame is lost.
 *
 * <p><b>The rule here is: a player's anchor is the point of the hands farthest
 * from the OTHER player's seed.</b>
 *
 * <p>That works because of where a thumb is. The thumbs meet in the middle, so
 * a thumb is always near the opponent; the wrist is the part that is far from
 * them. Taking the farthest point from the opponent therefore lands on the
 * wrist and cannot land on the thumb -- without having to recognise a thumb at
 * all. It is the same reasoning the tip finder uses, pointed the other way.
 *
 * <p>Distance is measured <em>through the mask</em> rather than straight
 * across, for the same reason tips are (section 2.3 of the guide): when the
 * hands are clasped, the straight line from one player's seed to the other's
 * wrist crosses the opponent's hand, while the path through the silhouette has
 * to travel the length of both arms.
 *
 * <p>The seeds are the user's two clicks. They identify which hand is whose --
 * that is all they are for, and it is the one thing an algorithm cannot work
 * out for itself. Their exact position barely matters, which is the point:
 * clicking anywhere on the correct hand is enough.
 */
public final class ExtremityAnchorLocator implements AnchorStrategy {

    /**
     * How far around the extreme point is taken as the anchor.
     *
     * <p>A single pixel would be at the mercy of one mis-thresholded sample,
     * and the geodesic field is steadier when grown from a patch. Small enough
     * that it stays on the wrist.
     */
    public static final int DEFAULT_RADIUS = 8;

    /** How far a seed may be off the mask before it is rejected. */
    public static final int DEFAULT_SEED_SNAP_RADIUS = 20;

    private final int radius;
    private final int seedSnapRadius;

    public ExtremityAnchorLocator() {
        this(DEFAULT_RADIUS, DEFAULT_SEED_SNAP_RADIUS);
    }

    public ExtremityAnchorLocator(int radius, int seedSnapRadius) {
        if (radius < 1) {
            throw new IllegalArgumentException("Radius must be positive: " + radius);
        }
        if (seedSnapRadius < 0) {
            throw new IllegalArgumentException("Snap radius cannot be negative: " + seedSnapRadius);
        }
        this.radius = radius;
        this.seedSnapRadius = seedSnapRadius;
    }

    @Override
    public AnchorLocator.Anchors locate(BinaryMask mask, Coordinate p1Seed, Coordinate p2Seed) {
        if (mask == null) {
            throw new NullPointerException("Mask cannot be null.");
        }
        Coordinate first = snap(mask, p1Seed, Anchor.P1);
        Coordinate second = snap(mask, p2Seed, Anchor.P2);
        if (first.equals(second)) {
            throw new IllegalArgumentException(
                    "Both seeds snapped to the same pixel " + first
                            + "; they must be on different hands.");
        }

        GeodesicField fromFirst = GeodesicField.from(mask, first);
        GeodesicField fromSecond = GeodesicField.from(mask, second);

        // Are the hands one blob this frame? That decides how "far from the
        // opponent" can be measured: through the mask when a path exists, and
        // straight across when the hands are separate and no path does.
        boolean joined = fromSecond.isReachable(first.x(), first.y());

        Coordinate firstPoint = extreme(mask, fromFirst, fromSecond, second, joined);
        Coordinate secondPoint = extreme(mask, fromSecond, fromFirst, first, joined);

        return new AnchorLocator.Anchors(
                new Anchor(Anchor.P1, patch(mask, fromFirst, firstPoint)),
                new Anchor(Anchor.P2, patch(mask, fromSecond, secondPoint)));
    }

    /**
     * The point of this player's hand that is farthest from the opponent.
     *
     * @param own      distances from this player's seed; defines which pixels
     *                 are reachable as part of this player's hand
     * @param opponent distances from the opponent's seed
     * @param otherSeed the opponent's seed, for the separated case
     * @param joined   whether the two hands are one connected blob
     */
    private static Coordinate extreme(BinaryMask mask, GeodesicField own, GeodesicField opponent,
                                      Coordinate otherSeed, boolean joined) {
        Coordinate best = null;
        long bestScore = Long.MIN_VALUE;

        for (int y = 0; y < mask.height(); y++) {
            for (int x = 0; x < mask.width(); x++) {
                if (!own.isReachable(x, y)) {
                    continue;              // not part of this player's hand
                }
                long score;
                if (joined) {
                    score = opponent.distanceAt(x, y);
                    if (score == GeodesicField.UNREACHABLE) {
                        continue;
                    }
                } else {
                    // Separate blobs: no path to measure, so fall back to
                    // straight-line distance. Squared, to stay in integers.
                    long dx = x - otherSeed.x();
                    long dy = y - otherSeed.y();
                    score = dx * dx + dy * dy;
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = new Coordinate(x, y);
                }
            }
        }
        if (best == null) {
            throw new IllegalStateException(
                    "No reachable pixels for one of the players; the seeds or the crop are wrong.");
        }
        return best;
    }

    /** The anchor itself: foreground near the extreme point, on this hand. */
    private List<Coordinate> patch(BinaryMask mask, GeodesicField own, Coordinate centre) {
        List<Coordinate> pixels = new ArrayList<>();
        int squared = radius * radius;
        for (int y = Math.max(0, centre.y() - radius);
             y <= Math.min(mask.height() - 1, centre.y() + radius); y++) {
            for (int x = Math.max(0, centre.x() - radius);
                 x <= Math.min(mask.width() - 1, centre.x() + radius); x++) {
                int dx = x - centre.x(), dy = y - centre.y();
                if (dx * dx + dy * dy <= squared && own.isReachable(x, y)) {
                    pixels.add(new Coordinate(x, y));
                }
            }
        }
        if (pixels.isEmpty()) {
            pixels.add(centre);            // the extreme point is on the mask by construction
        }
        return pixels;
    }

    /**
     * Moves a click onto the mask if it landed just off it.
     *
     * <p>People click the middle of a hand, not a specific pixel, and the edge
     * of a silhouette moves between frames. Without this a click a few pixels
     * into the background would throw the frame away.
     */
    private Coordinate snap(BinaryMask mask, Coordinate seed, String player) {
        if (seed == null) {
            throw new NullPointerException("Seed for " + player + " cannot be null.");
        }
        if (mask.isForeground(seed.x(), seed.y())) {
            return seed;
        }
        Coordinate best = null;
        long bestDistance = Long.MAX_VALUE;
        for (int y = Math.max(0, seed.y() - seedSnapRadius);
             y <= Math.min(mask.height() - 1, seed.y() + seedSnapRadius); y++) {
            for (int x = Math.max(0, seed.x() - seedSnapRadius);
                 x <= Math.min(mask.width() - 1, seed.x() + seedSnapRadius); x++) {
                if (!mask.isForeground(x, y)) {
                    continue;
                }
                long dx = x - seed.x(), dy = y - seed.y();
                long distance = dx * dx + dy * dy;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = new Coordinate(x, y);
                }
            }
        }
        if (best == null) {
            throw new IllegalArgumentException("Seed for " + player + " at " + seed
                    + " is not on the mask, and no foreground pixel lies within "
                    + seedSnapRadius + " pixels.");
        }
        return best;
    }
}
