package io.github.jaronie.centroidFinder.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import io.github.jaronie.centroidFinder.game.FrameTips;
import io.github.jaronie.centroidFinder.game.Player;
import io.github.jaronie.centroidFinder.game.TipResult;
import io.github.jaronie.centroidFinder.game.TipSource;
import io.github.jaronie.centroidFinder.image.Coordinate;

public class TipJsonTests {

    private static FrameTips tips() {
        return new FrameTips(1.234,
                new TipResult(Player.P1, new Coordinate(304, 163), TipSource.MERGED),
                new TipResult(Player.P2, new Coordinate(307, 93), TipSource.MERGED));
    }

    @Test
    public void rendersBothTipsWithTheirSource() {
        assertEquals("{\"frame\":7,\"seconds\":1.234,\"merged\":true,"
                        + "\"p1\":{\"found\":true,\"x\":304,\"y\":163,\"src\":\"MERGED\"},"
                        + "\"p2\":{\"found\":true,\"x\":307,\"y\":93,\"src\":\"MERGED\"}}",
                TipJson.of(7, tips(), true));
    }

    @Test
    public void marksAMissingTipFoundFalseRatherThanWritingMinusOne() {
        // The CSV's -1,-1 convention is for a fixed-width row. JSON can simply
        // say the tip was not found, and a UI that reads -1 as a position
        // would draw a marker in the corner of the frame.
        String json = TipJson.of(0, new FrameTips(0.0,
                TipResult.missing(Player.P1),
                new TipResult(Player.P2, new Coordinate(10, 20), TipSource.SPLIT)), false);

        assertTrue(json.contains("\"p1\":{\"found\":false,\"src\":\"MISSING\"}"), json);
        assertFalse(json.contains("-1"), json);
    }

    @Test
    public void usesThreeDecimalsAndADotWhateverTheLocale() {
        java.util.Locale original = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY); // decimal comma
            assertTrue(TipJson.of(0, tips(), false).contains("\"seconds\":1.234"),
                    "a decimal comma would make this invalid JSON");
        } finally {
            java.util.Locale.setDefault(original);
        }
    }

    @Test
    public void reportsAFailureAsJsonRatherThanNothing() {
        String json = TipJson.none(3, "no anchors");

        assertEquals("{\"frame\":3,\"error\":\"no anchors\"}", json);
    }

    @Test
    public void escapesAMessageThatWouldBreakTheJson() {
        String json = TipJson.none(1, "seed \"P1\" is off\nthe mask");

        assertEquals("{\"frame\":1,\"error\":\"seed \\\"P1\\\" is off the mask\"}", json);
    }
}
