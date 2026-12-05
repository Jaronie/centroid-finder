package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

public class GeodesicFieldTests {

    @Test
    public void countsStepsAlongARow() {
        BinaryMask mask = MaskFixtures.solidRect(5, 1);

        GeodesicField field = GeodesicField.from(mask, new Coordinate(0, 0));

        assertEquals(0, field.distanceAt(0, 0));
        assertEquals(3, field.distanceAt(3, 0));
        assertEquals(4, field.maxDistance());
        assertEquals(new Coordinate(4, 0), field.farthest());
    }

    @Test
    public void countsDiagonalsAsTwoStepsBecauseConnectivityIsFourWay() {
        BinaryMask mask = MaskFixtures.solidRect(3, 3);

        GeodesicField field = GeodesicField.from(mask, new Coordinate(0, 0));

        assertEquals(2, field.distanceAt(1, 1));
        assertEquals(4, field.distanceAt(2, 2));
    }

    @Test
    public void measuresThroughTheShapeRatherThanStraightThroughBackground() {
        // A U: the two prong tips are 4 pixels apart in a straight line, but 14
        // steps apart through the shape. That difference is what the whole
        // design rests on -- it is why an anchor finds its own thumb and not
        // the one next to it.
        int[][] cells = new int[6][5];
        for (int y = 0; y < 6; y++) {
            cells[y][0] = 1;
            cells[y][4] = 1;
        }
        for (int x = 0; x < 5; x++) {
            cells[5][x] = 1;
        }
        BinaryMask mask = BinaryMask.of(cells);

        GeodesicField field = GeodesicField.from(mask, new Coordinate(0, 0));

        assertEquals(14, field.distanceAt(4, 0), "down one prong, across the base, up the other");
        assertEquals(new Coordinate(4, 0), field.farthest());
    }

    @Test
    public void takesTheNearestOfSeveralSources() {
        BinaryMask mask = MaskFixtures.solidRect(9, 1);

        GeodesicField field = GeodesicField.from(mask,
                List.of(new Coordinate(0, 0), new Coordinate(8, 0)));

        assertEquals(0, field.distanceAt(0, 0));
        assertEquals(0, field.distanceAt(8, 0));
        assertEquals(4, field.distanceAt(4, 0));
        assertEquals(4, field.maxDistance());
    }

    @Test
    public void marksBackgroundAndCutOffForegroundUnreachable() {
        int[][] cells = {
                {1, 0, 1},
                {1, 0, 1},
        };
        BinaryMask mask = BinaryMask.of(cells);

        GeodesicField field = GeodesicField.from(mask, new Coordinate(0, 0));

        assertEquals(GeodesicField.UNREACHABLE, field.distanceAt(1, 0), "background");
        assertEquals(GeodesicField.UNREACHABLE, field.distanceAt(2, 0), "separate component");
        assertEquals(GeodesicField.UNREACHABLE, field.distanceAt(99, 99), "outside the mask");
        assertFalse(field.isReachable(2, 1));
        assertTrue(field.isReachable(0, 1));
    }

    @Test
    public void ignoresSourcesOffTheForegroundButRejectsHavingNoneAtAll() {
        BinaryMask mask = MaskFixtures.solidRect(4, 1);

        GeodesicField field = GeodesicField.from(mask,
                List.of(new Coordinate(-5, 0), new Coordinate(0, 0)));
        assertEquals(0, field.distanceAt(0, 0));

        assertThrows(IllegalArgumentException.class,
                () -> GeodesicField.from(BinaryMask.of(new int[][] {{0, 0}}), new Coordinate(0, 0)));
    }

    @Test
    public void tipRegionIsTheBandBelowTheMaximum() {
        BinaryMask mask = MaskFixtures.solidRect(10, 1);

        GeodesicField field = GeodesicField.from(mask, new Coordinate(0, 0));
        List<Coordinate> region = field.tipRegion(2);

        assertEquals(3, region.size(), "distances 7, 8 and 9");
        assertTrue(region.contains(new Coordinate(9, 0)));
        assertTrue(region.contains(new Coordinate(7, 0)));
        assertFalse(region.contains(new Coordinate(6, 0)));
    }

    @Test
    public void tipRegionOfZeroIsTheSingleFarthestPixel() {
        BinaryMask mask = MaskFixtures.solidRect(6, 1);

        List<Coordinate> region = GeodesicField.from(mask, new Coordinate(0, 0)).tipRegion(0);

        assertEquals(List.of(new Coordinate(5, 0)), region);
    }

    @Test
    public void tipRegionExcludesEquallyDistantPixelsItCannotWalkTo() {
        // Two prongs the same distance from the source. A plain threshold would
        // sweep up both and report a tip in the gap between them; the region has
        // to stay on the prong the maximum is actually on.
        int[][] cells = new int[5][5];
        for (int y = 0; y < 4; y++) {
            cells[y][0] = 1;
            cells[y][4] = 1;
        }
        for (int x = 0; x < 5; x++) {
            cells[4][x] = 1;
        }
        BinaryMask mask = BinaryMask.of(cells);

        GeodesicField field = GeodesicField.from(mask, new Coordinate(2, 4));
        List<Coordinate> region = field.tipRegion(1);

        assertEquals(6, field.maxDistance());
        for (Coordinate pixel : region) {
            assertEquals(field.farthest().x(), pixel.x(),
                    "the region must stay on one prong, found " + pixel);
        }
    }

    @Test
    public void centroidUsesIntegerDivisionLikeGroup() {
        assertEquals(new Coordinate(1, 2),
                GeodesicField.centroidOf(List.of(new Coordinate(0, 0), new Coordinate(3, 5))));
        assertThrows(IllegalArgumentException.class, () -> GeodesicField.centroidOf(List.of()));
    }

    @Test
    public void rejectsNullInput() {
        BinaryMask mask = MaskFixtures.solidRect(2, 2);

        assertThrows(NullPointerException.class, () -> GeodesicField.from(null, new Coordinate(0, 0)));
        assertThrows(NullPointerException.class, () -> GeodesicField.from(mask, (List<Coordinate>) null));
    }
}
