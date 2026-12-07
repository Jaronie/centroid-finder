package io.github.jaronie.centroidFinder.video;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Path;

import org.bytedeco.ffmpeg.global.avcodec;
import org.bytedeco.javacv.FFmpegFrameRecorder;
import org.bytedeco.javacv.Java2DFrameConverter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Phones store a portrait clip as landscape plus a display matrix saying how to
 * turn it. FFmpeg's own tools apply that matrix; JavaCV's grabber hands back
 * the untouched frame, so without the fix under test every portrait clip
 * arrives rotated 90 degrees.
 *
 * <p>For this project that is not a cosmetic bug. The verdict is a y-ordering
 * (guide.md 3.1), so a sideways frame does not look broken -- it puts the
 * real-world vertical on the image's x axis and quietly decides the wrong
 * winner. Every clip recorded for wave 4 is stored this way.
 *
 * <p>Like the other FrameExtractor tests, these encode a real video rather than
 * check one in, because FFmpeg's behaviour is the thing under test.
 */
public class FrameExtractorRotationTests {

    // Deliberately not square: a square frame would hide an axis swap.
    private static final int STORED_WIDTH = 640;
    private static final int STORED_HEIGHT = 480;
    private static final double FPS = 10.0;

    /** Where the marker square sits in the STORED (unrotated) frame. */
    private static final int MARK = 40;

    @TempDir
    static Path tempDir;

    private static Path upright;
    private static Path quarterTurned;

    @BeforeAll
    static void record() throws Exception {
        upright = record("upright.mp4", 0);
        quarterTurned = record("portrait.mp4", -90);
    }

