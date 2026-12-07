package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

/**
 * The flags in section 3.2 have to reach the referee, and the pin line has to
 * mean the same y whatever {@code --scale} says. Both are easy to get wrong
 * silently: a dropped flag just produces a plausible-looking CSV with the wrong
 * verdicts in it.
 */
public class ThumbWarAppRefereeConfigTests {

    /** A crop of 200 rows starting at y=100, so the derived pin line is y=233. */
    private static MultiTargetPipeline.Setup setup(double scaleX, double scaleY) {
        return new MultiTargetPipeline.Setup(50, 100, 300, 200,
                new Coordinate(10, 150), new Coordinate(340, 150), 400, scaleX, scaleY);
    }

    private static ThumbWarOptions options(String... extra) {
        String[] base = {"video.mp4", "FF0000", "80", "out.csv",
                         "--seed=P1:10,150", "--seed=P2:340,150"};
        String[] args = new String[base.length + extra.length];
        System.arraycopy(base, 0, args, 0, base.length);
        System.arraycopy(extra, 0, args, base.length, extra.length);
        return ThumbWarOptions.parse(args);
    }

    // ------------------------------------------------------------- the flags

    @Test
    public void everyRefereeFlagReachesTheReferee() {
        ThumbWarOptions options = options(
                "--pin-line=145", "--pin-hold=2.5", "--lead-margin=20", "--pin-distance=33");

        ThumbWarReferee.Config config =
                ThumbWarApp.refereeConfig(options, setup(1.0, 1.0), 1.0);

        assertEquals(145, config.pinLine());
        assertEquals(2.5, config.pinHoldSeconds());
        assertEquals(20, config.leadMargin());
        assertEquals(33, config.pinDistance());
    }

    @Test
    public void anOmittedFlagFallsBackToItsStartingValueAndNotToZero() {
        // A zero pinDistance or pinHold would make every frame a pin or an
        // instant win, so "unset" must not collapse to the record's default.
        ThumbWarReferee.Config config =
                ThumbWarApp.refereeConfig(options("--pin-line=145"), setup(1.0, 1.0), 1.0);

        LengthScale fallback = LengthScale.fallback();
        assertEquals(fallback.pinDistance(), config.pinDistance());
        assertEquals(fallback.leadMargin(), config.leadMargin());
        assertEquals(ThumbWarReferee.DEFAULT_PIN_HOLD, config.pinHoldSeconds());
        assertEquals(ThumbWarReferee.DEFAULT_MISSING_TOLERANCE, config.missingTolerance());
        assertNotEquals(0.0, config.pinDistance());
        assertNotEquals(0.0, config.pinHoldSeconds());
    }

    @Test
    public void theDistanceThresholdsFollowTheMeasuredArmWidth() {
        // The point of LengthScale: the same clip shot closer, or at a higher
        // resolution, must not need different numbers typed in.
        ThumbWarReferee.Config small = ThumbWarApp.refereeConfig(
                options("--pin-line=145"), setup(1.0, 1.0), 1.0, new LengthScale(60));
        ThumbWarReferee.Config large = ThumbWarApp.refereeConfig(
                options("--pin-line=145"), setup(1.0, 1.0), 1.0, new LengthScale(180));

        assertEquals(3.0, large.pinDistance() / small.pinDistance(), 1e-9,
                "three times the arm should mean three times the contact distance");
        assertEquals(3.0, large.leadMargin() / small.leadMargin(), 1e-9);
    }

    @Test
    public void anExplicitFlagStillBeatsTheMeasuredScale() {
        ThumbWarReferee.Config config = ThumbWarApp.refereeConfig(
                options("--pin-line=145", "--pin-distance=33", "--lead-margin=20"),
                setup(1.0, 1.0), 1.0, new LengthScale(400));

        assertEquals(33, config.pinDistance());
        assertEquals(20, config.leadMargin());
    }

    @Test
    public void flagsOverrideTheStartingValuesOneAtATime() {
        ThumbWarReferee.Config config = ThumbWarApp.refereeConfig(
                options("--pin-line=145", "--lead-margin=20"), setup(1.0, 1.0), 1.0);

        assertEquals(20, config.leadMargin());
        assertEquals(ThumbWarReferee.DEFAULT_PIN_HOLD, config.pinHoldSeconds(),
                "the flags that were not given must keep their starting values");
    }

    // --------------------------------------------------------- the pin line

    @Test
    public void anUnsetPinLineIsDerivedFromTheCrop() {
        ThumbWarReferee.Config config =
                ThumbWarApp.refereeConfig(options(), setup(1.0, 1.0), 1.0);

        // y=100 plus two thirds of 200 rows.
        assertEquals(233.0, config.pinLine(), 1.0);
    }

    @Test
    public void anExplicitPinLineIsTakenAsGivenWhateverTheScale() {
        // --pin-line is documented as source pixels, so it must survive a
        // scaled decode untouched. The pipeline converts tips back to source
        // coordinates before the referee sees them, so no conversion belongs
        // here -- and if one crept in, the pin line would move with --scale.
        for (double scale : new double[] {1.0, 0.5, 0.25}) {
            ThumbWarReferee.Config config = ThumbWarApp.refereeConfig(
                    options("--pin-line=145"), setup(scale, scale), scale);

            assertEquals(145, config.pinLine(), "at scale " + scale);
        }
    }

    @Test
    public void aDerivedPinLineIsTheSameSourceYAtEveryScale() {
        // The crop in Setup is in decoded pixels, so halving the scale halves
        // it; the derived line has to come back to the same source y anyway.
        ThumbWarReferee.Config full = ThumbWarApp.refereeConfig(
                options(), setup(1.0, 1.0), 1.0);

        MultiTargetPipeline.Setup halved = new MultiTargetPipeline.Setup(
                25, 50, 150, 100, new Coordinate(5, 75), new Coordinate(170, 75), 400, 0.5, 0.5);
        ThumbWarReferee.Config half = ThumbWarApp.refereeConfig(
                options(), halved, 0.5);

        assertEquals(full.pinLine(), half.pinLine(), 1.0,
                "the same shot at half scale must give the same source pin line");
    }
}
