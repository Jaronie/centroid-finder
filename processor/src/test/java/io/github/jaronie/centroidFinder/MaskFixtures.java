package io.github.jaronie.centroidFinder;

/**
 * Synthetic thumb-war masks, drawn in code.
 *
 * <p>Wave 1 is tested without video on purpose. A real frame's mask depends on
 * lighting, the threshold and the crop, so a failure against footage never says
 * whether the geometry or the binarization was wrong. Here the shape is exactly
 * what the test drew, so a wrong tip means the tip finder is wrong.
 *
 * <p>Every scene follows the layout the crop is supposed to produce: P1's arm
 * entering the left edge, P2's entering the right, the hands meeting in the
 * middle, and a thumb standing up from each fist. Y grows downward, so a thumb
 * tip has a SMALL y.
 */
final class MaskFixtures {

    static final int WIDTH = 160;
    static final int HEIGHT = 120;

    /** Where the arms cross the border, and so where the anchors must land. */
    static final int ARM_TOP = 70;
    static final int ARM_BOTTOM = 92;

    private MaskFixtures() {
    }

    /**
     * A drawn scene, together with the answers a test needs: where to seed, and
     * where each thumb actually ends.
     *
     * @param cells      the mask
     * @param p1Seed     a point on P1's arm, as a person would click it
     * @param p2Seed     a point on P2's arm
     * @param p1ThumbTip the centre of the top of P1's thumb, as drawn
     * @param p2ThumbTip the centre of the top of P2's thumb, as drawn
     */
    record Scene(int[][] cells, Coordinate p1Seed, Coordinate p2Seed,
                 Coordinate p1ThumbTip, Coordinate p2ThumbTip) {

        BinaryMask mask() {
            return BinaryMask.of(cells);
        }

        BinaryMask mask(int offsetX, int offsetY) {
            return new BinaryMask(cells, offsetX, offsetY);
        }
    }

    // ---------------------------------------------------------------- drawing

    static int[][] canvas() {
        return new int[HEIGHT][WIDTH];
    }

    /** Fills a rectangle, clipped to the canvas. Coordinates are inclusive. */
    static void rect(int[][] cells, int x0, int y0, int x1, int y1) {
        for (int y = Math.max(0, y0); y <= Math.min(cells.length - 1, y1); y++) {
            for (int x = Math.max(0, x0); x <= Math.min(cells[0].length - 1, x1); x++) {
                cells[y][x] = 1;
            }
        }
    }

    /** Fills a disc of the given radius, clipped to the canvas. */
    static void disc(int[][] cells, int cx, int cy, int radius) {
        for (int y = Math.max(0, cy - radius); y <= Math.min(cells.length - 1, cy + radius); y++) {
            for (int x = Math.max(0, cx - radius); x <= Math.min(cells[0].length - 1, cx + radius); x++) {
                int dx = x - cx;
                int dy = y - cy;
                if (dx * dx + dy * dy <= radius * radius) {
                    cells[y][x] = 1;
                }
            }
        }
    }

    /** A rectangle with rounded ends: a thumb. */
    static void roundedRect(int[][] cells, int x0, int y0, int x1, int y1, int radius) {
        rect(cells, x0 + radius, y0, x1 - radius, y1);
        rect(cells, x0, y0 + radius, x1, y1 - radius);
        disc(cells, x0 + radius, y0 + radius, radius);
        disc(cells, x1 - radius, y0 + radius, radius);
        disc(cells, x0 + radius, y1 - radius, radius);
        disc(cells, x1 - radius, y1 - radius, radius);
    }

