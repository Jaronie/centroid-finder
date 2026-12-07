package io.github.jaronie.centroidFinder;

/**
 * The thumb-war state machine: lead (with hysteresis), pin, win.
 *
 * <p>Pure logic over one FrameTips at a time. No video, no I/O. Every timer
 * uses frame timestamps, never frame counts, so behavior is the same at any
 * FPS and any --scale. y grows downward, so the leading thumb has the smaller y.
 *
 * <p>Stateful: one instance per run.
 */
public final class ThumbWarReferee implements GameReferee {

    /**
     * @param pinLine          y below which a pin can be declared (full-frame px).
     *                         Use Double.POSITIVE_INFINITY for "no pin line": no pin can start.
     * @param pinDistance      max HORIZONTAL gap between the tips for a pin;
     *                         vertical stacking is tested separately, against
     *                         leadMargin, so that thumbs side by side at the
     *                         same height are not mistaken for a pin
     * @param pinHoldSeconds   how long a pin must hold to win
     * @param leadMargin       y gap at which a lead OPENS; it is kept until the gap
     *                         falls below half of this, so a near-tie cannot flicker
     * @param missingTolerance how long a missing tip reuses its last position;
     *                         past that, the state freezes
     */
    public record Config(double pinLine, double pinDistance, double pinHoldSeconds,
                         double leadMargin, double missingTolerance, boolean pinOnlyWhenCovered) {
        public Config {
            if (pinDistance < 0 || pinHoldSeconds < 0 || leadMargin <= 0 || missingTolerance < 0) {
                throw new IllegalArgumentException("Invalid referee config: " + this);
            }
        }

        public Config(double pinLine, double pinDistance, double pinHoldSeconds,
                      double leadMargin, double missingTolerance) {
            this(pinLine, pinDistance, pinHoldSeconds, leadMargin, missingTolerance, false);
        }

        /**
         * The same settings, but a pin is only ever declared while one thumb
         * is reported covered. For a tracker that reports a thumb pressed down
         * onto its own hand as covered: one thumb merely being lower than the
         * other is then a lead, never a pin, however long it lasts.
         */
        public Config pinningOnlyWhenCovered() {
            return new Config(pinLine, pinDistance, pinHoldSeconds, leadMargin, missingTolerance, true);
        }
        double leadRelease() { return leadMargin / 2; }

        /**
         * Starting values for everything but {@code pinLine}, which is the one
         * parameter that cannot be guessed: it is an absolute y in the source
         * frame, so it depends on where in the shot the hands are.
         *
         * <p>These are **not** tuned. They are the values
         * {@code processor/src/test/resources/thumbwar/sample-tracks.csv} is
         * authored against, which makes them a defensible place to start and
         * nothing more. Section 5 of {@code guide.md} replaces them in wave 4
         * from real footage; until then a run that depends on them should say
         * so, which is why {@code ThumbWarApp} prints what it used.
         *
         * <p>{@code missingTolerance} has no CLI flag in the frozen section 3.2
         * contract, so this is the only place it comes from.
         */
        public static Config startingPoint(double pinLine) {
            return new Config(pinLine, DEFAULT_PIN_DISTANCE, DEFAULT_PIN_HOLD,
                    DEFAULT_LEAD_MARGIN, DEFAULT_MISSING_TOLERANCE);
        }
    }

    /** How close the tips must be to count as a pin, in source pixels. */
    public static final int DEFAULT_PIN_DISTANCE = 40;

    /** Seconds a pin must hold to win -- the classic "1, 2, 3, 4" count. */
    public static final double DEFAULT_PIN_HOLD = 3.0;

    /** The y gap at which a lead opens, in source pixels. */
    public static final int DEFAULT_LEAD_MARGIN = 12;

    /** How long a missing tip reuses its last position before the state freezes. */
    public static final double DEFAULT_MISSING_TOLERANCE = 0.25;

    private enum Side { NONE, P1, P2 }

    private record Point(double x, double y) {}

    /** Last known position of one tip, and since when it has been missing. */
    private static final class Memory {
        Point last;
        double missingSince = Double.NaN;

        /** Record what this frame showed. {@code last} is kept either way. */
        void note(Point seen, double t) {
            if (seen != null) {
                last = seen;
                missingSince = Double.NaN;
            } else if (Double.isNaN(missingSince)) {
                missingSince = t;
            }
        }

        /** The position to use, or null once the gap is too long to coast. */
        Point within(Point seen, double t, double tolerance) {
            if (seen != null) return seen;
            return (last != null && t - missingSince <= tolerance) ? last : null;
        }
    }

