package io.github.jaronie.centroidFinder;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Finds where each player's arm enters the crop, and decides which entry point
 * belongs to which player.
 *
 * <p>With a tight crop around the clasped hands, the skin blob runs off the
 * edge in two places, one per arm. Those border-contact regions are the
 * anchors. Finding them is a matter of walking the crop's perimeter; the part
 * that needs care is attribution, because nothing about a region's position
 * says whose arm it is.
 *
 * <p>Attribution comes from the two seed clicks, once, at the start: each seed
 * is attributed to the region that is geodesically nearest to it. Geodesically,
 * not by straight-line distance -- during a pin the two seeds can be a few
 * pixels apart in the image while being far apart through the shape, and the
 * whole approach rests on that distinction.
 *
 * <p>Both assignments are chosen together rather than one at a time. Picking
 * the nearest region for each seed independently can hand both seeds the same
 * region; scoring the two possible pairings and taking the cheaper one cannot.
 */
public final class AnchorLocator implements AnchorStrategy {

    /** Default smallest border run treated as an arm rather than noise. */
    public static final int DEFAULT_MIN_BORDER_RUN = 3;

    /** Default radius, in pixels, searched for foreground when a seed click misses the mask. */
    public static final int DEFAULT_SEED_SNAP_RADIUS = 12;

    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private final int minBorderRun;
    private final int seedSnapRadius;

    public AnchorLocator() {
        this(DEFAULT_MIN_BORDER_RUN, DEFAULT_SEED_SNAP_RADIUS);
    }

    /**
     * @param minBorderRun   smallest border-contact region counted as an arm;
     *                       smaller ones are noise along the crop edge
     * @param seedSnapRadius how far from a seed click to look for a foreground
     *                       pixel when the click itself lands on background
     * @throws IllegalArgumentException if either value is negative
     */
    public AnchorLocator(int minBorderRun, int seedSnapRadius) {
        if (minBorderRun < 1) {
            throw new IllegalArgumentException("Minimum border run must be positive: " + minBorderRun);
        }
        if (seedSnapRadius < 0) {
            throw new IllegalArgumentException("Seed snap radius cannot be negative: " + seedSnapRadius);
        }
        this.minBorderRun = minBorderRun;
        this.seedSnapRadius = seedSnapRadius;
    }

    /** The two anchors, already attributed to their players. */
    public record Anchors(Anchor p1, Anchor p2) {
        public Anchors {
            if (p1 == null || p2 == null) {
                throw new NullPointerException("Both anchors are required.");
            }
        }
    }

    /**
     * Every border-contact region in the mask, largest first.
     *
     * <p>Regions are grown through border pixels only, so an arm that crosses a
     * corner stays one region while two arms on the same edge stay separate.
     *
     * @param mask the mask to inspect
     * @return the regions, each a list of mask-local coordinates, in descending
     *         size order; empty if nothing touches the border
     */
    public List<List<Coordinate>> borderRegions(BinaryMask mask) {
        if (mask == null) {
            throw new NullPointerException("Mask cannot be null.");
        }

        boolean[][] seen = new boolean[mask.height()][mask.width()];
        List<List<Coordinate>> regions = new ArrayList<>();

        for (Coordinate start : borderPixels(mask)) {
            if (seen[start.y()][start.x()]) {
                continue;
            }

            List<Coordinate> region = new ArrayList<>();
            Deque<Coordinate> stack = new ArrayDeque<>();
            stack.push(start);
            seen[start.y()][start.x()] = true;

            while (!stack.isEmpty()) {
                Coordinate current = stack.pop();
                region.add(current);

                for (int[] direction : DIRECTIONS) {
                    int nextX = current.x() + direction[0];
                    int nextY = current.y() + direction[1];
                    if (!mask.isForeground(nextX, nextY) || !mask.isOnBorder(nextX, nextY)) {
                        continue;
                    }
                    if (seen[nextY][nextX]) {
                        continue;
                    }
                    seen[nextY][nextX] = true;
                    stack.push(new Coordinate(nextX, nextY));
                }
            }

            if (region.size() >= minBorderRun) {
                regions.add(region);
            }
        }

        regions.sort((a, b) -> Integer.compare(b.size(), a.size()));
        return regions;
    }

