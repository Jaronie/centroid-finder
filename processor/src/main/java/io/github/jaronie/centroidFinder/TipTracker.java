package io.github.jaronie.centroidFinder;

/**
 * Turns per-frame tip measurements into two continuous tracks.
 *
 * <p>Three jobs, in order:
 *
 * <ol>
 *   <li><b>Labelling.</b> Which measured tip belongs to which player. This is
 *       decided here, not by the tip finder, and the reason is worth stating
 *       because it contradicts the first reading of the guide.</li>
 *   <li><b>Jump rejection.</b> A tip that moves faster than a thumb can is not
 *       believed; the predicted position is reported instead, marked
 *       {@link TipSource#PREDICTED}.</li>
 *   <li><b>Bookkeeping.</b> Choosing between SPLIT, MERGED, PREDICTED and
 *       MISSING for every frame, so the CSV says how each number was arrived
 *       at.</li>
 * </ol>
 *
 * <h2>Why labelling lives here</h2>
 *
 * <p>{@link ThumbTipFinder} labels its two tips by geodesic ownership: a pixel
 * belongs to whichever anchor reaches it in fewer steps. That is correct while
 * the thumbs are apart, and it is measurably wrong when they cross. Three
 * experiments on synthetic crossings showed why:
 *
 * <ul>
 *   <li>Ownership assigns a tip by which side of the frame it is on, not by
 *       which hand it grows from. Once P1's thumb leans past the midline,
 *       P2's anchor genuinely does reach it first, and the labels swap.</li>
 *   <li>The swap is <em>smooth</em> -- measured per-frame movement through a
 *       crossing stays at 1-4 pixels -- so there is no jump for rule 2 to
 *       catch. Jump rejection alone does not save it.</li>
 *   <li>Nothing in the silhouette can fix it per frame. Thinning the mask at a
 *       crossing produces a Y, not an X: the thumbs' bases are closer together
 *       than the thumbs are wide, so their lower halves merge into one trunk,
 *       and a Y does not record which branch joins which hand.</li>
 * </ul>
 *
 * <p>What does work is momentum. The finder's two tips are treated as
 * <em>unlabelled</em> candidates, and each frame the tracker tries both
 * pairings against where the two thumbs were predicted to be, taking whichever
 * fits better. On a synthetic crossing this held identity through 17 of 17
 * frames at 5 degrees per frame, and through crossings as fast as 30 degrees
 * per frame; it also correctly declines to swap when the thumbs approach and
 * then retreat without crossing.
 *
 * <p>The known gap, also measured: thumbs that park together motionless for
 * about ten frames and then separate. Velocity has decayed by then and the
 * choice is a coin flip. {@link #config} mitigates it by holding velocity
 * through a merge rather than letting it decay, but a long enough dwell will
 * still break identity. A long motionless dwell is a pin, and during a pin the
 * y-ordering that decides the verdict barely moves whichever way the labels
 * fall -- so this degrades into a wrong position rather than a wrong winner.
 */
public final class TipTracker {

    /**
     * Tuning for the tracker. All distances in pixels, all times in seconds, so
     * the same values hold at any frame rate or scale.
     *
     * @param maxSpeed          fastest a tip may move before the measurement is
     *                          rejected, in pixels per second
     * @param missingTolerance  how long to keep coasting on prediction before
     *                          giving up and reporting MISSING
     * @param velocitySmoothing how much of the previous velocity to keep, 0 to 1
     */
    public record Config(double maxSpeed, double missingTolerance, double velocitySmoothing) {

        public Config {
            if (maxSpeed <= 0) {
                throw new IllegalArgumentException("Max speed must be positive: " + maxSpeed);
            }
            if (missingTolerance < 0) {
                throw new IllegalArgumentException("Missing tolerance cannot be negative: " + missingTolerance);
            }
            if (velocitySmoothing < 0 || velocitySmoothing > 1) {
                throw new IllegalArgumentException("Smoothing must be between 0 and 1: " + velocitySmoothing);
            }
        }

