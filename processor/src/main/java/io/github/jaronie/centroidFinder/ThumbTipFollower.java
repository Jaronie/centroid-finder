package io.github.jaronie.centroidFinder;

import java.util.List;

/**
 * Finds each thumb tip again every frame, near where it was last time.
 *
 * <p>The tip is the foreground pixel, inside a small box around the last
 * position, that is farthest from the middle of the hands. That works whichever
 * way the thumb points -- up when it is winning, down when it is being pinned,
 * sideways in between -- which is the whole reason it is defined this way
 * rather than as the highest point.
 *
 * <p>Nothing about the thumb's appearance is remembered, only where it was. A
 * bad frame costs that frame and nothing else, so the position cannot drift:
 * there is no template to go stale and no error to accumulate. That is the
 * failure that killed {@link ThumbPointTracker}, where a patch matched its way
 * across the frame onto the other player's side while reporting high
 * confidence the whole time.
 *
 * <p>If there is no foreground in the box at all, the thumb is reported
 * missing -- it is covered by the other one, which is what a pin is.
 */
public final class ThumbTipFollower {

    /** How far around the predicted position to look. */
    public static final int DEFAULT_SEARCH_RADIUS = 22;

    /** Closer than this and the two tips are taken to be on the same thumb. */
    public static final int DEFAULT_MIN_SEPARATION = 6;

    /** How much of the new velocity is kept each frame. */
    public static final double DEFAULT_SMOOTHING = 0.5;

    public record Config(int searchRadius, int minSeparation, double smoothing) {
        public Config {
            if (searchRadius < 1) {
                throw new IllegalArgumentException("Search radius must be positive: " + this);
            }
            if (minSeparation < 0) {
                throw new IllegalArgumentException("Separation cannot be negative: " + this);
            }
            if (smoothing < 0 || smoothing > 1) {
                throw new IllegalArgumentException("Smoothing must be in [0,1]: " + this);
            }
        }

        public static Config defaults() {
            return new Config(DEFAULT_SEARCH_RADIUS, DEFAULT_MIN_SEPARATION, DEFAULT_SMOOTHING);
        }
    }

    private static final class Thumb {
        final String player;
        double x, y;
        double previousX, previousY;
        double velocityX, velocityY;
        double lastSeconds;
        boolean found;
        int lostFrames;

        Thumb(String player) {
            this.player = player;
        }
    }

    private final Config config;
    private final Thumb p1 = new Thumb(Anchor.P1);
    private final Thumb p2 = new Thumb(Anchor.P2);
    private boolean started;

    public ThumbTipFollower(Config config) {
        this.config = config == null ? Config.defaults() : config;
    }

    /** Takes the two clicked tips, in mask-local coordinates. */
    public void start(Coordinate p1Tip, Coordinate p2Tip, double seconds) {
        p1.x = p1Tip.x();
        p1.y = p1Tip.y();
        p2.x = p2Tip.x();
        p2.y = p2Tip.y();
        p1.lastSeconds = p2.lastSeconds = seconds;
        p1.found = p2.found = true;
        started = true;
    }

    /** Re-finds both tips in this frame. Tips come back in full-frame coordinates. */
    public FrameTips update(BinaryMask mask, double seconds) {
        if (!started) {
            throw new IllegalStateException("start(...) must be called before update(...)");
        }
        Coordinate centre = middleOfTheHands(mask);
        if (centre == null) {
            return new FrameTips(seconds,
                    TipResult.missing(Anchor.P1), TipResult.missing(Anchor.P2));
        }

        p1.previousX = p1.x; p1.previousY = p1.y;
        p2.previousX = p2.x; p2.previousY = p2.y;
        locate(p1, p2, mask, centre, seconds);
        locate(p2, p1, mask, centre, seconds);
        separate();

        return new FrameTips(seconds, report(p1, mask), report(p2, mask));
    }

