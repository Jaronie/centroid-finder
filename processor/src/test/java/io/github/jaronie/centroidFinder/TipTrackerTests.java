package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class TipTrackerTests {

    private static final double FRAME = 1.0 / 30;

    private static ThumbTipFinder.Tips tips(Coordinate p1, Coordinate p2) {
        return new ThumbTipFinder.Tips(
                new ThumbTip(Anchor.P1, p1, p1, 10, 100),
                new ThumbTip(Anchor.P2, p2, p2, 10, 100));
    }

    private static double distance(Coordinate a, Coordinate b) {
        return Math.hypot(a.x() - b.x(), a.y() - b.y());
    }

    // ------------------------------------------------------------ bookkeeping

    @Test
    public void marksSeparateHandsSplitAndOneBlobMerged() {
        TipTracker tracker = new TipTracker();

        FrameTips split = tracker.update(0.0, tips(new Coordinate(50, 50), new Coordinate(90, 50)), true);
        FrameTips merged = tracker.update(FRAME, tips(new Coordinate(51, 50), new Coordinate(89, 50)), false);

        assertEquals(TipSource.SPLIT, split.p1().source());
        assertEquals(TipSource.SPLIT, split.p2().source());
        assertEquals(TipSource.MERGED, merged.p1().source());
        assertEquals(TipSource.MERGED, merged.p2().source());
    }

    @Test
    public void reportsMissingWhenNothingHasEverBeenSeen() {
        FrameTips frame = new TipTracker().update(0.0, null, false);

        assertTrue(frame.p1().isMissing());
        assertTrue(frame.p2().isMissing());
        assertEquals(TipResult.NONE, frame.p1().point());
    }

    @Test
    public void coastsOnPredictionWhenAFrameYieldsNothing() {
        TipTracker tracker = new TipTracker();
        tracker.update(0.0, tips(new Coordinate(50, 50), new Coordinate(90, 50)), true);
        tracker.update(FRAME, tips(new Coordinate(53, 50), new Coordinate(87, 50)), true);

        FrameTips coasted = tracker.update(2 * FRAME, null, true);

        assertEquals(TipSource.PREDICTED, coasted.p1().source());
        assertTrue(coasted.p1().point().x() > 53,
                "should have carried on in the direction of travel, was " + coasted.p1().point());
    }

    @Test
    public void givesUpOnPredictionOnceItIsStale() {
        // The coast must not renew itself: every frame of coasting measures
        // staleness from the last real measurement, not the last reported point.
        TipTracker tracker = new TipTracker(new TipTracker.Config(900, 0.10, 0.6));
        tracker.update(0.0, tips(new Coordinate(50, 50), new Coordinate(90, 50)), true);
        tracker.update(FRAME, tips(new Coordinate(53, 50), new Coordinate(87, 50)), true);

        TipSource last = null;
        for (int i = 2; i <= 10; i++) {
            last = tracker.update(i * FRAME, null, true).p1().source();
        }

        assertEquals(TipSource.MISSING, last, "after 0.10s of nothing the track should be given up");
    }

    @Test
    public void rejectsAJumpNoThumbCouldMake() {
        TipTracker tracker = new TipTracker(new TipTracker.Config(300, 0.30, 0.6));
        tracker.update(0.0, tips(new Coordinate(50, 50), new Coordinate(90, 50)), true);

        // 300 px/s over a 1/30s frame allows 10px; this is 200.
        FrameTips frame = tracker.update(FRAME, tips(new Coordinate(250, 50), new Coordinate(90, 50)), true);

        assertEquals(TipSource.PREDICTED, frame.p1().source());
        assertTrue(frame.p1().point().x() < 100, "the absurd measurement must not be adopted");
        assertEquals(TipSource.SPLIT, frame.p2().source(), "the other thumb is unaffected");
    }

    @Test
    public void acceptsAFastButPossibleMove() {
        TipTracker tracker = new TipTracker(new TipTracker.Config(900, 0.30, 0.6));
        tracker.update(0.0, tips(new Coordinate(50, 50), new Coordinate(90, 50)), true);

        FrameTips frame = tracker.update(FRAME, tips(new Coordinate(70, 50), new Coordinate(90, 50)), true);

        assertEquals(TipSource.SPLIT, frame.p1().source());
        assertEquals(new Coordinate(70, 50), frame.p1().point());
    }

    // -------------------------------------------------------------- labelling

    @Test
    public void keepsTheFindersLabelsOnTheFirstFrame() {
        FrameTips frame = new TipTracker()
                .update(0.0, tips(new Coordinate(50, 50), new Coordinate(90, 50)), true);

        assertEquals(new Coordinate(50, 50), frame.p1().point());
        assertEquals(new Coordinate(90, 50), frame.p2().point());
    }

    @Test
    public void reassignsTipsThatTheFinderHandedOverSwapped() {
        // The crossing case in miniature: the finder's labels flip between
        // frames while the thumbs themselves carry straight on.
        TipTracker tracker = new TipTracker();
        tracker.update(0.0, tips(new Coordinate(50, 50), new Coordinate(90, 50)), true);
        tracker.update(FRAME, tips(new Coordinate(56, 50), new Coordinate(84, 50)), true);

        // Same two thumbs, continuing to converge -- but the finder has now
        // labelled them the other way round.
        FrameTips frame = tracker.update(2 * FRAME,
                tips(new Coordinate(78, 50), new Coordinate(62, 50)), true);

        assertEquals(new Coordinate(62, 50), frame.p1().point(),
                "P1 was moving right from 56; 62 is its thumb, whatever the finder called it");
        assertEquals(new Coordinate(78, 50), frame.p2().point());
    }

    @Test
    public void holdsIdentityAllTheWayThroughARealCrossing() {
        // The end-to-end version, on drawn masks: the thumbs rotate through
        // each other while the geodesic finder swaps its labels halfway.
        AnchorLocator locator = new AnchorLocator();
        ThumbTipFinder finder = new ThumbTipFinder(6);
        TipTracker tracker = new TipTracker();

        int frames = 0;
        int correct = 0;
        for (int step = 0; step <= 16; step++) {
            double a1 = 130 - step * 5.0;
            double a2 = 50 + step * 5.0;
            MaskFixtures.Scene scene = MaskFixtures.crossing(a1, a2);
            BinaryMask mask = scene.mask();
            AnchorLocator.Anchors anchors = locator.locate(mask, scene.p1Seed(), scene.p2Seed());
            FrameTips tracked = tracker.update(step * FRAME, finder.find(mask, anchors), false);

            frames++;
            if (distance(scene.p1ThumbTip(), tracked.p1().point()) <= 12
                    && distance(scene.p2ThumbTip(), tracked.p2().point()) <= 12) {
                correct++;
            }
        }

        assertEquals(frames, correct, "identity should survive every frame of the crossing");
    }

    @Test
    public void doesNotSwapWhenTheThumbsApproachAndRetreatWithoutCrossing() {
        AnchorLocator locator = new AnchorLocator();
        ThumbTipFinder finder = new ThumbTipFinder(6);
        TipTracker tracker = new TipTracker();

        Coordinate p1 = null;
        int step = 0;
        for (double a1 : new double[] {130, 125, 120, 115, 110, 105, 100, 95,
                                       95, 100, 105, 110, 115, 120, 125, 130}) {
            MaskFixtures.Scene scene = MaskFixtures.crossing(a1, 180 - a1);
            BinaryMask mask = scene.mask();
            AnchorLocator.Anchors anchors = locator.locate(mask, scene.p1Seed(), scene.p2Seed());
            FrameTips tracked = tracker.update(step++ * FRAME, finder.find(mask, anchors), false);
            p1 = tracked.p1().point();
        }

        // P1 started on the left and never crossed, so it must end on the left.
        assertTrue(p1.x() < 74, "P1 should have come back to its own side, ended at " + p1);
    }

    @Test
    public void aDwellLeavesTheMomentumThatResolvesTheSeparation() {
        TipTracker tracker = new TipTracker();
        tracker.update(0.0, tips(new Coordinate(50, 50), new Coordinate(90, 50)), true);
        tracker.update(FRAME, tips(new Coordinate(60, 50), new Coordinate(80, 50)), true);

        // Pressed together and barely moving for several frames.
        for (int i = 2; i <= 8; i++) {
            tracker.update(i * FRAME, tips(new Coordinate(69, 50), new Coordinate(71, 50)), false);
        }

        assertTrue(tracker.p1().momentumSpeed() > 0,
                "the direction of travel into the dwell must survive it");

        // They come apart, P1 continuing rightwards as it was going.
        FrameTips out = tracker.update(9 * FRAME,
                tips(new Coordinate(85, 50), new Coordinate(55, 50)), true);

        assertEquals(new Coordinate(85, 50), out.p1().point(),
                "P1 was travelling right, so the right-hand tip is P1's");
    }

    @Test
    public void tracksStayDistinctAcrossAWholeSequence() {
        TipTracker tracker = new TipTracker();
        for (int i = 0; i <= 18; i++) {   // stop before the two inputs coincide
            FrameTips frame = tracker.update(i * FRAME,
                    tips(new Coordinate(50 + i, 50), new Coordinate(90 - i, 50)), i < 10);
            assertNotEquals(frame.p1().point(), frame.p2().point(),
                    "the two tracks collapsed onto one point at frame " + i);
        }
    }

    @Test
    public void rejectsNonsenseConfiguration() {
        assertEquals(900, TipTracker.Config.defaults().maxSpeed());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new TipTracker.Config(0, 0.3, 0.5));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new TipTracker.Config(900, -1, 0.5));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new TipTracker.Config(900, 0.3, 1.5));
    }
}
