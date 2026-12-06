package io.github.jaronie.centroidFinder;

import java.nio.file.Path;
import java.util.Iterator;

/**
 * The two-thumb CLI: tracks both thumb tips through a video and writes the
 * CSV frozen in section 3.1 of the guide.
 *
 * <p>Built beside {@link VideoSummaryApp} rather than replacing it. That app
 * answers "where is the one subject", is tested, and the existing server path
 * depends on it.
 *
 * <p>Two modes:
 *
 * <ul>
 *   <li>Default: run the whole clip and write a CSV.</li>
 *   <li>{@code --preview-frame=N}: run a single frame and print its tips as
 *       JSON on stdout, writing nothing. This is what makes live tuning
 *       possible from the UI without porting the tip-finding algorithm into
 *       JavaScript -- the frontend asks the jar instead of reimplementing it.</li>
 * </ul>
 *
 * <p>Coordinates in and out are source pixels, whatever {@code --scale} says,
 * so a crop or a seed does not have to be recomputed when the scale changes.
 *
 * <p>The {@code state} column comes from {@link ThumbWarReferee}. Its
 * parameters come from the flags, and anything not given falls back to
 * {@link ThumbWarReferee.Config#startingPoint}, which is untuned. The app
 * prints what it used on stderr, because a verdict is only as good as the
 * numbers behind it and those numbers are still guesses until wave 4.
 *
 * <p>{@code --pin-line} is the one worth setting by hand. The others have
 * defensible defaults; a pin line is a property of the shot.
 */
public class ThumbWarApp {

    public static void main(String[] args) {
        ThumbWarOptions options;
        try {
            options = ThumbWarOptions.parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            return;
        }

        try (FrameExtractor extractor = new FrameExtractor(options.video(), options.scale())) {
            reportScale(options, extractor);

            int[] crop = resolveCrop(options, extractor);
            MultiTargetPipeline.Setup setup = new MultiTargetPipeline.Setup(
                    crop[0], crop[1], crop[2], crop[3],
                    scalePoint(options.p1Seed(), extractor),
                    scalePoint(options.p2Seed(), extractor),
                    options.minSize(),
                    extractor.scaleX(), extractor.scaleY());

            if (options.isPreview()) {
                previewOneFrame(options, extractor, setup);
                return;
            }

            runWholeClip(options, extractor, setup);

        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
        } catch (Exception e) {
            System.err.println("Error processing video: " + e.getMessage());
            e.printStackTrace();
        }
    }

    // ------------------------------------------------------------- full runs

    private static void runWholeClip(ThumbWarOptions options, FrameExtractor extractor,
                                     MultiTargetPipeline.Setup setup) throws Exception {
        ThumbWarReferee.Config refereeConfig = refereeConfig(options, setup, extractor.scaleY());
        reportReferee(options, refereeConfig);

        try (MultiCentroidCsvWriter csv = new MultiCentroidCsvWriter(Path.of(options.outputCsv()), true)) {
            MultiTargetPipeline pipeline = new MultiTargetPipeline(
                    binarizer(options), setup, new AnchorLocator(),
                    new ThumbTipFinder(options.tipRadius()),
                    new TipTracker(trackerConfig(extractor)),
                    new FrameValidator(extractor.width(), extractor.height()),
                    new ThumbWarReferee(refereeConfig), csv);

            MultiTargetPipeline.Summary summary = pipeline.run(
                    new FrameRange(extractor, options.start(), options.end()));

            System.out.printf("Done: %d frames, %d invalid, %d without tips. Saved %s%n",
                    summary.frames(), summary.invalidFrames(), summary.framesWithoutTips(),
                    options.outputCsv());
        }
    }

    // ---------------------------------------------------------- preview mode