    private final Config cfg;
    private final Memory m1 = new Memory();
    private final Memory m2 = new Memory();

    private Side lead = Side.NONE;
    private Side pinner = Side.NONE;
    private Side winner = Side.NONE;
    private double pinStart;
    private double freezeStart = Double.NaN;
    private GameState current = GameState.NEUTRAL;

    public ThumbWarReferee(Config cfg) {
        if (cfg == null) throw new NullPointerException("Config is required.");
        this.cfg = cfg;
    }

    @Override
    public GameState judge(FrameTips tips) {
        if (winner != Side.NONE) return current; // terminal

        double t = tips.seconds();
        Point seen1 = observe(tips.p1());
        Point seen2 = observe(tips.p2());
        m1.note(seen1, t);
        m2.note(seen2, t);

        // Either tip may be coasted on its last position for a short while.
        Point a = m1.within(seen1, t, cfg.missingTolerance());
        Point b = m2.within(seen2, t, cfg.missingTolerance());

        if (seen1 == null && seen2 == null) {
            // Nothing visible at all: a broken mask, or both hands gone. No
            // evidence either way, so coast while that is still fresh and
            // then hold the state and stop the clock.
            return a == null || b == null ? freeze(t) : evaluate(a, b, t);
        }

        if (seen1 == null || seen2 == null) {
            // Exactly one thumb visible. The other being invisible is not an
            // absence of evidence -- a thumb vanishes because something is on
            // top of it, and the only thing in a position to be on top of it
            // is the other thumb. So if it was last seen in contact with the
            // visible one and low, it is being pinned BY it, and the hold
            // clock must keep running. Freezing here is why a pin could never
            // complete: the pinned thumb is hidden for exactly as long as the
            // pin lasts, which is exactly the interval being timed.
            boolean firstVisible = seen1 != null;
            Point visible = firstVisible ? seen1 : seen2;
            Point lastLost = firstVisible ? m2.last : m1.last;
            // In covered-only mode the tracker has already decided that the
            // hidden thumb is underneath the visible one, so trust it. The
            // check below looks at where the hidden thumb was LAST SHOWN,
            // and with a tracker that hides a thumb as soon as both are down,
            // that can be from seconds earlier when it was still raised --
            // on p3_wins_p1 it was, and no pin ever started.
            if (cfg.pinOnlyWhenCovered() || coveredBy(lastLost, visible)) {
                return pinBy(firstVisible ? Side.P1 : Side.P2, t);
            }
            // Not covered -- it left the frame, or the mask dropped it
            // somewhere unrelated. Coast on its last position if that is still
            // fresh, otherwise there is nothing to judge.
            return a == null || b == null ? freeze(t) : evaluate(a, b, t);
        }

        return evaluate(seen1, seen2, t);
    }

    /** Hold the state and stop the clock; nothing here is evidence. */
    private GameState freeze(double t) {
        if (Double.isNaN(freezeStart)) freezeStart = t;
        return current;
    }

    private void thaw(double t) {
        if (!Double.isNaN(freezeStart)) {
            // The frozen stretch does not count toward the hold.
            if (pinner != Side.NONE) pinStart += t - freezeStart;
            freezeStart = Double.NaN;
        }
    }

    /**
     * Was the lost thumb last seen underneath the visible one, close enough to
     * be touching it and low enough to be a pin?
     *
     * <p>This is what separates "covered" from "gone". A thumb that leaves the
     * frame was last seen away from the other one, or high, or both; a thumb
     * that is being pinned was last seen pressed against it near the bottom.
     * {@code hide.MOV} is the clip that must not pass this test.
     */
    private boolean coveredBy(Point lost, Point visible) {
        if (lost == null || visible == null) {
            return false;
        }
        boolean low = lost.y() > cfg.pinLine() && visible.y() > cfg.pinLine();
        boolean touching = Math.abs(lost.x() - visible.x()) <= cfg.pinDistance();
        boolean underneath = lost.y() >= visible.y() - cfg.leadMargin();
        return low && touching && underneath;
    }

    /** The named side is pinning right now; start or continue its clock. */
    private GameState pinBy(Side side, double t) {
        thaw(t);
        lead = side;                       // it is demonstrably on top
        if (pinner != side) {
            pinner = side;
            pinStart = t;
        }
        if (t - pinStart >= cfg.pinHoldSeconds()) {
            winner = pinner;
        }
        return current = stateNow();
    }