        /**
         * Starting values, to be replaced by measured ones in wave 4. 900 px/s
         * is roughly a third of a 568-wide frame per second, which is faster
         * than a thumb moves and slower than a tracking error.
         */
        public static Config defaults() {
            return new Config(900, 0.30, TrackedTarget.DEFAULT_SMOOTHING);
        }
    }

    private final Config config;
    private final TrackedTarget p1;
    private final TrackedTarget p2;

    public TipTracker() {
        this(Config.defaults());
    }

    public TipTracker(Config config) {
        if (config == null) {
            throw new NullPointerException("Config cannot be null.");
        }
        this.config = config;
        this.p1 = new TrackedTarget(Anchor.P1, config.velocitySmoothing());
        this.p2 = new TrackedTarget(Anchor.P2, config.velocitySmoothing());
    }

    public TrackedTarget p1() {
        return p1;
    }

    public TrackedTarget p2() {
        return p2;
    }

    public Config config() {
        return config;
    }

    /**
     * Advances both tracks by one frame.
     *
     * @param seconds    the frame's timestamp
     * @param candidates the finder's two tips, treated as unlabelled, or null
     *                   when the frame yielded nothing
     * @param separate   whether the hands were two separate components this
     *                   frame, which is the difference between SPLIT and MERGED
     * @return both tips, labelled, one row's worth of CSV
     */
    public FrameTips update(double seconds, ThumbTipFinder.Tips candidates, boolean separate) {
        if (candidates == null) {
            return new FrameTips(seconds, coastOrMiss(p1, seconds), coastOrMiss(p2, seconds));
        }

        Coordinate a = candidates.p1().point();
        Coordinate b = candidates.p2().point();

        Coordinate forP1;
        Coordinate forP2;
        if (p1.hasHistory() && p2.hasHistory()) {
            // Both pairings, scored against where the thumbs were predicted to
            // be. This is the line that survives a crossing.
            Coordinate predicted1 = p1.predictWithMomentumAt(seconds);
            Coordinate predicted2 = p2.predictWithMomentumAt(seconds);
            double straight = distance(predicted1, a) + distance(predicted2, b);
            double swapped = distance(predicted1, b) + distance(predicted2, a);
            forP1 = straight <= swapped ? a : b;
            forP2 = straight <= swapped ? b : a;
        } else {
            // Nothing to predict from yet, so trust the finder's geodesic
            // labels. They are reliable while the thumbs are apart, which is
            // what the first frame of a game looks like.
            forP1 = a;
            forP2 = b;
        }

        TipSource measured = separate ? TipSource.SPLIT : TipSource.MERGED;
        return new FrameTips(seconds,
                resolve(p1, forP1, seconds, measured),
                resolve(p2, forP2, seconds, measured));
    }

    /**
     * Accepts a measurement, or rejects it as too fast a move and coasts instead.
     */
    private TipResult resolve(TrackedTarget target, Coordinate measured, double seconds,
                              TipSource source) {
        if (target.hasHistory()) {
            double elapsed = seconds - target.lastSeconds();
            double allowed = config.maxSpeed() * Math.max(elapsed, 0);
            if (elapsed > 0 && distance(target.lastPoint(), measured) > allowed) {
                return coastOrMiss(target, seconds);
            }
        }

        // Velocity is learned on every believed measurement, merged or not:
        // in a real game the hands are one blob almost continuously, so a rule
        // that stopped learning during a merge would stop learning at all. The
        // dwell problem is handled by remembering momentum, not by freezing it.
        target.accept(measured, seconds);
        return new TipResult(target.player(), measured, source);
    }

    /**
     * Reports the predicted position while that is still recent enough to
     * believe, and MISSING once it is not.
     */
    private TipResult coastOrMiss(TrackedTarget target, double seconds) {
        if (!target.hasHistory()) {
            return TipResult.missing(target.player());
        }
        if (seconds - target.lastMeasuredSeconds() > config.missingTolerance()) {
            return TipResult.missing(target.player());
        }
        Coordinate predicted = target.predictAt(seconds);
        target.coast(seconds);
        return new TipResult(target.player(), predicted, TipSource.PREDICTED);
    }

    private static double distance(Coordinate a, Coordinate b) {
        return Math.hypot(a.x() - b.x(), a.y() - b.y());
    }
}
