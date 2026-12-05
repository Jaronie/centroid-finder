package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class TrackedTargetTests {

    @Test
    public void hasNoOpinionBeforeItHasSeenAnything() {
        TrackedTarget target = new TrackedTarget(Anchor.P1);

        assertFalse(target.hasHistory());
        assertNull(target.predictAt(1.0));
        assertNull(target.lastPoint());
        assertEquals(0, target.speed());
    }

    @Test
    public void predictsAlongTheVelocityItMeasured() {
        TrackedTarget target = new TrackedTarget(Anchor.P1, 0.0); // no smoothing: follow exactly
        target.accept(new Coordinate(100, 50), 0.0);
        target.accept(new Coordinate(110, 50), 0.1);   // 100 px/s to the right

        assertEquals(100, target.speed(), 1e-6);
        assertEquals(new Coordinate(120, 50), target.predictAt(0.2));
    }

    @Test
    public void smoothingDampsASuddenChangeOfDirection() {
        TrackedTarget target = new TrackedTarget(Anchor.P1, 0.6);
        target.accept(new Coordinate(100, 50), 0.0);
        target.accept(new Coordinate(110, 50), 0.1);
        double steady = target.speed();

        target.accept(new Coordinate(100, 50), 0.2); // reverses

        assertTrue(target.speed() < steady,
                "a reversal should not immediately become full speed the other way");
    }

    @Test
    public void speedIsPerSecondSoFrameRateDoesNotChangeIt() {
        TrackedTarget fast = new TrackedTarget(Anchor.P1, 0.0);
        fast.accept(new Coordinate(0, 0), 0.0);
        fast.accept(new Coordinate(10, 0), 1.0 / 60);

        TrackedTarget slow = new TrackedTarget(Anchor.P2, 0.0);
        slow.accept(new Coordinate(0, 0), 0.0);
        slow.accept(new Coordinate(20, 0), 1.0 / 30);

        assertEquals(fast.speed(), slow.speed(), 1e-6, "same real-world speed, different frame rates");
    }

    @Test
    public void coastingMovesTheTargetWithoutCountingAsEvidence() {
        TrackedTarget target = new TrackedTarget(Anchor.P1, 0.0);
        target.accept(new Coordinate(100, 50), 0.0);
        target.accept(new Coordinate(110, 50), 0.1);

        target.coast(0.2);

        assertEquals(new Coordinate(120, 50), target.lastPoint());
        assertEquals(0.1, target.lastMeasuredSeconds(), 1e-9,
                "coasting must not pretend the thumb was measured");
        assertEquals(0.2, target.lastSeconds(), 1e-9);
        assertEquals(100, target.speed(), 1e-6, "and must not accelerate it on its own guesses");
    }

    @Test
    public void remembersTheDirectionOfTravelAfterGoingStill() {
        // The dwell case: thumbs pressed together stop moving, so velocity
        // decays. Matching needs the direction they were going beforehand.
        TrackedTarget target = new TrackedTarget(Anchor.P1, 0.0);
        target.accept(new Coordinate(100, 50), 0.0);
        target.accept(new Coordinate(110, 50), 0.1);   // 100 px/s right
        for (int i = 2; i <= 8; i++) {
            target.accept(new Coordinate(110, 50), i * 0.1);  // parked
        }

        assertTrue(target.speed() < TrackedTarget.SIGNIFICANT_SPEED, "it has gone still");
        assertEquals(100, target.momentumSpeed(), 1e-6, "but the momentum is remembered");

        Coordinate predicted = target.predictWithMomentumAt(0.9);
        assertTrue(predicted.x() > 110,
                "prediction should carry on the way it was going, was " + predicted);
        assertEquals(new Coordinate(110, 50), target.predictAt(0.9),
                "the plain prediction still says it is standing still");
    }

    @Test
    public void resetForgetsEverything() {
        TrackedTarget target = new TrackedTarget(Anchor.P1);
        target.accept(new Coordinate(10, 10), 0.0);
        target.reset();

        assertFalse(target.hasHistory());
        assertEquals(0, target.speed());
    }

    @Test
    public void carriesItsAnchor() {
        TrackedTarget target = new TrackedTarget(Anchor.P1);
        Anchor anchor = new Anchor(Anchor.P1, java.util.List.of(new Coordinate(0, 5)));

        target.anchor(anchor);

        assertEquals(anchor, target.anchor());
        assertEquals(Anchor.P1, target.player());
    }

    @Test
    public void rejectsNonsense() {
        assertThrows(NullPointerException.class, () -> new TrackedTarget(null));
        assertThrows(IllegalArgumentException.class, () -> new TrackedTarget(Anchor.P1, 1.5));
        assertThrows(NullPointerException.class,
                () -> new TrackedTarget(Anchor.P1).accept(null, 0.0));
    }
}
