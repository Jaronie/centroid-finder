package io.github.jaronie.centroidFinder;

import java.io.IOException;

/**
 * Runs {@link ThumbPointTracker} over a clip and writes the section 3.1 CSV.
 *
 * <p>The counterpart of {@link MultiTargetPipeline}, and deliberately much
 * smaller. There is no mask, no binarizer, no anchor location and no geodesic
 * field: two clicked points are followed through the frames, and the referee
 * reads their heights. Written beside the geodesic pipeline rather than
 * replacing it so the two can be scored against the same footage.
 *
 * <p>Tips are converted to source coordinates before anything downstream sees
 * them, exactly as the other pipeline does, so a run at {@code --scale=0.5}
 * produces the same numbers as one at full size.
 */
public final class ThumbPointPipeline {

    /**
     * @param frames        rows written
     * @param bothVisible   rows where both thumbs were found
     * @param neitherVisible rows where neither was
     */
    public record Summary(int frames, int bothVisible, int neitherVisible) {

        /** The share of rows carrying two real measurements. */
        public double measuredFraction() {
            return frames <= 0 ? 0 : (double) bothVisible / frames;
        }
    }

    private final ThumbPointTracker tracker;
    private final GameReferee referee;
    private final MultiCentroidCsvWriter csv;
    private final double scaleX;
    private final double scaleY;

    public ThumbPointPipeline(ThumbPointTracker tracker, GameReferee referee,
                              MultiCentroidCsvWriter csv, double scaleX, double scaleY) {
        if (tracker == null || referee == null || csv == null) {
            throw new NullPointerException("Tracker, referee and writer are all required.");
        }
        if (!(scaleX > 0) || !(scaleY > 0)) {
            throw new IllegalArgumentException("Scales must be positive.");
        }
        this.tracker = tracker;
        this.referee = referee;
        this.csv = csv;
        this.scaleX = scaleX;
        this.scaleY = scaleY;
    }

    /**
     * @param p1Tip P1's clicked thumb tip, in SOURCE coordinates
     * @param p2Tip P2's clicked thumb tip, in SOURCE coordinates
     */
    public Summary run(Iterable<VideoFrame> frames, Coordinate p1Tip, Coordinate p2Tip)
            throws IOException {
        int written = 0, both = 0, neither = 0;
        boolean started = false;

        for (VideoFrame frame : frames) {
            if (frame == null || frame.image() == null) {
                continue;               // no timestamp to write a row against
            }
            if (!started) {
                tracker.start(frame.image(), toFrame(p1Tip), toFrame(p2Tip), frame.seconds());
                started = true;
            }
            FrameTips tips = toSource(tracker.update(frame.image(), frame.seconds()));

            boolean p1Here = !tips.p1().isMissing();
            boolean p2Here = !tips.p2().isMissing();
            if (p1Here && p2Here) both++;
            if (!p1Here && !p2Here) neither++;

            csv.write(tips, referee.judge(tips));
            written++;
        }
        return new Summary(written, both, neither);
    }

    /** Source coordinates in; decoded-frame coordinates out. */
    private Coordinate toFrame(Coordinate point) {
        if (scaleX == 1.0 && scaleY == 1.0) return point;
        return new Coordinate((int) Math.round(point.x() * scaleX),
                (int) Math.round(point.y() * scaleY));
    }

    /** Decoded-frame coordinates in; source coordinates out. */
    private FrameTips toSource(FrameTips tips) {
        if (scaleX == 1.0 && scaleY == 1.0) return tips;
        return new FrameTips(tips.seconds(), toSource(tips.p1()), toSource(tips.p2()));
    }

    private TipResult toSource(TipResult tip) {
        if (tip.isMissing()) return tip;
        return new TipResult(tip.player(),
                new Coordinate((int) Math.round(tip.point().x() / scaleX),
                        (int) Math.round(tip.point().y() / scaleY)),
                tip.source());
    }
}
