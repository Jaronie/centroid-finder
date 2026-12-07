package io.github.jaronie.centroidFinder;

import java.awt.image.BufferedImage;

/**
 * Follows both thumb tips, splitting touching hands apart each frame.
 *
 * <p>Each frame: take the area around the two tips, split it into P1's hand and
 * P2's hand with {@link WatershedSplitter} seeded at the last tips, then find
 * each tip <b>inside its own player's region only</b>.
 *
 * <p>That last part is what {@link ThumbTipFollower} could not do. It took the
 * highest skin pixel near the last position, so when P3's thumb lay on top of
 * P1's on p3_wins_p1, the highest pixel near P1's tip was always P3's thumb,
 * and P1's real tip -- lower and to the right, plainly visible -- was never
 * picked. With the hands split, P3's thumb is not in P1's region at all.
 *
 * <p>If a player's region has nothing near their last tip, that thumb is
 * reported missing: it is covered, which is a pin.
 */
public final class ThumbSplitFollower {

    /**
     * @param searchRadius how far from the last tip to look for the new one
     * @param padding      how far around the two tips the split extends
     * @param snapRadius   how far a seed may move to land on skin
     */
    public record Config(int searchRadius, int padding, int snapRadius, int seedRadius,
                         boolean judgeStacking) {
        public Config(int searchRadius, int padding, int snapRadius) {
            this(searchRadius, padding, snapRadius, Math.max(2, searchRadius / 5), false);
        }

        public Config(int searchRadius, int padding, int snapRadius, int seedRadius) {
            this(searchRadius, padding, snapRadius, seedRadius, false);
        }

        /** The same settings with the on-top check switched on. */
        public Config withStacking() {
            return new Config(searchRadius, padding, snapRadius, seedRadius, true);
        }

        public Config {
            if (searchRadius < 1 || padding < 1 || snapRadius < 0 || seedRadius < 0) {
                throw new IllegalArgumentException("Bad config: " + this);
            }
        }
    }

    private final Config config;
    private final RednessShareBinarizer skin = new RednessShareBinarizer();

    private double x1, y1, x2, y2;
    private boolean found1, found2;
    private int lost1, lost2;
    private boolean started;
    private WatershedSplitter.Split lastSplit;
    private int lastOnTop = WatershedSplitter.NONE;
    private int[] lastLuma;

    public ThumbSplitFollower(Config config) {
        this.config = config;
    }

    public void start(Coordinate p1Tip, Coordinate p2Tip) {
        x1 = p1Tip.x(); y1 = p1Tip.y();
        x2 = p2Tip.x(); y2 = p2Tip.y();
        found1 = found2 = true;
        started = true;
    }

    /** How far in from the edge of last frame's regions a pixel must be to carry over. */
    private static final int ERODE = 4;

    /** Both dots lost for this many frames in a row triggers a whole-frame search. */
    private static final int REACQUIRE_AFTER = 3;

