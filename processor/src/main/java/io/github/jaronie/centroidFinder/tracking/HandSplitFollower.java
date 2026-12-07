package io.github.jaronie.centroidFinder.tracking;

import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.github.jaronie.centroidFinder.game.FrameTips;
import io.github.jaronie.centroidFinder.game.Player;
import io.github.jaronie.centroidFinder.game.TipResult;
import io.github.jaronie.centroidFinder.game.TipSource;
import io.github.jaronie.centroidFinder.image.Coordinate;

/**
 * Follows both thumbs through a clip by splitting the two hands apart each
 * frame. This is the tracker the thumb-war CLI uses; {@code guide.md} 2.8
 * explains it in plain language.
 *
 * <p>The user clicks each player's HAND (the back of the hand or fist), not
 * their thumb. Each frame:
 *
 * <ol>
 *   <li>move each hand point by how far that hand moved since last frame;</li>
 *   <li>split the skin into P1's hand and P2's hand with
 *       {@link WatershedSplitter}, growing P1 from P1's hand and the left edge
 *       (where P1's arm comes in) and P2 from P2's hand and the right edge;</li>
 *   <li>take each thumb tip as the highest point of that player's region near
 *       where it was last frame;</li>
 *   <li>decide whether one thumb is pinned, and report that thumb as missing
 *       -- the referee, in covered-only mode, counts that as a pin.</li>
 * </ol>
 *
 * <p>Why grow from the hands: a thumb joins its own hand through smooth skin
 * at its base, but only touches the other thumb across a crease, so the two
 * regions meet between the thumbs. Grown from the thumb tips instead, the two
 * starting points sit a few pixels apart during a pin and the dividing line
 * lands on whatever wrinkle is nearby.
 */
public final class HandSplitFollower {

    /**
     * @param padding    how far around the hands the split extends; the
     *                   thumbs stand above the hands, so the area reaches four
     *                   times this far up
     * @param handRadius size of the patch around each hand point that seeds
     *                   that player's region
     * @param snapRadius how far a hand point may move to land on skin
     */
    public record Config(int padding, int handRadius, int snapRadius) {
        public Config {
            if (padding < 1 || handRadius < 1 || snapRadius < 0) {
                throw new IllegalArgumentException("Bad config: " + this);
            }
        }

        /**
         * Settings that scale with the footage: an eighth of the source width
         * is roughly a thumb's length in the recorded clips.
         *
         * @param sourceWidth width of the source video, in pixels
         * @param decodeScale how much smaller the decoded frames are
         */
        public static Config forFrame(int sourceWidth, double decodeScale) {
            double unit = sourceWidth * 0.125 * decodeScale;
            return new Config((int) Math.max(20, unit), (int) Math.max(4, unit * 0.15),
                    (int) Math.max(6, unit * 0.3));
        }
    }

    /** Frames looked back over when deciding who is on top: about half a second. */
    private static final int MAJORITY_FRAMES = 15;

    /** Largest hand movement looked for between two frames, in pixels. */
    private static final int MAX_SHIFT = 72;

    private final Config config;
    private final RednessShareBinarizer skin = new RednessShareBinarizer();

    private double hand1X, hand1Y, hand2X, hand2Y;
    private boolean started;
    private WatershedSplitter.Split lastSplit;
    private Coordinate lastTip1, lastTip2;
    private int[] lastLuma;

    /** Each player's thumb height above their hand, over the clip so far. */
    private final Baseline rise1 = new Baseline(), rise2 = new Baseline();
    private boolean lowered1, lowered2;

    /** Who is on top during a pin: 0 undecided, 1 P1, 2 P2. */
    private int onTop;
    private final ArrayDeque<Boolean> recentFirstOnTop = new ArrayDeque<>();

    private Diag lastDiag;

    public HandSplitFollower(Config config) {
        if (config == null) throw new NullPointerException("Config is required.");
        this.config = config;
    }

    /** Takes the two hand clicks, in the decoded frame's coordinates. */
    public void start(Coordinate p1Hand, Coordinate p2Hand) {
        hand1X = p1Hand.x(); hand1Y = p1Hand.y();
        hand2X = p2Hand.x(); hand2Y = p2Hand.y();
        started = true;
    }

