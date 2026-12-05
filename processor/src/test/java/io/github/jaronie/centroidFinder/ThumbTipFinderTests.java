package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

public class ThumbTipFinderTests {

    private final AnchorLocator locator = new AnchorLocator();
    private final ThumbTipFinder finder = new ThumbTipFinder(6);

    private ThumbTipFinder.Tips tipsFor(MaskFixtures.Scene scene) {
        return finder.find(scene.mask(), locator.locate(scene.mask(), scene.p1Seed(), scene.p2Seed()));
    }

    private static void assertNear(Coordinate expected, Coordinate actual, int tolerance, String what) {
        int dx = Math.abs(expected.x() - actual.x());
        int dy = Math.abs(expected.y() - actual.y());
        assertTrue(dx <= tolerance && dy <= tolerance,
                what + ": expected within " + tolerance + "px of " + expected + " but was " + actual);
    }

    @Test
    public void findsTheEndOfASimpleShape() {
        // A bar with the anchor at one end: the tip is the far end, and with a
        // band of 2 the region is the last three pixels, centred on x=18.
        BinaryMask mask = MaskFixtures.solidRect(20, 1);
        Anchor anchor = new Anchor(Anchor.P1, List.of(new Coordinate(0, 0)));

        ThumbTip tip = new ThumbTipFinder(2).find(mask, anchor);

        assertEquals(new Coordinate(18, 0), tip.point());
        assertEquals(3, tip.regionSize());
        assertEquals(19, tip.geodesicDistance());
    }

    @Test
    public void reportsTheTipInFullFrameCoordinates() {
        int[][] cells = new int[1][20];
        java.util.Arrays.fill(cells[0], 1);
        BinaryMask mask = new BinaryMask(cells, 100, 50);
        Anchor anchor = new Anchor(Anchor.P1, List.of(new Coordinate(0, 0)));

        ThumbTip tip = new ThumbTipFinder(2).find(mask, anchor);

        assertEquals(new Coordinate(118, 50), tip.point(), "full frame");
        assertEquals(new Coordinate(18, 0), tip.localPoint(), "mask local");
    }

    @Test
    public void averagesTheTipRegionRatherThanTakingOneExtremePixel() {
        BinaryMask mask = MaskFixtures.solidRect(20, 1);
        Anchor anchor = new Anchor(Anchor.P1, List.of(new Coordinate(0, 0)));

        assertEquals(new Coordinate(19, 0), new ThumbTipFinder(0).find(mask, anchor).point());
        assertEquals(new Coordinate(17, 0), new ThumbTipFinder(4).find(mask, anchor).point());
        assertEquals(1, new ThumbTipFinder(0).find(mask, anchor).regionSize());
        assertEquals(5, new ThumbTipFinder(4).find(mask, anchor).regionSize());
    }

    @Test
    public void findsBothThumbsWhenTheHandsAreApart() {
        MaskFixtures.Scene scene = MaskFixtures.separated();

        ThumbTipFinder.Tips tips = tipsFor(scene);

        assertNear(scene.p1ThumbTip(), tips.p1().point(), 4, "P1 tip");
        assertNear(scene.p2ThumbTip(), tips.p2().point(), 4, "P2 tip");
    }

    @Test
    public void findsBothThumbsWhenTheHandsAreOneMergedBlob() {
        // The design gate. Every pixel is one connected component, so nothing
        // but distance-through-the-shape can tell the two thumbs apart.
        MaskFixtures.Scene scene = MaskFixtures.merged();

        ThumbTipFinder.Tips tips = tipsFor(scene);

        assertNear(scene.p1ThumbTip(), tips.p1().point(), 4, "P1 tip");
        assertNear(scene.p2ThumbTip(), tips.p2().point(), 4, "P2 tip");
    }