    /** Tips come back in the frame's own coordinates. */
    public FrameTips update(BufferedImage frame, double seconds) {
        if (!started) throw new IllegalStateException("start(...) first");

        // When the hands move fast -- dropping into a pin, say -- both dots
        // can lose them in the same moment and then sit searching empty wall,
        // because the hands have left the area being searched (p2_win from
        // 2.6s on). Find them again across the whole frame: the highest point
        // of the hands on the left is P1, on the right is P2. Using the side
        // is safe for identity because P1 is always the left player.
        if (lost1 >= REACQUIRE_AFTER && lost2 >= REACQUIRE_AFTER) {
            Coordinate[] again = findBothThumbs(frame);
            if (again != null) {
                x1 = again[0].x(); y1 = again[0].y();
                x2 = again[1].x(); y2 = again[1].y();
                lost1 = lost2 = 0;
                lastSplit = null;               // the hands moved; old regions are stale
                lastLuma = null;
            }
        }

        int pad = config.padding();
        int left = (int) Math.min(x1, x2) - pad, top = (int) Math.min(y1, y2) - pad;
        int right = (int) Math.max(x1, x2) + pad, bottom = (int) Math.max(y1, y2) + pad;

        int[] luma = luma(frame);
        int[] shift1 = new int[2], shift2 = new int[2];
        if (lastSplit != null && lastLuma != null && lastLuma.length == luma.length) {
            shift1 = estimateShift(lastLuma, luma, frame.getWidth(), frame.getHeight(),
                    lastSplit, WatershedSplitter.FIRST);
            shift2 = estimateShift(lastLuma, luma, frame.getWidth(), frame.getHeight(),
                    lastSplit, WatershedSplitter.SECOND);
            // Move each tip with its hand before searching for it, so a fast
            // move does not leave the search box behind.
            if (!found1 || lost1 == 0) { x1 += shift1[0]; y1 += shift1[1]; }
            if (!found2 || lost2 == 0) { x2 += shift2[0]; y2 += shift2[1]; }
            left = (int) Math.min(x1, x2) - pad; top = (int) Math.min(y1, y2) - pad;
            right = (int) Math.max(x1, x2) + pad; bottom = (int) Math.max(y1, y2) + pad;
        }

        Coordinate seed1 = snap(frame, (int) x1, (int) y1);
        Coordinate seed2 = snap(frame, (int) x2, (int) y2);
        WatershedSplitter.Split split = WatershedSplitter.split(frame, skin,
                left, top, right - left, bottom - top, seed1, seed2, config.seedRadius(),
                lastSplit, ERODE, shift1, shift2, true);
        lastSplit = split;
        lastLuma = luma;

        Coordinate tip1 = highestNear(split, WatershedSplitter.FIRST, x1, y1, lost1);
        Coordinate tip2 = highestNear(split, WatershedSplitter.SECOND, x2, y2, lost2);

        if (tip1 != null) { x1 = tip1.x(); y1 = tip1.y(); found1 = true; lost1 = 0; }
        else { found1 = false; lost1++; }
        if (tip2 != null) { x2 = tip2.x(); y2 = tip2.y(); found2 = true; lost2 = 0; }
        else { found2 = false; lost2++; }

        // While the thumbs touch, who is pinning is read from the split, not
        // from dot heights: in the area around the two thumbs, in the columns
        // where both hands appear, whose region is on top? When one thumb lies
        // flat on the other, the hidden thumb's dot lands on the nearest real
        // top of that hand -- on p1_win, P2's knuckle, sticking out past the
        // end of P1's thumb at the same height -- so the dots read as level
        // while P1 is plainly on top. The one underneath is reported covered,
        // which the referee already counts as pinned by the visible one.
        //
        // Off by default. On the recorded clips it scored worse (4/8 against
        // 5/8): it faithfully reports the split, and the split is still wrong
        // for long stretches -- on p1_win from 3s P2's region spreads over the
        // top of P1's thumb, and the check then calls P2 on top for two
        // seconds. Switch it on once the split holds up.
        lastOnTop = onTop(split);
        if (config.judgeStacking()) {
            if (lastOnTop == WatershedSplitter.FIRST) found2 = false;
            if (lastOnTop == WatershedSplitter.SECOND) found1 = false;
        }

        return new FrameTips(seconds,
                found1 ? new TipResult(Anchor.P1, tip1, TipSource.MERGED) : TipResult.missing(Anchor.P1),
                found2 ? new TipResult(Anchor.P2, tip2, TipSource.MERGED) : TipResult.missing(Anchor.P2));
    }

    /** Whose hand was on top where the thumbs overlapped last frame, or NONE. */
    public int lastOnTop() {
        return lastOnTop;
    }

    /** The split from the most recent frame, for inspection. */
    public WatershedSplitter.Split lastSplit() {
        return lastSplit;
    }

