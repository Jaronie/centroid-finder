package io.github.jaronie.centroidFinder.app;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import io.github.jaronie.centroidFinder.game.FrameTips;
import io.github.jaronie.centroidFinder.game.GameState;
import io.github.jaronie.centroidFinder.game.MultiCentroidCsvWriter;
import io.github.jaronie.centroidFinder.game.ThumbWarReferee;
import io.github.jaronie.centroidFinder.game.TipResult;
import io.github.jaronie.centroidFinder.image.Coordinate;
import io.github.jaronie.centroidFinder.tracking.HandSplitFollower;
import io.github.jaronie.centroidFinder.video.FrameExtractor;
import io.github.jaronie.centroidFinder.video.FrameRange;
import io.github.jaronie.centroidFinder.video.VideoFrame;

/**
 * The two-thumb CLI: follows both thumb tips through a video, decides who wins,
 * and writes the CSV frozen in section 3.1 of the guide.
 *
 * <p>It uses {@link HandSplitFollower} ({@code guide.md} 2.8). The two
 * {@code --seed} points are each player's HAND -- the middle of the back of
 * the hand or fist -- in source pixels. P1 is the left player, P2 the right.
 *
 * <p>Two modes:
 *
 * <ul>
 *   <li>Default: run the clip (or {@code --start}..{@code --end}) and write a
 *       CSV.</li>
 *   <li>{@code --preview-frame=N}: run up to frame N and print that frame's
 *       tips as JSON on stdout, writing nothing.</li>
 * </ul>
 *
 * <p>Coordinates in and out are source pixels, whatever the decode scale.
 *
 * <p>Some flags from the frozen contract are still accepted but not used by
 * this tracker: the hex colour and threshold (skin is found by its red share,
 * not by a target colour), {@code --crop}/{@code --inset} (the tracker picks
 * its own area around the hands), {@code --min-size}, {@code --tip-radius},
 * {@code --pin-line}, {@code --pin-distance} and {@code --color-cue}. The app
 * says on stderr which of them it was given and ignored.
 */
public class ThumbWarApp {

    /**
     * The tracker was tuned with frames decoded at 70% of full size, which
     * keeps the crease between thumbs visible and is about twice as fast as
     * full size. A lower {@code --scale} is used as given.
     */
    static final double MAX_DECODE_SCALE = 0.7;

    public static void main(String[] args) {
        ThumbWarOptions options;
        try {
            options = ThumbWarOptions.parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            return;
        }
        reportIgnoredFlags(options);

        double decodeScale = Math.min(options.scale(), MAX_DECODE_SCALE);
        try (FrameExtractor extractor = new FrameExtractor(options.video(), decodeScale)) {
            if (options.isPreview()) {
                previewOneFrame(options, extractor);
            } else {
                runWholeClip(options, extractor);
            }
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
        } catch (Exception e) {
            System.err.println("Error processing video: " + e.getMessage());
            e.printStackTrace();
        }
    }

    // ------------------------------------------------------------- full runs

    private static void runWholeClip(ThumbWarOptions options, FrameExtractor extractor) throws Exception {
        ThumbWarReferee.Config refereeConfig = refereeConfig(options, extractor.nativeWidth());
        System.err.printf("Referee: pinHold=%.2fs leadMargin=%.0fpx; pins are judged from the "
                        + "hands (guide.md 2.8).%n",
                refereeConfig.pinHoldSeconds(), refereeConfig.leadMargin());

        ThumbWarReferee referee = new ThumbWarReferee(refereeConfig);
        HandSplitFollower follower = newFollower(extractor);

        int rows = 0, bothSeen = 0;
        GameState last = GameState.NEUTRAL;
        Double wonAt = null;
        try (MultiCentroidCsvWriter csv = new MultiCentroidCsvWriter(Path.of(options.outputCsv()), true)) {
            boolean started = false;
            for (VideoFrame frame : new FrameRange(extractor, options.start(), options.end())) {
                if (frame == null || frame.image() == null) continue;   // no timestamp to write against
                if (!started) {
                    follower.start(toFrame(options.p1Seed(), extractor), toFrame(options.p2Seed(), extractor));
                    started = true;
                }
                FrameTips tips = toSource(follower.update(frame.image(), frame.seconds()), extractor);
                last = referee.judge(tips);
                if (wonAt == null && (last == GameState.P1_WINS || last == GameState.P2_WINS)) {
                    wonAt = tips.seconds();
                }
                if (!tips.p1().isMissing() && !tips.p2().isMissing()) bothSeen++;
                csv.write(tips, last);
                rows++;
            }
        }

        System.out.printf("Done: %d frames, both tips shown on %d. Saved %s%n",
                rows, bothSeen, options.outputCsv());
        if (wonAt != null) {
            System.out.printf("%s wins at %.2fs.%n",
                    last == GameState.P1_WINS ? "P1" : "P2", wonAt);
        } else {
            System.out.println("No winner.");
        }
    }

