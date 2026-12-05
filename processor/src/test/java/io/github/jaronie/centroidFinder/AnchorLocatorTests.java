package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

public class AnchorLocatorTests {

    private final AnchorLocator locator = new AnchorLocator();

    @Test
    public void findsOneBorderRegionPerArm() {
        List<List<Coordinate>> regions = locator.borderRegions(MaskFixtures.merged().mask());

        assertEquals(2, regions.size());
        for (List<Coordinate> region : regions) {
            for (Coordinate pixel : region) {
                assertTrue(pixel.x() == 0 || pixel.x() == MaskFixtures.WIDTH - 1,
                        "arms should touch the left or right edge, found " + pixel);
            }
        }
    }

    @Test
    public void keepsAnArmThatCrossesACornerAsOneRegion() {
        // An arm entering at the bottom-left covers pixels on two edges. They
        // are one arm, and splitting them would invent a third anchor.
        int[][] cells = new int[20][20];
        MaskFixtures.rect(cells, 0, 14, 6, 19);
        MaskFixtures.rect(cells, 14, 2, 19, 8);

        List<List<Coordinate>> regions = locator.borderRegions(BinaryMask.of(cells));

        assertEquals(2, regions.size());
    }

    @Test
    public void ignoresSpecksOnTheBorder() {
        int[][] cells = new int[20][20];
        MaskFixtures.rect(cells, 0, 8, 5, 12);    // an arm
        MaskFixtures.rect(cells, 14, 2, 19, 8);   // another arm
        cells[0][9] = 1;                          // a one-pixel speck on the top edge

        assertEquals(2, locator.borderRegions(BinaryMask.of(cells)).size());
        assertEquals(3, new AnchorLocator(1, 0).borderRegions(BinaryMask.of(cells)).size(),
                "with no minimum, the speck counts");
    }

    @Test
    public void attributesEachArmToTheSeedClickedOnIt() {
        MaskFixtures.Scene scene = MaskFixtures.merged();

        AnchorLocator.Anchors anchors = locator.locate(scene.mask(), scene.p1Seed(), scene.p2Seed());

        assertTrue(anchors.p1().pixels().stream().allMatch(p -> p.x() == 0),
                "P1 was seeded on the left arm");
        assertTrue(anchors.p2().pixels().stream().allMatch(p -> p.x() == MaskFixtures.WIDTH - 1),
                "P2 was seeded on the right arm");
    }

    @Test
    public void swappingTheSeedsSwapsThePlayers() {
        MaskFixtures.Scene scene = MaskFixtures.merged();

        AnchorLocator.Anchors normal = locator.locate(scene.mask(), scene.p1Seed(), scene.p2Seed());
        AnchorLocator.Anchors swapped = locator.locate(scene.mask(), scene.p2Seed(), scene.p1Seed());

        assertEquals(normal.p1().pixels(), swapped.p2().pixels());
        assertEquals(normal.p2().pixels(), swapped.p1().pixels());
    }

    @Test
    public void neverGivesBothPlayersTheSameArm() {
        // Both clicks land on the same side. One of them is wrong, but the
        // answer still has to be two distinct arms rather than one arm twice.
        MaskFixtures.Scene scene = MaskFixtures.merged();

        AnchorLocator.Anchors anchors = locator.locate(scene.mask(),
                new Coordinate(8, 80), new Coordinate(20, 80));

        assertNotEquals(anchors.p1().pixels(), anchors.p2().pixels());
    }

    @Test
    public void snapsASeedThatLandsJustOffTheArm() {
        MaskFixtures.Scene scene = MaskFixtures.merged();
        Coordinate justAbove = new Coordinate(10, MaskFixtures.ARM_TOP - 4);

        AnchorLocator.Anchors anchors = locator.locate(scene.mask(), justAbove, scene.p2Seed());

        assertTrue(anchors.p1().pixels().stream().allMatch(p -> p.x() == 0));
    }

    @Test
    public void rejectsASeedNowhereNearTheMask() {
        MaskFixtures.Scene scene = MaskFixtures.merged();

        assertThrows(IllegalArgumentException.class,
                () -> locator.locate(scene.mask(), new Coordinate(5, 5), scene.p2Seed()));
    }

    @Test
    public void rejectsAMaskWithoutTwoArms() {
        int[][] cells = new int[20][20];
        MaskFixtures.rect(cells, 0, 8, 5, 12);
        MaskFixtures.Scene scene = MaskFixtures.merged();

        assertThrows(IllegalStateException.class,
                () -> locator.locate(BinaryMask.of(cells), new Coordinate(1, 10), new Coordinate(2, 10)));
        assertThrows(NullPointerException.class,
                () -> locator.locate(scene.mask(), null, scene.p2Seed()));
    }

    @Test
    public void anchorsAreUnchangedByTheThumbsMoving() {
        // The hands move between frames; the arms' entry points do not. If this
        // ever stops holding, the crop is wrong or an arm has left the frame.
        AnchorLocator.Anchors upright = locator.locate(MaskFixtures.merged().mask(),
                MaskFixtures.merged().p1Seed(), MaskFixtures.merged().p2Seed());
        AnchorLocator.Anchors crossed = locator.locate(MaskFixtures.crossed().mask(),
                MaskFixtures.crossed().p1Seed(), MaskFixtures.crossed().p2Seed());

        assertEquals(upright.p1().pixels(), crossed.p1().pixels());
        assertEquals(upright.p2().pixels(), crossed.p2().pixels());
    }

    @Test
    public void anchorCentroidSitsOnTheArm() {
        MaskFixtures.Scene scene = MaskFixtures.merged();

        Anchor p1 = locator.locate(scene.mask(), scene.p1Seed(), scene.p2Seed()).p1();
        Coordinate centroid = p1.centroid();

        assertEquals(0, centroid.x());
        assertTrue(centroid.y() >= MaskFixtures.ARM_TOP && centroid.y() <= MaskFixtures.ARM_BOTTOM,
                "centroid y was " + centroid.y());
    }

    @Test
    public void rejectsNonsenseConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new AnchorLocator(0, 5));
        assertThrows(IllegalArgumentException.class, () -> new AnchorLocator(3, -1));
    }
}
