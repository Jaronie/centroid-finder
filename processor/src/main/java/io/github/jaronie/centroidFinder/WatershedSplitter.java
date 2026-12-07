package io.github.jaronie.centroidFinder;

import java.awt.image.BufferedImage;
import java.util.ArrayDeque;

/**
 * Splits touching hands apart along the line between them.
 *
 * <p>When two thumbs touch, a colour mask turns them into one solid blob, so
 * nothing that looks only at the mask can say which pixels are whose. A person
 * can tell because there is almost always a visible line where one thumb lies
 * on the other: a crease, a contact shadow, a change in shading.
 *
 * <p>This floods outward from one seed per player, through skin pixels only,
 * always taking the easiest pixel next. "Easy" is smooth skin; "hard" is an
 * edge or a dark line. The two floods fill their own hands and meet where the
 * going gets hard -- the crease. It does not need a perfect edge, only a line
 * that is harder to cross than the skin on either side of it.
 *
 * <p>A pixel's cost is its edge strength (Sobel) plus how much darker it is
 * than its neighbourhood, since contact lines are usually both. Costs are
 * whole numbers 0-255, so the flood uses one bucket per level instead of a
 * heap, which keeps it linear in the number of pixels.
 */
public final class WatershedSplitter {

    /** Label for a pixel that is not skin, or that no flood reached. */
    public static final int NONE = 0;
    public static final int FIRST = 1;
    public static final int SECOND = 2;

    /** Radius of the neighbourhood a pixel's darkness is measured against. */
    private static final int DARK_RADIUS = 4;

    private WatershedSplitter() {}

    /** The result: one label per pixel of the region, row-major. */
    public record Split(int x0, int y0, int width, int height, int[] labels) {
        public int labelAt(int x, int y) {
            int lx = x - x0, ly = y - y0;
            if (lx < 0 || ly < 0 || lx >= width || ly >= height) return NONE;
            return labels[ly * width + lx];
        }
    }

    /**
     * @param image  the full frame
     * @param skin   which pixels count as hand
     * @param x0     region to split, in frame coordinates
     * @param seedA  where the first flood starts, or null if there is none
     * @param seedB  where the second flood starts, or null
     */
    public static Split split(BufferedImage image, RednessShareBinarizer skin,
                              int x0, int y0, int width, int height,
                              Coordinate seedA, Coordinate seedB) {
        return split(image, skin, x0, y0, width, height, seedA, seedB, 0);
    }

    /**
     * @param seedRadius each flood starts from every skin pixel within this
     *                   distance of its seed, not just the seed pixel. A tip is
     *                   the edge of a thumb, and an edge is expensive to leave,
     *                   so a flood started on one pixel there stalls while the
     *                   other flood runs through cheap skin and takes both
     *                   hands -- which is what happened on p3_wins_p1. A small
     *                   patch gives it a foothold inside its own thumb.
     */
    public static Split split(BufferedImage image, RednessShareBinarizer skin,
                              int x0, int y0, int width, int height,
                              Coordinate seedA, Coordinate seedB, int seedRadius) {
        return split(image, skin, x0, y0, width, height, seedA, seedB, seedRadius, null, 0);
    }

    /**
     * @param previous last frame's split, or null. The interior of each
     *                 player's region in it seeds that player's flood this
     *                 frame, BEFORE the tip patches. Seeding from the tips
     *                 alone let a dot that had drifted onto the other thumb
     *                 claim part of it, and the mistake then fed itself frame
     *                 after frame: on p1_win the front half of P1's thumb was
     *                 labelled P2 from 2s on. With last frame's regions as
     *                 the starting point, each player keeps their own thumb.
     * @param erode    how far in from the edge of last frame's region a pixel
     *                 must be to seed. The edge is left free so the boundary
     *                 can move as the hands move.
     */
    public static Split split(BufferedImage image, RednessShareBinarizer skin,
                              int x0, int y0, int width, int height,
                              Coordinate seedA, Coordinate seedB, int seedRadius,
                              Split previous, int erode) {
        return split(image, skin, x0, y0, width, height, seedA, seedB, seedRadius,
                previous, erode, new int[2], new int[2], false);
    }

