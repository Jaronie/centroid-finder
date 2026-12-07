package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The case these are really about is a thumb being pinned, because that is
 * where "find the highest point" goes wrong: a pinned thumb points DOWN. The
 * tip is defined as the point farthest from the middle of the hands, so the
 * direction it happens to be pointing does not matter.
 */
public class ThumbTipFollowerTests {

    private static final int WIDTH = 200;
    private static final int HEIGHT = 160;
    private static final double FRAME = 1.0 / 30;

    /** A fist with a thumb sticking out of it at the given offset. */
    private static BinaryMask scene(int fistX, int fistY, int[] thumb1, int[] thumb2) {
        int[][] cells = new int[HEIGHT][WIDTH];
        fill(cells, fistX - 30, fistY - 16, 60, 32);          // the clasped hands
        if (thumb1 != null) stroke(cells, fistX, fistY, thumb1[0], thumb1[1]);
        if (thumb2 != null) stroke(cells, fistX, fistY, thumb2[0], thumb2[1]);
        return new BinaryMask(cells, 0, 0);
    }

    private static void fill(int[][] cells, int x, int y, int w, int h) {
        for (int j = Math.max(0, y); j < Math.min(HEIGHT, y + h); j++) {
            for (int i = Math.max(0, x); i < Math.min(WIDTH, x + w); i++) {
                cells[j][i] = 1;
            }
        }
    }

    /** A thumb drawn as a thick line from the fist out to (dx, dy). */
    private static void stroke(int[][] cells, int fromX, int fromY, int dx, int dy) {
        int steps = Math.max(Math.abs(dx), Math.abs(dy));
        for (int s = 0; s <= steps; s++) {
            int x = fromX + dx * s / steps;
            int y = fromY + dy * s / steps;
            fill(cells, x - 4, y - 4, 9, 9);
        }
    }

    private static int[] tipOf(int fistX, int fistY, int[] thumb) {
        return new int[] {fistX + thumb[0], fistY + thumb[1]};
    }

    // ----------------------------------------------------------- the point

    @Test
    public void followsAThumbThatIsPointingUp() {
        int fx = 100, fy = 90;
        int[] up = {-20, -40}, other = {24, -34};
        ThumbTipFollower follower = new ThumbTipFollower(ThumbTipFollower.Config.defaults());
        int[] start = tipOf(fx, fy, up);
        follower.start(new Coordinate(start[0], start[1]),
                new Coordinate(fx + other[0], fy + other[1]), 0.0);

        FrameTips tips = follower.update(scene(fx, fy, up, other), FRAME);

        assertFalse(tips.p1().isMissing());
        assertTrue(Math.hypot(tips.p1().point().x() - start[0],
                        tips.p1().point().y() - start[1]) <= 8,
                "expected near " + start[0] + "," + start[1] + " got " + tips.p1().point());
    }

    @Test
    public void keepsFollowingTheThumbAsItIsPressedDown() {
        // The case that breaks "highest point". The thumb swings from pointing
        // up to pointing down while staying visible, and the tip has to go
        // with it.
        int fx = 100, fy = 90;
        int[] other = {26, -30};
        ThumbTipFollower follower = new ThumbTipFollower(ThumbTipFollower.Config.defaults());
        int[] start = tipOf(fx, fy, new int[] {-20, -40});
        follower.start(new Coordinate(start[0], start[1]),
                new Coordinate(fx + other[0], fy + other[1]), 0.0);

        // A pin presses the thumb down until it lies along the top of the
        // other player's knuckles -- lower, but still the top of the shape.
        int[][] swing = {{-20, -40}, {-18, -34}, {-14, -28}, {-10, -24}, {-6, -21}, {-2, -19}};
        FrameTips tips = null;
        for (int step = 1; step < swing.length; step++) {
            tips = follower.update(scene(fx, fy, swing[step], other), step * FRAME);
            int[] expected = tipOf(fx, fy, swing[step]);
            assertFalse(tips.p1().isMissing(), "lost the thumb at step " + step);
            assertTrue(Math.hypot(tips.p1().point().x() - expected[0],
                            tips.p1().point().y() - expected[1]) <= 10,
                    "step " + step + ": expected near " + expected[0] + "," + expected[1]
                            + " got " + tips.p1().point());
        }
        assertTrue(tips.p1().point().y() > start[1] + 15,
                "the thumb was pressed down, so the tip should have come down with it: "
                        + tips.p1().point());
    }

