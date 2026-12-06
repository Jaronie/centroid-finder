package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ThumbWarRefereeTest {

    // pinLine 150, pinDistance 40, hold 3.0 s, leadMargin 12 (release 6), tolerance 0.5 s
    private static ThumbWarReferee referee() {
        return new ThumbWarReferee(new ThumbWarReferee.Config(150, 40, 3.0, 12, 0.5));
    }

    // ADAPT to TipResult's real constructor / factory.
    private static FrameTips at(double t, int p1y, int p2y) {
        return new FrameTips(t,
                new TipResult(Anchor.P1, new Coordinate(300, p1y), TipSource.MERGED),
                new TipResult(Anchor.P2, new Coordinate(320, p2y), TipSource.MERGED));
    }
    private static TipResult tip(Anchor who, int x, int y) {
        throw new UnsupportedOperationException("build a MERGED/SPLIT TipResult here");
    }

    @Test
    void leadOpensAtMarginAndHoldsUntilHalf() {
        ThumbWarReferee r = referee();
        assertEquals(GameState.NEUTRAL,   r.judge(at(0.0, 90, 100))); // gap 10
        assertEquals(GameState.P1_LEADING, r.judge(at(0.1, 90, 102))); // gap 12
        assertEquals(GameState.P1_LEADING, r.judge(at(0.2, 90, 98)));  // gap 8: held
        assertEquals(GameState.NEUTRAL,   r.judge(at(0.3, 90, 95)));  // gap 5: released
    }

    @Test
    void heldPinWinsAndStaysWon() {
        ThumbWarReferee r = referee();
        assertEquals(GameState.P1_PINNING, r.judge(at(0.0, 190, 205)));
        assertEquals(GameState.P1_PINNING, r.judge(at(2.9, 190, 205)));
        assertEquals(GameState.P1_WINS,    r.judge(at(3.0, 190, 205)));
        assertEquals(GameState.P1_WINS,    r.judge(at(3.5, 90, 300))); // terminal
    }

    @Test
    void pinBrokenJustShortOfHoldDoesNotWin() {
        ThumbWarReferee r = referee();
        r.judge(at(0.0, 190, 205));
        assertEquals(GameState.P1_LEADING, r.judge(at(2.9, 100, 205))); // rose above the line
        assertEquals(GameState.P1_PINNING, r.judge(at(3.0, 190, 205))); // new pin, timer reset
    }

@Test
void longMissingStretchFreezesTheHoldTimer() {
    ThumbWarReferee r = referee();   // tolerance 0.5 s, hold 3.0 s
    r.judge(at(0.0, 190, 205));      // pin starts
    r.judge(at(1.0, 190, 205));
    r.judge(at(2.0, 190, 205));

    // Tips vanish from 2.1 s to 3.5 s. Only the first 0.5 s is covered by
    // the tolerance; the rest must not count toward the hold. Without the
    // freeze, the pin would be won at 3.0 s.
    for (int i = 21; i <= 35; i++) {
        r.judge(FrameTips.missing(i / 10.0));
    }

    assertEquals(GameState.P1_PINNING, r.judge(at(3.6, 190, 205)));
    assertEquals(GameState.P1_PINNING, r.judge(at(3.8, 190, 205)));
    assertEquals(GameState.P1_WINS,    r.judge(at(4.3, 190, 205)));
}
}