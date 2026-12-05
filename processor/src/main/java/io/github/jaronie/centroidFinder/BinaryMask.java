package io.github.jaronie.centroidFinder;

import java.awt.image.BufferedImage;

/**
 * A binarized, optionally cropped region of a frame, together with the offset
 * needed to map its pixels back to full-frame coordinates.
 *
 * <p>Everything downstream of binarization -- the geodesic field, the anchors,
 * the tip finder -- works in the mask's own local coordinates, where (0,0) is
 * the top-left of the crop. Only the final answer is translated back out. That
 * keeps the crop arithmetic in exactly one place instead of threading an origin
 * through every BFS.
 *
 * <p>This is deliberately not an ImageGroupFinder. The existing
 * CroppingImageGroupFinder answers "where are the blobs"; this type answers
 * "give me the pixels, I will walk them myself", which is what a geodesic
 * search needs.
 *
 * <p>Instances are immutable: the backing array is copied in and copied out.
 */
public final class BinaryMask {

    /** Row-major, [row][column], 1 = foreground (skin), 0 = background. */
    private final int[][] cells;
    private final int offsetX;
    private final int offsetY;

    /**
     * Wraps a binary array that came from the given crop origin.
     *
     * @param cells   rectangular array of 0s and 1s, indexed [row][column]
     * @param offsetX x of the crop's left edge in full-frame pixels
     * @param offsetY y of the crop's top edge in full-frame pixels
     * @throws NullPointerException     if cells or any row is null
     * @throws IllegalArgumentException if cells is empty, jagged, holds a value
     *                                  other than 0 or 1, or the offset is negative
     */
    public BinaryMask(int[][] cells, int offsetX, int offsetY) {
        if (cells == null) {
            throw new NullPointerException("Mask cells cannot be null.");
        }
        if (cells.length == 0 || cells[0] == null || cells[0].length == 0) {
            throw new IllegalArgumentException("Mask cannot be empty.");
        }
        if (offsetX < 0 || offsetY < 0) {
            throw new IllegalArgumentException(
                    "Mask offset cannot be negative: (" + offsetX + "," + offsetY + ")");
        }

        int width = cells[0].length;
        int[][] copy = new int[cells.length][];
        for (int r = 0; r < cells.length; r++) {
            if (cells[r] == null) {
                throw new NullPointerException("Mask row " + r + " cannot be null.");
            }
            if (cells[r].length != width) {
                throw new IllegalArgumentException("Mask must be rectangular.");
            }
            copy[r] = new int[width];
            for (int c = 0; c < width; c++) {
                int value = cells[r][c];
                if (value != 0 && value != 1) {
                    throw new IllegalArgumentException(
                            "Mask must contain only 0 and 1, found " + value + " at (" + c + "," + r + ").");
                }
                copy[r][c] = value;
            }
        }

        this.cells = copy;
        this.offsetX = offsetX;
        this.offsetY = offsetY;
    }

    /**
     * Wraps a binary array that was not cropped, so local and full-frame
     * coordinates are the same.
     */
    public static BinaryMask of(int[][] cells) {
        return new BinaryMask(cells, 0, 0);
    }

    /**
     * Binarizes a whole frame.
     *
     * @param frame     the frame to binarize
     * @param binarizer the binarizer to apply
     * @throws NullPointerException if either argument is null
     */
    public static BinaryMask from(BufferedImage frame, ImageBinarizer binarizer) {
        if (frame == null) {
            throw new NullPointerException("Frame cannot be null.");
        }
        return from(frame, binarizer, 0, 0, frame.getWidth(), frame.getHeight());
    }

