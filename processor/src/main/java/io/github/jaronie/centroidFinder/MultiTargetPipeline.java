package io.github.jaronie.centroidFinder;

import java.io.IOException;

/**
 * For every frame: validate, binarize and crop, find the two arms, find the two
 * thumb tips, track them, and write one row.
 *
 * <p>The multi-target counterpart of {@link VideoPipeline}, built beside it
 * rather than inside it -- that pipeline is tested and the existing app depends
 * on it.
 *
 * <p>Like that pipeline, this one writes <em>exactly one row per frame</em>, so
 * the time axis stays continuous and a gap in the data is visible as MISSING
 * rather than as an absent row. A null frame is the one exception: a row needs
 * a timestamp and a null frame has none.
 *
 * <p>Anchors are recomputed every frame. They are expected not to move -- the
 * arms' entry points are the stable part of the picture -- but recomputing is
 * what lets a frame where an arm has left the crop be reported as missing
 * instead of being tracked against an anchor that is no longer there. When a
 * frame cannot produce anchors, the previous frame's are reused if there are
 * any, and the tracker coasts.
 */
public final class MultiTargetPipeline {

    /**
     * Everything about the run that is not a collaborator.
     *
     * @param cropX            crop origin in full-frame pixels
     * @param cropY            crop origin in full-frame pixels
     * @param cropWidth        crop size in pixels
     * @param cropHeight       crop size in pixels
     * @param p1Seed           P1's seed click, in FULL-FRAME coordinates
     * @param p2Seed           P2's seed click, in FULL-FRAME coordinates
     * @param minComponentSize smallest blob counted as a hand
     * @param scaleX           how much the decoded frame was shrunk horizontally
     * @param scaleY           how much the decoded frame was shrunk vertically
     */
    public record Setup(int cropX, int cropY, int cropWidth, int cropHeight,
                        Coordinate p1Seed, Coordinate p2Seed, int minComponentSize,
                        double scaleX, double scaleY) {

        /** Full-size frames: decoded coordinates are source coordinates. */
        public Setup(int cropX, int cropY, int cropWidth, int cropHeight,
                     Coordinate p1Seed, Coordinate p2Seed, int minComponentSize) {
            this(cropX, cropY, cropWidth, cropHeight, p1Seed, p2Seed, minComponentSize, 1.0, 1.0);
        }

        public Setup {
            if (p1Seed == null || p2Seed == null) {
                throw new NullPointerException("Both seeds are required.");
            }
            if (cropWidth <= 0 || cropHeight <= 0) {
                throw new IllegalArgumentException("Crop size must be positive: " + cropWidth + "x" + cropHeight);
            }
            if (minComponentSize < 1) {
                throw new IllegalArgumentException("Minimum component size must be positive: " + minComponentSize);
            }
            if (!(scaleX > 0) || !(scaleY > 0) || scaleX > 1 || scaleY > 1) {
                throw new IllegalArgumentException("Scale must be in (0,1]: " + scaleX + " x " + scaleY);
            }
        }

        /** Whether the decoded frames are smaller than the source. */
        public boolean isScaled() {
            return scaleX != 1.0 || scaleY != 1.0;
        }
    }

    /**
     * @param frames           frames seen
     * @param invalidFrames    frames rejected by the validator
     * @param framesWithoutTips frames where no tip could be measured, whether
     *                          reported as PREDICTED or MISSING
     */
    public record Summary(int frames, int invalidFrames, int framesWithoutTips,
                          int framesWithBothTips) {

        /**
         * The share of written rows in which BOTH tips were actually measured,
         * rather than predicted from momentum or missing outright.
         *
         * <p>This is the number that says whether a verdict means anything. The
         * referee cannot tell a coasted position from a measured one, so on a
         * clip where the mask keeps breaking it will still produce a confident
         * -- and arbitrary -- answer. Section 2.6 of the guide is the reason
         * this happens at all.
         */
        public double measuredFraction() {
            int written = frames - invalidFrames;
            return written <= 0 ? 0.0 : (double) framesWithBothTips / written;
        }
    }

    /**
     * Below this share of measured frames, a verdict is not worth reporting.
     *
     * <p>Not tuned, and deliberately low: it is a floor for obvious nonsense,
     * not a quality bar. On the wave 4 footage the worst clip measured both
     * tips in about a fifth of its frames, which is firmly in the "the answer
     * came from the parameters, not the video" range.
     */
    public static final double MINIMUM_MEASURED_FRACTION = 0.5;

    private final ImageBinarizer binarizer;
    private final Setup setup;
    private final AnchorStrategy locator;
    private final ThumbTipFinder tipFinder;
    private final TipTracker tracker;
    private final FrameValidator validator;
    private final GameReferee referee;
    private final MultiCentroidCsvWriter csv;
    private final BinaryGroupFinder groupFinder;
    private final TopNComponentSelector selector;

    public MultiTargetPipeline(ImageBinarizer binarizer, Setup setup, AnchorStrategy locator,
                               ThumbTipFinder tipFinder, TipTracker tracker, FrameValidator validator,
                               GameReferee referee, MultiCentroidCsvWriter csv) {
        if (binarizer == null || setup == null || locator == null || tipFinder == null
                || tracker == null || validator == null || referee == null || csv == null) {
            throw new NullPointerException("All pipeline collaborators are required.");
        }
        this.binarizer = binarizer;
        this.setup = setup;
        this.locator = locator;
        this.tipFinder = tipFinder;
        this.tracker = tracker;
        this.validator = validator;
        this.referee = referee;
        this.csv = csv;
        this.groupFinder = new DfsBinaryGroupFinder();
        this.selector = new TopNComponentSelector(2, setup.minComponentSize());
    }

