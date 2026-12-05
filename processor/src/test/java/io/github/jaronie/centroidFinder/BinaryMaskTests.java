package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;

import org.junit.jupiter.api.Test;

public class BinaryMaskTests {

    private static ImageBinarizer blackBinarizer() {
        return new DistanceImageBinarizer(new EuclideanColorDistance(), 0x000000, 100);
    }

    private static BufferedImage image(int width, int height, int background) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, background);
            }
        }
        return image;
    }

    @Test
    public void reportsItsOwnDimensionsAndForegroundCount() {
        BinaryMask mask = BinaryMask.of(new int[][] {
                {0, 1, 1},
                {0, 0, 1},
        });

        assertEquals(3, mask.width());
        assertEquals(2, mask.height());
        assertEquals(3, mask.foregroundCount());
        assertTrue(mask.isForeground(1, 0));
        assertFalse(mask.isForeground(0, 0));
    }

    @Test
    public void treatsCoordinatesOutsideTheMaskAsBackgroundRatherThanThrowing() {
        BinaryMask mask = MaskFixtures.solidRect(4, 3);

        assertFalse(mask.isForeground(-1, 0));
        assertFalse(mask.isForeground(0, -1));
        assertFalse(mask.isForeground(4, 0));
        assertFalse(mask.isForeground(0, 3));
        assertFalse(mask.contains(4, 3));
    }

    @Test
    public void identifiesBorderPixels() {
        BinaryMask mask = MaskFixtures.solidRect(4, 3);

        assertTrue(mask.isOnBorder(0, 0));
        assertTrue(mask.isOnBorder(3, 2));
        assertTrue(mask.isOnBorder(2, 0));
        assertFalse(mask.isOnBorder(1, 1));
        assertFalse(mask.isOnBorder(99, 99));
    }

    @Test
    public void mapsLocalCoordinatesBackToTheFullFrame() {
        BinaryMask mask = new BinaryMask(new int[][] {{1, 1}, {1, 1}}, 40, 25);

        assertEquals(new Coordinate(40, 25), mask.toFullFrame(0, 0));
        assertEquals(new Coordinate(41, 26), mask.toFullFrame(new Coordinate(1, 1)));
        assertEquals(new Coordinate(0, 0), mask.toLocal(new Coordinate(40, 25)));
        assertEquals(new Coordinate(10, 5), mask.toLocal(new Coordinate(50, 30)));
    }

    @Test
    public void localCoordinatesOutsideTheCropAreReturnedRatherThanClamped() {
        // A seed click can land outside the crop; the caller decides what that
        // means, so toLocal must not quietly move the point onto the mask.
        BinaryMask mask = new BinaryMask(new int[][] {{1, 1}, {1, 1}}, 40, 25);

        assertEquals(new Coordinate(-10, -5), mask.toLocal(new Coordinate(30, 20)));
    }

    @Test
    public void binarizesAWholeFrameWithoutAnOffset() {
        BufferedImage frame = image(6, 4, 0xFFFFFF);
        frame.setRGB(2, 1, 0x000000);

        BinaryMask mask = BinaryMask.from(frame, blackBinarizer());

        assertEquals(6, mask.width());
        assertEquals(4, mask.height());
        assertEquals(1, mask.foregroundCount());
        assertTrue(mask.isForeground(2, 1));
        assertEquals(new Coordinate(2, 1), mask.toFullFrame(2, 1));
    }

    @Test
    public void binarizesACropAndCarriesTheOffsetNeededToMapBack() {
        BufferedImage frame = image(20, 20, 0xFFFFFF);
        frame.setRGB(12, 9, 0x000000);

        BinaryMask mask = BinaryMask.from(frame, blackBinarizer(), 8, 6, 10, 10);

        assertEquals(10, mask.width());
        assertEquals(8, mask.offsetX());
        assertEquals(6, mask.offsetY());
        assertTrue(mask.isForeground(4, 3), "the dark pixel should be at local (4,3)");
        assertEquals(new Coordinate(12, 9), mask.toFullFrame(4, 3));
    }

    @Test
    public void clipsACropThatHangsOffTheEdgeInsteadOfThrowing() {
        BufferedImage frame = image(20, 20, 0xFFFFFF);

        BinaryMask mask = BinaryMask.from(frame, blackBinarizer(), 15, 15, 10, 10);

        assertEquals(5, mask.width());
        assertEquals(5, mask.height());
        assertEquals(15, mask.offsetX());
    }

    @Test
    public void rejectsACropThatMissesTheFrameEntirely() {
        BufferedImage frame = image(20, 20, 0xFFFFFF);

        assertThrows(IllegalArgumentException.class,
                () -> BinaryMask.from(frame, blackBinarizer(), 20, 0, 5, 5));
    }

    @Test
    public void rejectsMalformedInput() {
        assertThrows(NullPointerException.class, () -> BinaryMask.of(null));
        assertThrows(IllegalArgumentException.class, () -> BinaryMask.of(new int[0][0]));
        assertThrows(IllegalArgumentException.class,
                () -> BinaryMask.of(new int[][] {{1, 1}, {1}}));
        assertThrows(IllegalArgumentException.class,
                () -> BinaryMask.of(new int[][] {{0, 2}}));
        assertThrows(IllegalArgumentException.class,
                () -> new BinaryMask(new int[][] {{1}}, -1, 0));
    }

    @Test
    public void isImmutableFromBothSides() {
        int[][] source = {{1, 0}, {0, 1}};
        BinaryMask mask = BinaryMask.of(source);

        source[0][1] = 1;                 // mutate the array it was built from
        mask.cells()[1][0] = 1;           // mutate the array it handed back

        assertFalse(mask.isForeground(1, 0));
        assertFalse(mask.isForeground(0, 1));
        assertEquals(2, mask.foregroundCount());
    }
}
