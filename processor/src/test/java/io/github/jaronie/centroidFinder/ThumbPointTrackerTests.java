package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.Random;

import org.junit.jupiter.api.Test;

/**
 * Synthetic scenes with two distinguishable "thumbs" over a textured
 * background. Texture matters: normalised correlation has nothing to lock onto
 * in a flat region, so a plain-coloured test would pass for the wrong reason.
 */
public class ThumbPointTrackerTests {

    private static final int WIDTH = 320;
    private static final int HEIGHT = 240;
    private static final double FRAME = 1.0 / 30;

    /** Background noise, fixed seed so a failure is reproducible. */
    private static void paintBackground(BufferedImage image) {
        Random random = new Random(334);
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) {
                int v = 150 + random.nextInt(40);
                image.setRGB(x, y, (v << 16) | (v << 8) | v);
            }
        }
    }

    /** A thumb: a blob with internal structure so it is matchable. */
    private static void paintThumb(Graphics2D g, int x, int y, Color body, Color mark) {
        g.setColor(body);
        g.fillRoundRect(x - 12, y - 6, 24, 46, 14, 14);
        g.setColor(mark);
        g.fillOval(x - 5, y + 2, 10, 10);
        g.fillRect(x - 8, y + 18, 16, 4);
    }

    private static BufferedImage scene(int x1, int y1, int x2, int y2, boolean secondVisible) {
        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        paintBackground(image);
        Graphics2D g = image.createGraphics();
        if (secondVisible) {
            paintThumb(g, x2, y2, new Color(170, 110, 95), new Color(90, 50, 45));
        }
        paintThumb(g, x1, y1, new Color(205, 150, 130), new Color(120, 70, 60));
        g.dispose();
        return image;
    }

    private static ThumbPointTracker started(BufferedImage first, int x1, int y1, int x2, int y2) {
        ThumbPointTracker tracker = new ThumbPointTracker(ThumbPointTracker.Config.defaults());
        tracker.start(first, new Coordinate(x1, y1), new Coordinate(x2, y2), 0.0);
        return tracker;
    }

    private static double distance(Coordinate a, int x, int y) {
        return Math.hypot(a.x() - x, a.y() - y);
    }

    // ------------------------------------------------------------- tracking

    @Test
    public void followsBothThumbsAsTheyMove() {
        int x1 = 100, y1 = 120, x2 = 220, y2 = 120;
        ThumbPointTracker tracker = started(scene(x1, y1, x2, y2, true), x1, y1, x2, y2);

        FrameTips tips = null;
        for (int step = 1; step <= 10; step++) {
            int a = x1 + step * 3;              // P1 drifts right and up
            int b = y1 - step * 2;
            int c = x2 - step * 2;              // P2 drifts left and down
            int d = y2 + step;
            tips = tracker.update(scene(a, b, c, d, true), step * FRAME);

            assertTrue(tips.p1().isMissing() == false, "P1 lost at step " + step);
            assertTrue(distance(tips.p1().point(), a, b) <= 6,
                    "P1 drifted to " + tips.p1().point() + " expected near " + a + "," + b);
            assertTrue(distance(tips.p2().point(), c, d) <= 6,
                    "P2 drifted to " + tips.p2().point() + " expected near " + c + "," + d);
        }
        assertFalse(tips.p1().isMissing());
    }

    @Test
    public void keepsTheTwoPointsOnTheirOwnThumbs() {
        // They approach each other without touching; neither tracker may jump
        // to the other's thumb.
        int x1 = 90, x2 = 230;
        ThumbPointTracker tracker = started(scene(x1, 120, x2, 120, true), x1, 120, x2, 120);

        FrameTips tips = null;
        for (int step = 1; step <= 12; step++) {
            tips = tracker.update(scene(x1 + step * 4, 120, x2 - step * 4, 120, true), step * FRAME);
        }

        assertTrue(tips.p1().point().x() < tips.p2().point().x(),
                "P1 started on the left and must stay there: " + tips.p1().point()
                        + " vs " + tips.p2().point());
    }

    // ------------------------------------------------------------ occlusion

    @Test
    public void reportsAThumbMissingOnceItIsCovered() {
        // The whole point of the design: losing the point IS the occlusion
        // signal, rather than something inferred from geometry afterwards.
        int x1 = 150, x2 = 170;
        ThumbPointTracker tracker = started(scene(x1, 120, x2, 130, true), x1, 120, x2, 130);
        tracker.update(scene(x1, 120, x2, 130, true), FRAME);

        FrameTips covered = tracker.update(scene(x1, 120, x2, 130, false), 2 * FRAME);

        assertTrue(covered.p2().isMissing(),
                "P2 was painted out; it should be reported missing, confidence was "
                        + tracker.confidence(Anchor.P2));
        assertFalse(covered.p1().isMissing(), "P1 is still plainly there");
    }

    @Test
    public void findsAThumbAgainWhenItComesBack() {
        int x1 = 120, x2 = 200;
        ThumbPointTracker tracker = started(scene(x1, 120, x2, 120, true), x1, 120, x2, 120);
        tracker.update(scene(x1, 120, x2, 120, false), FRAME);
        assertTrue(tracker.visible(Anchor.P2) == false, "setup: P2 should be lost");

        FrameTips back = tracker.update(scene(x1, 120, x2, 120, true), 2 * FRAME);

        assertFalse(back.p2().isMissing(), "P2 reappeared in the same place");
        assertTrue(distance(back.p2().point(), x2, 120) <= 6);
    }

    @Test
    public void doesNotLetBothPointsSitOnOneThumb() {
        // Two trackers converging on one feature is the classic failure, and
        // it is indistinguishable from one thumb covering the other. Either
        // way only one of them can be reported.
        int x = 150;
        ThumbPointTracker tracker = started(scene(x, 120, x + 40, 120, true), x, 120, x + 40, 120);
        tracker.update(scene(x, 120, x + 40, 120, true), FRAME);

        // P2's thumb vanishes while P1's sits where it can be mistaken for it.
        FrameTips tips = tracker.update(scene(x, 120, x + 40, 120, false), 2 * FRAME);

        boolean oneReported = tips.p1().isMissing() != tips.p2().isMissing();
        assertTrue(oneReported || tips.p2().isMissing(),
                "both points cannot be on the same thumb: "
                        + tips.p1().point() + " and " + tips.p2().point());
    }

    // -------------------------------------------------------------- guards

    @Test
    public void refusesToTrackBeforeItHasBeenStarted() {
        ThumbPointTracker tracker = new ThumbPointTracker(ThumbPointTracker.Config.defaults());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> tracker.update(scene(10, 10, 20, 20, true), 0.0));
    }

    @Test
    public void rejectsNonsenseConfiguration() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new ThumbPointTracker.Config(0, 10, 0.5, 0.1, 4));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new ThumbPointTracker.Config(5, 10, 2.0, 0.1, 4));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new ThumbPointTracker.Config(5, 10, 0.5, 1.5, 4));
    }

    @Test
    public void aFlatRegionIsNotTreatedAsAPerfectMatch() {
        // Nothing can be said about a patch with no pattern in it. Scoring it
        // as a match would let a point stick to blank wall for ever.
        BufferedImage flat = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = flat.createGraphics();
        g.setColor(new Color(160, 160, 160));
        g.fillRect(0, 0, WIDTH, HEIGHT);
        g.dispose();

        int x1 = 100, x2 = 200;
        ThumbPointTracker tracker = started(scene(x1, 120, x2, 120, true), x1, 120, x2, 120);
        FrameTips tips = tracker.update(flat, FRAME);

        assertTrue(tips.p1().isMissing() && tips.p2().isMissing(),
                "a blank frame contains no thumbs");
    }
}