    /**
     * A clip whose frames carry a marker in the stored top-left corner, so the
     * rotation can be checked by where that marker ends up.
     */
    private static Path record(String name, double displayRotation) throws Exception {
        Path path = tempDir.resolve(name);
        try (FFmpegFrameRecorder recorder =
                     new FFmpegFrameRecorder(path.toFile(), STORED_WIDTH, STORED_HEIGHT);
             Java2DFrameConverter converter = new Java2DFrameConverter()) {

            recorder.setVideoCodec(avcodec.AV_CODEC_ID_MPEG4);
            recorder.setFormat("mp4");
            recorder.setFrameRate(FPS);
            if (displayRotation != 0) {
                recorder.setDisplayRotation(displayRotation);
            }
            recorder.start();

            BufferedImage frame = new BufferedImage(
                    STORED_WIDTH, STORED_HEIGHT, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = frame.createGraphics();
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, STORED_WIDTH, STORED_HEIGHT);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, MARK, MARK);         // stored top-left
            g.dispose();

            for (int i = 0; i < 6; i++) {
                recorder.record(converter.convert(frame));
            }
        }
        return path;
    }

    private static BufferedImage firstFrame(Path video) throws Exception {
        try (FrameExtractor extractor = new FrameExtractor(video.toString())) {
            for (VideoFrame frame : extractor) {
                if (frame != null && frame.image() != null) {
                    return frame.image();
                }
            }
        }
        throw new AssertionError("no frames decoded from " + video);
    }

    /**
     * True if the white marker is at this point of the delivered frame.
     *
     * <p>All three channels have to be high, not just the packed value: this
     * codec path renders the black background as a saturated red, whose packed
     * int is larger than mid-grey. A brightness test on the packed value calls
     * every corner marked.
     */
    private static boolean markedAt(BufferedImage image, int x, int y) {
        int rgb = image.getRGB(x, y);
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        return r > 0xA0 && g > 0xA0 && b > 0xA0;
    }

    // ---------------------------------------------------- the arithmetic alone

    @Test
    public void readsQuarterTurnsFromTheDisplayMatrix() {
        assertEquals(0, FrameExtractor.quarterTurnsFor(0));
        assertEquals(1, FrameExtractor.quarterTurnsFor(-90));
        assertEquals(2, FrameExtractor.quarterTurnsFor(180));
        assertEquals(2, FrameExtractor.quarterTurnsFor(-180));
        assertEquals(3, FrameExtractor.quarterTurnsFor(-270));
        assertEquals(1, FrameExtractor.quarterTurnsFor(270));
    }

    @Test
    public void ignoresRotationsThatAreNotQuarterTurns() {
        // No camera produces these, and approximating one would need
        // resampling. Leaving the frame alone beats guessing at it.
        assertEquals(0, FrameExtractor.quarterTurnsFor(37));
        assertEquals(0, FrameExtractor.quarterTurnsFor(-1.5));
        assertEquals(0, FrameExtractor.quarterTurnsFor(Double.NaN));
        assertEquals(0, FrameExtractor.quarterTurnsFor(Double.POSITIVE_INFINITY));
    }

    // ------------------------------------------------------------ end to end

    @Test
    public void anUprightClipIsUntouched() throws Exception {
        try (FrameExtractor extractor = new FrameExtractor(upright.toString())) {
            assertEquals(0, extractor.rotationQuarterTurns());
            assertEquals(STORED_WIDTH, extractor.width());
            assertEquals(STORED_HEIGHT, extractor.height());
            assertFalse(extractor.isScaled());
        }
        assertTrue(markedAt(firstFrame(upright), 5, 5),
                "an upright clip's marker should stay in the top-left");
    }

    @Test
    public void aPortraitClipIsDeliveredUpright() throws Exception {
        try (FrameExtractor extractor = new FrameExtractor(quarterTurned.toString())) {
            assertEquals(1, extractor.rotationQuarterTurns());
            assertEquals(STORED_HEIGHT, extractor.width(), "width and height must swap");
            assertEquals(STORED_WIDTH, extractor.height());
        }

        BufferedImage frame = firstFrame(quarterTurned);
        assertEquals(STORED_HEIGHT, frame.getWidth());
        assertEquals(STORED_WIDTH, frame.getHeight());
    }

    @Test
    public void theRotationTurnsTheRightWay() throws Exception {
        // The direction matters as much as the fact of rotating: a turn the
        // wrong way is still upright, still passes a size check, and still
        // mirrors the verdict. One quarter turn clockwise sends the stored
        // top-left corner to the delivered top-right.
        BufferedImage frame = firstFrame(quarterTurned);
        int right = frame.getWidth() - 6;

        assertTrue(markedAt(frame, right, 5),
                "the stored top-left corner should arrive at the top-right");
        assertFalse(markedAt(frame, 5, 5),
                "nothing should be left in the top-left");
        assertFalse(markedAt(frame, 5, frame.getHeight() - 6),
                "a counter-clockwise turn would put it bottom-left");
    }

    @Test
    public void reportedSizesDescribeTheFrameTheCallerGets() throws Exception {
        // FrameValidator checks every frame against width()/height(). If those
        // reported the decoded size while the frames arrived rotated, every
        // frame of every portrait clip would be rejected as the wrong size.
        try (FrameExtractor extractor = new FrameExtractor(quarterTurned.toString())) {
            FrameValidator validator = new FrameValidator(extractor.width(), extractor.height());
            int checked = 0;
            for (VideoFrame frame : extractor) {
                if (frame == null) continue;
                assertTrue(validator.validate(frame).valid(),
                        "frame " + frame.index() + " rejected: "
                                + validator.validate(frame).reason());
                checked++;
            }
            assertTrue(checked > 0, "no frames were checked");
        }
    }

    @Test
    public void nativeSizeAndScaleAreAlsoReportedUpright() throws Exception {
        try (FrameExtractor extractor = new FrameExtractor(quarterTurned.toString())) {
            assertEquals(STORED_HEIGHT, extractor.nativeWidth());
            assertEquals(STORED_WIDTH, extractor.nativeHeight());
            // Unscaled, so the ratios must still come out at 1 rather than
            // 480/640 -- which is what mixing the two spaces would produce.
            assertEquals(1.0, extractor.scaleX(), 1e-9);
            assertEquals(1.0, extractor.scaleY(), 1e-9);
            assertFalse(extractor.isScaled());
        }
    }
}
