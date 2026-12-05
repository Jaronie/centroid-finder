package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

/**
 * Wave 1 against real footage.
 *
 * <p>The synthetic tests say the geometry is right. These say the geometry
 * survives a real mask -- ragged edges, a thumbnail of background noise inside
 * the crop, two different skin tones under one threshold, and hands that are
 * genuinely one connected blob.
 *
 * <p>The fixtures are 300x220 excerpts of {@code thumb-war.mp4}, cut at (170,50)
 * of the 568x320 source. Every coordinate here is relative to the excerpt, not
 * to the original clip, and the frames are committed so the suite never reads
 * from {@code data/}.
 *
 * <p>The target colour and threshold below are not tuned values -- wave 4 does
 * that against the full set of footage. They are a colour midway between the two
 * players' skin and a threshold wide enough to cover both, which is the whole
 * point: nothing here leans on the two of them being different colours.
 */
public class RealFrameTipTests {

    private static final int SKIN = 0xB5825F;
    private static final int THRESHOLD = 80;

    // A tight crop around the clasped hands. Both forearms run off its left and
    // right edges, which is what gives the two anchors.
    private static final int CROP_X = 20;
    private static final int CROP_Y = 10;
    private static final int CROP_W = 260;
    private static final int CROP_H = 200;

    private static final Coordinate P1_SEED = new Coordinate(40, 165);   // left forearm
    private static final Coordinate P2_SEED = new Coordinate(260, 150);  // right forearm

    private static BufferedImage frame(String name) throws IOException {
        try (InputStream in = RealFrameTipTests.class.getResourceAsStream("/thumbwar/" + name)) {
            if (in == null) {
                throw new IOException("Missing test fixture /thumbwar/" + name);
            }
            return ImageIO.read(in);
        }
    }

    private static ThumbTipFinder.Tips tipsFor(String fixture) throws IOException {
        BinaryMask mask = BinaryMask.from(frame(fixture),
                new DistanceImageBinarizer(new EuclideanColorDistance(), SKIN, THRESHOLD),
                CROP_X, CROP_Y, CROP_W, CROP_H);
        AnchorLocator.Anchors anchors = new AnchorLocator()
                .locate(mask, mask.toLocal(P1_SEED), mask.toLocal(P2_SEED));
        return new ThumbTipFinder(6).find(mask, anchors);
    }

    private static void assertNear(Coordinate expected, Coordinate actual, int tolerance, String what) {
        int dx = Math.abs(expected.x() - actual.x());
        int dy = Math.abs(expected.y() - actual.y());
        assertTrue(dx <= tolerance && dy <= tolerance,
                what + ": expected within " + tolerance + "px of " + expected + " but was " + actual);
    }

    @Test
    public void bothArmsAreFoundAtTheEdgesOfARealCrop() throws IOException {
        BinaryMask mask = BinaryMask.from(frame("frame-thumbs-up.png"),
                new DistanceImageBinarizer(new EuclideanColorDistance(), SKIN, THRESHOLD),
                CROP_X, CROP_Y, CROP_W, CROP_H);

        AnchorLocator.Anchors anchors = new AnchorLocator()
                .locate(mask, mask.toLocal(P1_SEED), mask.toLocal(P2_SEED));

        assertEquals(0, anchors.p1().centroid().x(), "P1's arm leaves by the left edge");
        assertEquals(mask.width() - 1, anchors.p2().centroid().x(), "P2's arm leaves by the right edge");
    }

    @Test
    public void findsBothThumbTipsOnARealMergedBlob() throws IOException {
        // Hands clasped, both thumbs raised and a few pixels apart. Measured off
        // the frame by hand: P1's tip at about (133,44), P2's at about (153,45).
        ThumbTipFinder.Tips tips = tipsFor("frame-thumbs-up.png");

        assertNear(new Coordinate(133, 44), tips.p1().point(), 6, "P1 tip");
        assertNear(new Coordinate(153, 45), tips.p2().point(), 6, "P2 tip");
        assertTrue(tips.p1().point().x() < tips.p2().point().x(),
                "P1's thumb is the left of the two");
    }

    @Test
    public void bothTipsCollapseOntoOneThumbWhenTheOtherIsCovered() throws IOException {
        // The documented limit, on real footage. In this frame the pinned thumb
        // is not merely merged, it is not visible at all -- no silhouette method
        // can find pixels that were never captured. Both anchors therefore
        // resolve to the one thumb that is showing, about (150,80).
        //
        // This is what wave 2's tracker has to notice: two tips this close
        // together is not two thumbs, and the frame should be reported MERGED
        // with the pinned tip predicted rather than believed.
        ThumbTipFinder.Tips tips = tipsFor("frame-pin.png");

        int separation = Math.abs(tips.p1().point().x() - tips.p2().point().x())
                + Math.abs(tips.p1().point().y() - tips.p2().point().y());
        assertTrue(separation < 10,
                "expected both tips on the one visible thumb, got " + tips.p1().point()
                        + " and " + tips.p2().point());
        assertNear(new Coordinate(150, 80), tips.p1().point(), 8, "visible thumb");
    }

    @Test
    public void aRealMaskIsNotDegenerate() throws IOException {
        // A cheap guard on the fixture itself: if a future change to the
        // binarizer turns the crop mostly black or mostly white, every
        // assertion above becomes meaningless, and this says so directly.
        BinaryMask mask = BinaryMask.from(frame("frame-thumbs-up.png"),
                new DistanceImageBinarizer(new EuclideanColorDistance(), SKIN, THRESHOLD),
                CROP_X, CROP_Y, CROP_W, CROP_H);

        double coverage = 100.0 * mask.foregroundCount() / (mask.width() * mask.height());
        assertTrue(coverage > 25 && coverage < 60, "skin coverage was " + coverage + "%");
    }
}