    private void locate(Thumb thumb, Thumb other, BinaryMask mask, Coordinate centre, double seconds) {
        double dt = Math.max(0, seconds - thumb.lastSeconds);
        // Only lead the search while the thumb is being seen. Extrapolating
        // velocity across a gap sends the box further away every frame the
        // thumb stays hidden, until it leaves the frame and never comes back.
        // Search around where it was last seen. Leading the box by velocity
        // blew up on real footage: two frames 7ms apart gave a velocity of
        // thousands of pixels a second and threw the box across the frame.
        // The box is already wide enough for how far a thumb moves per frame.
        int predictedX = (int) Math.round(thumb.x);
        int predictedY = (int) Math.round(thumb.y);

        // While lost, look further each frame: the thumb kept moving
        // while it was hidden, so it is no longer where it vanished.
        int radius = Math.min(config.searchRadius() * 6,
                config.searchRadius() * (1 + thumb.lostFrames));
        long best = -1;
        int bestX = 0, bestY = 0;
        for (int y = predictedY - radius; y <= predictedY + radius; y++) {
            for (int x = predictedX - radius; x <= predictedX + radius; x++) {
                if (x < 0 || y < 0 || x >= mask.width() || y >= mask.height()) continue;
                if (!mask.isForeground(x, y)) continue;
                // Stay on this thumb's side: only pixels nearer to where this
                // thumb was than to where the other one was. Without this,
                // whichever thumb is taller wins both boxes when they are
                // close, and the two points end up on the same thumb.
                double ownX = x - thumb.previousX, ownY = y - thumb.previousY;
                double otherX = x - other.previousX, otherY = y - other.previousY;
                if (ownX * ownX + ownY * ownY > otherX * otherX + otherY * otherY) continue;
                // The highest point in the box. A pinned thumb is pressed
                // down onto the other player's knuckles -- lower than before,
                // but still the top of the shape where it is -- so within its
                // own small box the highest point is the tip whether it is
                // raised or pinned. Plain distance from the hands slid down
                // the forearm on real footage; |dy| either way sank to the
                // underside of the fists. Ties go to the point nearest the
                // last position.
                long reach = (long) (mask.height() - y) * 4096
                        - (long) Math.abs(x - (int) Math.round(thumb.x));
                if (reach > best) {
                    best = reach;
                    bestX = x;
                    bestY = y;
                }
            }
        }

        if (best < 0) {
            thumb.found = false;      // nothing there: covered, or gone
            thumb.lostFrames++;
            return;
        }
        thumb.lostFrames = 0;
        if (dt > 0) {
            double smoothing = config.smoothing();
            thumb.velocityX = (1 - smoothing) * thumb.velocityX + smoothing * (bestX - thumb.x) / dt;
            thumb.velocityY = (1 - smoothing) * thumb.velocityY + smoothing * (bestY - thumb.y) / dt;
        }
        thumb.x = bestX;
        thumb.y = bestY;
        thumb.found = true;
        thumb.lastSeconds = seconds;
    }

    /**
     * Two tips on the same spot cannot both be right, and when they are this
     * close it is because one thumb is on top of the other. The one that was
     * HIGHER last frame is the one still visible -- that is what being on top
     * means -- so the other is the one reported missing.
     */
    private void separate() {
        if (!p1.found || !p2.found) {
            return;
        }
        if (Math.hypot(p1.x - p2.x, p1.y - p2.y) >= config.minSeparation()) {
            return;
        }
        Thumb under = p1.y <= p2.y ? p2 : p1;   // y grows downward: smaller y is on top
        under.found = false;
        under.lostFrames++;
        // Put it back where it was. Left on the other thumb it would find that
        // thumb again next frame, lose the merge again, and never get back to
        // its own -- which is what happened on p1_win.
        under.x = under.previousX;
        under.y = under.previousY;
    }

    private static TipResult report(Thumb thumb, BinaryMask mask) {
        if (!thumb.found) {
            return TipResult.missing(thumb.player);
        }
        return new TipResult(thumb.player,
                mask.toFullFrame(new Coordinate((int) Math.round(thumb.x),
                        (int) Math.round(thumb.y))),
                TipSource.MERGED);
    }

    /**
     * The middle of the hands, which the tips are measured away from.
     *
     * <p>Recomputed every frame on purpose: people lower their arms as they
     * play, and on the recorded clips the hands sink hundreds of pixels down
     * the frame. Anything fixed to the frame rather than to the hands drifts
     * out from under the measurement.
     */
    private static Coordinate middleOfTheHands(BinaryMask mask) {
        long sumX = 0, sumY = 0, count = 0;
        for (int y = 0; y < mask.height(); y++) {
            for (int x = 0; x < mask.width(); x++) {
                if (mask.isForeground(x, y)) {
                    sumX += x;
                    sumY += y;
                    count++;
                }
            }
        }
        return count == 0 ? null : new Coordinate((int) (sumX / count), (int) (sumY / count));
    }

    /** Whether each thumb was found in the most recent frame. */
    public boolean found(String player) {
        return (Anchor.P1.equals(player) ? p1 : p2).found;
    }

    /** Convenience for callers holding a list of candidate starting points. */
    public static Coordinate farthestFrom(List<Coordinate> pixels, Coordinate from) {
        Coordinate best = null;
        long bestReach = -1;
        for (Coordinate pixel : pixels) {
            long dx = pixel.x() - from.x(), dy = pixel.y() - from.y();
            long reach = dx * dx + dy * dy;
            if (reach > bestReach) {
                bestReach = reach;
                best = pixel;
            }
        }
        return best;
    }
}
