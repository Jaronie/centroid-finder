package io.github.jaronie.centroidFinder;

import java.awt.image.BufferedImage;
import java.util.ArrayDeque;

/**
 * Follows both thumbs by splitting the hands apart from the HANDS outward.
 *
 * <p>The user clicks each player's hand, not their thumb. Each frame the
 * watershed grows P1's region from P1's hand and from where P1's arm enters on
 * the left, and P2's from P2's hand and the right. Each thumb is then found
 * inside its own player's region.
 *
 * <p>Why from the hands: a thumb joins its own hand through smooth, unbroken
 * skin at its base, but touches the other thumb only across a crease. Grown
 * from the hands, each region reaches its own thumb through the base before
 * the other region can get there across the crease, so the dividing line falls
 * between the thumbs. Grown from the thumb tips instead
 * ({@link ThumbSplitFollower}), the two starting points end up a few pixels
 * apart whenever one thumb presses on the other, and the line falls on
 * whichever crease is nearby -- often a wrinkle inside one thumb, which is how
 * the front of P1's thumb got labelled P2 on p1_win.
 *
 * <p>The thumb tip is the point of the player's region farthest from their
 * hand, measured through the region, among the points above the hand: the
 * thumb is the part that sticks out upward.
 */
public final class HandSplitFollower {

    /**
     * @param padding    how far around the hands the split extends; it has to
     *                   reach the thumbs above them
     * @param handRadius size of the patch around each hand click that seeds
     *                   that player's region
     * @param snapRadius how far a hand point may move to land on skin
     */
    public record Config(int padding, int handRadius, int snapRadius) {
        public Config {
            if (padding < 1 || handRadius < 1 || snapRadius < 0) {
                throw new IllegalArgumentException("Bad config: " + this);
            }
        }
    }

    private final Config config;
    private final RednessShareBinarizer skin = new RednessShareBinarizer();

    private double hand1X, hand1Y, hand2X, hand2Y;
    private boolean started;
    private WatershedSplitter.Split lastSplit;
    private Coordinate lastTip1, lastTip2;
    private int[] lastLuma;

    public HandSplitFollower(Config config) {
        this.config = config;
    }

    /** Takes the two hand clicks, in the frame's coordinates. */
    public void start(Coordinate p1Hand, Coordinate p2Hand) {
        hand1X = p1Hand.x(); hand1Y = p1Hand.y();
        hand2X = p2Hand.x(); hand2Y = p2Hand.y();
        started = true;
    }