    /**
     * @param shiftA how far the first player's hand moved since the previous
     *               frame, {dx, dy}; their old region is moved by this much
     *               before it seeds. Without it, a fast move -- a thumb
     *               slamming down into a pin, ~100px in two frames on p1_win
     *               -- left the old region behind where the hand used to be.
     * @param shiftB the same for the second player
     * @param sideSeeds also start the first flood from skin on the LEFT edge
     *               of the region and the second from the RIGHT edge. P1's arm
     *               comes in from the left and P2's from the right, so each
     *               hand is grown from its own arm, and one player's flood can
     *               no longer reach the other's thumb first.
     */
    public static Split split(BufferedImage image, RednessShareBinarizer skin,
                              int x0, int y0, int width, int height,
                              Coordinate seedA, Coordinate seedB, int seedRadius,
                              Split previous, int erode, int[] shiftA, int[] shiftB,
                              boolean sideSeeds) {
        return split(image, skin, x0, y0, width, height, seedA, seedB, seedRadius,
                previous, erode, shiftA, shiftB, sideSeeds, Integer.MIN_VALUE);
    }

    /** @param sideSeedsFrom frame row from which the edge seeds start, or MIN_VALUE for the whole edge */
    public static Split split(BufferedImage image, RednessShareBinarizer skin,
                              int x0, int y0, int width, int height,
                              Coordinate seedA, Coordinate seedB, int seedRadius,
                              Split previous, int erode, int[] shiftA, int[] shiftB,
                              boolean sideSeeds, int sideSeedsFrom) {
        return split(image, skin, x0, y0, width, height, seedA, seedB, seedRadius,
                previous, erode, shiftA, shiftB, sideSeeds, sideSeedsFrom, 0);
    }

