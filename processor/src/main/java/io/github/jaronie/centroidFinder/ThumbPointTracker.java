package io.github.jaronie.centroidFinder;

import java.awt.image.BufferedImage;

/**
 * Follows two clicked thumb tips through a clip by matching the pixels around
 * them, with no mask, no threshold and no colour target.
 *
 * <p>A deliberate simplification of the geodesic path. That path exists to
 * split one merged silhouette into two hands, but the question this project
 * actually asks is only "which thumb is higher", and that needs two tracked
 * points rather than a segmentation. Here identity comes from the two clicks
 * and is carried forward by tracking, so nothing has to be recognised as a
 * hand, a thumb or an arm, and nothing has to leave the frame.
 *
 * <p>Because it works on raw pixels it sidesteps the problem that broke the
 * mask on the recorded footage: a hand is a lit side, a shadowed side and two
 * different people's skin, which spans a wider range of colour than the gap to
 * the background wall. A patch of thumb still looks like that patch of thumb
 * whatever its absolute brightness, and normalised correlation is indifferent
 * to the rest.
 *
 * <p><b>Losing a point is the useful part.</b> When a thumb is covered, its
 * patch stops matching anywhere and the confidence collapses. That is a
 * direct reading of occlusion rather than something inferred from geometry,
 * and occlusion is what a pin is -- so the tracker reports the loss and lets
 * the referee call it.
 */
public final class ThumbPointTracker {

    /** Half-width of the patch cut around each thumb tip. */
    public static final int DEFAULT_TEMPLATE_RADIUS = 9;

    /** How far from the predicted position to look. */
    public static final int DEFAULT_SEARCH_RADIUS = 26;

    /** Correlation below which the thumb is considered lost. */
    public static final double DEFAULT_MIN_CONFIDENCE = 0.55;

    /**
     * How much of each accepted match is blended into the template.
     *
     * <p>Zero would let the template go stale as the thumb turns and the light
     * changes; one would let it slide onto whatever it last matched, including
     * the other thumb. Small and slow keeps the original mostly intact while
     * following gradual change.
     */
    public static final double DEFAULT_TEMPLATE_BLEND = 0.10;

    /**
     * Below this separation the two points are judged to be on the same thumb.
     *
     * <p>Two trackers converging on one feature is the classic failure of a
     * pair of independent trackers, and it is also exactly what occlusion
     * looks like -- the covered thumb's best remaining match is the thumb
     * covering it. Either way only one of them can be right.
     */
    public static final int DEFAULT_MIN_SEPARATION = 8;

    public record Config(int templateRadius, int searchRadius, double minConfidence,
                         double templateBlend, int minSeparation) {
        public Config {
            if (templateRadius < 1 || searchRadius < 1) {
                throw new IllegalArgumentException("Radii must be positive: " + this);
            }
            if (minConfidence < -1 || minConfidence > 1) {
                throw new IllegalArgumentException("Confidence must be in [-1,1]: " + this);
            }
            if (templateBlend < 0 || templateBlend > 1) {
                throw new IllegalArgumentException("Blend must be in [0,1]: " + this);
            }
            if (minSeparation < 0) {
                throw new IllegalArgumentException("Separation cannot be negative: " + this);
            }
        }

        public static Config defaults() {
            return new Config(DEFAULT_TEMPLATE_RADIUS, DEFAULT_SEARCH_RADIUS,
                    DEFAULT_MIN_CONFIDENCE, DEFAULT_TEMPLATE_BLEND, DEFAULT_MIN_SEPARATION);
        }
    }

    /** One tracked thumb. */
    private static final class Point {
        final String player;
        double[] template;          // grayscale patch, row-major
        double x, y;                // last accepted position
        double velocityX, velocityY;
        double lastSeconds;
        boolean everSeen;
        boolean visible;
        double confidence;

        Point(String player) {
            this.player = player;
        }
    }

    private final Config config;
    private final Point p1 = new Point(Anchor.P1);
    private final Point p2 = new Point(Anchor.P2);
    private final int side;

    public ThumbPointTracker(Config config) {
        this.config = config == null ? Config.defaults() : config;
        this.side = 2 * this.config.templateRadius() + 1;
    }

    /**
     * Takes the two clicked tips and cuts the first templates from this frame.
     * The clicks are in the same coordinates as the frame.
     */
    public void start(BufferedImage frame, Coordinate p1Tip, Coordinate p2Tip, double seconds) {
        double[] gray = grayscale(frame);
        begin(p1, gray, frame.getWidth(), frame.getHeight(), p1Tip, seconds);
        begin(p2, gray, frame.getWidth(), frame.getHeight(), p2Tip, seconds);
    }

    private void begin(Point point, double[] gray, int width, int height,
                       Coordinate tip, double seconds) {
        point.x = tip.x();
        point.y = tip.y();
        point.template = patch(gray, width, height, tip.x(), tip.y());
        point.everSeen = true;
        point.visible = true;
        point.confidence = 1.0;
        point.lastSeconds = seconds;
    }

    /** Tracks both thumbs into this frame and reports where they are. */
    public FrameTips update(BufferedImage frame, double seconds) {
        if (!p1.everSeen || !p2.everSeen) {
            throw new IllegalStateException("start(...) must be called before update(...)");
        }
        double[] gray = grayscale(frame);
        int width = frame.getWidth(), height = frame.getHeight();

        follow(p1, gray, width, height, seconds);
        follow(p2, gray, width, height, seconds);
        separate();

        return new FrameTips(seconds, report(p1), report(p2));
    }