    /** Tips come back in the decoded frame's coordinates. */
    public FrameTips update(BufferedImage frame, double seconds) {
        if (!started) throw new IllegalStateException("start(...) must be called first");

        // 1. Follow the hands.
        int[] luma = luma(frame);
        if (lastSplit != null && lastLuma != null && lastLuma.length == luma.length) {
            int[] s1 = estimateShift(lastLuma, luma, frame.getWidth(), frame.getHeight(),
                    lastSplit, WatershedSplitter.FIRST);
            int[] s2 = estimateShift(lastLuma, luma, frame.getWidth(), frame.getHeight(),
                    lastSplit, WatershedSplitter.SECOND);
            hand1X += s1[0]; hand1Y += s1[1];
            hand2X += s2[0]; hand2Y += s2[1];
        }
        lastLuma = luma;

        Coordinate hand1 = snap(frame, (int) hand1X, (int) hand1Y);
        Coordinate hand2 = snap(frame, (int) hand2X, (int) hand2Y);
        if (hand1 != null) { hand1X = hand1.x(); hand1Y = hand1.y(); }
        if (hand2 != null) { hand2X = hand2.x(); hand2Y = hand2.y(); }

        // 2. Split the hands apart. The area reaches well above the hands,
        // where the thumbs are. Arm-edge seeds start a little above the hands
        // (arms can come in higher than the click) but stay well below the
        // skin-coloured picture hanging over the players in some clips. The
        // loose-skin fill closes shadow holes inside a hand, a few pixels deep.
        int pad = config.padding();
        int left = (int) Math.min(hand1X, hand2X) - pad;
        int right = (int) Math.max(hand1X, hand2X) + pad;
        int top = (int) Math.min(hand1Y, hand2Y) - pad * 4;
        int bottom = (int) Math.max(hand1Y, hand2Y) + pad / 2;
        WatershedSplitter.Split split = WatershedSplitter.split(frame, skin,
                left, top, right - left, bottom - top, hand1, hand2, config.handRadius(),
                (int) (Math.min(hand1Y, hand2Y) - pad * 1.5), Math.max(3, pad * 8 / 100));
        lastSplit = split;

        // 3. The tips: highest point of each region near where it was.
        Coordinate tip1 = hand1 == null ? null : highestNear(split, WatershedSplitter.FIRST, lastTip1, pad);
        Coordinate tip2 = hand2 == null ? null : highestNear(split, WatershedSplitter.SECOND, lastTip2, pad);
        if (tip1 != null) lastTip1 = tip1;
        if (tip2 != null) lastTip2 = tip2;

        // 4. Is a thumb pinned? A thumb is "down" when its height above its
        // own hand drops below 70% of its raised height. Measured against the
        // player's own hand, so it does not matter where in the frame the
        // hands are. It is a pin when one thumb is down and the other hand is
        // right on top of it, or when both thumbs are down (the lower one is
        // pinned). Thumbs that are up -- a lead, a stalemate -- never count.
        if (tip1 != null) rise1.add(hand1Y - tip1.y());
        if (tip2 != null) rise2.add(hand2Y - tip2.y());
        if (tip1 != null) lowered1 = lowered(lowered1, hand1Y - tip1.y(), rise1);
        if (tip2 != null) lowered2 = lowered(lowered2, hand2Y - tip2.y(), rise2);

        boolean show1 = tip1 != null, show2 = tip2 != null;
        int reach = Math.max(6, pad / 2);
        boolean p2Covered = show1 && show2 && lowered2 && onTopOf(split, WatershedSplitter.FIRST, tip2, reach);
        boolean p1Covered = show1 && show2 && lowered1 && onTopOf(split, WatershedSplitter.SECOND, tip1, reach);
        if (show1 && show2 && lowered1 && lowered2 && !p1Covered && !p2Covered) {
            if (tip1.y() > tip2.y()) p1Covered = true; else p2Covered = true;
        }
        lastDiag = new Diag(
                tip1 == null ? Double.NaN : hand1Y - tip1.y(), rise1.ready() ? rise1.value() : Double.NaN, lowered1,
                tip1 == null ? -1 : countAbove(split, WatershedSplitter.SECOND, tip1, reach),
                tip2 == null ? Double.NaN : hand2Y - tip2.y(), rise2.ready() ? rise2.value() : Double.NaN, lowered2,
                tip2 == null ? -1 : countAbove(split, WatershedSplitter.FIRST, tip2, reach),
                Math.max(10, reach * reach / 10), p1Covered, p2Covered);

        // Who is on top is decided over the last half second, and only
        // switches once the other player has been on top for 70% of it, so a
        // single bad frame cannot flip the pinner and reset the hold clock.
        if (p1Covered || p2Covered) {
            boolean firstOnTopNow = p2Covered && !p1Covered ? true
                    : p1Covered && !p2Covered ? false
                    : tip1.y() < tip2.y();
            recentFirstOnTop.addLast(firstOnTopNow);
            while (recentFirstOnTop.size() > MAJORITY_FRAMES) recentFirstOnTop.removeFirst();
            long firstOnTop = recentFirstOnTop.stream().filter(x -> x).count();
            long size = recentFirstOnTop.size();
            if (onTop == 0) onTop = firstOnTop * 2 > size ? 1 : 2;
            else if (onTop == 1 && (size - firstOnTop) * 10 >= size * 7) onTop = 2;
            else if (onTop == 2 && firstOnTop * 10 >= size * 7) onTop = 1;
            if (onTop == 1) show2 = false; else show1 = false;
        } else {
            recentFirstOnTop.clear();
            onTop = 0;
        }

        return new FrameTips(seconds,
                show1 ? new TipResult(Player.P1, tip1, TipSource.MERGED) : TipResult.missing(Player.P1),
                show2 ? new TipResult(Player.P2, tip2, TipSource.MERGED) : TipResult.missing(Player.P2));
    }