    /** A thick line, for thumbs that are not upright. */
    static void stroke(int[][] cells, int x0, int y0, int x1, int y1, int halfWidth) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int i = 0; i <= steps; i++) {
            double t = steps == 0 ? 0 : (double) i / steps;
            int x = (int) Math.round(x0 + (x1 - x0) * t);
            int y = (int) Math.round(y0 + (y1 - y0) * t);
            disc(cells, x, y, halfWidth);
        }
    }

    /** The two arms and fists every scene shares. */
    static void arms(int[][] cells, int p1FistRight, int p2FistLeft) {
        rect(cells, 0, ARM_TOP, p1FistRight, ARM_BOTTOM);          // P1 arm, off the left edge
        rect(cells, p2FistLeft, ARM_TOP, WIDTH - 1, ARM_BOTTOM);   // P2 arm, off the right edge
        rect(cells, p1FistRight - 26, 58, p1FistRight, ARM_BOTTOM); // P1 fist
        rect(cells, p2FistLeft, 58, p2FistLeft + 26, ARM_BOTTOM);   // P2 fist
    }

    // ----------------------------------------------------------------- scenes

    /**
     * The easy case: hands apart, two separate components, thumbs upright.
     */
    static Scene separated() {
        int[][] cells = canvas();
        arms(cells, 62, 98);
        roundedRect(cells, 48, 24, 58, 60, 5);   // P1 thumb, tip centred on x=53
        roundedRect(cells, 102, 30, 112, 60, 5); // P2 thumb, tip centred on x=107
        return new Scene(cells, new Coordinate(10, 80), new Coordinate(150, 80),
                new Coordinate(53, 29), new Coordinate(107, 35));
    }

    /**
     * The normal case: hands clasped into one blob, both thumbs upright and
     * close together. Every pixel belongs to a single connected component, so
     * nothing but the geodesic distance can separate the two thumbs.
     */
    static Scene merged() {
        int[][] cells = canvas();
        arms(cells, 84, 76);
        roundedRect(cells, 68, 22, 78, 60, 5);  // P1 thumb, tip centred on x=73
        roundedRect(cells, 82, 28, 92, 60, 5);  // P2 thumb, tip centred on x=87
        return new Scene(cells, new Coordinate(10, 80), new Coordinate(150, 80),
                new Coordinate(73, 27), new Coordinate(87, 33));
    }

    /**
     * The hard case: the thumbs cross, so the two shapes share pixels where
     * they touch. That shared patch is a shortcut between them, and a tip
     * finder that follows it reports P2's tip for P1.
     */
    static Scene crossed() {
        int[][] cells = canvas();
        arms(cells, 84, 76);
        stroke(cells, 74, 58, 96, 26, 5);  // P1 thumb leaning right
        stroke(cells, 86, 58, 64, 26, 5);  // P2 thumb leaning left
        return new Scene(cells, new Coordinate(10, 80), new Coordinate(150, 80),
                new Coordinate(96, 26), new Coordinate(64, 26));
    }

    /**
     * The worst case short of total occlusion: P2's thumb lies across P1's,
     * pinning it. P1's thumb is still drawn, but it is nearly horizontal and
     * low, and its far end is the only part of it that is unambiguously its own.
     */
    static Scene pinned() {
        int[][] cells = canvas();
        arms(cells, 84, 76);
        stroke(cells, 70, 56, 104, 50, 5);  // P1 thumb pushed flat, tip to the right
        stroke(cells, 88, 58, 80, 24, 5);   // P2 thumb upright over the top
        return new Scene(cells, new Coordinate(10, 80), new Coordinate(150, 80),
                new Coordinate(104, 50), new Coordinate(80, 24));
    }

    /**
     * One frame of a crossing: both thumbs at the given angles, measured in
     * degrees from the +x axis with up positive. Sweeping a1 down while a2
     * sweeps up walks the thumbs through each other, which is the sequence the
     * tracker's labelling has to survive.
     */
    static Scene crossing(double a1Degrees, double a2Degrees) {
        int[][] cells = canvas();
        arms(cells, 84, 76);
        int p1BaseX = 74;
        int p2BaseX = 86;
        int length = 38;
        Coordinate tip1 = endOf(p1BaseX, a1Degrees, length);
        Coordinate tip2 = endOf(p2BaseX, a2Degrees, length);
        stroke(cells, p1BaseX, 58, tip1.x(), tip1.y(), 5);
        stroke(cells, p2BaseX, 58, tip2.x(), tip2.y(), 5);
        return new Scene(cells, new Coordinate(10, 80), new Coordinate(150, 80), tip1, tip2);
    }

    private static Coordinate endOf(int baseX, double degrees, int length) {
        return new Coordinate(
                (int) Math.round(baseX + length * Math.cos(Math.toRadians(degrees))),
                (int) Math.round(58 - length * Math.sin(Math.toRadians(degrees))));
    }

    /**
     * A scene painted as a frame: foreground in {@link #SKIN}, background in
     * black, so a DistanceImageBinarizer aimed at SKIN reproduces the mask
     * exactly. Lets the pipeline be tested without a video file.
     */
    static java.awt.image.BufferedImage asFrame(int[][] cells) {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                cells[0].length, cells.length, java.awt.image.BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < cells.length; y++) {
            for (int x = 0; x < cells[0].length; x++) {
                image.setRGB(x, y, cells[y][x] == 1 ? SKIN : 0x000000);
            }
        }
        return image;
    }

    /** The colour {@link #asFrame} paints foreground with. */
    static final int SKIN = 0xC08050;

    /** A binarizer that recovers a mask painted by {@link #asFrame}. */
    static ImageBinarizer binarizer() {
        return new DistanceImageBinarizer(new EuclideanColorDistance(), SKIN, 60);
    }

    /** A single rectangle of foreground, for the geometry-only tests. */
    static BinaryMask solidRect(int width, int height) {
        int[][] cells = new int[height][width];
        for (int[] row : cells) {
            java.util.Arrays.fill(row, 1);
        }
        return BinaryMask.of(cells);
    }
}
