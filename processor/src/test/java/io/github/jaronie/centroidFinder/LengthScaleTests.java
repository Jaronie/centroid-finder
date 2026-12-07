package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

public class LengthScaleTests {

    private static Anchor anchor(String player, int pixels) {
        List<Coordinate> list = new ArrayList<>();
        for (int i = 0; i < pixels; i++) {
            list.add(new Coordinate(0, i));
        }
        return new Anchor(player, list);
    }

    @Test
    public void thresholdsAreProportionalToTheArm() {
        LengthScale scale = new LengthScale(100);

        assertEquals(15, scale.leadMargin(), 1e-9);
        assertEquals(100, scale.pinDistance(), 1e-9);
        assertEquals(1200, scale.maxSpeed(), 1e-9);
    }

    @Test
    public void doublingTheArmDoublesEveryThreshold() {
        // The property that makes the numbers transfer between clips: the same
        // scene shot at twice the resolution needs no retyping.
        LengthScale small = new LengthScale(50);
        LengthScale big = new LengthScale(100);

        assertEquals(2.0, big.leadMargin() / small.leadMargin(), 1e-9);
        assertEquals(2.0, big.pinDistance() / small.pinDistance(), 1e-9);
        assertEquals(2.0, big.maxSpeed() / small.maxSpeed(), 1e-9);
    }

    @Test
    public void theUnitIsTheMeanOfTheTwoArms() {
        // Two players are rarely the same size; taking either arm alone would
        // bias every threshold toward that player.
        LengthScale scale = LengthScale.of(
                new AnchorLocator.Anchors(anchor(Anchor.P1, 60), anchor(Anchor.P2, 100)));

        assertEquals(80, scale.armWidth(), 1e-9);
    }

    @Test
    public void fallsBackWhenThereIsNothingToMeasure() {
        assertEquals(LengthScale.FALLBACK_ARM_WIDTH, LengthScale.of(null).armWidth(), 1e-9);
        assertEquals(LengthScale.FALLBACK_ARM_WIDTH, LengthScale.fallback().armWidth(), 1e-9);
    }

    @Test
    public void theFallbackReproducesTheOldHandPickedDefaults() {
        // The fallback exists so that a clip whose arms cannot be measured
        // behaves as the project did before, rather than unpredictably.
        LengthScale fallback = LengthScale.fallback();

        assertEquals(900, fallback.maxSpeed(), 1e-9,
                "should match TipTracker's historical maxSpeed");
        assertTrue(Math.abs(fallback.leadMargin() - 12) < 2.0,
                "should land near the hand-picked leadMargin of 12, was " + fallback.leadMargin());
    }

    @Test
    public void convertsFromDecodedPixelsBackToSourcePixels() {
        // Anchors are measured on the decoded frame, but the referee works in
        // source coordinates. Without this, every threshold would silently
        // halve whenever someone passed --scale=0.5.
        LengthScale decoded = new LengthScale(40);

        assertEquals(80, decoded.toSourcePixels(0.5).armWidth(), 1e-9);
        assertEquals(40, decoded.toSourcePixels(1.0).armWidth(), 1e-9);
    }

    @Test
    public void rejectsAnImpossibleArmWidth() {
        assertThrows(IllegalArgumentException.class, () -> new LengthScale(0));
        assertThrows(IllegalArgumentException.class, () -> new LengthScale(-5));
        assertThrows(IllegalArgumentException.class,
                () -> new LengthScale(Double.POSITIVE_INFINITY));
    }
}