    /**
     * Locates both anchors and attributes them to P1 and P2 using the seed clicks.
     *
     * @param mask    the mask to inspect
     * @param p1Seed  P1's seed click, in mask-local coordinates
     * @param p2Seed  P2's seed click, in mask-local coordinates
     * @return the two anchors
     * @throws NullPointerException     if any argument is null
     * @throws IllegalArgumentException if a seed lands nowhere near the mask's foreground
     * @throws IllegalStateException    if the mask does not have two border-contact
     *                                  regions, or neither seed can reach them
     */
    @Override
    public Anchors locate(BinaryMask mask, Coordinate p1Seed, Coordinate p2Seed) {
        if (mask == null) {
            throw new NullPointerException("Mask cannot be null.");
        }
        if (p1Seed == null || p2Seed == null) {
            throw new NullPointerException("Both seed points are required.");
        }

        List<List<Coordinate>> regions = borderRegions(mask);
        if (regions.size() < 2) {
            throw new IllegalStateException("Expected two border-contact regions, found " + regions.size()
                    + ". The crop is probably too loose, or an arm has left the frame.");
        }

        Coordinate p1Pixel = snapToForeground(mask, p1Seed, Anchor.P1);
        Coordinate p2Pixel = snapToForeground(mask, p2Seed, Anchor.P2);

        // One field per candidate region: the distance from that arm to every
        // pixel, which includes both seeds.
        List<GeodesicField> fields = new ArrayList<>(regions.size());
        for (List<Coordinate> region : regions) {
            fields.add(GeodesicField.from(mask, region));
        }

        int bestP1 = -1;
        int bestP2 = -1;
        long bestCost = Long.MAX_VALUE;
        for (int i = 0; i < regions.size(); i++) {
            for (int k = 0; k < regions.size(); k++) {
                if (i == k) {
                    continue;
                }
                long cost = reach(fields.get(i), p1Pixel) + reach(fields.get(k), p2Pixel);
                if (cost < bestCost) {
                    bestCost = cost;
                    bestP1 = i;
                    bestP2 = k;
                }
            }
        }

        if (bestCost >= UNREACHABLE_COST) {
            throw new IllegalStateException(
                    "Neither seed can reach a border region through the mask; the seeds or the crop are wrong.");
        }

        return new Anchors(new Anchor(Anchor.P1, regions.get(bestP1)),
                new Anchor(Anchor.P2, regions.get(bestP2)));
    }

    /** Cost charged for a seed that cannot reach a region at all. */
    private static final long UNREACHABLE_COST = 1L << 40;

    private static long reach(GeodesicField field, Coordinate pixel) {
        int distance = field.distanceAt(pixel);
        return distance == GeodesicField.UNREACHABLE ? UNREACHABLE_COST : distance;
    }

    /**
     * Returns the seed itself if it is foreground, otherwise the nearest
     * foreground pixel within the snap radius.
     *
     * <p>A seed click is a person aiming at a thumbnail, so it can land a few
     * pixels into the background. The alternative to snapping is rejecting the
     * frame, which would be a worse answer to a click that is obviously on a hand.
     */
    private Coordinate snapToForeground(BinaryMask mask, Coordinate seed, String player) {
        if (mask.isForeground(seed.x(), seed.y())) {
            return seed;
        }

        Coordinate nearest = null;
        long nearestDistanceSquared = Long.MAX_VALUE;
        for (int dy = -seedSnapRadius; dy <= seedSnapRadius; dy++) {
            for (int dx = -seedSnapRadius; dx <= seedSnapRadius; dx++) {
                int x = seed.x() + dx;
                int y = seed.y() + dy;
                if (!mask.isForeground(x, y)) {
                    continue;
                }
                long distanceSquared = (long) dx * dx + (long) dy * dy;
                if (distanceSquared < nearestDistanceSquared) {
                    nearestDistanceSquared = distanceSquared;
                    nearest = new Coordinate(x, y);
                }
            }
        }

        if (nearest == null) {
            throw new IllegalArgumentException("Seed for " + player + " at (" + seed.x() + "," + seed.y()
                    + ") is not on the mask, and no foreground pixel lies within " + seedSnapRadius + " pixels.");
        }
        return nearest;
    }

    /** Foreground pixels on the mask's outer edge, walking the perimeter clockwise. */
    private static List<Coordinate> borderPixels(BinaryMask mask) {
        int width = mask.width();
        int height = mask.height();
        List<Coordinate> pixels = new ArrayList<>();

        for (int x = 0; x < width; x++) {
            if (mask.isForeground(x, 0)) {
                pixels.add(new Coordinate(x, 0));
            }
        }
        for (int y = 1; y < height; y++) {
            if (mask.isForeground(width - 1, y)) {
                pixels.add(new Coordinate(width - 1, y));
            }
        }
        if (height > 1) {
            for (int x = width - 2; x >= 0; x--) {
                if (mask.isForeground(x, height - 1)) {
                    pixels.add(new Coordinate(x, height - 1));
                }
            }
        }
        if (width > 1) {
            for (int y = height - 2; y >= 1; y--) {
                if (mask.isForeground(0, y)) {
                    pixels.add(new Coordinate(0, y));
                }
            }
        }
        return pixels;
    }
}