    public Summary run(Iterable<VideoFrame> frames) throws IOException {
        int total = 0;
        int invalid = 0;
        int withoutTips = 0;
        bothTips = 0;
        AnchorLocator.Anchors lastAnchors = null;

        for (VideoFrame frame : frames) {
            total++;

            FrameValidator.ValidationResult check = validator.validate(frame);
            if (!check.valid()) {
                invalid++;
                if (frame == null) {
                    // No timestamp, so no row can be written. Same reasoning as
                    // VideoPipeline: inventing one would put a bogus point on
                    // the time axis.
                    System.err.println("Frame skipped: " + check.reason());
                    continue;
                }
                System.err.println("Frame " + frame.index() + " skipped: " + check.reason());
                withoutTips++;
                writeRow(tracker.update(frame.seconds(), null, false));
                continue;
            }

            BinaryMask mask;
            try {
                mask = BinaryMask.from(frame.image(), binarizer,
                        setup.cropX(), setup.cropY(), setup.cropWidth(), setup.cropHeight());
            } catch (IllegalArgumentException e) {
                // A crop that misses this frame entirely: nothing to measure.
                invalid++;
                withoutTips++;
                System.err.println("Frame " + frame.index() + " skipped: " + e.getMessage());
                writeRow(tracker.update(frame.seconds(), null, false));
                continue;
            }

            if (selector.count(groupFinder.findConnectedGroups(mask.cells())) == 0) {
                // Nothing in the crop big enough to be a hand. Speckle from a
                // mis-set threshold is not a thumb, and tracking it would be
                // worse than admitting the frame is empty.
                withoutTips++;
                writeRow(tracker.update(frame.seconds(), null, false));
                continue;
            }

            AnchorLocator.Anchors anchors = anchorsFor(mask, lastAnchors, frame);
            if (anchors == null) {
                withoutTips++;
                writeRow(tracker.update(frame.seconds(), null, false));
                continue;
            }
            lastAnchors = anchors;

            boolean separate;
            ThumbTipFinder.Tips tips;
            try {
                separate = inDifferentComponents(mask, anchors);
                tips = tipFinder.find(mask, anchors);
            } catch (IllegalArgumentException | IllegalStateException e) {
                // Anchors carried over from a previous frame that no longer
                // touch this one's foreground, or an arm swallowed by the
                // other. Either way there is nothing to measure here.
                withoutTips++;
                writeRow(tracker.update(frame.seconds(), null, false));
                continue;
            }

            writeRow(tracker.update(frame.seconds(), tips, separate));
        }

        return new Summary(total, invalid, withoutTips, bothTips);
    }

    /**
     * Whether the two arms belong to different connected components -- the
     * difference between SPLIT and MERGED.
     *
     * <p>Asked of the anchors rather than by counting blobs. Counting says
     * "there are two components somewhere in the crop", which a patch of
     * mis-thresholded background satisfies just as well as a second hand; on
     * real footage that reported SPLIT through most of a clip in which the
     * hands were plainly clasped. Whether one arm can be reached from the other
     * through the mask is the thing the column is actually claiming.
     */
    private static boolean inDifferentComponents(BinaryMask mask, AnchorLocator.Anchors anchors) {
        GeodesicField fromP1 = GeodesicField.from(mask, anchors.p1().pixels());
        for (Coordinate pixel : anchors.p2().pixels()) {
            if (fromP1.isReachable(pixel.x(), pixel.y())) {
                return false;
            }
        }
        return true;
    }

    /**
     * This frame's anchors, the previous frame's if this frame cannot produce
     * any, or null if there have never been any.
     */
    private AnchorLocator.Anchors anchorsFor(BinaryMask mask, AnchorLocator.Anchors previous, VideoFrame frame) {
        try {
            return locator.locate(mask, mask.toLocal(setup.p1Seed()), mask.toLocal(setup.p2Seed()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            if (previous == null) {
                System.err.println("Frame " + frame.index() + ": no anchors (" + e.getMessage() + ")");
            }
            return previous;
        }
    }

    /** Rows in which both tips came from a measurement, not a prediction. */
    private int bothTips = 0;

    private void writeRow(FrameTips tips) throws IOException {
        FrameTips reported = setup.isScaled() ? toSourceCoordinates(tips) : tips;
        if (isMeasured(reported.p1()) && isMeasured(reported.p2())) {
            bothTips++;
        }
        csv.write(reported, referee.judge(reported));
    }

    /** SPLIT and MERGED came off this frame; PREDICTED and MISSING did not. */
    private static boolean isMeasured(TipResult tip) {
        return tip.source() == TipSource.SPLIT || tip.source() == TipSource.MERGED;
    }

    /**
     * Maps tips from decoded pixels back to source pixels.
     *
     * <p>Tracking runs in decoded pixels -- that is where the mask is -- but
     * everything the outside world sees is in source coordinates, like the
     * seeds and the crop. Without this a run at --scale=0.5 would report
     * positions at half their true value, and a CSV would stop being
     * comparable with one from a full-size run.
     */
    private FrameTips toSourceCoordinates(FrameTips tips) {
        return new FrameTips(tips.seconds(), toSource(tips.p1()), toSource(tips.p2()));
    }

    private TipResult toSource(TipResult tip) {
        if (tip.isMissing()) {
            return tip;
        }
        return new TipResult(tip.player(), new Coordinate(
                (int) Math.round(tip.point().x() / setup.scaleX()),
                (int) Math.round(tip.point().y() / setup.scaleY())), tip.source());
    }
}