    /**
     * @param looseReach how far, in pixels, skin may be grown from strict skin
     *                   into pixels that only pass the loose test
     *                   ({@link RednessShareBinarizer#isLooseSkin}). Fills the
     *                   shadow patches the strict test drops from inside a
     *                   hand, which can cut a player's hand point off from
     *                   their thumb. The guardrails: a loose pixel only counts
     *                   if it is reached from real skin, and only this short a
     *                   way, so the wall and the picture cannot be taken more
     *                   than a few pixels deep. 0 turns it off.
     */
    public static Split split(BufferedImage image, RednessShareBinarizer skin,
                              int x0, int y0, int width, int height,
                              Coordinate seedA, Coordinate seedB, int seedRadius,
                              Split previous, int erode, int[] shiftA, int[] shiftB,
                              boolean sideSeeds, int sideSeedsFrom, int looseReach) {
        x0 = Math.max(0, x0);
        y0 = Math.max(0, y0);
        width = Math.min(width, image.getWidth() - x0);
        height = Math.min(height, image.getHeight() - y0);
        int n = width * height;

        int[] luma = new int[n];
        boolean[] isSkin = new boolean[n];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int rgb = image.getRGB(x0 + x, y0 + y);
                int i = y * width + x;
                luma[i] = (299 * ((rgb >> 16) & 0xFF) + 587 * ((rgb >> 8) & 0xFF)
                        + 114 * (rgb & 0xFF)) / 1000;
                isSkin[i] = skin.isSkin(rgb);
            }
        }
        if (looseReach > 0) {
            growLooseSkin(image, skin, x0, y0, width, height, isSkin, looseReach);
        }
        int[] cost = cost(luma, width, height);

        int[] labels = new int[n];
        @SuppressWarnings("unchecked")
        ArrayDeque<Integer>[] buckets = new ArrayDeque[256];
        for (int b = 0; b < 256; b++) buckets[b] = new ArrayDeque<>();

        if (previous != null) {
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int i = y * width + x;
                    if (!isSkin[i]) continue;
                    int fx = x0 + x, fy = y0 + y;
                    // Where this pixel was last frame, if it belongs to each
                    // player's hand: undo that player's movement.
                    boolean a = interior(previous, FIRST, fx - shiftA[0], fy - shiftA[1], erode);
                    boolean b = interior(previous, SECOND, fx - shiftB[0], fy - shiftB[1], erode);
                    if (a == b) continue;               // neither, or both: leave it to the flood
                    labels[i] = a ? FIRST : SECOND;
                    buckets[0].add(i);
                }
            }
        }
        if (sideSeeds) {
            // Only from the hands' height down: arms come in low. Seeding the
            // whole edge labelled the skin-coloured artwork above the players
            // as P2's hand on p3_wins_p1, and P2's "thumb" sat on the picture.
            int from = sideSeedsFrom == Integer.MIN_VALUE ? 0 : Math.max(0, sideSeedsFrom - y0);
            for (int y = from; y < height; y++) {
                int left = y * width, right = y * width + width - 1;
                if (isSkin[left] && labels[left] == NONE) { labels[left] = FIRST; buckets[0].add(left); }
                if (isSkin[right] && labels[right] == NONE) { labels[right] = SECOND; buckets[0].add(right); }
            }
        }
        seedPatch(seedA, seedB, FIRST, seedRadius, x0, y0, width, height, isSkin, labels, buckets);
        seedPatch(seedB, seedA, SECOND, seedRadius, x0, y0, width, height, isSkin, labels, buckets);

        int level = 0;
        while (level < 256) {
            if (buckets[level].isEmpty()) { level++; continue; }
            int i = buckets[level].poll();
            int x = i % width, y = i / width;
            int label = labels[i];
            for (int k = 0; k < 4; k++) {
                int nx = x + (k == 0 ? 1 : k == 1 ? -1 : 0);
                int ny = y + (k == 2 ? 1 : k == 3 ? -1 : 0);
                if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue;
                int j = ny * width + nx;
                if (labels[j] != NONE || !isSkin[j]) continue;
                labels[j] = label;
                // Never flood "downhill" past the current level: a cheap pixel
                // behind a ridge waits until the ridge itself is reached, so
                // the floods meet on the ridge rather than leaking across it.
                int at = Math.max(level, cost[j]);
                buckets[at].add(j);
            }
        }
        return new Split(x0, y0, width, height, labels);
    }

    /** Every skin pixel within the radius that is nearer this seed than the other. */
    private static void seedPatch(Coordinate seed, Coordinate other, int label, int radius,
                                  int x0, int y0, int width, int height,
                                  boolean[] isSkin, int[] labels, ArrayDeque<Integer>[] buckets) {
        if (seed == null) return;
        int sx = seed.x() - x0, sy = seed.y() - y0;
        for (int y = sy - radius; y <= sy + radius; y++) {
            for (int x = sx - radius; x <= sx + radius; x++) {
                if (x < 0 || y < 0 || x >= width || y >= height) continue;
                int dx = x - sx, dy = y - sy;
                if (dx * dx + dy * dy > radius * radius) continue;
                if (other != null) {
                    int ox = x - (other.x() - x0), oy = y - (other.y() - y0);
                    if (ox * ox + oy * oy <= dx * dx + dy * dy) continue;   // nearer the other seed
                }
                int i = y * width + x;
                if (!isSkin[i] || labels[i] != NONE) continue;
                labels[i] = label;
                buckets[0].add(i);
            }
        }
    }

    private static void seed(Coordinate seed, int label, int x0, int y0, int width, int height,
                             boolean[] isSkin, int[] labels, ArrayDeque<Integer>[] buckets, int[] cost) {
        if (seed == null) return;
        int x = seed.x() - x0, y = seed.y() - y0;
        if (x < 0 || y < 0 || x >= width || y >= height) return;
        int i = y * width + x;
        if (!isSkin[i] || labels[i] != NONE) return;
        labels[i] = label;
        buckets[0].add(i);
    }

    /** Edge strength plus local darkness, squeezed into 0-255. */
    static int[] cost(int[] luma, int width, int height) {
        int n = width * height;
        int[] out = new int[n];

        // Local mean via an integral image, for the darkness term.
        long[] integral = new long[(width + 1) * (height + 1)];
        for (int y = 0; y < height; y++) {
            long row = 0;
            for (int x = 0; x < width; x++) {
                row += luma[y * width + x];
                integral[(y + 1) * (width + 1) + (x + 1)] = integral[y * (width + 1) + (x + 1)] + row;
            }
        }

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int gx = 0, gy = 0;
                if (x > 0 && y > 0 && x < width - 1 && y < height - 1) {
                    gx = -luma[(y - 1) * width + x - 1] - 2 * luma[y * width + x - 1] - luma[(y + 1) * width + x - 1]
                            + luma[(y - 1) * width + x + 1] + 2 * luma[y * width + x + 1] + luma[(y + 1) * width + x + 1];
                    gy = -luma[(y - 1) * width + x - 1] - 2 * luma[(y - 1) * width + x] - luma[(y - 1) * width + x + 1]
                            + luma[(y + 1) * width + x - 1] + 2 * luma[(y + 1) * width + x] + luma[(y + 1) * width + x + 1];
                }
                double edge = Math.sqrt((double) gx * gx + (double) gy * gy) / 4.0;

                int ax = Math.max(0, x - DARK_RADIUS), bx = Math.min(width, x + DARK_RADIUS + 1);
                int ay = Math.max(0, y - DARK_RADIUS), by = Math.min(height, y + DARK_RADIUS + 1);
                long sum = integral[by * (width + 1) + bx] - integral[ay * (width + 1) + bx]
                        - integral[by * (width + 1) + ax] + integral[ay * (width + 1) + ax];
                double mean = (double) sum / ((bx - ax) * (by - ay));
                double dark = Math.max(0, mean - luma[y * width + x]) * 2.0;

                out[y * width + x] = (int) Math.min(255, edge + dark);
            }
        }
        return out;
    }

    /** Whether (x, y) is inside the label's region in the split, away from its edge. */
    private static boolean interior(Split split, int label, int x, int y, int erode) {
        return split.labelAt(x, y) == label
                && split.labelAt(x - erode, y) == label && split.labelAt(x + erode, y) == label
                && split.labelAt(x, y - erode) == label && split.labelAt(x, y + erode) == label;
    }

    /** Grows skin out from strict skin into loose-skin pixels, at most reach steps. */
    private static void growLooseSkin(BufferedImage image, RednessShareBinarizer skin,
                                      int x0, int y0, int width, int height,
                                      boolean[] isSkin, int reach) {
        int n = width * height;
        int[] depth = new int[n];
        java.util.Arrays.fill(depth, -1);
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            if (isSkin[i]) { depth[i] = 0; queue.add(i); }
        }
        while (!queue.isEmpty()) {
            int i = queue.poll();
            if (depth[i] >= reach) continue;
            int x = i % width, y = i / width;
            for (int k = 0; k < 4; k++) {
                int nx = x + (k == 0 ? 1 : k == 1 ? -1 : 0);
                int ny = y + (k == 2 ? 1 : k == 3 ? -1 : 0);
                if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue;
                int j = ny * width + nx;
                if (depth[j] >= 0) continue;
                if (!skin.isLooseSkin(image.getRGB(x0 + nx, y0 + ny))) continue;
                depth[j] = depth[i] + 1;
                isSkin[j] = true;
                queue.add(j);
            }
        }
    }
}
