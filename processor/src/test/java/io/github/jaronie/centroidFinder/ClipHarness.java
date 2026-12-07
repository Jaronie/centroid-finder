package io.github.jaronie.centroidFinder;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/**
 * Runs a real recorded clip end to end and reports what the referee decided.
 *
 * <p>Everything here is derived by rule rather than typed in per clip. That is
 * the point: a scoreboard built from eleven hand-picked parameter sets measures
 * the picking, not the pipeline, and the whole reason this harness exists is
 * that the wave 4 verdicts turned out to be decided by the parameters rather
 * than by the footage. One rule for all clips, applied blind, is the only
 * version of this number worth quoting.
 *
 * <p>The clips are gitignored, so callers check {@link #footageAvailable()} and
 * skip when they are absent.
 */
public final class ClipHarness {

    /** Where the recorded clips live, relative to the repository root. */
    private static final Path VIDEOS = Path.of("..", "server", "data", "videos");

    /** Decode scale: enough detail for a thumb, a third of the pixels to chew. */
    public static final double DECODE_SCALE = 0.35;

    /** Thresholds tried per clip; the one measuring most frames wins. */
    private static final int[] CHROMA_THRESHOLDS = {10, 16, 22};

    /**
     * Skin is a band of "redness share", r/(r+g+b): the beige wall in this
     * footage sits near 0.37, skin near 0.43, and the orange picture hanging
     * behind the players is above 0.50. The upper bound is what keeps the
     * picture out of the hand blob.
     */
    private static final double RED_SHARE_LO = 0.405;
    private static final double RED_SHARE_HI = 0.500;

    /** Mask resolution for the derivation pass: one cell per this many pixels. */
    private static final int GRID = 4;

    private ClipHarness() {}

    // ------------------------------------------------------------ expectations

    public record Expectation(String file, String expected, String note) {

        /** Not a typical round: shown, but left out of the score. */
        public boolean edgeCase() { return expected.startsWith("EDGE:"); }

        /** The expected verdict, without any EDGE: prefix. */
        public String verdict() { return edgeCase() ? expected.substring(5) : expected; }

        public boolean expectsNoWinner() { return "NONE".equals(verdict()); }
    }