    /**
     * The highest pixel of this player's region near the last tip. Only this
     * player's region is searched, so the other thumb can never win.
     */
    private Coordinate highestNear(WatershedSplitter.Split split, int label,
                                   double lastX, double lastY, int lostFrames) {
        // Look a little wider each frame it is missing; it kept moving.
        int radius = config.searchRadius() * Math.min(4, 1 + lostFrames);
        int cx = (int) Math.round(lastX), cy = (int) Math.round(lastY);
        Coordinate best = null;
        for (int y = cy - radius; y <= cy + radius; y++) {
            for (int x = cx - radius; x <= cx + radius; x++) {
                if (split.labelAt(x, y) != label) continue;
                // A tip has to sit on a solid part of the region, not on a
                // sliver a few pixels wide. On p1_win P2's region ran a thin
                // strip up a crease in P1's thumb, P2's dot climbed it to the
                // top, and the two dots read as level.
                if (!solid(split, label, x, y)) continue;
                if (best == null || y < best.y()
                        || (y == best.y() && Math.abs(x - cx) < Math.abs(best.x() - cx))) {
                    best = new Coordinate(x, y);
                }
            }
        }
        return best;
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

    /** Sampling step for the whole-frame search: coarse is enough to find a thumb. */
    private static final int GRID = 3;

    /**
     * The highest skin point on each side of the hands, over the whole frame,
     * or null if no hands are visible. Blobs touching the top edge are
     * ignored: arms come in from the sides and bottom, and the skin-coloured
     * artwork behind some players reaches the top.
     */
    private Coordinate[] findBothThumbs(BufferedImage frame) {
        int w = frame.getWidth() / GRID, h = frame.getHeight() / GRID;
        boolean[] on = new boolean[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                on[y * w + x] = skin.isSkin(frame.getRGB(x * GRID, y * GRID));
            }
        }
        int[] component = new int[w * h];
        java.util.List<int[]> sizes = new java.util.ArrayList<>();   // {id, size}
        int id = 0;
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        for (int start = 0; start < on.length; start++) {
            if (!on[start] || component[start] != 0) continue;
            id++;
            int size = 0;
            boolean touchesTop = false;
            component[start] = id;
            queue.add(start);
            while (!queue.isEmpty()) {
                int i = queue.poll();
                size++;
                int x = i % w, y = i / w;
                if (y == 0) touchesTop = true;
                if (x > 0 && on[i - 1] && component[i - 1] == 0) { component[i - 1] = id; queue.add(i - 1); }
                if (x < w - 1 && on[i + 1] && component[i + 1] == 0) { component[i + 1] = id; queue.add(i + 1); }
                if (y > 0 && on[i - w] && component[i - w] == 0) { component[i - w] = id; queue.add(i - w); }
                if (y < h - 1 && on[i + w] && component[i + w] == 0) { component[i + w] = id; queue.add(i + w); }
            }
            if (!touchesTop) sizes.add(new int[] {id, size});
        }
        if (sizes.isEmpty()) return null;
        sizes.sort((a, b) -> Integer.compare(b[1], a[1]));
        if (sizes.get(0)[1] < 50) return null;
        int first = sizes.get(0)[0];
        int second = sizes.size() > 1 && sizes.get(1)[1] >= sizes.get(0)[1] / 5 ? sizes.get(1)[0] : -1;

        int minX = Integer.MAX_VALUE, maxX = -1;
        for (int i = 0; i < on.length; i++) {
            if (component[i] != first && component[i] != second) continue;
            int x = i % w;
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
        }
        int middle = (minX + maxX) / 2;
        int[] left = null, right = null;
        for (int i = 0; i < on.length; i++) {
            if (component[i] != first && component[i] != second) continue;
            int x = i % w, y = i / w;
            if (x <= middle) { if (left == null || y < left[1]) left = new int[] {x, y}; }
            else if (right == null || y < right[1]) right = new int[] {x, y};
        }
        if (left == null || right == null) return null;
        return new Coordinate[] {
                new Coordinate(left[0] * GRID, left[1] * GRID),
                new Coordinate(right[0] * GRID, right[1] * GRID)};
    }

    /** Largest hand movement looked for between two frames, in pixels. */
    private static final int MAX_SHIFT = 72;

