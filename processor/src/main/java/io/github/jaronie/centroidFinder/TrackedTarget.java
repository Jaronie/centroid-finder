package io.github.jaronie.centroidFinder;

/**
 * One thumb's state across frames: where it was last seen, how fast it was
 * moving, and which arm it belongs to.
 *
 * <p>Mutable by design -- there is exactly one of these per player for the
 * length of a run, and the tracker advances it frame by frame.
 *
 * <p>Velocity is in pixels per second, not per frame, so the same numbers hold
 * at any frame rate. It is smoothed rather than taken raw: a tip wobbles a
 * pixel or two on mask noise alone, and an unsmoothed velocity turns that
 * wobble into a prediction that overshoots.
 */
public final class TrackedTarget {

    /** Weight given to the previous velocity when a new measurement arrives. */
    public static final double DEFAULT_SMOOTHING = 0.6;

    /**
     * Speed, in pixels per second, below which a thumb counts as stationary
     * and its remembered momentum is used for matching instead.
     */
    public static final double SIGNIFICANT_SPEED = 15;

    private final String player;
    private final double smoothing;

    private Anchor anchor;
    private Coordinate lastPoint;
    private double lastSeconds;
    private double lastMeasuredSeconds;
    private double velocityX;
    private double velocityY;
    private double momentumX;
    private double momentumY;
    private boolean seen;

    public TrackedTarget(String player) {
        this(player, DEFAULT_SMOOTHING);
    }

    /**
     * @param player    {@link Anchor#P1} or {@link Anchor#P2}
     * @param smoothing how much of the previous velocity to keep, 0 to 1;
     *                  0 follows every twitch, 1 never updates
     */
    public TrackedTarget(String player, double smoothing) {
        if (player == null) {
            throw new NullPointerException("Player cannot be null.");
        }
        if (smoothing < 0 || smoothing > 1) {
            throw new IllegalArgumentException("Smoothing must be between 0 and 1: " + smoothing);
        }
        this.player = player;
        this.smoothing = smoothing;
    }

    public String player() {
        return player;
    }

    /** The arm this thumb is attached to, or null before the first frame. */
    public Anchor anchor() {
        return anchor;
    }

    public void anchor(Anchor anchor) {
        this.anchor = anchor;
    }

    /** Whether this target has ever been measured. */
    public boolean hasHistory() {
        return seen;
    }

    /** The last position accepted, or null if there has never been one. */
    public Coordinate lastPoint() {
        return lastPoint;
    }

    /** Timestamp of the last position, measured or coasted. */
    public double lastSeconds() {
        return lastSeconds;
    }

    /**
     * Timestamp of the last position that came from an actual measurement.
     *
     * <p>Kept apart from {@link #lastSeconds()} because coasting must not
     * refresh it. If it did, a thumb could coast indefinitely: every frame
     * would look like it had been seen one frame ago, and the tolerance that
     * is supposed to end the coast would never be reached.
     */
    public double lastMeasuredSeconds() {
        return lastMeasuredSeconds;
    }

    /** Current speed in pixels per second. */
    public double speed() {
        return Math.hypot(velocityX, velocityY);
    }

    /**
     * Where this thumb should be at the given time, carrying on at its last
     * known velocity. Returns the last known point if there is no velocity yet,
     * and null if the target has never been seen.
     */
    public Coordinate predictAt(double seconds) {
        if (!seen) {
            return null;
        }
        double elapsed = seconds - lastSeconds;
        if (elapsed <= 0) {
            return lastPoint;
        }
        return new Coordinate(
                (int) Math.round(lastPoint.x() + velocityX * elapsed),
                (int) Math.round(lastPoint.y() + velocityY * elapsed));
    }

    /**
     * Takes a new measurement as true and updates the velocity from it.
     */
    public void accept(Coordinate point, double seconds) {
        if (point == null) {
            throw new NullPointerException("Point cannot be null.");
        }
        if (seen) {
            double elapsed = seconds - lastSeconds;
            if (elapsed > 0) {
                double measuredX = (point.x() - lastPoint.x()) / elapsed;
                double measuredY = (point.y() - lastPoint.y()) / elapsed;
                velocityX = smoothing * velocityX + (1 - smoothing) * measuredX;
                velocityY = smoothing * velocityY + (1 - smoothing) * measuredY;
                if (Math.hypot(velocityX, velocityY) >= SIGNIFICANT_SPEED) {
                    momentumX = velocityX;
                    momentumY = velocityY;
                }
            }
        }
        lastPoint = point;
        lastSeconds = seconds;
        lastMeasuredSeconds = seconds;
        seen = true;
    }

    /**
     * Moves to the predicted position without new evidence, keeping the
     * velocity that got it there.
     *
     * <p>The velocity is deliberately not updated: coasting on a prediction and
     * then measuring velocity from that same prediction would let the thumb
     * accelerate away on nothing but its own guesses.
     */
    public void coast(double seconds) {
        if (!seen) {
            return;
        }
        Coordinate predicted = predictAt(seconds);
        lastPoint = predicted;
        lastSeconds = seconds;
    }

    /**
     * Where this thumb should be, falling back on the direction it was last
     * travelling in when it is currently stationary.
     *
     * <p>This is what matching uses, and the fallback is the whole reason it
     * exists. Thumbs pressed together in a pin stop moving, so their measured
     * velocities decay to nothing; when they come apart there is then no
     * momentum left to say which tip is whose, and the choice becomes a coin
     * flip. Remembering the last real direction of travel carries identity
     * across the still interval.
     *
     * <p>It is not a cure. A long enough dwell, or one the thumbs leave in a
     * direction unrelated to how they entered it, will still break identity --
     * and that is a wrong position rather than a wrong winner, because a long
     * motionless dwell is a pin and a pin is decided by y-ordering.
     */
    public Coordinate predictWithMomentumAt(double seconds) {
        if (!seen) {
            return null;
        }
        double elapsed = seconds - lastSeconds;
        if (elapsed <= 0) {
            return lastPoint;
        }
        boolean stationary = Math.hypot(velocityX, velocityY) < SIGNIFICANT_SPEED;
        double useX = stationary ? momentumX : velocityX;
        double useY = stationary ? momentumY : velocityY;
        return new Coordinate(
                (int) Math.round(lastPoint.x() + useX * elapsed),
                (int) Math.round(lastPoint.y() + useY * elapsed));
    }

    /** The last direction of travel worth remembering, in pixels per second. */
    public double momentumSpeed() {
        return Math.hypot(momentumX, momentumY);
    }

    /** Forgets the history, so the next measurement starts a fresh track. */
    public void reset() {
        seen = false;
        lastPoint = null;
        velocityX = 0;
        velocityY = 0;
        momentumX = 0;
        momentumY = 0;
    }
}
