package io.github.jaronie.centroidFinder.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

import io.github.jaronie.centroidFinder.image.Coordinate;

/**
 * A pin is one thumb held down by the other, which is a SHAPE: the tips are
 * close horizontally and separated vertically.
 *
 * <p>Testing it as a single euclidean distance cannot tell that shape from two
 * thumbs standing side by side at the same height, because both put the tips
 * near each other. On the wave 4 footage that mattered: {@code stalemate.MOV},
 * in which both thumbs stay up and apart for the whole clip, could be made to
 * report a win. These tests pin the distinction.
 */
public class RefereePinShapeTests {

    private static final double PIN_LINE = 100;
    private static final double PIN_DISTANCE = 40;   // horizontal
    private static final double LEAD_MARGIN = 12;    // also the stacking minimum
    private static final double FRAME = 1.0 / 30;

    private static ThumbWarReferee referee() {
        return new ThumbWarReferee(
                new ThumbWarReferee.Config(PIN_LINE, PIN_DISTANCE, 1.0, LEAD_MARGIN, 0.25));
    }

    private static FrameTips tips(double seconds, int x1, int y1, int x2, int y2) {
        return new FrameTips(seconds,
                new TipResult(Player.P1, new Coordinate(x1, y1), TipSource.MERGED),
                new TipResult(Player.P2, new Coordinate(x2, y2), TipSource.MERGED));
    }

    /** Holds the given geometry for two seconds -- well past the 1s pinHold. */
    private static GameState hold(int x1, int y1, int x2, int y2) {
        ThumbWarReferee referee = referee();
        GameState state = GameState.NEUTRAL;
        for (int i = 0; i < 60; i++) {
            state = referee.judge(tips(i * FRAME, x1, y1, x2, y2));
        }
        return state;
    }

    @Test
    public void thumbsStackedAndLowAreAPinAndThenAWin() {
        // P1 on top (smaller y) with P2 pressed beneath it, both below the line.
        assertEquals(GameState.P1_WINS, hold(200, 150, 205, 190));
    }

    @Test
    public void thumbsSideBySideAtTheSameHeightAreNotAPin() {
        // The stalemate. 30px apart horizontally, so "close" by any distance
        // test, but neither is on top of the other.
        GameState state = hold(200, 160, 230, 162);

        assertNotEquals(GameState.P1_WINS, state);
        assertNotEquals(GameState.P2_WINS, state);
        assertEquals(GameState.NEUTRAL, state,
                "level thumbs are nobody's pin, however near they are");
    }

    @Test
    public void aStalemateDoesNotBecomeAPinJustByBeingLowInFrame() {
        // Both hands dropping below the pin line together must not manufacture
        // a verdict; it is the stacking that makes it a pin, not the height.
        GameState state = hold(300, 400, 320, 404);

        assertNotEquals(GameState.P1_WINS, state);
        assertNotEquals(GameState.P2_WINS, state);
    }

    @Test
    public void stackedButFarApartHorizontallyIsNotAPin() {
        // One thumb well above the other but on the other side of the frame:
        // a lead, not a pin, because they are not in contact.
        GameState state = hold(200, 150, 400, 200);

        assertEquals(GameState.P1_LEADING, state);
    }

    @Test
    public void aPinBreaksWhenTheThumbsLevelOutWithoutSeparating() {
        // The release this change makes possible: the pinned thumb pushes back
        // up to level while the hands stay in contact. Under a plain distance
        // test the tips are still "close" and the pin would never break.
        //
        // The escaped pair has to be far enough APART to be two visible
        // thumbs. Two tips a few pixels from each other are not two thumbs
        // side by side -- thumbs are wider than that -- they are one thumb
        // hiding another, which is a pin, and the referee reads them that way.
        ThumbWarReferee referee = referee();
        GameState pinning = GameState.NEUTRAL;
        for (int i = 0; i < 20; i++) {
            pinning = referee.judge(tips(i * FRAME, 200, 150, 205, 190));
        }
        assertEquals(GameState.P1_PINNING, pinning, "setup: the pin should be on");

        GameState after = referee.judge(tips(21 * FRAME, 200, 170, 235, 172));

        assertNotEquals(GameState.P1_PINNING, after, "levelling out must end the pin");
    }

    // --------------------------------------------- occlusion as pin evidence

    @Test
    public void aThumbThatVanishesUnderTheOtherIsBeingPinnedByIt() {
        // A thumb does not become invisible on its own. The only thing in a
        // position to cover it is the other thumb, so losing it while the two
        // are in contact and low is evidence OF a pin, not an absence of
        // evidence. The clock has to keep running: the pinned thumb is hidden
        // for exactly as long as the pin lasts, which is the interval being
        // timed, so freezing here means a pin can never complete.
        ThumbWarReferee referee = referee();
        referee.judge(tips(0.0, 200, 150, 205, 190));   // visibly stacked

        GameState state = GameState.NEUTRAL;
        for (int i = 1; i <= 60; i++) {
            state = referee.judge(new FrameTips(i * FRAME,
                    new TipResult(Player.P1, new Coordinate(200, 150), TipSource.MERGED),
                    TipResult.missing(Player.P2)));
        }

        assertEquals(GameState.P1_WINS, state,
                "the pin should have been held through the occlusion");
    }

    @Test
    public void aThumbThatLeavesTheFrameIsNotBeingPinned() {
        // The guard that keeps the rule above honest, and what hide.MOV
        // exercises: a thumb last seen high and well away from the other one
        // has gone out of frame, not under it.
        ThumbWarReferee referee = referee();
        referee.judge(tips(0.0, 200, 60, 600, 50));     // far apart, above the line

        GameState state = GameState.NEUTRAL;
        for (int i = 1; i <= 60; i++) {
            state = referee.judge(new FrameTips(i * FRAME,
                    new TipResult(Player.P1, new Coordinate(200, 60), TipSource.MERGED),
                    TipResult.missing(Player.P2)));
        }

        assertNotEquals(GameState.P1_WINS, state, "a departed thumb is not a pinned one");
        assertNotEquals(GameState.P1_PINNING, state);
    }

    @Test
    public void bothThumbsVanishingIsStillJustMissingData() {
        // Losing ONE thumb says something; losing both says only that the mask
        // broke. The hold timer must still freeze there.
        ThumbWarReferee referee = referee();
        referee.judge(tips(0.0, 200, 150, 205, 190));

        GameState state = GameState.NEUTRAL;
        for (int i = 1; i <= 60; i++) {
            state = referee.judge(FrameTips.missing(i * FRAME));
        }

        assertNotEquals(GameState.P1_WINS, state,
                "no evidence either way must not become a win");
    }

    @Test
    public void theThumbOnTopIsTheOneDoingThePinning() {
        // Same geometry, reversed: P2 above P1.
        assertEquals(GameState.P2_WINS, hold(200, 190, 205, 150));
    }
}