    /** The split from the most recent frame, for inspection. */
    public WatershedSplitter.Split lastSplit() {
        return lastSplit;
    }

    /**
     * Every check behind the most recent frame's pin decision, for diagnosing
     * a frame where a pin drops out. rise = thumb height above its own hand;
     * raised = that player's raised height; above = how many of the OTHER
     * player's pixels sit just above this player's tip; needed = how many
     * count as "on top".
     */
    public record Diag(double rise1, double raised1, boolean lowered1, int above1,
                       double rise2, double raised2, boolean lowered2, int above2,
                       int needed, boolean p1Covered, boolean p2Covered) {}

    public Diag lastDiag() {
        return lastDiag;
    }

    // ------------------------------------------------------------ the checks

    /** Down once under 70% of the raised height; back up again above 80%. */
    private static boolean lowered(boolean was, double rise, Baseline raised) {
        if (!raised.ready()) return false;
        double up = raised.value();
        if (up <= 0) return false;
        return was ? rise < up * 0.80 : rise < up * 0.70;
    }

    /**
     * How high a player's thumb stands above their hand when raised: the 90th
     * percentile of everything seen so far. Not the first frames, because the
     * thumbs are often still coming up then.
     */
    private static final class Baseline {
        private final List<Double> values = new ArrayList<>();
        void add(double v) { values.add(v); }
        boolean ready() { return values.size() >= 15; }
        double value() {
            List<Double> sorted = new ArrayList<>(values);
            Collections.sort(sorted);
            return sorted.get((int) (sorted.size() * 0.9));
        }
    }

    private static boolean onTopOf(WatershedSplitter.Split split, int label, Coordinate tip, int reach) {
        return countAbove(split, label, tip, reach) >= Math.max(10, reach * reach / 10);
    }

    /** How many of the label's pixels sit in the area just above the tip. */
    private static int countAbove(WatershedSplitter.Split split, int label, Coordinate tip, int reach) {
        int count = 0;
        for (int y = tip.y() - reach; y < tip.y(); y++) {
            for (int x = tip.x() - reach; x <= tip.x() + reach; x++) {
                if (split.labelAt(x, y) == label) count++;
            }
        }
        return count;
    }

    // ------------------------------------------------------------- the tips

    /** The highest point of the player's region, anywhere. */
    private static Coordinate highest(WatershedSplitter.Split split, int label) {
        int w = split.width();
        int[] labels = split.labels();
        for (int i = 0; i < labels.length; i++) {
            if (labels[i] == label) {
                return new Coordinate(split.x0() + i % w, split.y0() + i / w);
            }
        }
        return null;
    }