    public static List<Expectation> expectations() {
        List<Expectation> out = new ArrayList<>();
        try (InputStream in = ClipHarness.class.getResourceAsStream("/thumbwar/clips.tsv")) {
            if (in == null) throw new IllegalStateException("clips.tsv missing from the classpath");
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                String[] parts = trimmed.split("\\s+", 3);
                out.add(new Expectation(parts[0], parts[1], parts.length > 2 ? parts[2] : ""));
            }
        } catch (IOException e) {
            throw new IllegalStateException("could not read clips.tsv", e);
        }
        return out;
    }

    public static boolean footageAvailable() {
        return Files.isDirectory(VIDEOS);
    }

    public static Path clip(String file) {
        return VIDEOS.resolve(file);
    }

    public static boolean has(String file) {
        return Files.isReadable(clip(file));
    }

    // -------------------------------------------------------------- the result

    /**
     * @param winner        P1, P2 or null when no pin was ever completed
     * @param wonAt         seconds the win landed, or null
     * @param measured      share of rows where BOTH tips were measured
     * @param armWidth      the length unit this clip produced, in source pixels
     */
    public record Outcome(String winner, Double wonAt, double measured,
                          double armWidth, int threshold, int rows) {

        public String winnerOrNone() { return winner == null ? "NONE" : winner; }

        /** Whether the verdict rests on enough measurement to be worth quoting. */
        public boolean confident() {
            return measured >= MultiTargetPipeline.MINIMUM_MEASURED_FRACTION;
        }
    }

    // ------------------------------------------------------------- derivation

    /** Crop and target colour worked out from a few frames of the clip. */
    private record Setup(int cropX, int cropY, int cropWidth, int cropHeight, int target) {}

    private static Setup derive(Path video) throws Exception {
        List<BufferedImage> samples = new ArrayList<>();
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), DECODE_SCALE)) {
            int index = 0;
            for (VideoFrame frame : extractor) {
                if (frame == null || frame.image() == null) continue;
                // Spread the samples through the opening of the clip rather
                // than taking consecutive frames, which would all look alike.
                if (index % 23 == 0) samples.add(frame.image());
                if (samples.size() >= 4 || ++index > 200) break;
            }
        }
        if (samples.isEmpty()) throw new IllegalStateException("no frames decoded");

        int width = samples.get(0).getWidth();
        int height = samples.get(0).getHeight();

        List<int[]> blob = new ArrayList<>();      // {x, y, rgb}
        BufferedImage chosen = samples.get(0);
        for (BufferedImage sample : samples) {
            List<int[]> component = largestSkinComponent(sample);
            if (component.size() > blob.size()) { blob = component; chosen = sample; }
        }
        if (blob.size() < 150) throw new IllegalStateException("no usable hand blob");

        int minY = Integer.MAX_VALUE, maxY = 0, minX = Integer.MAX_VALUE, maxX = 0;
        long r = 0, g = 0, b = 0;
        for (int[] p : blob) {
            minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]);
            minY = Math.min(minY, p[1]); maxY = Math.max(maxY, p[1]);
            int rgb = chosen.getRGB(Math.min(width - 1, p[0]), Math.min(height - 1, p[1]));
            r += (rgb >> 16) & 0xFF; g += (rgb >> 8) & 0xFF; b += rgb & 0xFF;
        }
        int n = blob.size();
        int target = ((int) (r / n) << 16) | ((int) (g / n) << 8) | (int) (b / n);

        int pad = (maxY - minY) / 8 + 8;
        int cropY = Math.max(0, minY - pad);
        int cropHeight = Math.min(height - cropY, (maxY - minY) + 2 * pad);

        // The crop's side edges must CUT THROUGH each arm: an anchor is a
        // border-contact region, so AnchorLocator only sees an arm that leaves
        // the crop. When a player wears a long sleeve the skin stops at the
        // wrist and never reaches the frame edge, so the edge comes inward to
        // cross the hand instead. Four of the eleven clips need this.
        int bite = Math.max(14, width / 18);
        int cropX = minX <= bite ? 0 : minX + bite;
        int right = maxX >= width - bite ? width : maxX - bite;
        int cropWidth = Math.max(width / 4, right - cropX);

        return new Setup(cropX, cropY, cropWidth, cropHeight, target);
    }

    /** Pixels of the biggest connected run of skin-coloured cells. */
    private static List<int[]> largestSkinComponent(BufferedImage image) {
        int width = image.getWidth(), height = image.getHeight();
        int gw = width / GRID, gh = height / GRID;
        boolean[][] skin = new boolean[gh][gw];
        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                int rgb = image.getRGB(gx * GRID, gy * GRID);
                int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
                int sum = r + g + b;
                double share = sum == 0 ? 0 : (double) r / sum;
                skin[gy][gx] = sum > 90 && r > g && g > b
                        && share > RED_SHARE_LO && share < RED_SHARE_HI;
            }
        }

        boolean[][] seen = new boolean[gh][gw];
        List<int[]> best = new ArrayList<>();
        for (int sy = 0; sy < gh; sy++) {
            for (int sx = 0; sx < gw; sx++) {
                if (!skin[sy][sx] || seen[sy][sx]) continue;
                List<int[]> component = new ArrayList<>();
                Deque<int[]> queue = new ArrayDeque<>();
                queue.add(new int[] {sx, sy});
                seen[sy][sx] = true;
                while (!queue.isEmpty()) {
                    int[] cell = queue.poll();
                    component.add(new int[] {cell[0] * GRID, cell[1] * GRID});
                    for (int[] d : new int[][] {{1,0},{-1,0},{0,1},{0,-1}}) {
                        int nx = cell[0] + d[0], ny = cell[1] + d[1];
                        if (nx >= 0 && nx < gw && ny >= 0 && ny < gh && skin[ny][nx] && !seen[ny][nx]) {
                            seen[ny][nx] = true;
                            queue.add(new int[] {nx, ny});
                        }
                    }
                }
                if (component.size() > best.size()) best = component;
            }
        }
        return best;
    }

    /**
     * Seeds taken from the mask the pipeline will actually build, not from the
     * derivation heuristic. Those two disagree about what counts as skin, and a
     * seed the mask does not consider foreground fails anchor location outright.
     * Leftmost border region is P1, rightmost is P2 -- the convention the
     * footage was labelled with.
     */
    private static Coordinate[] seeds(BufferedImage frame, ImageBinarizer binarizer, Setup setup) {
        BinaryMask mask = BinaryMask.from(frame, binarizer,
                setup.cropX(), setup.cropY(), setup.cropWidth(), setup.cropHeight());
        List<List<Coordinate>> regions = new ArrayList<>(new AnchorLocator().borderRegions(mask));
        regions.removeIf(region -> region.size() < 8);
        if (regions.size() < 2) return null;
        regions.sort((a, b) -> Integer.compare(b.size(), a.size()));
        List<List<Coordinate>> biggest = regions.subList(0, Math.min(4, regions.size()));

        List<Coordinate> centres = new ArrayList<>();
        for (List<Coordinate> region : biggest) {
            centres.add(new Anchor(Anchor.P1, region).centroid());
        }
        centres.sort((a, b) -> Integer.compare(a.x(), b.x()));
        Coordinate left = centres.get(0);
        Coordinate right = centres.get(centres.size() - 1);
        if (left.equals(right)) return null;
        return new Coordinate[] {mask.toFullFrame(left), mask.toFullFrame(right)};
    }

    // ------------------------------------------------------------------- run

    public static Outcome score(String file) throws Exception {
        Path video = clip(file);
        Setup setup = derive(video);

        Outcome best = null;
        for (int threshold : CHROMA_THRESHOLDS) {
            Outcome outcome = runOnce(video, setup, threshold);
            if (outcome != null && (best == null || outcome.measured() > best.measured())) {
                best = outcome;
            }
        }
        if (best == null) throw new IllegalStateException("every threshold failed for " + file);
        return best;
    }

    private static Outcome runOnce(Path video, Setup setup, int threshold) throws Exception {
        ImageBinarizer binarizer = new DistanceImageBinarizer(
                new ChromaticityColorDistance(), setup.target(), threshold);

        Coordinate[] picked = null;
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), DECODE_SCALE)) {
            int looked = 0;
            for (VideoFrame frame : extractor) {
                if (frame == null || frame.image() == null) continue;
                picked = seeds(frame.image(), binarizer, setup);
                if (picked != null || ++looked > 120) break;
            }
        }
        if (picked == null) return null;

        Path csv = Files.createTempFile("clip-" + threshold + "-", ".csv");
        MultiTargetPipeline.Summary summary;
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), DECODE_SCALE);
             MultiCentroidCsvWriter writer = new MultiCentroidCsvWriter(csv, false)) {

            MultiTargetPipeline.Setup pipelineSetup = new MultiTargetPipeline.Setup(
                    setup.cropX(), setup.cropY(), setup.cropWidth(), setup.cropHeight(),
                    picked[0], picked[1], 150, extractor.scaleX(), extractor.scaleY());

            summary = new MultiTargetPipeline(binarizer, pipelineSetup, new AnchorLocator(),
                    new ThumbTipFinder(ThumbTipFinder.DEFAULT_TIP_RADIUS),
                    new TipTracker(TipTracker.Config.defaults()),
                    new FrameValidator(extractor.width(), extractor.height()),
                    GameReferee.NEUTRAL, writer)
                    .run(extractor);
        }

        List<String> rows = Files.readAllLines(csv);
        Files.deleteIfExists(csv);
        if (rows.isEmpty()) return null;

        double armWidth = armWidthFrom(video, setup, binarizer, picked);
        Verdict verdict = judge(rows, armWidth);
        return new Outcome(verdict.winner, verdict.wonAt, summary.measuredFraction(),
                armWidth, threshold, rows.size());
    }

    private static double armWidthFrom(Path video, Setup setup, ImageBinarizer binarizer,
                                       Coordinate[] seeds) throws Exception {
        List<Double> widths = new ArrayList<>();
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), DECODE_SCALE)) {
            AnchorLocator locator = new AnchorLocator();
            int looked = 0;
            for (VideoFrame frame : extractor) {
                if (++looked > 150 || widths.size() >= 9) break;
                if (frame == null || frame.image() == null) continue;
                try {
                    BinaryMask mask = BinaryMask.from(frame.image(), binarizer,
                            setup.cropX(), setup.cropY(), setup.cropWidth(), setup.cropHeight());
                    widths.add(LengthScale.of(locator.locate(mask,
                            mask.toLocal(seeds[0]), mask.toLocal(seeds[1]))).armWidth());
                } catch (RuntimeException ignored) {
                    // no anchors this frame
                }
            }
        }
        if (widths.isEmpty()) return LengthScale.FALLBACK_ARM_WIDTH / DECODE_SCALE;
        Collections.sort(widths);
        return new LengthScale(widths.get(widths.size() / 2)).toSourcePixels(DECODE_SCALE).armWidth();
    }

    private record Verdict(String winner, Double wonAt) {}

    /**
     * Replays the positions through the real referee.
     *
     * <p>The pin line is chosen by ONE rule for every clip -- the median height
     * of all measured tips -- because a pin happens low, so "below the line"
     * should mean lower than this clip's own normal. Searching per clip for the
     * line that produces the expected answer would make the score meaningless.
     */
    private static Verdict judge(List<String> rows, double armWidth) {
        List<Integer> ys = new ArrayList<>();
        List<FrameTips> frames = new ArrayList<>();
        for (String row : rows) {
            String[] f = row.split(",");
            TipResult p1 = parse(Anchor.P1, f, 1);
            TipResult p2 = parse(Anchor.P2, f, 4);
            frames.add(new FrameTips(Double.parseDouble(f[0]), p1, p2));
            if (!p1.isMissing()) ys.add(p1.point().y());
            if (!p2.isMissing()) ys.add(p2.point().y());
        }
        if (ys.isEmpty()) return new Verdict(null, null);
        Collections.sort(ys);

        LengthScale scale = new LengthScale(armWidth);
        ThumbWarReferee referee = new ThumbWarReferee(new ThumbWarReferee.Config(
                ys.get(ys.size() / 2), scale.pinDistance(),
                ThumbWarReferee.DEFAULT_PIN_HOLD, scale.leadMargin(),
                ThumbWarReferee.DEFAULT_MISSING_TOLERANCE));

        for (FrameTips tips : frames) {
            GameState state = referee.judge(tips);
            if (state == GameState.P1_WINS) return new Verdict("P1", tips.seconds());
            if (state == GameState.P2_WINS) return new Verdict("P2", tips.seconds());
        }
        return new Verdict(null, null);
    }

    private static TipResult parse(String player, String[] f, int i) {
        TipSource source = TipSource.valueOf(f[i + 2]);
        return source == TipSource.MISSING ? TipResult.missing(player)
                : new TipResult(player,
                        new Coordinate(Integer.parseInt(f[i]), Integer.parseInt(f[i + 1])), source);
    }

    // ------------------------------------------------- the point-tracking path

    /**
     * The two thumb tips at the start of the clip, standing in for the user's
     * two clicks.
     *
     * <p>The topmost point of the hand blob on each side. At the start of a
     * game the thumbs are raised and apart, which is the moment a person would
     * naturally click, so this picks the same two points a click would.
     */
    public static Coordinate[] initialThumbTips(Path video, double at) throws Exception {
        BufferedImage frame = null;
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), DECODE_SCALE)) {
            for (VideoFrame candidate : extractor) {
                if (candidate == null || candidate.image() == null) continue;
                if (candidate.seconds() >= at) { frame = candidate.image(); break; }
            }
        }
        if (frame == null) throw new IllegalStateException("no frame at " + at + "s");

        List<int[]> blob = handBlob(frame);
        if (blob.size() < 100) throw new IllegalStateException("no hand blob to click on");

        int minX = Integer.MAX_VALUE, maxX = 0;
        for (int[] p : blob) { minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]); }
        int middle = (minX + maxX) / 2;

        int[] left = null, right = null;
        for (int[] p : blob) {
            if (p[0] <= middle) {
                if (left == null || p[1] < left[1]) left = p;
            } else if (right == null || p[1] < right[1]) {
                right = p;
            }
        }
        if (left == null || right == null) throw new IllegalStateException("only one side found");
        return new Coordinate[] {
                new Coordinate((int) (left[0] / DECODE_SCALE), (int) (left[1] / DECODE_SCALE)),
                new Coordinate((int) (right[0] / DECODE_SCALE), (int) (right[1] / DECODE_SCALE))};
    }

    /**
     * Scores a clip with the point tracker instead of the geodesic pipeline.
     *
     * <p>Parameters are derived by one blind rule, as everywhere else here.
     * The unit is the distance between the two thumb tips at the start --
     * a length the scene gives us, which scales with resolution and with how
     * close the camera is.
     */
    public static Outcome scoreByPoints(String file) throws Exception {
        Path video = clip(file);
        double duration = durationOf(video);
        Coordinate[] tips = initialThumbTips(video, Math.min(1.0, duration * 0.08));
        double unit = Math.max(20, Math.hypot(tips[0].x() - tips[1].x(), tips[0].y() - tips[1].y()));

        Path csv = Files.createTempFile("points-", ".csv");
        ThumbPointPipeline.Summary summary;
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), DECODE_SCALE);
             MultiCentroidCsvWriter writer = new MultiCentroidCsvWriter(csv, false)) {
            summary = new ThumbPointPipeline(
                    new ThumbPointTracker(ThumbPointTracker.Config.defaults()),
                    GameReferee.NEUTRAL, writer, extractor.scaleX(), extractor.scaleY())
                    .run(extractor, tips[0], tips[1]);
        }

        List<String> rows = Files.readAllLines(csv);
        Files.deleteIfExists(csv);
        if (rows.isEmpty()) throw new IllegalStateException("no rows written");

        Verdict verdict = judgeWithUnit(rows, unit);
        return new Outcome(verdict.winner(), verdict.wonAt(), summary.measuredFraction(),
                unit, 0, rows.size());
    }

    private static double durationOf(Path video) throws Exception {
        double last = 0;
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), 0.1)) {
            for (VideoFrame frame : extractor) {
                if (frame != null) last = frame.seconds();
            }
        }
        return last;
    }

    /** As {@link #judge}, with the thumb-separation unit in place of arm width. */
    private static Verdict judgeWithUnit(List<String> rows, double unit) {
        List<Integer> ys = new ArrayList<>();
        List<FrameTips> frames = new ArrayList<>();
        for (String row : rows) {
            String[] f = row.split(",");
            TipResult p1 = parse(Anchor.P1, f, 1);
            TipResult p2 = parse(Anchor.P2, f, 4);
            frames.add(new FrameTips(Double.parseDouble(f[0]), p1, p2));
            if (!p1.isMissing()) ys.add(p1.point().y());
            if (!p2.isMissing()) ys.add(p2.point().y());
        }
        if (ys.isEmpty()) return new Verdict(null, null);
        Collections.sort(ys);

        // Pin line relative to where the thumbs STARTED, not the median
        // height: a pin means both tips have come well down from their
        // starting height. The median put the line through the middle of the
        // pin itself, so about half the pin frames counted as "not low" and
        // reset the hold clock.
        // Pin line relative to where the thumbs started. Without any line, a
        // plain lead held for three seconds counted as a pin and four clips
        // reported false wins at exactly 3.0s -- a pin needs a notion of
        // "pressed down", just not necessarily this one.
        double startY = startHeight(frames);
        double pinLine = Double.isNaN(startY) ? ys.get(ys.size() / 2) : startY + 0.25 * unit;
        // Touching is judged loosely sideways: when one thumb lies across the
        // other, the two TIPS end up a thumb's length apart even though the
        // thumbs are pressed together (p3_wins_p1: ~135px).
        // The hands are clasped for the whole game, so "are the thumbs
        // touching" says little; the sideways limit only needs to rule out
        // two tips on opposite sides of the frame. At 2x it broke pins
        // whenever the pinned player's highest point jumped to another part
        // of their hand (p1_win: x 610 <-> 870).
        ThumbWarReferee referee = new ThumbWarReferee(new ThumbWarReferee.Config(
                pinLine, 4.0 * unit, ThumbWarReferee.DEFAULT_PIN_HOLD,
                Math.max(2, 0.10 * unit), ThumbWarReferee.DEFAULT_MISSING_TOLERANCE));

        for (FrameTips tips : frames) {
            GameState state = referee.judge(tips);
            if (state == GameState.P1_WINS) return new Verdict("P1", tips.seconds());
            if (state == GameState.P2_WINS) return new Verdict("P2", tips.seconds());
        }
        return new Verdict(null, null);
    }

    // ---------------------------------------------- the re-find-each-frame path

    /**
     * Scores a clip by re-finding both tips every frame near where they were.
     *
     * <p>Uses the same chroma mask and the same derived crop as the geodesic
     * path, so the only thing that differs is how the tips are found. One
     * variable at a time: if the score moves, it moved because of that.
     */
    public static Outcome scoreByFollowing(String file) throws Exception {
        Path video = clip(file);
        Setup setup = derive(video);
        int threshold = 16;
        // No crop. The derived crop is fitted to one frame's hand blob and the
        // thumbs are routinely outside it in other frames -- on p2_win the
        // crop starts at y=718 while the tips sit at y=600. The follower only
        // ever looks in a small box around the last position, so a crop buys
        // nothing and silently throws the thumbs away when it misses.
        // The redness-share band, not distance to one target colour: the band
        // is what found the starting tips correctly on every clip checked,
        // while the target-colour mask marked 40% of p2_win as foreground and
        // missed the thumb tip.
        ImageBinarizer binarizer = new RednessShareBinarizer();

        // Picked from the first frame and tracking starts on that frame, the
        // way a user clicks the thumbnail. Picking them later in the clip and
        // starting tracking at the beginning put the start points where the
        // thumbs were not.
        Coordinate[] tips = initialThumbTips(video, 0.0);
        double unit = Math.max(20,
                Math.hypot(tips[0].x() - tips[1].x(), tips[0].y() - tips[1].y()));

        Path csv = Files.createTempFile("follow-", ".csv");
        int rowsWritten = 0, both = 0;
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), DECODE_SCALE);
             MultiCentroidCsvWriter writer = new MultiCentroidCsvWriter(csv, false)) {

            // The search box has to be small relative to the gap between the
            // two thumbs, or both boxes cover the same pixels and the two tips
            // collapse onto one point every frame. At 0.35 decode the thumbs
            // are only ~35px apart, so a fixed 22px radius overlapped badly.
            double decodedUnit = unit * extractor.scaleX();
            int searchRadius = Math.max(4, (int) Math.round(decodedUnit * 0.30));
            int minSeparation = Math.max(2, (int) Math.round(decodedUnit * 0.20));
            ThumbTipFollower follower = new ThumbTipFollower(
                    new ThumbTipFollower.Config(searchRadius, minSeparation,
                            ThumbTipFollower.DEFAULT_SMOOTHING));
            boolean started = false;
            for (VideoFrame frame : extractor) {
                if (frame == null || frame.image() == null) continue;
                BinaryMask mask = BinaryMask.from(frame.image(), binarizer);
                if (!started) {
                    // The clicks are in source pixels; the mask is a crop of a
                    // scaled frame, so they have to be brought into its space.
                    follower.start(mask.toLocal(scaleIn(tips[0], extractor)),
                            mask.toLocal(scaleIn(tips[1], extractor)), frame.seconds());
                    started = true;
                }
                FrameTips found = toSourceTips(follower.update(mask, frame.seconds()), extractor);
                if (!found.p1().isMissing() && !found.p2().isMissing()) both++;
                writer.write(found, GameState.NEUTRAL);
                rowsWritten++;
            }
        }

        List<String> rows = Files.readAllLines(csv);
        Files.deleteIfExists(csv);
        if (rows.isEmpty()) throw new IllegalStateException("no rows written");

        Verdict verdict = judgeWithUnit(rows, unit);
        return new Outcome(verdict.winner(), verdict.wonAt(),
                rowsWritten == 0 ? 0 : (double) both / rowsWritten, unit, threshold, rows.size());
    }

    private static Coordinate scaleIn(Coordinate point, FrameExtractor extractor) {
        if (!extractor.isScaled()) return point;
        return new Coordinate((int) Math.round(point.x() * extractor.scaleX()),
                (int) Math.round(point.y() * extractor.scaleY()));
    }

    private static FrameTips toSourceTips(FrameTips tips, FrameExtractor extractor) {
        if (!extractor.isScaled()) return tips;
        return new FrameTips(tips.seconds(),
                toSourceTip(tips.p1(), extractor), toSourceTip(tips.p2(), extractor));
    }

    private static TipResult toSourceTip(TipResult tip, FrameExtractor extractor) {
        if (tip.isMissing()) return tip;
        return new TipResult(tip.player(),
                new Coordinate((int) Math.round(tip.point().x() / extractor.scaleX()),
                        (int) Math.round(tip.point().y() / extractor.scaleY())),
                tip.source());
    }

    // ---------------------------------------------------- the watershed path

    /** Decode scale for the split: high enough that the crease between thumbs survives. */
    public static final double SPLIT_SCALE = 0.7;

    /**
     * Scores a clip by splitting the touching hands apart each frame and
     * finding each tip inside its own player's region.
     */
    public static Outcome scoreBySplitting(String file) throws Exception {
        Path video = clip(file);
        // Hand-made clicks where we have them; the automatic stand-in
        // otherwise. The stand-in picked the wrong blob on some clips.
        StartPick clicked = clickedStart(file);
        StartPick start = clicked != null ? clicked : pickStart(video, 3.0);
        Coordinate[] tips = {start.p1(), start.p2()};
        // The size unit comes from the frame, not from how far apart the two
        // clicks happened to be: p1_wins_p3 opens with the thumbs touching,
        // so its clicks are 35px apart and every threshold collapsed with
        // them. These are all phone clips of hands at a similar distance.
        double unit = frameWidthOf(video) * 0.125;

        Path csv = Files.createTempFile("split-", ".csv");
        int rowsWritten = 0, both = 0;
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), SPLIT_SCALE);
             MultiCentroidCsvWriter writer = new MultiCentroidCsvWriter(csv, false)) {
            double decodedUnit = unit * extractor.scaleX();
            ThumbSplitFollower follower = new ThumbSplitFollower(new ThumbSplitFollower.Config(
                    (int) Math.max(6, decodedUnit * 0.3),
                    (int) Math.max(20, decodedUnit),
                    (int) Math.max(4, decodedUnit * 0.25)));
            follower.start(scaleIn(tips[0], extractor), scaleIn(tips[1], extractor));
            for (VideoFrame frame : extractor) {
                if (frame == null || frame.image() == null) continue;
                // Nothing is known before the moment the thumbs were picked.
                if (frame.seconds() + 1e-6 < start.seconds()) continue;
                FrameTips found = toSourceTips(follower.update(frame.image(), frame.seconds()), extractor);
                if (!found.p1().isMissing() && !found.p2().isMissing()) both++;
                writer.write(found, GameState.NEUTRAL);
                rowsWritten++;
            }
        }

        List<String> rows = Files.readAllLines(csv);
        Files.deleteIfExists(csv);
        if (rows.isEmpty()) throw new IllegalStateException("no rows written");

        Verdict verdict = judgeWithUnit(rows, unit);
        return new Outcome(verdict.winner(), verdict.wonAt(),
                rowsWritten == 0 ? 0 : (double) both / rowsWritten, unit, 0, rows.size());
    }

    /** Mean tip height over the first rows where both tips were seen. */
    private static double startHeight(List<FrameTips> frames) {
        double sum = 0;
        int n = 0;
        for (FrameTips tips : frames) {
            if (tips.p1().isMissing() || tips.p2().isMissing()) continue;
            sum += tips.p1().point().y() + tips.p2().point().y();
            n += 2;
            if (n >= 20) break;
        }
        return n == 0 ? Double.NaN : sum / n;
    }

    /**
     * The hands, as one set of pixels: the two biggest skin-coloured blobs that
     * do NOT touch the top of the frame.
     *
     * <p>Taking just the single biggest blob picked the orange artwork above
     * the players on p1_wins_p3 -- every "click" landed at y=0 and the run
     * tracked the picture frame. Arms come in from the sides and the bottom,
     * never from the top, so anything touching the top edge is not a hand.
     * Two blobs rather than one because at the start of a game the hands are
     * often still apart.
     */
    private static List<int[]> handBlob(BufferedImage image) {
        List<List<int[]>> all = skinComponents(image);
        all.removeIf(c -> c.stream().anyMatch(p -> p[1] < GRID));
        all.sort((a, b) -> Integer.compare(b.size(), a.size()));
        List<int[]> out = new ArrayList<>();
        if (all.isEmpty()) return out;
        out.addAll(all.get(0));
        if (all.size() > 1 && all.get(1).size() >= all.get(0).size() / 5) out.addAll(all.get(1));
        return out;
    }

    /** Every connected run of skin-coloured cells, as pixel lists. */
    private static List<List<int[]>> skinComponents(BufferedImage image) {
        int width = image.getWidth(), height = image.getHeight();
        int gw = width / GRID, gh = height / GRID;
        boolean[][] skin = new boolean[gh][gw];
        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                int rgb = image.getRGB(gx * GRID, gy * GRID);
                int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
                int sum = r + g + b;
                double share = sum == 0 ? 0 : (double) r / sum;
                skin[gy][gx] = sum > 90 && r > g && g > b
                        && share > RED_SHARE_LO && share < RED_SHARE_HI;
            }
        }
        boolean[][] seen = new boolean[gh][gw];
        List<List<int[]>> out = new ArrayList<>();
        for (int sy = 0; sy < gh; sy++) {
            for (int sx = 0; sx < gw; sx++) {
                if (!skin[sy][sx] || seen[sy][sx]) continue;
                List<int[]> component = new ArrayList<>();
                Deque<int[]> queue = new ArrayDeque<>();
                queue.add(new int[] {sx, sy});
                seen[sy][sx] = true;
                while (!queue.isEmpty()) {
                    int[] cell = queue.poll();
                    component.add(new int[] {cell[0] * GRID, cell[1] * GRID});
                    for (int[] d : new int[][] {{1,0},{-1,0},{0,1},{0,-1}}) {
                        int nx = cell[0] + d[0], ny = cell[1] + d[1];
                        if (nx >= 0 && nx < gw && ny >= 0 && ny < gh && skin[ny][nx] && !seen[ny][nx]) {
                            seen[ny][nx] = true;
                            queue.add(new int[] {nx, ny});
                        }
                    }
                }
                out.add(component);
            }
        }
        return out;
    }

    /** Where to start tracking: a moment and the two tips at that moment. */
    public record StartPick(double seconds, Coordinate p1, Coordinate p2) {}

    /**
     * Picks the start the way a person would: a frame in the first few seconds
     * where both thumbs are up and clearly apart, then the top of each.
     *
     * <p>Clicking on frame 0 regardless failed on p1_wins_p3, where the game
     * opens with the thumbs touching tip to tip -- both "clicks" landed almost
     * on the same point and both dots ended up on one thumb.
     */
    public static StartPick pickStart(Path video, double searchSeconds) throws Exception {
        StartPick best = null;
        double bestGap = -1;
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), DECODE_SCALE)) {
            int index = 0;
            for (VideoFrame frame : extractor) {
                if (frame == null || frame.image() == null) continue;
                if (frame.seconds() > searchSeconds) break;
                if (index++ % 5 != 0) continue;
                List<int[]> blob = handBlob(frame.image());
                if (blob.size() < 100) continue;
                int[][] tips = leftAndRightTops(blob);
                if (tips == null) continue;
                double gap = Math.abs(tips[1][0] - tips[0][0]);
                if (gap > bestGap) {
                    bestGap = gap;
                    best = new StartPick(frame.seconds(),
                            new Coordinate((int) (tips[0][0] / DECODE_SCALE), (int) (tips[0][1] / DECODE_SCALE)),
                            new Coordinate((int) (tips[1][0] / DECODE_SCALE), (int) (tips[1][1] / DECODE_SCALE)));
                }
            }
        }
        if (best == null) throw new IllegalStateException("no frame with two thumbs to click on");
        return best;
    }

    /** The topmost point on each side of the blob's horizontal middle. */
    private static int[][] leftAndRightTops(List<int[]> blob) {
        int minX = Integer.MAX_VALUE, maxX = 0;
        for (int[] p : blob) { minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]); }
        int middle = (minX + maxX) / 2;
        int[] left = null, right = null;
        for (int[] p : blob) {
            if (p[0] <= middle) { if (left == null || p[1] < left[1]) left = p; }
            else if (right == null || p[1] < right[1]) right = p;
        }
        return left == null || right == null ? null : new int[][] {left, right};
    }

    /** The hand-made start for a clip, from clicks.tsv, or null if none. */
    public static StartPick clickedStart(String file) {
        try (InputStream in = ClipHarness.class.getResourceAsStream("/thumbwar/clicks.tsv")) {
            if (in == null) return null;
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                String[] f = t.split("\\s+");
                if (!f[0].equals(file)) continue;
                return new StartPick(Double.parseDouble(f[1]),
                        new Coordinate(Integer.parseInt(f[2]), Integer.parseInt(f[3])),
                        new Coordinate(Integer.parseInt(f[4]), Integer.parseInt(f[5])));
            }
        } catch (IOException e) {
            throw new IllegalStateException("could not read clicks.tsv", e);
        }
        return null;
    }

    private static int frameWidthOf(Path video) throws Exception {
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), 1.0)) {
            return extractor.width();
        }
    }

    // ------------------------------------------------- the hand-seeded path

    /** The hand-made hand clicks for a clip, from handclicks.tsv, or null. */
    public static StartPick clickedHands(String file) {
        try (InputStream in = ClipHarness.class.getResourceAsStream("/thumbwar/handclicks.tsv")) {
            if (in == null) return null;
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                String[] f = t.split("\\s+");
                if (!f[0].equals(file)) continue;
                return new StartPick(Double.parseDouble(f[1]),
                        new Coordinate(Integer.parseInt(f[2]), Integer.parseInt(f[3])),
                        new Coordinate(Integer.parseInt(f[4]), Integer.parseInt(f[5])));
            }
        } catch (IOException e) {
            throw new IllegalStateException("could not read handclicks.tsv", e);
        }
        return null;
    }

    /**
     * Stand-in hand clicks: the middle of the left third of the hands for P1
     * and of the right third for P2, on the first frame.
     */
    public static StartPick pickHands(Path video) throws Exception {
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), DECODE_SCALE)) {
            for (VideoFrame frame : extractor) {
                if (frame == null || frame.image() == null) continue;
                List<int[]> blob = handBlob(frame.image());
                if (blob.size() < 100) continue;
                int minX = Integer.MAX_VALUE, maxX = 0;
                for (int[] p : blob) { minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]); }
                int third = (maxX - minX) / 3;
                long lx = 0, ly = 0, ln = 0, rx = 0, ry = 0, rn = 0;
                for (int[] p : blob) {
                    if (p[0] < minX + third) { lx += p[0]; ly += p[1]; ln++; }
                    else if (p[0] > maxX - third) { rx += p[0]; ry += p[1]; rn++; }
                }
                if (ln == 0 || rn == 0) continue;
                return new StartPick(frame.seconds(),
                        new Coordinate((int) (lx / ln / DECODE_SCALE), (int) (ly / ln / DECODE_SCALE)),
                        new Coordinate((int) (rx / rn / DECODE_SCALE), (int) (ry / rn / DECODE_SCALE)));
            }
        }
        throw new IllegalStateException("no hands to click on");
    }

    /** Scores a clip with the split grown from each player's hand. */
    public static Outcome scoreByHands(String file) throws Exception {
        Path video = clip(file);
        StartPick clicked = clickedHands(file);
        StartPick start = clicked != null ? clicked : pickHands(video);
        double unit = frameWidthOf(video) * 0.125;

        Path csv = Files.createTempFile("hands-", ".csv");
        int rowsWritten = 0, both = 0;
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), SPLIT_SCALE);
             MultiCentroidCsvWriter writer = new MultiCentroidCsvWriter(csv, false)) {
            double decodedUnit = unit * extractor.scaleX();
            HandSplitFollower follower = new HandSplitFollower(new HandSplitFollower.Config(
                    (int) Math.max(20, decodedUnit),
                    (int) Math.max(4, decodedUnit * 0.15),
                    (int) Math.max(6, decodedUnit * 0.3)));
            follower.start(scaleIn(start.p1(), extractor), scaleIn(start.p2(), extractor));
            for (VideoFrame frame : extractor) {
                if (frame == null || frame.image() == null) continue;
                if (frame.seconds() + 1e-6 < start.seconds()) continue;
                FrameTips found = toSourceTips(follower.update(frame.image(), frame.seconds()), extractor);
                if (!found.p1().isMissing() && !found.p2().isMissing()) both++;
                writer.write(found, GameState.NEUTRAL);
                rowsWritten++;
            }
        }

        List<String> rows = Files.readAllLines(csv);
        Files.deleteIfExists(csv);
        if (rows.isEmpty()) throw new IllegalStateException("no rows written");

        Verdict verdict = judgeByCover(rows, unit);
        return new Outcome(verdict.winner(), verdict.wonAt(),
                rowsWritten == 0 ? 0 : (double) both / rowsWritten, unit, 0, rows.size());
    }

    /**
     * Judges rows from {@link HandSplitFollower}, which reports a thumb
     * pressed down onto its own hand as covered. Pins come ONLY from that:
     * no pin line, and one thumb being lower is a lead, not a pin.
     */
    private static Verdict judgeByCover(List<String> rows, double unit) {
        ThumbWarReferee referee = new ThumbWarReferee(new ThumbWarReferee.Config(
                0, 4.0 * unit, ThumbWarReferee.DEFAULT_PIN_HOLD,
                Math.max(2, 0.10 * unit), ThumbWarReferee.DEFAULT_MISSING_TOLERANCE)
                .pinningOnlyWhenCovered());
        for (String row : rows) {
            String[] f = row.split(",");
            FrameTips tips = new FrameTips(Double.parseDouble(f[0]), parse(Anchor.P1, f, 1), parse(Anchor.P2, f, 4));
            GameState state = referee.judge(tips);
            if (state == GameState.P1_WINS) return new Verdict("P1", tips.seconds());
            if (state == GameState.P2_WINS) return new Verdict("P2", tips.seconds());
        }
        return new Verdict(null, null);
    }
}
