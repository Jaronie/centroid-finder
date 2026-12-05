package io.github.jaronie.centroidFinder;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;

/**
 * Distance-through-the-shape from a set of starting pixels, computed by a
 * breadth-first walk of a BinaryMask's foreground.
 *
 * <p>This is the piece that survives a merge. Straight-line distance cannot
 * tell two clasped hands apart -- the opponent's thumb may be the nearest thing
 * in the frame. Distance measured *through the mask* can: to reach the other
 * player's thumb tip from this player's arm, a path has to cross the contact
 * bridge between the hands and travel back down, which is much farther than
 * walking up this player's own thumb.
 *
 * <p>Same flood-fill machinery as DfsBinaryGroupFinder, with two differences:
 * the frontier is a queue rather than a stack, because BFS is what makes the
 * accumulated step count a shortest path; and it accumulates a distance per
 * pixel instead of a running centroid.
 *
 * <p>Distances are in steps, counting 4-connected moves, matching the
 * connectivity DfsBinaryGroupFinder already uses. A diagonal therefore costs 2.
 * That overstates true distance by up to a factor of about 1.41 along diagonal
 * runs, which does not matter here: every use is a comparison between two paths
 * from the same source, not an absolute measurement.
 */
public final class GeodesicField {

    /** Distance reported for background pixels and for foreground the walk never reached. */
    public static final int UNREACHABLE = -1;

    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private final int[][] distances;
    private final Coordinate farthest;
    private final int maxDistance;

    private GeodesicField(int[][] distances, Coordinate farthest, int maxDistance) {
        this.distances = distances;
        this.farthest = farthest;
        this.maxDistance = maxDistance;
    }

    /**
     * Walks the mask outward from every source pixel at once.
     *
     * <p>Seeding the queue with all sources before stepping is what makes this a
     * multi-source BFS: each pixel ends up with its distance to the *nearest*
     * source, which is what an anchor spanning many border pixels needs.
     *
     * <p>Sources that are not foreground pixels of this mask are ignored rather
     * than rejected. An anchor is a set of pixels already taken from the mask,
     * but a seed click comes from a person aiming at a thumbnail, and one pixel
     * of overshoot should not be an exception.
     *
     * @param mask    the mask to walk
     * @param sources starting pixels, in mask-local coordinates
     * @throws NullPointerException     if mask or sources is null, or a source is null
     * @throws IllegalArgumentException if no source is a foreground pixel
     */
    public static GeodesicField from(BinaryMask mask, Collection<Coordinate> sources) {
        if (mask == null) {
            throw new NullPointerException("Mask cannot be null.");
        }
        if (sources == null) {
            throw new NullPointerException("Sources cannot be null.");
        }

        int[][] distances = new int[mask.height()][mask.width()];
        for (int[] row : distances) {
            java.util.Arrays.fill(row, UNREACHABLE);
        }

        Deque<Coordinate> frontier = new ArrayDeque<>();
        for (Coordinate source : sources) {
            if (source == null) {
                throw new NullPointerException("Source coordinate cannot be null.");
            }
            if (!mask.isForeground(source.x(), source.y())) {
                continue;
            }
            if (distances[source.y()][source.x()] != UNREACHABLE) {
                continue; // duplicate source
            }
            distances[source.y()][source.x()] = 0;
            frontier.add(source);
        }

        if (frontier.isEmpty()) {
            throw new IllegalArgumentException(
                    "No source pixel lies on the mask's foreground; cannot measure distance from nowhere.");
        }

        Coordinate farthest = frontier.peek();
        int maxDistance = 0;

        while (!frontier.isEmpty()) {
            Coordinate current = frontier.poll();
            int distance = distances[current.y()][current.x()];

            // BFS dequeues in non-decreasing distance order, so the first pixel
            // seen at a new maximum is the farthest, and the tie-break is simply
            // whichever was reached first.
            if (distance > maxDistance) {
                maxDistance = distance;
                farthest = current;
            }

            for (int[] direction : DIRECTIONS) {
                int nextX = current.x() + direction[0];
                int nextY = current.y() + direction[1];
                if (!mask.isForeground(nextX, nextY) || distances[nextY][nextX] != UNREACHABLE) {
                    continue;
                }
                distances[nextY][nextX] = distance + 1;
                frontier.add(new Coordinate(nextX, nextY));
            }
        }

        return new GeodesicField(distances, farthest, maxDistance);
    }

    /** Walks the mask outward from a single source pixel. */
    public static GeodesicField from(BinaryMask mask, Coordinate source) {
        return from(mask, List.of(source));
    }

    public int width() {
        return distances[0].length;
    }

    public int height() {
        return distances.length;
    }

    /**
     * Steps through the mask from the nearest source, or {@link #UNREACHABLE}
     * for background, for foreground cut off from every source, and for
     * coordinates outside the mask.
     */
    public int distanceAt(int x, int y) {
        if (x < 0 || y < 0 || y >= distances.length || x >= distances[0].length) {
            return UNREACHABLE;
        }
        return distances[y][x];
    }

    /** Steps through the mask from the nearest source. */
    public int distanceAt(Coordinate local) {
        if (local == null) {
            throw new NullPointerException("Coordinate cannot be null.");
        }
        return distanceAt(local.x(), local.y());
    }