    /**
     * The highest point of the player's region within one padding of where
     * their tip was last frame -- a thumb cannot jump further in a thirtieth
     * of a second, and without this the tip could leap onto anything else
     * coloured as that player, such as a skin-coloured picture. Falls back to
     * the highest point anywhere if there is no last tip or nothing nearby.
     */
    private static Coordinate highestNear(WatershedSplitter.Split split, int label,
                                          Coordinate last, int reach) {
        if (last == null) return highest(split, label);
        int w = split.width();
        int[] labels = split.labels();
        for (int i = 0; i < labels.length; i++) {
            if (labels[i] != label) continue;
            int x = split.x0() + i % w, y = split.y0() + i / w;
            if (Math.abs(x - last.x()) <= reach && Math.abs(y - last.y()) <= reach) {
                return new Coordinate(x, y);
            }
        }
        return highest(split, label);
    }

    /** The nearest skin pixel to a point, within the snap radius, or null. */
    private Coordinate snap(BufferedImage frame, int x, int y) {
        int r = config.snapRadius();
        Coordinate best = null;
        long bestDistance = Long.MAX_VALUE;
        for (int yy = Math.max(0, y - r); yy <= Math.min(frame.getHeight() - 1, y + r); yy++) {
            for (int xx = Math.max(0, x - r); xx <= Math.min(frame.getWidth() - 1, x + r); xx++) {
                if (!skin.isSkin(frame.getRGB(xx, yy))) continue;
                long d = (long) (xx - x) * (xx - x) + (long) (yy - y) * (yy - y);
                if (d < bestDistance) { bestDistance = d; best = new Coordinate(xx, yy); }
            }
        }
        return best;
    }

    // ------------------------------------------------------- hand movement

    /**
     * How far one player's hand moved since the last frame, as {dx, dy}: the
     * shift that makes a sample of last frame's pixels inside that player's
     * region best match this frame. Coarse search first, then refined.
     */
    static int[] estimateShift(int[] before, int[] now, int width, int height,
                               WatershedSplitter.Split split, int label) {
        int total = 0;
        for (int value : split.labels()) if (value == label) total++;
        if (total < 30) return new int[2];
        int stride = Math.max(1, total / 400);
        List<int[]> samples = new ArrayList<>();
        int seen = 0;
        for (int y = 0; y < split.height(); y++) {
            for (int x = 0; x < split.width(); x++) {
                if (split.labels()[y * split.width() + x] != label) continue;
                if (seen++ % stride == 0) samples.add(new int[] {split.x0() + x, split.y0() + y});
            }
        }
        int bestX = 0, bestY = 0;
        long best = shiftCost(before, now, width, height, samples, 0, 0);
        for (int dy = -MAX_SHIFT; dy <= MAX_SHIFT; dy += 6) {
            for (int dx = -MAX_SHIFT; dx <= MAX_SHIFT; dx += 6) {
                long c = shiftCost(before, now, width, height, samples, dx, dy);
                if (c < best) { best = c; bestX = dx; bestY = dy; }
            }
        }
        int cx = bestX, cy = bestY;
        for (int dy = cy - 5; dy <= cy + 5; dy++) {
            for (int dx = cx - 5; dx <= cx + 5; dx++) {
                long c = shiftCost(before, now, width, height, samples, dx, dy);
                if (c < best) { best = c; bestX = dx; bestY = dy; }
            }
        }
        return new int[] {bestX, bestY};
    }

    private static long shiftCost(int[] before, int[] now, int width, int height,
                                  List<int[]> samples, int dx, int dy) {
        long sum = 0;
        for (int[] p : samples) {
            int nx = p[0] + dx, ny = p[1] + dy;
            if (nx < 0 || ny < 0 || nx >= width || ny >= height) { sum += 255; continue; }
            sum += Math.abs(before[p[1] * width + p[0]] - now[ny * width + nx]);
        }
        return sum;
    }

    /** Brightness of every pixel, row-major. */
    static int[] luma(BufferedImage frame) {
        int w = frame.getWidth(), h = frame.getHeight();
        int[] out = new int[w * h];
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            frame.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                int rgb = row[x];
                out[y * w + x] = (299 * ((rgb >> 16) & 0xFF) + 587 * ((rgb >> 8) & 0xFF)
                        + 114 * (rgb & 0xFF)) / 1000;
            }
        }
        return out;
    }
}
