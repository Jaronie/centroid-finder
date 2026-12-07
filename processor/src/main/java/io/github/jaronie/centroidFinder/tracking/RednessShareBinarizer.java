package io.github.jaronie.centroidFinder.tracking;

import java.awt.image.BufferedImage;

import io.github.jaronie.centroidFinder.image.ImageBinarizer;

/**
 * Skin is a band of redness share, r/(r+g+b), not a distance from one colour.
 *
 * <p>Measured on the recorded clips: the beige wall sits near 0.37 lit or in
 * shadow, skin between about 0.42 and 0.49 across both players, lit and
 * shadowed, and the orange artwork behind some players above 0.50. Brightness
 * cancels out of a ratio, so shadow does not move a pixel out of the band, and
 * there is no target colour to pick -- the band covers both players' skin.
 *
 * <p>It works frame by frame, so it does not care that the camera was
 * handheld; a learned background does, and on this footage that ruled
 * background subtraction out.
 */
public final class RednessShareBinarizer implements ImageBinarizer {

    public static final double DEFAULT_LOW = 0.405;
    public static final double DEFAULT_HIGH = 0.500;

    /** Below this total brightness the ratio is mostly sensor noise. */
    private static final int MIN_SUM = 90;

    private final double low;
    private final double high;

    public RednessShareBinarizer() {
        this(DEFAULT_LOW, DEFAULT_HIGH);
    }

    public RednessShareBinarizer(double low, double high) {
        if (!(low >= 0) || !(high <= 1) || low >= high) {
            throw new IllegalArgumentException("Need 0 <= low < high <= 1, got " + low + ", " + high);
        }
        this.low = low;
        this.high = high;
    }

    public boolean isSkin(int rgb) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        int sum = r + g + b;
        if (sum <= MIN_SUM || r <= g || g <= b) return false;
        double share = (double) r / sum;
        return share > low && share < high;
    }

    @Override
    public int[][] toBinaryArray(BufferedImage image) {
        int w = image.getWidth(), h = image.getHeight();
        int[][] cells = new int[h][w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                cells[y][x] = isSkin(image.getRGB(x, y)) ? 1 : 0;
            }
        }
        return cells;
    }

    @Override
    public BufferedImage toBufferedImage(int[][] cells) {
        int h = cells.length, w = cells[0].length;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out.setRGB(x, y, cells[y][x] == 1 ? 0xFFFFFF : 0);
            }
        }
        return out;
    }

    /**
     * Looser test for skin in shadow: red the strongest channel and redness
     * share in a wider band, with no requirement that green beat blue.
     *
     * <p>Measured on p2_win: of the non-skin pixels enclosed by a hand, most
     * failed only because green was not brighter than blue (shadowed skin
     * turns slightly neutral or bluish), and the next largest group sat just
     * under the 0.405 share cut-off. The wall sits near 0.37, with 95% of it
     * under 0.39-0.40.
     *
     * <p>Never use this on its own: it lets in some wall and some of the
     * orange picture. It is meant only for pixels grown out from strict skin,
     * a short way -- see WatershedSplitter's loose reach.
     */
    public boolean isLooseSkin(int rgb) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, bl = rgb & 0xFF;
        int sum = r + g + bl;
        if (sum <= 60 || r <= g || r <= bl) return false;
        double share = (double) r / sum;
        return share > 0.39 && share < 0.54;
    }
}