    /** Whether the walk reached this pixel. */
    public boolean isReachable(int x, int y) {
        return distanceAt(x, y) != UNREACHABLE;
    }

    /** Decides which pixels a search is allowed to consider. */
    @FunctionalInterface
    public interface PixelFilter {
        boolean accepts(int x, int y);

        /** Accepts every pixel. */
        PixelFilter ANY = (x, y) -> true;
    }

    /** The largest distance reached. Zero if the sources are the only reachable pixels. */
    public int maxDistance() {
        return maxDistance;
    }

    /**
     * The reachable pixel farthest from the sources -- for an anchor at the
     * wrist, the thumb tip.
     */
    public Coordinate farthest() {
        return farthest;
    }

    /**
     * The reachable pixel farthest from the sources among those the filter
     * accepts.
     *
     * <p>This is how one thumb is found without the other arm getting in the
     * way: in a tight crop both arms leave the frame, and the far edge of the
     * opponent's arm is farther through the shape than this player's own thumb
     * tip. Filtering to the pixels this anchor owns removes that pixel from
     * consideration instead of reporting it as a thumb.
     *
     * @return the farthest accepted pixel, or null if the filter accepts none
     */
    public Coordinate farthestWhere(PixelFilter filter) {
        if (filter == null) {
            throw new NullPointerException("Filter cannot be null.");
        }
        Coordinate best = null;
        int bestDistance = -1;
        for (int y = 0; y < distances.length; y++) {
            for (int x = 0; x < distances[0].length; x++) {
                int distance = distances[y][x];
                if (distance == UNREACHABLE || distance <= bestDistance || !filter.accepts(x, y)) {
                    continue;
                }
                bestDistance = distance;
                best = new Coordinate(x, y);
            }
        }
        return best;
    }

    /**
     * The tip region: pixels whose distance is within {@code band} steps of the
     * maximum, restricted to those connected to {@link #farthest()} through
     * other pixels in the band.
     *
     * <p>The connectivity restriction is the point. A plain distance threshold
     * can pick up a stray patch on the far side of the mask that happens to sit
     * at a similar distance -- the other player's thumb, in the case this whole
     * design exists for -- and averaging that into the tip drags the reported
     * point into empty space. Walking out from the maximum keeps the region on
     * the thumb it belongs to.
     *
     * @param band how many steps below the maximum still counts as the tip
     * @return the region's pixels in mask-local coordinates, never empty
     * @throws IllegalArgumentException if band is negative
     */
    public List<Coordinate> tipRegion(int band) {
        return tipRegion(band, farthest, PixelFilter.ANY);
    }

    /**
     * The tip region around a given pixel, restricted to what the filter
     * accepts.
     *
     * @param band  how many steps below {@code from}'s distance still counts
     * @param from  the pixel the region grows out from, normally the result of
     *              {@link #farthestWhere(PixelFilter)}
     * @param filter which pixels may be included
     * @throws IllegalArgumentException if band is negative or {@code from} was
     *                                  never reached
     */
    public List<Coordinate> tipRegion(int band, Coordinate from, PixelFilter filter) {
        if (band < 0) {
            throw new IllegalArgumentException("Tip band cannot be negative: " + band);
        }
        if (from == null) {
            throw new NullPointerException("Tip region origin cannot be null.");
        }
        if (filter == null) {
            throw new NullPointerException("Filter cannot be null.");
        }
        int origin = distanceAt(from);
        if (origin == UNREACHABLE) {
            throw new IllegalArgumentException("Tip region origin " + from + " was never reached.");
        }

        int cutoff = origin - band;
        List<Coordinate> region = new ArrayList<>();
        boolean[][] seen = new boolean[distances.length][distances[0].length];

        Deque<Coordinate> stack = new ArrayDeque<>();
        stack.push(from);
        seen[from.y()][from.x()] = true;

        while (!stack.isEmpty()) {
            Coordinate current = stack.pop();
            region.add(current);

            for (int[] direction : DIRECTIONS) {
                int nextX = current.x() + direction[0];
                int nextY = current.y() + direction[1];
                if (nextX < 0 || nextY < 0 || nextY >= distances.length || nextX >= distances[0].length) {
                    continue;
                }
                if (seen[nextY][nextX]) {
                    continue;
                }
                int distance = distances[nextY][nextX];
                if (distance == UNREACHABLE || distance < cutoff || !filter.accepts(nextX, nextY)) {
                    continue;
                }
                seen[nextY][nextX] = true;
                stack.push(new Coordinate(nextX, nextY));
            }
        }

        return region;
    }

    /**
     * The centroid of a set of pixels, by integer division, matching how Group
     * computes a centroid.
     *
     * @throws IllegalArgumentException if the collection is empty
     */
    public static Coordinate centroidOf(Collection<Coordinate> pixels) {
        if (pixels == null) {
            throw new NullPointerException("Pixels cannot be null.");
        }
        if (pixels.isEmpty()) {
            throw new IllegalArgumentException("Cannot take the centroid of no pixels.");
        }
        long sumX = 0;
        long sumY = 0;
        for (Coordinate pixel : pixels) {
            sumX += pixel.x();
            sumY += pixel.y();
        }
        return new Coordinate((int) (sumX / pixels.size()), (int) (sumY / pixels.size()));
    }
}