    /**
     * Runs the tracker over one frame and prints its tips as JSON.
     *
     * <p>Frames up to N are decoded and discarded: the extractor has no seek,
     * and a preview is of an early frame in practice, since it is for setting
     * up a run rather than inspecting the middle of one.
     */
    private static void previewOneFrame(ThumbWarOptions options, FrameExtractor extractor,
                                        MultiTargetPipeline.Setup setup) {
        int wanted = options.previewFrame();

        VideoFrame target = null;
        Iterator<VideoFrame> frames = extractor.iterator();
        while (frames.hasNext()) {
            VideoFrame frame = frames.next();
            if (frame != null && frame.index() >= wanted) {
                target = frame;
                break;
            }
        }

        if (target == null) {
            System.out.println(TipJson.none(wanted, "video has no frame " + wanted));
            return;
        }

        try {
            BinaryMask mask = BinaryMask.from(target.image(), binarizer(options),
                    setup.cropX(), setup.cropY(), setup.cropWidth(), setup.cropHeight());
            AnchorLocator.Anchors anchors = new AnchorLocator()
                    .locate(mask, mask.toLocal(setup.p1Seed()), mask.toLocal(setup.p2Seed()));
            ThumbTipFinder.Tips tips = new ThumbTipFinder(options.tipRadius()).find(mask, anchors);

            // A preview has no history, so there is nothing to track: report
            // the measurement itself, marked MERGED, which is what a single
            // frame can honestly say.
            FrameTips frameTips = new FrameTips(target.seconds(),
                    new TipResult(Anchor.P1, toSource(tips.p1().point(), extractor), TipSource.MERGED),
                    new TipResult(Anchor.P2, toSource(tips.p2().point(), extractor), TipSource.MERGED));

            System.out.println(TipJson.of(target.index(), frameTips, true));
        } catch (RuntimeException e) {
            System.out.println(TipJson.none(target.index(), e.getMessage()));
        }
    }

    // ------------------------------------------------------------- the parts

    private static ImageBinarizer binarizer(ThumbWarOptions options) {
        return new DistanceImageBinarizer(new EuclideanColorDistance(),
                options.targetColor(), options.threshold());
    }

    /**
     * The tracker's limits, converted into the decoded frame's pixels.
     *
     * <p>The defaults are written for full-size frames. At {@code --scale=0.5}
     * every real movement is half as many pixels, so an unconverted limit would
     * be twice as permissive and the jump rejection would stop rejecting.
     */
    private static TipTracker.Config trackerConfig(FrameExtractor extractor) {
        TipTracker.Config defaults = TipTracker.Config.defaults();
        double scale = Math.min(extractor.scaleX(), extractor.scaleY());
        return new TipTracker.Config(defaults.maxSpeed() * scale,
                defaults.missingTolerance(), defaults.velocitySmoothing());
    }

    /**
     * The referee's parameters: whatever the flags gave, defaults for the rest.
     *
     * <p>No scaling happens here, and that is deliberate.
     * {@link MultiTargetPipeline} converts the tips back to source coordinates
     * before the referee sees them, so a pin line measured off the source frame
     * keeps meaning the same thing at any {@code --scale} -- which is what
     * section 3.2 promises about {@code --pin-line}.
     */
    static ThumbWarReferee.Config refereeConfig(ThumbWarOptions options,
                                                MultiTargetPipeline.Setup setup,
                                                double scaleY) {
        ThumbWarOptions.RefereeOptions given = options.referee();
        ThumbWarReferee.Config defaults =
                ThumbWarReferee.Config.startingPoint(defaultPinLine(setup, scaleY));
        return new ThumbWarReferee.Config(
                given.pinLine() != null ? given.pinLine() : defaults.pinLine(),
                given.pinDistance() != null ? given.pinDistance() : defaults.pinDistance(),
                given.pinHold() != null ? given.pinHold() : defaults.pinHoldSeconds(),
                given.leadMargin() != null ? given.leadMargin() : defaults.leadMargin(),
                defaults.missingTolerance());
    }

    /**
     * The fallback pin line: the top of the bottom third of the crop, as
     * {@code notes/goals.md} suggests.
     *
     * <p>This is a guess and will usually be wrong, because a pin line is a
     * property of the shot, not of the algorithm -- it depends on how high in
     * frame the hands are held. A crop drawn tightly around the play area makes
     * it a reasonable guess; a full-frame run makes it a poor one. The app
     * prints the value it used and says where it came from, so a run that never
     * declares a pin is diagnosable instead of mysterious.
     *
     * <p>{@link MultiTargetPipeline.Setup}'s crop is in decoded-frame pixels,
     * so it is converted back to source pixels here -- the referee works in
     * source coordinates, and an unconverted value would move the pin line
     * every time {@code --scale} changed.
     */
    private static double defaultPinLine(MultiTargetPipeline.Setup setup, double scaleY) {
        double inFrame = setup.cropY() + setup.cropHeight() * 2.0 / 3.0;
        return inFrame / scaleY;
    }