    @Test
    public void doesNotSlideDownTheArm() {
        // The real-footage failure. Arms reach out to the edges of the frame,
        // farther from the middle of the hands than any thumb does, so a tip
        // defined by plain distance walked down the forearm to the frame edge
        // within a few frames. The earlier tests had no arms and missed it.
        int fx = 100, fy = 90;
        int[] up = {-20, -40}, other = {24, -34};
        ThumbTipFollower follower = new ThumbTipFollower(ThumbTipFollower.Config.defaults());
        int[] start = tipOf(fx, fy, up);
        follower.start(new Coordinate(start[0], start[1]),
                new Coordinate(fx + other[0], fy + other[1]), 0.0);

        FrameTips tips = null;
        for (int step = 1; step <= 20; step++) {
            BinaryMask mask = scene(fx, fy, up, other);
            int[][] cells = mask.cells();
            for (int y = fy - 8; y <= fy + 8; y++) {            // two arms, edge to edge
                for (int x = 0; x < WIDTH; x++) cells[y][x] = 1;
            }
            tips = follower.update(new BinaryMask(cells, 0, 0), step * FRAME);
        }

        assertFalse(tips.p1().isMissing());
        assertTrue(Math.hypot(tips.p1().point().x() - start[0],
                        tips.p1().point().y() - start[1]) <= 8,
                "should still be on the thumb tip, ended at " + tips.p1().point());
    }

    @Test
    public void reportsAThumbMissingWhenItIsCovered() {
        int fx = 100, fy = 90;
        int[] up = {-20, -40}, other = {24, -34};
        ThumbTipFollower follower = new ThumbTipFollower(ThumbTipFollower.Config.defaults());
        follower.start(new Coordinate(fx + up[0], fy + up[1]),
                new Coordinate(fx + other[0], fy + other[1]), 0.0);
        follower.update(scene(fx, fy, up, other), FRAME);

        // P1's thumb is gone from the silhouette entirely.
        FrameTips tips = follower.update(scene(fx, fy, null, other), 2 * FRAME);

        assertTrue(tips.p1().isMissing(), "nothing left to find where P1's thumb was");
        assertFalse(tips.p2().isMissing(), "P2's thumb is still plainly there");
    }

    @Test
    public void findsTheThumbAgainWhenItComesBack() {
        int fx = 100, fy = 90;
        int[] up = {-20, -40}, other = {24, -34};
        ThumbTipFollower follower = new ThumbTipFollower(ThumbTipFollower.Config.defaults());
        follower.start(new Coordinate(fx + up[0], fy + up[1]),
                new Coordinate(fx + other[0], fy + other[1]), 0.0);
        follower.update(scene(fx, fy, null, other), FRAME);
        assertFalse(follower.found(Anchor.P1), "setup: P1 should be lost");

        FrameTips back = follower.update(scene(fx, fy, up, other), 2 * FRAME);

        assertFalse(back.p1().isMissing(), "the thumb reappeared where it was");
    }

    @Test
    public void whenTheTipsMeetTheUpperOneIsTheOneStillVisible() {
        // One thumb lying on top of the other: only one of them can be the
        // tip that is still showing, and it is the upper one.
        int fx = 100, fy = 90;
        int[] a = {-4, -36}, b = {0, -34};
        ThumbTipFollower follower = new ThumbTipFollower(ThumbTipFollower.Config.defaults());
        follower.start(new Coordinate(fx + a[0], fy + a[1]),
                new Coordinate(fx + b[0], fy + b[1]), 0.0);

        FrameTips tips = follower.update(scene(fx, fy, a, b), FRAME);

        assertTrue(tips.p1().isMissing() != tips.p2().isMissing(),
                "exactly one of them should be reported");
        assertFalse(tips.p1().isMissing(),
                "P1's thumb was the higher one, so P1 is the one still visible");
    }

    @Test
    public void anEmptyMaskLosesBothThumbsRatherThanGuessing() {
        ThumbTipFollower follower = new ThumbTipFollower(ThumbTipFollower.Config.defaults());
        follower.start(new Coordinate(50, 50), new Coordinate(150, 50), 0.0);

        FrameTips tips = follower.update(new BinaryMask(new int[HEIGHT][WIDTH], 0, 0), FRAME);

        assertTrue(tips.p1().isMissing() && tips.p2().isMissing());
    }

    @Test
    public void refusesToRunBeforeItIsStarted() {
        ThumbTipFollower follower = new ThumbTipFollower(ThumbTipFollower.Config.defaults());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> follower.update(scene(100, 90, new int[] {-20, -40}, null), 0.0));
    }

    @Test
    public void rejectsNonsenseConfiguration() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new ThumbTipFollower.Config(0, 4, 0.5));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new ThumbTipFollower.Config(10, 4, 1.5));
    }

    @Test
    public void reportsTipsInFullFrameCoordinates() {
        // The mask is a crop; everything downstream works in full-frame
        // coordinates, so the offset has to be put back.
        int[][] cells = new int[HEIGHT][WIDTH];
        fill(cells, 60, 60, 60, 32);
        stroke(cells, 90, 76, -20, -40);
        BinaryMask offset = new BinaryMask(cells, 300, 200);

        ThumbTipFollower follower = new ThumbTipFollower(ThumbTipFollower.Config.defaults());
        follower.start(new Coordinate(70, 36), new Coordinate(110, 70), 0.0);
        FrameTips tips = follower.update(offset, FRAME);

        assertFalse(tips.p1().isMissing());
        assertTrue(tips.p1().point().x() >= 300 && tips.p1().point().y() >= 200,
                "expected full-frame coordinates, got " + tips.p1().point());
    }
}