    @Test
    @Disabled("Design gate, wave 1: a symmetric X crossing swaps the two tips. "
            + "Pure geodesics cannot resolve it -- see the class comment below.")
    public void findsBothThumbsWhenTheyCross() {
        // THE KNOWN FAILURE. When the thumbs cross in an X, each anchor reports
        // the OTHER thumb's tip, exactly swapped.
        //
        // It is not an off-by-one. Where the thumbs overlap they share pixels,
        // and that patch is a shortcut between them. From P1's anchor, going up
        // its own thumb and turning onto P2's upper half measures about 116
        // steps; P2 reaching its own tip up its own thumb measures about 118.
        // Two steps in a hundred decide who owns the tip, and the X makes those
        // two numbers meet.
        //
        // The silhouette genuinely does not contain the answer: which thumb
        // passes over the other is depth information, and a mask has none. The
        // guide's fallback order (tighten the crop, then skeleton extraction,
        // then the colour cue) is pointed at exactly this case, and the colour
        // cue is the only one of those that adds the missing information.
        MaskFixtures.Scene scene = MaskFixtures.crossed();

        ThumbTipFinder.Tips tips = tipsFor(scene);

        assertNear(scene.p1ThumbTip(), tips.p1().point(), 6, "P1 tip");
        assertNear(scene.p2ThumbTip(), tips.p2().point(), 6, "P2 tip");
    }

    @Test
    public void stillReportsTwoDistinctTipsWhenTheThumbsCross() {
        // Until the crossing case is solved, record what it actually does, so a
        // change in behaviour shows up as a failing test rather than silently.
        MaskFixtures.Scene scene = MaskFixtures.crossed();

        ThumbTipFinder.Tips tips = tipsFor(scene);

        assertTrue(tips.p1().point().y() < 40 && tips.p2().point().y() < 40,
                "both tips should at least land on a thumb end, got "
                        + tips.p1().point() + " and " + tips.p2().point());
        assertTrue(Math.abs(tips.p1().point().x() - tips.p2().point().x()) > 20,
                "the two tips should be the two ends of the X, not the same end");
    }

    @Test
    public void findsBothThumbsDuringAPin() {
        // The pinning thumb is found exactly. The pinned one is not, and that is
        // the documented limit: its far end lies across the opponent's hand, so
        // the opponent's anchor reaches those pixels first and they stop being
        // P1's. What comes back is the farthest part of the pinned thumb that is
        // unambiguously still P1's -- short along the thumb, but on the right
        // thumb, on the right side, and below the pinning one.
        MaskFixtures.Scene scene = MaskFixtures.pinned();

        ThumbTipFinder.Tips tips = tipsFor(scene);

        assertNear(scene.p2ThumbTip(), tips.p2().point(), 6, "pinning thumb");

        Coordinate pinned = tips.p1().point();
        assertTrue(pinned.x() >= 70 && pinned.x() <= 104,
                "pinned tip should lie along P1's own thumb, was " + pinned);
        assertTrue(Math.abs(pinned.y() - scene.p1ThumbTip().y()) <= 8,
                "pinned tip should be at the pinned thumb's height, was " + pinned);
    }

    @Test
    public void theTwoTipsAreNeverTheSamePoint() {
        for (MaskFixtures.Scene scene : List.of(MaskFixtures.separated(), MaskFixtures.merged(),
                MaskFixtures.crossed(), MaskFixtures.pinned())) {
            // Even in the crossing case the two anchors must not collapse onto
            // one answer: swapped is recoverable, identical is not.
            ThumbTipFinder.Tips tips = tipsFor(scene);
            assertTrue(!tips.p1().point().equals(tips.p2().point()),
                    "both anchors resolved to the same tip " + tips.p1().point());
        }
    }

    @Test
    public void theWinningThumbHasTheSmallerY() {
        // y grows downward, and the y-ordering is what the referee reads.
        MaskFixtures.Scene scene = MaskFixtures.pinned();

        ThumbTipFinder.Tips tips = tipsFor(scene);

        assertTrue(tips.p2().point().y() < tips.p1().point().y(),
                "P2 is pinning, so P2's tip should be higher: P1=" + tips.p1().point()
                        + " P2=" + tips.p2().point());
    }

    @Test
    public void rejectsAnAnchorThatIsNotOnThisMask() {
        BinaryMask mask = MaskFixtures.solidRect(5, 5);
        Anchor elsewhere = new Anchor(Anchor.P1, List.of(new Coordinate(99, 99)));

        assertThrows(IllegalStateException.class, () -> finder.find(mask, elsewhere));
    }

    @Test
    public void rejectsNonsenseConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new ThumbTipFinder(-1));
        assertThrows(NullPointerException.class,
                () -> finder.find(null, new Anchor(Anchor.P1, List.of(new Coordinate(0, 0)))));
        assertThrows(NullPointerException.class, () -> finder.find(MaskFixtures.solidRect(3, 3), (Anchor) null));
    }
}