    private void follow(Point point, double[] gray, int width, int height, double seconds) {
        double dt = Math.max(0, seconds - point.lastSeconds);
        // Look where the thumb is going, not where it was: during fast motion
        // the old position can be outside the search window entirely.
        int predictedX = (int) Math.round(point.x + point.velocityX * dt);
        int predictedY = (int) Math.round(point.y + point.velocityY * dt);

        int bestX = predictedX, bestY = predictedY;
        double best = -2;
        int radius = config.searchRadius();
        for (int y = predictedY - radius; y <= predictedY + radius; y++) {
            for (int x = predictedX - radius; x <= predictedX + radius; x++) {
                if (x < 0 || y < 0 || x >= width || y >= height) continue;
                double score = correlation(point.template, gray, width, height, x, y);
                if (score > best) {
                    best = score;
                    bestX = x;
                    bestY = y;
                }
            }
        }

        point.confidence = best;
        if (best < config.minConfidence()) {
            point.visible = false;         // covered, or gone
            return;
        }

        if (dt > 0) {
            double newVelocityX = (bestX - point.x) / dt;
            double newVelocityY = (bestY - point.y) / dt;
            point.velocityX = 0.5 * point.velocityX + 0.5 * newVelocityX;
            point.velocityY = 0.5 * point.velocityY + 0.5 * newVelocityY;
        }
        point.x = bestX;
        point.y = bestY;
        point.visible = true;
        point.lastSeconds = seconds;
        blend(point, gray, width, height, bestX, bestY);
    }

    /**
     * Two points on the same spot cannot both be right. The weaker match is
     * the one that has lost its thumb -- which, when they are this close, is
     * because the other one is on top of it.
     */
    private void separate() {
        if (!p1.visible || !p2.visible) {
            return;
        }
        double dx = p1.x - p2.x, dy = p1.y - p2.y;
        if (Math.hypot(dx, dy) >= config.minSeparation()) {
            return;
        }
        if (p1.confidence >= p2.confidence) {
            p2.visible = false;
        } else {
            p1.visible = false;
        }
    }

    private TipResult report(Point point) {
        if (!point.visible) {
            return TipResult.missing(point.player);
        }
        return new TipResult(point.player,
                new Coordinate((int) Math.round(point.x), (int) Math.round(point.y)),
                TipSource.SPLIT);
    }

    /** Whether each thumb was found in the most recent frame. */
    public boolean visible(String player) {
        return (Anchor.P1.equals(player) ? p1 : p2).visible;
    }

    /** The most recent match quality for a thumb, in [-1, 1]. */
    public double confidence(String player) {
        return (Anchor.P1.equals(player) ? p1 : p2).confidence;
    }

    // ------------------------------------------------------------ the pixels

    /**
     * Normalised cross-correlation between the template and the patch centred
     * on (cx, cy).
     *
     * <p>Normalised, so a thumb that moves into shadow still matches itself:
     * the mean and spread are divided out, leaving only the pattern. A plain
     * difference would reject exactly the frames this is meant to survive.
     */
    private double correlation(double[] template, double[] gray, int width, int height,
                               int cx, int cy) {
        int radius = config.templateRadius();
        double sumA = 0, sumB = 0;
        int n = 0;
        for (int dy = -radius; dy <= radius; dy++) {
            int y = clamp(cy + dy, height);
            for (int dx = -radius; dx <= radius; dx++) {
                int x = clamp(cx + dx, width);
                sumA += template[(dy + radius) * side + (dx + radius)];
                sumB += gray[y * width + x];
                n++;
            }
        }
        double meanA = sumA / n, meanB = sumB / n;

        double num = 0, varA = 0, varB = 0;
        for (int dy = -radius; dy <= radius; dy++) {
            int y = clamp(cy + dy, height);
            for (int dx = -radius; dx <= radius; dx++) {
                int x = clamp(cx + dx, width);
                double a = template[(dy + radius) * side + (dx + radius)] - meanA;
                double b = gray[y * width + x] - meanB;
                num += a * b;
                varA += a * a;
                varB += b * b;
            }
        }
        double denom = Math.sqrt(varA * varB);
        // A flat patch has no pattern to match, so nothing can be said about
        // it. Calling that a perfect match would let a point stick to a blank
        // wall forever.
        return denom < 1e-6 ? 0 : num / denom;
    }

    private double[] patch(double[] gray, int width, int height, int cx, int cy) {
        int radius = config.templateRadius();
        double[] out = new double[side * side];
        for (int dy = -radius; dy <= radius; dy++) {
            int y = clamp(cy + dy, height);
            for (int dx = -radius; dx <= radius; dx++) {
                int x = clamp(cx + dx, width);
                out[(dy + radius) * side + (dx + radius)] = gray[y * width + x];
            }
        }
        return out;
    }

    private void blend(Point point, double[] gray, int width, int height, int cx, int cy) {
        double amount = config.templateBlend();
        if (amount <= 0) return;
        double[] fresh = patch(gray, width, height, cx, cy);
        for (int i = 0; i < point.template.length; i++) {
            point.template[i] = (1 - amount) * point.template[i] + amount * fresh[i];
        }
    }

    private static int clamp(int value, int limit) {
        return value < 0 ? 0 : Math.min(value, limit - 1);
    }

    /** Luma, so brightness is one number per pixel. */
    private static double[] grayscale(BufferedImage image) {
        int width = image.getWidth(), height = image.getHeight();
        double[] gray = new double[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int rgb = image.getRGB(x, y);
                gray[y * width + x] = 0.299 * ((rgb >> 16) & 0xFF)
                        + 0.587 * ((rgb >> 8) & 0xFF)
                        + 0.114 * (rgb & 0xFF);
            }
        }
        return gray;
    }
}