    /** Both positions are usable: the ordinary case. */
    private GameState evaluate(Point a, Point b, double t) {
        thaw(t);

        boolean below = a.y() > cfg.pinLine() && b.y() > cfg.pinLine();
        // A pin is one thumb STACKED ON another, so it is tested as two
        // separate things. Plain euclidean closeness cannot tell a pin from a
        // stalemate: thumbs held side by side at the same height are just as
        // "near" as thumbs pressed one on top of the other, and on the wave 4
        // footage that let a clip of two thumbs standing straight up be
        // declared a win. Horizontal closeness says the thumbs are in contact;
        // vertical separation says one is on top of the other.
        boolean sideBySide = Math.abs(a.x() - b.x()) <= cfg.pinDistance();
        boolean stacked = Math.abs(a.y() - b.y()) >= cfg.leadMargin();

        // The other face of occlusion. When the pinning thumb covers the
        // pinned one, the finder returns the nearest VISIBLE point of the
        // pinned thumb -- which is the same place -- so instead of going
        // missing, the two tips land on top of each other. That is not two
        // thumbs that happen to be near each other; it is one thumb being
        // reported twice, and it means the same thing as the missing case.
        boolean collapsed = Math.abs(a.x() - b.x()) <= cfg.leadMargin()
                && Math.abs(a.y() - b.y()) <= cfg.leadMargin();

        // A collapsed pair carries no usable gap, so it must not be allowed to
        // move the lead -- least of all to erase it moments before the pin it
        // is about to prove.
        if (!collapsed) {
            updateLead(b.y() - a.y()); // positive: P1 is higher
        }
        if (cfg.pinOnlyWhenCovered()) {
            // Both thumbs are showing, so neither is pressed down: any pin is
            // over, and none starts from the shape of the two tips alone.
            pinner = Side.NONE;
            return current = stateNow();
        }

        // A pin looks like one of two things: the stack, while the pinned
        // thumb is still visible beneath the other, or the collapse, once it
        // is not. Both count, and nothing else does -- two thumbs that are
        // level and clearly apart have escaped, which is how a pin ends
        // without the hands separating.
        boolean pinShape = below && sideBySide && (stacked || collapsed);
        // Holding a pin needs only half the gap that starting one does, the
        // same two-threshold rule the lead uses. On real footage the gap
        // during a pin hovers right around leadMargin, so with one threshold
        // it dipped under every few frames and each dip reset the hold clock:
        // p3_wins_p1 was pinning from 0.8s to the end and never won. A clean
        // escape -- rising above the line, coming apart, levelling right out
        // -- still drops well below half and ends the pin at once.
        boolean stillStacked = Math.abs(a.y() - b.y()) >= cfg.leadRelease();
        boolean holdShape = below && sideBySide && (stillStacked || collapsed);

        if (pinner != Side.NONE && (!holdShape || lead != pinner)) {
            pinner = Side.NONE; // pin broken, timer resets
        }
        if (pinner == Side.NONE && lead != Side.NONE && pinShape) {
            pinner = lead;
            pinStart = t;
        }
        if (pinner != Side.NONE && t - pinStart >= cfg.pinHoldSeconds()) {
            winner = pinner;
        }

        return current = stateNow();
    }

    /** Opens at leadMargin, holds until the gap drops below leadRelease. */
    private void updateLead(double d) {
        if (d >= cfg.leadMargin()) {
            lead = Side.P1;
        } else if (d <= -cfg.leadMargin()) {
            lead = Side.P2;
        } else if (pinner == Side.NONE) {
            // During a pin the tips are close, so a small gap is normal there:
            // only a full flip may end it, never a drift toward neutral.
            if (lead == Side.P1 && d < cfg.leadRelease()) lead = Side.NONE;
            if (lead == Side.P2 && -d < cfg.leadRelease()) lead = Side.NONE;
        }
    }

    private GameState stateNow() {
        if (winner == Side.P1) return GameState.P1_WINS;
        if (winner == Side.P2) return GameState.P2_WINS;
        if (pinner == Side.P1) return GameState.P1_PINNING;
        if (pinner == Side.P2) return GameState.P2_PINNING;
        if (lead == Side.P1) return GameState.P1_LEADING;
        if (lead == Side.P2) return GameState.P2_LEADING;
        return GameState.NEUTRAL;
    }

    /** ADAPT: the only place that reads TipResult. Null means "no usable position". */
    private static Point observe(TipResult tip) {
        if (tip.isMissing()) return null;
        return new Point(tip.point().x(), tip.point().y());
    }
}