package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class ThumbWarOptionsTests {

    private static final String[] MINIMUM = {
            "clip.mp4", "B5825F", "80", "--seed=P1:210,215", "--seed=P2:430,200"};

    private static ThumbWarOptions parse(String... args) {
        return ThumbWarOptions.parse(args);
    }

    private static String errorFrom(String... args) {
        return assertThrows(IllegalArgumentException.class, () -> parse(args)).getMessage();
    }

    @Test
    public void keepsTheFourPositionalArgumentsTheOldCliAlreadyHad() {
        ThumbWarOptions options = parse("clip.mp4", "B5825F", "80", "out.csv",
                "--seed=P1:1,2", "--seed=P2:3,4");

        assertEquals("clip.mp4", options.video());
        assertEquals(0xB5825F, options.targetColor());
        assertEquals(80, options.threshold());
        assertEquals("out.csv", options.outputCsv());
    }

    @Test
    public void defaultsTheOutputFile() {
        assertEquals(ThumbWarOptions.DEFAULT_OUTPUT, parse(MINIMUM).outputCsv());
    }

    @Test
    public void requiresBothSeeds() {
        assertTrue(errorFrom("clip.mp4", "B5825F", "80").contains("Both seeds are required"));
        assertTrue(errorFrom("clip.mp4", "B5825F", "80", "--seed=P1:1,2")
                .contains("Both seeds are required"));
    }

    @Test
    public void readsSeedsInEitherOrderAndEitherCase() {
        ThumbWarOptions options = parse("clip.mp4", "B5825F", "80",
                "--seed=p2:430,200", "--seed=p1:210,215");

        assertEquals(new Coordinate(210, 215), options.p1Seed());
        assertEquals(new Coordinate(430, 200), options.p2Seed());
    }

    @Test
    public void rejectsMalformedSeeds() {
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--seed=210,215", "--seed=P2:1,2")
                .contains("player and a point"));
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--seed=P3:1,2", "--seed=P2:1,2")
                .contains("must be P1 or P2"));
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--seed=P1:1", "--seed=P2:1,2")
                .contains("two comma-separated"));
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--seed=P1:-1,2", "--seed=P2:1,2")
                .contains("cannot be negative"));
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--seed=P1:1,2", "--seed=P1:3,4")
                .contains("given twice"));
    }

    @Test
    public void parsesACropRectangle() {
        ThumbWarOptions options = parse("clip.mp4", "B5825F", "80", "--crop=190,60,260,200",
                "--seed=P1:1,2", "--seed=P2:3,4");

        assertArrayEquals(new int[] {190, 60, 260, 200}, options.crop());
        assertNull(options.inset());
    }

    @Test
    public void refusesBothCropOptionsAtOnce() {
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--inset=10", "--crop=1,2,3,4",
                "--seed=P1:1,2", "--seed=P2:3,4").contains("at most one"));
    }

    @Test
    public void rejectsACropThatCouldNotContainAnything() {
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--crop=0,0,0,10",
                "--seed=P1:1,2", "--seed=P2:3,4").contains("size must be positive"));
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--crop=-1,0,10,10",
                "--seed=P1:1,2", "--seed=P2:3,4").contains("cannot be negative"));
    }

    @Test
    public void scaleMustBeAFractionOfFullSize() {
        assertEquals(0.5, parse("c.mp4", "B5825F", "80", "--scale=0.5",
                "--seed=P1:1,2", "--seed=P2:3,4").scale());
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--scale=1.5",
                "--seed=P1:1,2", "--seed=P2:3,4").contains("at most 1"));
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--scale=0",
                "--seed=P1:1,2", "--seed=P2:3,4").contains("greater than 0"));
    }

    @Test
    public void parsesATimeRange() {
        ThumbWarOptions options = parse("c.mp4", "B5825F", "80", "--start=24", "--end=29.5",
                "--seed=P1:1,2", "--seed=P2:3,4");

        assertEquals(24.0, options.start());
        assertEquals(29.5, options.end());
    }

    @Test
    public void rejectsATimeRangeThatRunsBackwards() {
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--start=10", "--end=5",
                "--seed=P1:1,2", "--seed=P2:3,4").contains("must come after"));
    }

    @Test
    public void carriesTheRefereesParametersWithoutInterpretingThem() {
        ThumbWarOptions options = parse("c.mp4", "B5825F", "80",
                "--pin-line=145", "--pin-hold=3.0", "--lead-margin=12", "--pin-distance=40",
                "--seed=P1:1,2", "--seed=P2:3,4");

        assertEquals(145, options.referee().pinLine());
        assertEquals(3.0, options.referee().pinHold());
        assertEquals(12, options.referee().leadMargin());
        assertEquals(40, options.referee().pinDistance());
    }

    @Test
    public void refereeParametersAreNullWhenNotGiven() {
        // Null means "the referee decides", not zero. A pinHold of 0 would mean
        // every touch is instantly a win.
        ThumbWarOptions.RefereeOptions referee = parse(MINIMUM).referee();

        assertNull(referee.pinLine());
        assertNull(referee.pinHold());
        assertNull(referee.leadMargin());
        assertNull(referee.pinDistance());
    }

    @Test
    public void rejectsNegativeRefereeParameters() {
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--pin-hold=-1",
                "--seed=P1:1,2", "--seed=P2:3,4").contains("cannot be negative"));
    }

    @Test
    public void colourCueDefaultsToAutoAndCanBeTurnedOff() {
        assertEquals(ThumbWarOptions.ColorCue.AUTO, parse(MINIMUM).colorCue());
        assertEquals(ThumbWarOptions.ColorCue.OFF,
                parse("c.mp4", "B5825F", "80", "--color-cue=off",
                        "--seed=P1:1,2", "--seed=P2:3,4").colorCue());
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--color-cue=maybe",
                "--seed=P1:1,2", "--seed=P2:3,4").contains("auto or off"));
    }

    @Test
    public void previewModeIsOffUnlessAFrameIsAsked() {
        assertFalse(parse(MINIMUM).isPreview());

        ThumbWarOptions preview = parse("c.mp4", "B5825F", "80", "--preview-frame=12",
                "--seed=P1:1,2", "--seed=P2:3,4");
        assertTrue(preview.isPreview());
        assertEquals(12, preview.previewFrame());
    }

    @Test
    public void rejectsUnknownOptionsRatherThanIgnoringThem() {
        String message = errorFrom("c.mp4", "B5825F", "80", "--thumbs=2",
                "--seed=P1:1,2", "--seed=P2:3,4");

        assertTrue(message.contains("Unknown option: --thumbs=2"), message);
        assertTrue(message.contains("Usage:"), "an unknown option should print the usage");
    }

    @Test
    public void rejectsNonsenseNumbers() {
        assertTrue(errorFrom("c.mp4", "ZZTOP", "80", "--seed=P1:1,2", "--seed=P2:3,4")
                .contains("RRGGBB"));
        assertTrue(errorFrom("c.mp4", "B5825F", "eighty", "--seed=P1:1,2", "--seed=P2:3,4")
                .contains("whole number"));
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--min-size=0",
                "--seed=P1:1,2", "--seed=P2:3,4").contains("must be positive"));
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--tip-radius=-2",
                "--seed=P1:1,2", "--seed=P2:3,4").contains("cannot be negative"));
    }

    @Test
    public void flagsMayComeBeforeOrAfterThePositionalArguments() {
        ThumbWarOptions options = parse("--seed=P1:1,2", "clip.mp4", "--scale=0.5",
                "B5825F", "80", "--seed=P2:3,4");

        assertEquals("clip.mp4", options.video());
        assertEquals(0.5, options.scale());
    }

    // --------------------------------------------------------- colour metric

    @Test
    public void defaultsToTheRgbMetricThatWasAlwaysUsed() {
        // Existing commands must keep producing identical output, so the new
        // metric has to be opt-in.
        ThumbWarOptions options = parse("c.mp4", "B5825F", "80",
                "--seed=P1:1,2", "--seed=P2:3,4");

        assertEquals(ThumbWarOptions.ColorMetric.RGB, options.colorMetric());
        assertEquals(EuclideanColorDistance.class, options.colorMetric().finder().getClass());
    }

    @Test
    public void selectsTheChromaticityMetric() {
        for (String spelling : new String[] {"chroma", "CHROMA", "chromaticity"}) {
            ThumbWarOptions options = parse("c.mp4", "B5825F", "20",
                    "--seed=P1:1,2", "--seed=P2:3,4", "--color-metric=" + spelling);

            assertEquals(ThumbWarOptions.ColorMetric.CHROMA, options.colorMetric(), spelling);
            assertEquals(ChromaticityColorDistance.class,
                    options.colorMetric().finder().getClass(), spelling);
        }
    }

    @Test
    public void rejectsAnUnknownColourMetric() {
        assertTrue(errorFrom("c.mp4", "B5825F", "80", "--color-metric=lab",
                "--seed=P1:1,2", "--seed=P2:3,4").contains("--color-metric"));
    }
}
