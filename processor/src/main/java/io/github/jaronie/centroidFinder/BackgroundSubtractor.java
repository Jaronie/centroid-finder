package io.github.jaronie.centroidFinder;

import java.awt.image.BufferedImage;
import java.util.List;

/**
 * Foreground is whatever does not look like the wall.
 *
 * <p>Every mask in this project so far has asked "is this pixel skin?", and on
 * the recorded footage that question has no good answer: a hand is a lit side,
 * a shadowed side, a dark crease and two different people, which together span
 * a wider range of colour than the gap to a beige wall. Instrumenting the
 * chroma mask on p2_win showed it marking 40% of the frame as foreground while
 * missing the thumb tip entirely.
 *
 * <p>The camera does not move and the wall does not change, so the question can
 * be turned around: learn what the wall looks like at every pixel, and call a
 * pixel foreground when it differs. Skin tone stops mattering, which is also
 * what the project's "one person must be able to thumb-war themself" bar was
 * really about.
 *
 * <p>The model is the per-pixel <b>median</b> over frames sampled across the
 * clip. The median rather than the mean because a hand passing through a pixel
 * is an outlier: as long as a pixel shows wall more often than hand, the median
 * is the wall, while an average would be dragged toward the hand.
 *
 * <p><b>Shadows are the catch</b>, and they are why this is not simply a
 * difference. A hand throws a shadow on the wall, the shadow differs from the
 * background, and a plain difference calls it foreground -- so the silhouette
 * grows a second hand made of shade. But a shadow is the same surface under
 * less light: it keeps the wall's colour and only loses brightness. A hand
 * changes the colour. So a pixel that is darker than the background but the
 * same colour as it is shadow, and stays background.
 */
public final class BackgroundSubtractor implements ImageBinarizer {

    /** How far a pixel must be from the background, in RGB distance. */
    public static final double DEFAULT_THRESHOLD = 42;

    /** Chromaticity distance within which a pixel counts as "the same colour". */
    public static final double DEFAULT_SHADOW_CHROMA = 9;

    /** A pixel this much darker than its background, or more, may be shadow. */
    public static final double DEFAULT_SHADOW_DARKNESS = 0.92;

    private static final ColorDistanceFinder RGB = new EuclideanColorDistance();
    private static final ColorDistanceFinder CHROMA = new ChromaticityColorDistance();

    private final int[] background;
    private final int width;
    private final int height;
    private final double threshold;
    private final double shadowChroma;
    private final double shadowDarkness;

    private BackgroundSubtractor(int[] background, int width, int height,
                                 double threshold, double shadowChroma, double shadowDarkness) {
        this.background = background;
        this.width = width;
        this.height = height;
        this.threshold = threshold;
        this.shadowChroma = shadowChroma;
        this.shadowDarkness = shadowDarkness;
    }

    /** Learns the wall from sample frames, with the default settings. */
    public static BackgroundSubtractor learn(List<BufferedImage> samples) {
        return learn(samples, DEFAULT_THRESHOLD, DEFAULT_SHADOW_CHROMA, DEFAULT_SHADOW_DARKNESS);
    }

    /**
     * @param samples frames spread across the clip, not consecutive ones --
     *                consecutive frames all show the hands in the same place,
     *                and the median can only remove something that moves
     */
    public static BackgroundSubtractor learn(List<BufferedImage> samples, double threshold,
                                             double shadowChroma, double shadowDarkness) {
        if (samples == null || samples.isEmpty()) {
            throw new IllegalArgumentException("Need at least one sample frame.");
        }
        if (threshold < 0 || shadowChroma < 0) {
            throw new IllegalArgumentException("Thresholds cannot be negative.");
        }
        int width = samples.get(0).getWidth();
        int height = samples.get(0).getHeight();
        for (BufferedImage sample : samples) {
            if (sample.getWidth() != width || sample.getHeight() != height) {
                throw new IllegalArgumentException("Sample frames differ in size.");
            }
        }

        int count = samples.size();
        int[] reds = new int[count], greens = new int[count], blues = new int[count];
        int[] model = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                for (int i = 0; i < count; i++) {
                    int rgb = samples.get(i).getRGB(x, y);
                    reds[i] = (rgb >> 16) & 0xFF;
                    greens[i] = (rgb >> 8) & 0xFF;
                    blues[i] = rgb & 0xFF;
                }
                model[y * width + x] =
                        (median(reds) << 16) | (median(greens) << 8) | median(blues);
            }
        }
        return new BackgroundSubtractor(model, width, height,
                threshold, shadowChroma, shadowDarkness);
    }

    private static int median(int[] values) {
        int[] copy = values.clone();
        java.util.Arrays.sort(copy);
        return copy[copy.length / 2];
    }

    @Override
    public int[][] toBinaryArray(BufferedImage image) {
        if (image == null) {
            throw new NullPointerException("Image cannot be null.");
        }
        if (image.getWidth() != width || image.getHeight() != height) {
            throw new IllegalArgumentException("Frame is " + image.getWidth() + "x"
                    + image.getHeight() + " but the background is " + width + "x" + height);
        }
        int[][] cells = new int[height][width];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                cells[y][x] = isForeground(image.getRGB(x, y), background[y * width + x]) ? 1 : 0;
            }
        }
        return cells;
    }

    /** Whether this pixel differs from its background by more than shade. */
    boolean isForeground(int pixel, int wall) {
        if (RGB.distance(pixel, wall) <= threshold) {
            return false;                       // indistinguishable from the wall
        }
        return !isShadow(pixel, wall);
    }

    /**
     * A shadow keeps the surface's colour and only takes away light, so it is
     * near the background in chromaticity while being darker. A hand changes
     * the colour, so it is not.
     */
    private boolean isShadow(int pixel, int wall) {
        if (CHROMA.distance(pixel, wall) > shadowChroma) {
            return false;                       // a different colour, not a shade of the same one
        }
        double pixelLuma = luma(pixel);
        double wallLuma = luma(wall);
        if (wallLuma <= 0) {
            return false;
        }
        double ratio = pixelLuma / wallLuma;
        // Darker than the wall, but not so dark it must be something solid.
        return ratio <= shadowDarkness && ratio >= 0.25;
    }

    private static double luma(int rgb) {
        return 0.299 * ((rgb >> 16) & 0xFF)
                + 0.587 * ((rgb >> 8) & 0xFF)
                + 0.114 * (rgb & 0xFF);
    }

    @Override
    public BufferedImage toBufferedImage(int[][] cells) {
        int h = cells.length, w = cells[0].length;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out.setRGB(x, y, cells[y][x] == 1 ? 0xFFFFFF : 0x000000);
            }
        }
        return out;
    }

    /** The learned wall, for inspection. */
    public BufferedImage backgroundImage() {
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                out.setRGB(x, y, background[y * width + x]);
            }
        }
        return out;
    }
}