    public FrameTips update(BufferedImage frame, double seconds) {
        if (!started) throw new IllegalStateException("start(...) first");

        // The hands move: shift each hand point by how far that player's
        // region moved since the last frame.
        int[] luma = ThumbSplitFollower.luma(frame);
        if (lastSplit != null && lastLuma != null && lastLuma.length == luma.length) {
            int[] s1 = ThumbSplitFollower.estimateShift(lastLuma, luma, frame.getWidth(),
                    frame.getHeight(), lastSplit, WatershedSplitter.FIRST);
            int[] s2 = ThumbSplitFollower.estimateShift(lastLuma, luma, frame.getWidth(),
                    frame.getHeight(), lastSplit, WatershedSplitter.SECOND);
            hand1X += s1[0]; hand1Y += s1[1];
            hand2X += s2[0]; hand2Y += s2[1];
        }
        lastLuma = luma;

        Coordinate hand1 = snap(frame, (int) hand1X, (int) hand1Y);
        Coordinate hand2 = snap(frame, (int) hand2X, (int) hand2Y);
        if (hand1 != null) { hand1X = hand1.x(); hand1Y = hand1.y(); }
        if (hand2 != null) { hand2X = hand2.x(); hand2Y = hand2.y(); }

        int pad = config.padding();
        int left = (int) Math.min(hand1X, hand2X) - pad;
        int right = (int) Math.max(hand1X, hand2X) + pad;
        // Thumbs stand well above the middle of the hand: at 1.5x padding the
        // box top cut through them on p1_win, and the "tip" jumped between
        // whatever bits of hand were left.
        int top = (int) Math.min(hand1Y, hand2Y) - pad * 4;
        int bottom = (int) Math.max(hand1Y, hand2Y) + pad / 2;

        WatershedSplitter.Split split = WatershedSplitter.split(frame, skin,
                left, top, right - left, bottom - top, hand1, hand2, config.handRadius(),
                null, 0, new int[2], new int[2], true,
                // Edge seeds start a little above the hands: arms can come in
                // higher than the hand click (p2_win from 5.8s, where P1's arm
                // went unseeded and P2's region took P1's whole hand), but the
                // artwork above the players is much higher than that.
                (int) (Math.min(hand1Y, hand2Y) - pad * 1.5),
                LOOSE_REACH_OFF ? 0 : Math.max(3, pad * 8 / 100));
        lastSplit = split;

        // The tip is the thumb itself: the point of the player's region
        // farthest from their hand, measured through the region, among the
        // points above the hand. The highest point of the region was the
        // pinned player's KNUCKLE whenever their thumb was pressed under the
        // other one -- nearly as high as a raised thumb, so a pinned thumb
        // never looked down (p1_wins_p3). The shadow fill now keeps the thumb
        // joined to the hand, which is what made this jumpy before.
        Coordinate tip1 = hand1 == null ? null : (FARTHEST_TIP
                ? thumbTip(split, WatershedSplitter.FIRST, hand1)
                : highestNear(split, WatershedSplitter.FIRST, lastTip1, pad));
        Coordinate tip2 = hand2 == null ? null : (FARTHEST_TIP
                ? thumbTip(split, WatershedSplitter.SECOND, hand2)
                : highestNear(split, WatershedSplitter.SECOND, lastTip2, pad));
        if (tip1 != null) lastTip1 = tip1;
        if (tip2 != null) lastTip2 = tip2;

        // A pin is BOTH thumbs well down from their own raised height, with
        // one on top -- the pinner lays its thumb flat to press, so it comes
        // down too (p1_win: P1 from ~340px above its hand to ~155, P2 to
        // ~210). Measured against each player's own raised thumb, not a
        // height in the frame, because the hands move hundreds of pixels over
        // a game. Thumbs that are up -- a lead, a stalemate -- never count.
        if (tip1 != null) rise1.add(hand1Y - tip1.y());
        if (tip2 != null) rise2.add(hand2Y - tip2.y());
        if (tip1 != null) lowered1 = lowered(lowered1, hand1Y - tip1.y(), rise1);
        if (tip2 != null) lowered2 = lowered(lowered2, hand2Y - tip2.y(), rise2);

        // Both down: the one underneath is reported covered, which the
        // referee counts as pinned by the other. "Underneath" is the lower tip
        // in the frame.
        // A pin is one player's thumb down with the OTHER player's hand right
        // on top of it -- in the area just above the down thumb's tip. The
        // winner's own thumb height does not matter: in p2_win and p1_wins_p3
        // the winner presses at an angle, barely lowering its own thumb, so
        // requiring both thumbs down missed both pins.
        //
        // Who is on top is then decided over the last half second and is
        // sticky: the split occasionally hands a piece of one thumb to the
        // other player for a few frames, and frame by frame that flipped the
        // pinner and reset the hold clock.
        boolean show1 = tip1 != null, show2 = tip2 != null;
        int reach = Math.max(6, pad / 2);
        boolean p2Covered = show1 && show2 && lowered2 && onTopOf(split, WatershedSplitter.FIRST, tip2, reach);
        boolean p1Covered = show1 && show2 && lowered1 && onTopOf(split, WatershedSplitter.SECOND, tip1, reach);
        // Both thumbs down is a pin too, the lower one underneath. The two
        // rules catch different pins: on p3_wins_p1 both thumbs come down but
        // P3's hand is not directly over P1's highest point.
        if (show1 && show2 && lowered1 && lowered2 && !p1Covered && !p2Covered) {
            if (tip1.y() > tip2.y()) p1Covered = true; else p2Covered = true;
        }
        lastDiag = new Diag(
                tip1 == null ? Double.NaN : hand1Y - tip1.y(), rise1.ready() ? rise1.value() : Double.NaN, lowered1,
                tip1 == null ? -1 : countAbove(split, WatershedSplitter.SECOND, tip1, reach),
                tip2 == null ? Double.NaN : hand2Y - tip2.y(), rise2.ready() ? rise2.value() : Double.NaN, lowered2,
                tip2 == null ? -1 : countAbove(split, WatershedSplitter.FIRST, tip2, reach),
                Math.max(10, reach * reach / 10), p1Covered, p2Covered);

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
            // Tried: holding a pin through frames where it is not seen (start
            // at 60% of the last half second, end at 70% absent). It held on
            // to false pins as well as real ones -- stalemate.MOV reported a
            // win -- and did not fix p2_win or p1_wins_p3.
            recentFirstOnTop.clear();
            onTop = 0;
        }
        return new FrameTips(seconds,
                show1 ? new TipResult(Anchor.P1, tip1, TipSource.MERGED) : TipResult.missing(Anchor.P1),
                show2 ? new TipResult(Anchor.P2, tip2, TipSource.MERGED) : TipResult.missing(Anchor.P2));
    }

    /** Each player's thumb height above their hand, over the clip so far. */
    private final Baseline rise1 = new Baseline(), rise2 = new Baseline();
    private boolean lowered1, lowered2;

    /** Frames looked back over when deciding who is on top: about half a second. */
    private static final int MAJORITY_FRAMES = 15;
    /**
     * Also a pin when only the LOSER's thumb is down, provided the other tip
     * is higher. A pinner pressing at an angle hardly lowers its own thumb
     * (p1_wins_p3: P1 at ~200px above its hand against ~300 raised).
     */
    /** Switch for comparing runs with and without the loose-skin fill. */
    static boolean LOOSE_REACH_OFF = Boolean.parseBoolean(System.getProperty("thumbwar.noLoose", "false"));

    /** Tip = farthest along the hand (true) or highest point near the last tip (false). */
    static boolean FARTHEST_TIP = Boolean.parseBoolean(System.getProperty("thumbwar.farthestTip", "false"));

    static boolean LOSER_ONLY = Boolean.parseBoolean(System.getProperty("thumbwar.loserOnly", "false"));
    /** Who is on top while both thumbs are down: 0 undecided, 1 P1, 2 P2. */
    private int onTop;
    private final java.util.ArrayDeque<Boolean> recentFirstOnTop = new java.util.ArrayDeque<>();

    /** Down once under 70% of the raised height; back up again above 80%. */
    private static boolean lowered(boolean was, double rise, Baseline raised) {
        if (!raised.ready()) return false;
        double up = raised.value();
        if (up <= 0) return false;
        return was ? rise < up * 0.80 : rise < up * 0.70;
    }

    /**
     * How high a player's thumb stands above their hand when raised: the 90th
     * percentile of everything seen so far. Not the first few frames -- on
     * p1_win the thumbs were still coming up for the first half second, and a
     * baseline taken then made raised thumbs look half lowered.
     */
    private static final class Baseline {
        private final java.util.List<Double> values = new java.util.ArrayList<>();
        void add(double v) { values.add(v); }
        boolean ready() { return values.size() >= 15; }
        double value() {
            java.util.List<Double> sorted = new java.util.ArrayList<>(values);
            java.util.Collections.sort(sorted);
            return sorted.get((int) (sorted.size() * 0.9));
        }
    }

    /** Whether each player's thumb is currently well down from raised, for inspection. */
    public boolean pressed(String player) {
        return Anchor.P1.equals(player) ? lowered1 : lowered2;
    }

    /** The split from the most recent frame, for inspection. */
    public WatershedSplitter.Split lastSplit() {
        return lastSplit;
    }

    /** Where each hand point is now, for inspection. */
    public Coordinate hand(String player) {
        return Anchor.P1.equals(player)
                ? new Coordinate((int) hand1X, (int) hand1Y)
                : new Coordinate((int) hand2X, (int) hand2Y);
    }

    /**
     * The point of this player's region farthest from their hand, measured
     * through the region, among the points above the hand. If no part of the
     * region is above the hand, the thumb is not showing.
     */
    private static Coordinate thumbTip(WatershedSplitter.Split split, int label, Coordinate hand) {
        int w = split.width(), h = split.height();
        int sx = hand.x() - split.x0(), sy = hand.y() - split.y0();
        if (sx < 0 || sy < 0 || sx >= w || sy >= h) return null;
        int start = sy * w + sx;
        if (split.labels()[start] != label) return null;

        int[] distance = new int[w * h];
        java.util.Arrays.fill(distance, -1);
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        distance[start] = 0;
        queue.add(start);
        int best = -1, bestDistance = -1;
        while (!queue.isEmpty()) {
            int i = queue.poll();
            int x = i % w, y = i / w;
            if (y < sy && (distance[i] > bestDistance
                    || (distance[i] == bestDistance && y < best / w))) {
                bestDistance = distance[i];
                best = i;
            }
            int[] next = {x > 0 ? i - 1 : -1, x < w - 1 ? i + 1 : -1,
                          y > 0 ? i - w : -1, y < h - 1 ? i + w : -1};
            for (int j : next) {
                if (j < 0 || distance[j] >= 0 || split.labels()[j] != label) continue;
                distance[j] = distance[i] + 1;
                queue.add(j);
            }
        }
        if (best < 0) return null;
        return new Coordinate(split.x0() + best % w, split.y0() + best / w);
    }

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

    /**
     * The highest point of this player's region: their thumb tip, now that
     * the region really is their hand. Measuring "farthest along the hand"
     * instead stopped short whenever a shadow gap in the skin mask cut the
     * thumb off from the hand -- the dot sat halfway down P1's thumb on
     * p1_win.
     */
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
     * their tip was last frame -- a thumb cannot jump further than that in a
     * thirtieth of a second. Taking the highest point anywhere in the region
     * let the tip leap onto whatever else got coloured as that player: on
     * p1_wins_p3 the camera panned up to the orange artwork, which joined
     * P1's region, and P1's "tip" sat on the picture frame. With no last tip
     * yet, or nothing nearby, it falls back to the highest point anywhere.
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

    /**
     * Whether the given player's region sits right on top of a thumb tip:
     * enough of it in the area just above the tip, within reach either side.
     */
    private static boolean onTopOf(WatershedSplitter.Split split, int label, Coordinate tip, int reach) {
        return countAbove(split, label, tip, reach) >= Math.max(10, reach * reach / 10);
    }

    private static int countAbove(WatershedSplitter.Split split, int label, Coordinate tip, int reach) {
        int count = 0;
        for (int y = tip.y() - reach; y < tip.y(); y++) {
            for (int x = tip.x() - reach; x <= tip.x() + reach; x++) {
                if (split.labelAt(x, y) == label) count++;
            }
        }
        return count;
    }

    /**
     * Every check behind this frame's pin decision, for diagnosing frames
     * where a held pin drops out. rise = thumb tip height above its own
     * hand; raised = that player's raised height; above = how many of the
     * OTHER player's pixels sit just above this player's tip; needed = how
     * many count as "on top".
     */
    public record Diag(double rise1, double raised1, boolean lowered1, int above1,
                       double rise2, double raised2, boolean lowered2, int above2,
                       int needed, boolean p1Covered, boolean p2Covered) {}

    private Diag lastDiag;

    public Diag lastDiag() {
        return lastDiag;
    }
}