    /**
     * How far one player's hand moved since the last frame, as {dx, dy}.
     *
     * <p>Takes a sample of pixels from inside that player's region last frame
     * and finds the shift that makes them look most like the same pixels this
     * frame (smallest summed brightness difference). Coarse first, then
     * refined, so a 70px move costs a few thousand comparisons, not millions.
     */
    static int[] estimateShift(int[] before, int[] now, int width, int height,
                                       WatershedSplitter.Split split, int label) {
        java.util.List<int[]> samples = new java.util.ArrayList<>();
        int total = 0;
        for (int i = 0; i < split.labels().length; i++) if (split.labels()[i] == label) total++;
        if (total < 30) return new int[2];
        int stride = Math.max(1, total / 400);
        int seen = 0;
        for (int y = 0; y < split.height(); y++) {
            for (int x = 0; x < split.width(); x++) {
                if (split.labels()[y * split.width() + x] != label) continue;
                if (seen++ % stride == 0) samples.add(new int[] {split.x0() + x, split.y0() + y});
            }
        }
        int bestX = 0, bestY = 0;
        long best = cost(before, now, width, height, samples, 0, 0);
        for (int dy = -MAX_SHIFT; dy <= MAX_SHIFT; dy += 6) {
            for (int dx = -MAX_SHIFT; dx <= MAX_SHIFT; dx += 6) {
                long c = cost(before, now, width, height, samples, dx, dy);
                if (c < best) { best = c; bestX = dx; bestY = dy; }
            }
        }
        int cx = bestX, cy = bestY;
        for (int dy = cy - 5; dy <= cy + 5; dy++) {
            for (int dx = cx - 5; dx <= cx + 5; dx++) {
                long c = cost(before, now, width, height, samples, dx, dy);
                if (c < best) { best = c; bestX = dx; bestY = dy; }
            }
        }
        return new int[] {bestX, bestY};
    }

    private static long cost(int[] before, int[] now, int width, int height,
                             java.util.List<int[]> samples, int dx, int dy) {
        long sum = 0;
        for (int[] p : samples) {
            int nx = p[0] + dx, ny = p[1] + dy;
            if (nx < 0 || ny < 0 || nx >= width || ny >= height) { sum += 255; continue; }
            sum += Math.abs(before[p[1] * width + p[0]] - now[ny * width + nx]);
        }
        return sum;
    }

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

    /** Thinner than this, a run of a player's region is a sliver, not a thumb. */
    private static final int SOLID = 3;

    private static boolean solid(WatershedSplitter.Split split, int label, int x, int y) {
        // Below the point the thumb must continue: a tip has its thumb under
        // or beside it, so check down and to both sides.
        return split.labelAt(x, y + SOLID) == label
                && split.labelAt(x - SOLID, y + SOLID) == label
                && split.labelAt(x + SOLID, y + SOLID) == label;
    }


    /**
     * Whose region is on top where the two hands overlap, near the thumbs:
     * FIRST, SECOND, or NONE when they are not stacked.
     *
     * <p>Only a band just below the top of the thumbs is looked at. Lower
     * down, the clasped fingers overlap too and say nothing about the pin.
     * Within it, each column where BOTH regions appear votes for whichever
     * starts higher. Thumbs side by side give almost no such columns, since
     * each column is one hand or the other, so a stalemate does not count.
     */
    private int onTop(WatershedSplitter.Split split) {
        int unit = config.padding();
        int bandHeight = Math.max(6, unit * 6 / 10);
        int margin = Math.max(6, unit / 2);
        int gap = Math.max(3, unit * 8 / 100);
        int minColumns = Math.max(4, unit * 15 / 100);

        int left = (int) Math.min(x1, x2) - margin, right = (int) Math.max(x1, x2) + margin;
        int bandTop = Integer.MAX_VALUE;
        for (int y = split.y0(); y < split.y0() + split.height() && bandTop == Integer.MAX_VALUE; y++) {
            for (int x = left; x <= right; x++) {
                if (split.labelAt(x, y) != WatershedSplitter.NONE) { bandTop = y; break; }
            }
        }
        if (bandTop == Integer.MAX_VALUE) return WatershedSplitter.NONE;

        int firstAbove = 0, secondAbove = 0;
        for (int x = left; x <= right; x++) {
            int top1 = -1, top2 = -1;
            for (int y = bandTop; y <= bandTop + bandHeight; y++) {
                int label = split.labelAt(x, y);
                if (label == WatershedSplitter.FIRST && top1 < 0) top1 = y;
                if (label == WatershedSplitter.SECOND && top2 < 0) top2 = y;
            }
            if (top1 < 0 || top2 < 0) continue;
            if (top1 + gap <= top2) firstAbove++;
            else if (top2 + gap <= top1) secondAbove++;
        }
        int stacked = firstAbove + secondAbove;
        if (stacked < minColumns) return WatershedSplitter.NONE;
        if (firstAbove * 10 >= stacked * 7) return WatershedSplitter.FIRST;
        if (secondAbove * 10 >= stacked * 7) return WatershedSplitter.SECOND;
        return WatershedSplitter.NONE;
    }
}