    private static void reportReferee(ThumbWarOptions options, ThumbWarReferee.Config config) {
        if (options.referee().pinLine() == null) {
            System.err.printf("No --pin-line given, so guessing y=%.0f from the crop. "
                    + "If no pin is ever declared, this is the first thing to check: "
                    + "measure the pinned thumb's y with --preview-frame and set it.%n",
                    config.pinLine());
        }
        System.err.printf("Referee: pinLine=%.0f pinHold=%.2fs leadMargin=%.0f "
                + "(released at %.0f) pinDistance=%.0f missingTolerance=%.2fs%n",
                config.pinLine(), config.pinHoldSeconds(), config.leadMargin(),
                config.leadMargin() / 2, config.pinDistance(), config.missingTolerance());
        System.err.println("These are starting values, not tuned ones (guide.md section 5).");
    }

    /** Maps a source-pixel point into the decoded frame. */
    private static Coordinate scalePoint(Coordinate point, FrameExtractor extractor) {
        if (!extractor.isScaled()) {
            return point;
        }
        return new Coordinate(
                (int) Math.round(point.x() * extractor.scaleX()),
                (int) Math.round(point.y() * extractor.scaleY()));
    }

    /** Maps a decoded-frame point back into source pixels. */
    private static Coordinate toSource(Coordinate point, FrameExtractor extractor) {
        if (!extractor.isScaled()) {
            return point;
        }
        return new Coordinate(
                (int) Math.round(point.x() / extractor.scaleX()),
                (int) Math.round(point.y() / extractor.scaleY()));
    }

    /**
     * The crop rectangle in decoded pixels: the given one, an inset turned into
     * one, or the whole frame when neither was given.
     *
     * <p>A crop is not optional in practice -- skin matches arms, wrists and
     * anything beige behind them, and the anchors depend on the arms running
     * off the edge of the crop -- so running without one warns.
     */
    private static int[] resolveCrop(ThumbWarOptions options, FrameExtractor extractor) {
        int width = extractor.width();
        int height = extractor.height();

        if (options.inset() != null) {
            int inset = (int) Math.floor(options.inset() * Math.min(extractor.scaleX(), extractor.scaleY()));
            int remainingWidth = width - 2 * inset;
            int remainingHeight = height - 2 * inset;
            if (remainingWidth <= 0 || remainingHeight <= 0) {
                throw new IllegalArgumentException("Inset " + options.inset()
                        + " leaves no pixels in a " + width + "x" + height + " frame.");
            }
            return new int[] {inset, inset, remainingWidth, remainingHeight};
        }

        if (options.crop() != null) {
            int[] r = options.crop();
            return new int[] {
                    (int) Math.floor(r[0] * extractor.scaleX()),
                    (int) Math.floor(r[1] * extractor.scaleY()),
                    Math.max(1, (int) Math.ceil(r[2] * extractor.scaleX())),
                    Math.max(1, (int) Math.ceil(r[3] * extractor.scaleY()))};
        }

        System.err.println("No --crop or --inset given, so the whole frame is searched. "
                + "The anchors need each arm to leave the edge of the crop, which a full frame "
                + "rarely gives; expect poor results without one.");
        return new int[] {0, 0, width, height};
    }

    private static void reportScale(ThumbWarOptions options, FrameExtractor extractor) {
        if (extractor.isScaled()) {
            System.out.printf("Decoding at %dx%d instead of %dx%d (effective scale %.3f x %.3f).%n",
                    extractor.width(), extractor.height(),
                    extractor.nativeWidth(), extractor.nativeHeight(),
                    extractor.scaleX(), extractor.scaleY());
        } else if (options.scale() < 1.0) {
            System.out.printf("Requested scale %.3f could not be applied to a %dx%d video; "
                    + "decoding at full size.%n",
                    options.scale(), extractor.nativeWidth(), extractor.nativeHeight());
        }
    }
}
