package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The point of this metric is that brightness does not move a colour, so the
 * tests are about shadow rather than about arithmetic. The sample colours are
 * measured off the wave 4 footage (p1_win.MOV), not invented.
 */
public class ChromaticityColorDistanceTests {

    private final ChromaticityColorDistance distance = new ChromaticityColorDistance();
    private final EuclideanColorDistance euclidean = new EuclideanColorDistance();

    // Measured from a frame of p1_win.MOV.
    private static final int LIT_SKIN = 0xB57468;
    private static final int SHADOWED_CLASP = 0x805048;
    private static final int DEEP_SHADOW_SKIN = 0x552E2B;
    private static final int WALL_LIT = 0xBEAD9A;
    private static final int WALL_SHADOW = 0x7E6E61;

    @Test
    public void aColourIsZeroDistanceFromItself() {
        assertEquals(0.0, distance.distance(LIT_SKIN, LIT_SKIN), 1e-9);
        assertEquals(0.0, distance.distance(0x000000, 0x000000), 1e-9);
    }

    @Test
    public void dimmingAColourDoesNotMoveIt() {
        // Same proportions, a quarter of the light. This is the whole idea.
        int bright = 0xC89664;   // 200, 150, 100
        int dim = 0x322519;      //  50,  37,  25  -- same ratios, rounded

        assertTrue(distance.distance(bright, dim) < 1.0,
                "a dimmed colour should stay put, was " + distance.distance(bright, dim));
        assertTrue(euclidean.distance(bright, dim) > 150,
                "...while RGB treats it as a completely different colour");
    }

    @Test
    public void shadowedSkinStaysNearerToSkinThanTheWallIs() {
        // The property the wave 4 footage needs and RGB does not provide.
        double shadowedSkin = distance.distance(LIT_SKIN, DEEP_SHADOW_SKIN);
        double wallInShadow = distance.distance(LIT_SKIN, WALL_SHADOW);
        double wallLit = distance.distance(LIT_SKIN, WALL_LIT);

        assertTrue(shadowedSkin < wallInShadow,
                "deep shadow skin " + shadowedSkin + " should be nearer than wall " + wallInShadow);
        assertTrue(shadowedSkin < wallLit, "deep shadow skin should be nearer than lit wall");
        assertTrue(distance.distance(LIT_SKIN, SHADOWED_CLASP) < shadowedSkin,
                "the clasp is less deeply shadowed than the darkest skin");
    }

    @Test
    public void rgbGetsThatBackwardsOnTheSameColours() {
        // Documents WHY this class exists: under the old metric the background
        // is closer to skin than skin in shadow is, so no threshold works.
        assertTrue(euclidean.distance(LIT_SKIN, DEEP_SHADOW_SKIN)
                        > euclidean.distance(LIT_SKIN, WALL_SHADOW),
                "if this ever fails, the footage changed and this class may be unnecessary");
    }

    @Test
    public void aSingleThresholdSeparatesSkinFromWall() {
        double worstSkin = Math.max(distance.distance(LIT_SKIN, DEEP_SHADOW_SKIN),
                distance.distance(LIT_SKIN, SHADOWED_CLASP));
        double nearestWall = Math.min(distance.distance(LIT_SKIN, WALL_SHADOW),
                distance.distance(LIT_SKIN, WALL_LIT));

        assertTrue(worstSkin < nearestWall,
                "skin up to " + worstSkin + " must stay under wall from " + nearestWall);
        // A real gap, not a coin toss: the midpoint is the usable threshold.
        assertTrue(nearestWall / worstSkin > 1.5,
                "the gap should be comfortable, ratio was " + nearestWall / worstSkin);
    }

    @Test
    public void blackIsTreatedAsGreyRatherThanAsAnyHue() {
        // Black has no proportions to take. Calling it grey puts it far from
        // skin, so it reads as background instead of as an arbitrary colour.
        double blackToSkin = distance.distance(0x000000, LIT_SKIN);
        double greyToSkin = distance.distance(0x808080, LIT_SKIN);

        assertEquals(greyToSkin, blackToSkin, 1e-9);
        assertTrue(blackToSkin > 10, "black should not look like skin");
    }

    @Test
    public void greysOfEveryBrightnessAreTheSameColour() {
        assertEquals(0.0, distance.distance(0x101010, 0xF0F0F0), 1e-9);
        assertEquals(0.0, distance.distance(0x808080, 0xFFFFFF), 1e-9);
    }

    @Test
    public void distanceIsSymmetric() {
        assertEquals(distance.distance(LIT_SKIN, WALL_LIT),
                distance.distance(WALL_LIT, LIT_SKIN), 1e-9);
    }

    @Test
    public void ignoresAnyAlphaByteInTheArgument() {
        // Callers pass 0xRRGGBB, but a BufferedImage getRGB carries alpha in
        // the top byte; it must not change the answer.
        assertEquals(distance.distance(LIT_SKIN, WALL_LIT),
                distance.distance(0xFF000000 | LIT_SKIN, 0xFF000000 | WALL_LIT), 1e-9);
    }

    @Test
    public void opposingHuesAreFarApart() {
        assertTrue(distance.distance(0xFF0000, 0x00FF00) > 100);
        assertTrue(distance.distance(0xFF0000, 0x0000FF) > 100);
    }
}