    /**
     * Binarizes a rectangular region of a frame.
     *
     * <p>The rectangle is clipped to the frame rather than rejected, matching
     * CroppingImageGroupFinder: a crop that hangs off the edge is searched as
     * far as it goes. The returned mask's offset is the clipped origin, so the
     * mapping back to full-frame coordinates stays correct either way.
     *
     * @param frame     the frame to binarize
     * @param binarizer the binarizer to apply to the cropped region
     * @param x         left edge of the crop, in full-frame pixels
     * @param y         top edge of the crop, in full-frame pixels
     * @param width     crop width in pixels; must be positive
     * @param height    crop height in pixels; must be positive
     * @throws NullPointerException     if frame or binarizer is null
     * @throws IllegalArgumentException if the origin is negative, the size is not
     *                                  positive, or the crop misses the frame entirely
     */
    public static BinaryMask from(BufferedImage frame, ImageBinarizer binarizer,
                                  int x, int y, int width, int height) {
        if (frame == null) {
            throw new NullPointerException("Frame cannot be null.");
        }
        if (binarizer == null) {
            throw new NullPointerException("Binarizer cannot be null.");
        }
        if (x < 0 || y < 0) {
            throw new IllegalArgumentException("Crop origin cannot be negative: (" + x + "," + y + ")");
        }
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Crop size must be positive: " + width + "x" + height);
        }

        int cropX = Math.min(x, frame.getWidth());
        int cropY = Math.min(y, frame.getHeight());
        int cropWidth = Math.min(width, frame.getWidth() - cropX);
        int cropHeight = Math.min(height, frame.getHeight() - cropY);
        if (cropWidth <= 0 || cropHeight <= 0) {
            throw new IllegalArgumentException("Crop (" + x + "," + y + "," + width + "," + height
                    + ") falls outside a " + frame.getWidth() + "x" + frame.getHeight() + " frame.");
        }

        BufferedImage region = (cropX == 0 && cropY == 0
                && cropWidth == frame.getWidth() && cropHeight == frame.getHeight())
                ? frame
                : frame.getSubimage(cropX, cropY, cropWidth, cropHeight);

        return new BinaryMask(binarizer.toBinaryArray(region), cropX, cropY);
    }

    public int width() {
        return cells[0].length;
    }

    public int height() {
        return cells.length;
    }

    /** X of the crop's left edge in full-frame pixels. */
    public int offsetX() {
        return offsetX;
    }

    /** Y of the crop's top edge in full-frame pixels. */
    public int offsetY() {
        return offsetY;
    }

    /** Whether the local coordinate lies inside the mask. */
    public boolean contains(int x, int y) {
        return x >= 0 && y >= 0 && y < cells.length && x < cells[0].length;
    }

    /**
     * Whether the local coordinate is a foreground pixel. Coordinates outside
     * the mask are background, so callers walking neighbours need no bounds
     * check of their own.
     */
    public boolean isForeground(int x, int y) {
        return contains(x, y) && cells[y][x] == 1;
    }

    /** Whether the local coordinate sits on the mask's outer edge. */
    public boolean isOnBorder(int x, int y) {
        return contains(x, y)
                && (x == 0 || y == 0 || x == width() - 1 || y == height() - 1);
    }

    /** Number of foreground pixels. */
    public int foregroundCount() {
        int count = 0;
        for (int[] row : cells) {
            for (int value : row) {
                count += value;
            }
        }
        return count;
    }

    /** Translates a local coordinate into full-frame coordinates. */
    public Coordinate toFullFrame(int x, int y) {
        return new Coordinate(x + offsetX, y + offsetY);
    }

    /** Translates a local coordinate into full-frame coordinates. */
    public Coordinate toFullFrame(Coordinate local) {
        if (local == null) {
            throw new NullPointerException("Coordinate cannot be null.");
        }
        return toFullFrame(local.x(), local.y());
    }

    /**
     * Translates a full-frame coordinate into mask-local coordinates. The result
     * may fall outside the mask -- a seed click can land off the crop -- so
     * callers should check {@link #contains(int, int)}.
     */
    public Coordinate toLocal(Coordinate fullFrame) {
        if (fullFrame == null) {
            throw new NullPointerException("Coordinate cannot be null.");
        }
        return new Coordinate(fullFrame.x() - offsetX, fullFrame.y() - offsetY);
    }

    /** A copy of the backing array, indexed [row][column]. */
    public int[][] cells() {
        int[][] copy = new int[cells.length][];
        for (int r = 0; r < cells.length; r++) {
            copy[r] = cells[r].clone();
        }
        return copy;
    }
}
