package io.github.jaronie.centroidFinder;

/**
 * A length unit measured from the footage, so thresholds stop being tied to one
 * camera.
 *
 * <p>Every distance parameter in section 5 of the guide was picked on a
 * 568x320 clip: {@code leadMargin=12px}, {@code pinDistance=40px},
 * {@code maxSpeed=900px/s}. The wave 4 footage is 1080x1920, where the same
 * real movement covers roughly three times as many pixels, so those numbers are
 * about a third of what they should be -- a lead opens on noise and no jump is
 * ever rejected. Scaling by frame size would fix only that one clip; it would
 * still be wrong for a camera held closer or further away.
 *
 * <p>So the unit is the **width of an arm where it crosses the crop border**,
 * which {@link AnchorLocator} already computes: an anchor is exactly that run
 * of border pixels, and {@link Anchor#size()} is how many there are. It scales
 * with resolution and with how much of the frame the hands fill, which is what
 * the thresholds actually care about. A thumb is a known fraction of an arm,
 * whatever the camera is doing.
 *
 * <p>The fractions below are deliberately round. They are a starting point
 * calibrated so that on the original 568x320 clip they reproduce roughly the
 * hand-picked values, and section 5 of the guide still owns the tuned numbers.
 * Anything given explicitly on the command line wins over them.
 */
public record LengthScale(double armWidth) {

    /** A lead must open by about a sixth of an arm's width to count. */
    public static final double LEAD_MARGIN_FRACTION = 0.15;

    /** Thumbs within about one arm width horizontally are in contact. */
    public static final double PIN_DISTANCE_FRACTION = 1.0;

    /** A thumb moving faster than this many arm widths per second is a glitch. */
    public static final double MAX_SPEED_FRACTION = 12.0;

    /**
     * Used when no anchors could be measured -- an empty clip, or a crop the
     * arms never reach. Deliberately the value the old 568x320 default implies,
     * so behaviour is unchanged rather than unpredictable.
     */
    public static final double FALLBACK_ARM_WIDTH = 75.0;

    public LengthScale {
        if (!(armWidth > 0) || Double.isInfinite(armWidth)) {
            throw new IllegalArgumentException("Arm width must be positive, was " + armWidth);
        }
    }

    /** The fallback scale, for when nothing could be measured. */
    public static LengthScale fallback() {
        return new LengthScale(FALLBACK_ARM_WIDTH);
    }

    /**
     * The scale implied by one frame's anchors: the mean of the two arms,
     * because the two players are rarely the same size and either one alone
     * would bias every threshold toward that player.
     */
    public static LengthScale of(AnchorLocator.Anchors anchors) {
        if (anchors == null) {
            return fallback();
        }
        double mean = (anchors.p1().size() + anchors.p2().size()) / 2.0;
        return mean > 0 ? new LengthScale(mean) : fallback();
    }

    public double leadMargin()  { return armWidth * LEAD_MARGIN_FRACTION; }

    public double pinDistance() { return armWidth * PIN_DISTANCE_FRACTION; }

    public double maxSpeed()    { return armWidth * MAX_SPEED_FRACTION; }

    /**
     * This scale expressed in source pixels, given the scale frames were
     * decoded at.
     *
     * <p>Anchors are measured on the decoded frame, but the referee works in
     * source coordinates -- {@link MultiTargetPipeline} converts tips back
     * before judging them. A unit measured at {@code --scale=0.5} is half the
     * size of the same arm in the source, so it has to be converted or every
     * threshold silently halves when the scale changes.
     */
    public LengthScale toSourcePixels(double decodeScale) {
        if (!(decodeScale > 0) || decodeScale == 1.0) {
            return this;
        }
        return new LengthScale(armWidth / decodeScale);
    }
}
