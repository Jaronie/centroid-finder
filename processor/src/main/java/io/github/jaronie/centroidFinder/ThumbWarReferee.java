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
                         double leadMargin, double missingTolerance) {
        public Config {
            if (pinDistance < 0 || pinHoldSeconds < 0 || leadMargin <= 0 || missingTolerance < 0) {
                throw new IllegalArgumentException("Invalid referee config: " + this);
            }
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

        Point resolve(Point seen, double t, double tolerance) {
            if (seen != null) {
                last = seen;
                missingSince = Double.NaN;
                return seen;
            }
            if (Double.isNaN(missingSince)) missingSince = t;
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
        Point a = m1.resolve(observe(tips.p1()), t, cfg.missingTolerance());
        Point b = m2.resolve(observe(tips.p2()), t, cfg.missingTolerance());

        if (a == null || b == null) {
            // Missing past tolerance: keep the state, don't advance the timers.
            if (Double.isNaN(freezeStart)) freezeStart = t;
            return current;
        }
        if (!Double.isNaN(freezeStart)) {
            // The frozen stretch does not count toward the hold.
            if (pinner != Side.NONE) pinStart += t - freezeStart;
            freezeStart = Double.NaN;
        }

        updateLead(b.y() - a.y()); // positive: P1 is higher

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

        boolean pinShape = below && sideBySide && stacked;
        if (pinner != Side.NONE && (!pinShape || lead != pinner)) {
            pinner = Side.NONE; // pin broken, timer resets
        }
        if (pinner == Side.NONE && lead != Side.NONE && pinShape) {
            pinner = lead;
            pinStart = t;
        }
        if (pinner != Side.NONE && t - pinStart >= cfg.pinHoldSeconds()) {
            winner = pinner;
        }

        current = stateNow();
        return current;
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