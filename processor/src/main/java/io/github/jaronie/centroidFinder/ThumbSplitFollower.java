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
    public record Config(int searchRadius, int padding, int snapRadius, int seedRadius) {
        public Config(int searchRadius, int padding, int snapRadius) {
            this(searchRadius, padding, snapRadius, Math.max(2, searchRadius / 5));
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

    public ThumbSplitFollower(Config config) {
        this.config = config;
    }

    public void start(Coordinate p1Tip, Coordinate p2Tip) {
        x1 = p1Tip.x(); y1 = p1Tip.y();
        x2 = p2Tip.x(); y2 = p2Tip.y();
        found1 = found2 = true;
        started = true;
    }

    /** Tips come back in the frame's own coordinates. */
    public FrameTips update(BufferedImage frame, double seconds) {
        if (!started) throw new IllegalStateException("start(...) first");

        int pad = config.padding();
        int left = (int) Math.min(x1, x2) - pad, top = (int) Math.min(y1, y2) - pad;
        int right = (int) Math.max(x1, x2) + pad, bottom = (int) Math.max(y1, y2) + pad;

        Coordinate seed1 = snap(frame, (int) x1, (int) y1);
        Coordinate seed2 = snap(frame, (int) x2, (int) y2);
        WatershedSplitter.Split split = WatershedSplitter.split(frame, skin,
                left, top, right - left, bottom - top, seed1, seed2, config.seedRadius());
        lastSplit = split;

        Coordinate tip1 = highestNear(split, WatershedSplitter.FIRST, x1, y1, lost1);
        Coordinate tip2 = highestNear(split, WatershedSplitter.SECOND, x2, y2, lost2);

        if (tip1 != null) { x1 = tip1.x(); y1 = tip1.y(); found1 = true; lost1 = 0; }
        else { found1 = false; lost1++; }
        if (tip2 != null) { x2 = tip2.x(); y2 = tip2.y(); found2 = true; lost2 = 0; }
        else { found2 = false; lost2++; }

        return new FrameTips(seconds,
                found1 ? new TipResult(Anchor.P1, tip1, TipSource.MERGED) : TipResult.missing(Anchor.P1),
                found2 ? new TipResult(Anchor.P2, tip2, TipSource.MERGED) : TipResult.missing(Anchor.P2));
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
}