    // ---------------------------------------------------------- preview mode

    /**
     * Runs the tracker up to frame N and prints that frame's tips as JSON.
     * The tracker needs the frames before N to follow the hands, so they are
     * all processed; a preview of an early frame is quick.
     */
    private static void previewOneFrame(ThumbWarOptions options, FrameExtractor extractor) {
        int wanted = options.previewFrame();
        HandSplitFollower follower = newFollower(extractor);
        boolean started = false;

        Iterator<VideoFrame> frames = extractor.iterator();
        while (frames.hasNext()) {
            VideoFrame frame = frames.next();
            if (frame == null || frame.image() == null) continue;
            try {
                if (!started) {
                    follower.start(toFrame(options.p1Seed(), extractor), toFrame(options.p2Seed(), extractor));
                    started = true;
                }
                FrameTips tips = toSource(follower.update(frame.image(), frame.seconds()), extractor);
                if (frame.index() >= wanted) {
                    boolean touching = tips.p1().isMissing() != tips.p2().isMissing();
                    System.out.println(TipJson.of(frame.index(), tips, touching));
                    return;
                }
            } catch (RuntimeException e) {
                System.out.println(TipJson.none(frame.index(), e.getMessage()));
                return;
            }
        }
        System.out.println(TipJson.none(wanted, "video has no frame " + wanted));
    }

    // ------------------------------------------------------------- the parts

    private static HandSplitFollower newFollower(FrameExtractor extractor) {
        return new HandSplitFollower(
                HandSplitFollower.Config.forFrame(extractor.nativeWidth(), extractor.scaleX()));
    }

    /**
     * The referee's settings. Pins come only from the tracker reporting a
     * thumb as covered, so there is no pin line. {@code --pin-hold} and
     * {@code --lead-margin} are honoured; the lead margin otherwise scales with
     * the frame (a tenth of an eighth of its width).
     */
    static ThumbWarReferee.Config refereeConfig(ThumbWarOptions options, int sourceWidth) {
        double unit = sourceWidth * 0.125;
        ThumbWarOptions.RefereeOptions given = options.referee();
        return new ThumbWarReferee.Config(
                0,
                4.0 * unit,
                given.pinHold() != null ? given.pinHold() : ThumbWarReferee.DEFAULT_PIN_HOLD,
                given.leadMargin() != null ? given.leadMargin() : Math.max(2, 0.10 * unit),
                ThumbWarReferee.DEFAULT_MISSING_TOLERANCE)
                .pinningOnlyWhenCovered();
    }

    /** Says which accepted flags this tracker does not use. */
    private static void reportIgnoredFlags(ThumbWarOptions options) {
        List<String> ignored = new ArrayList<>();
        if (options.crop() != null) ignored.add("--crop");
        if (options.inset() != null) ignored.add("--inset");
        if (options.minSize() != ThumbWarOptions.DEFAULT_MIN_SIZE) ignored.add("--min-size");
        if (options.tipRadius() != ThumbWarOptions.DEFAULT_TIP_RADIUS) ignored.add("--tip-radius");
        if (options.referee().pinLine() != null) ignored.add("--pin-line");
        if (options.referee().pinDistance() != null) ignored.add("--pin-distance");
        if (!ignored.isEmpty()) {
            System.err.println("Ignored by the hand tracker: " + String.join(", ", ignored)
                    + ". It finds its own area around the hands and judges pins from them.");
        }
    }

    /** Maps a source-pixel point into the decoded frame. */
    private static Coordinate toFrame(Coordinate point, FrameExtractor extractor) {
        if (!extractor.isScaled()) return point;
        return new Coordinate(
                (int) Math.round(point.x() * extractor.scaleX()),
                (int) Math.round(point.y() * extractor.scaleY()));
    }

    /** Maps a frame's tips from decoded pixels back to source pixels. */
    private static FrameTips toSource(FrameTips tips, FrameExtractor extractor) {
        if (!extractor.isScaled()) return tips;
        return new FrameTips(tips.seconds(), toSource(tips.p1(), extractor), toSource(tips.p2(), extractor));
    }

    private static TipResult toSource(TipResult tip, FrameExtractor extractor) {
        if (tip.isMissing()) return tip;
        return new TipResult(tip.player(),
                new Coordinate((int) Math.round(tip.point().x() / extractor.scaleX()),
                        (int) Math.round(tip.point().y() / extractor.scaleY())),
                tip.source());
    }
}
