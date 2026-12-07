package io.github.jaronie.centroidFinder.video;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

public class FrameRangeTests {

    private static List<VideoFrame> clip(int count) {
        List<VideoFrame> frames = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            frames.add(new VideoFrame(i, i / 10.0, new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB)));
        }
        return frames;
    }

    private static List<Integer> indicesOf(Iterable<VideoFrame> frames) {
        List<Integer> indices = new ArrayList<>();
        for (VideoFrame frame : frames) {
            indices.add(frame == null ? -1 : frame.index());
        }
        return indices;
    }

    @Test
    public void passesEverythingThroughWhenThereIsNoRange() {
        assertEquals(List.of(0, 1, 2, 3, 4), indicesOf(new FrameRange(clip(5), null, null)));
    }

    @Test
    public void dropsFramesBeforeTheStart() {
        assertEquals(List.of(3, 4), indicesOf(new FrameRange(clip(5), 0.3, null)));
    }

    @Test
    public void stopsAtTheEnd() {
        assertEquals(List.of(0, 1, 2), indicesOf(new FrameRange(clip(10), null, 0.2)));
    }

    @Test
    public void bothEndsAreInclusive() {
        assertEquals(List.of(2, 3, 4), indicesOf(new FrameRange(clip(10), 0.2, 0.4)));
    }

    @Test
    public void stopsDecodingOnceThePastTheEnd() {
        // --end on a long video should save the work, not just hide the rows.
        List<VideoFrame> source = clip(1000);
        int[] decoded = {0};
        Iterable<VideoFrame> counted = () -> {
            var inner = source.iterator();
            return new java.util.Iterator<VideoFrame>() {
                public boolean hasNext() { return inner.hasNext(); }
                public VideoFrame next() { decoded[0]++; return inner.next(); }
            };
        };

        indicesOf(new FrameRange(counted, null, 0.5));

        assertTrue(decoded[0] < 20, "should have stopped early, decoded " + decoded[0]);
    }

    @Test
    public void anEmptyRangeYieldsNothingRatherThanThrowing() {
        assertEquals(List.of(), indicesOf(new FrameRange(clip(5), 9.0, 10.0)));
    }

    @Test
    public void passesNullFramesThroughForTheValidatorToReject() {
        // A null frame has no timestamp, so it cannot be placed in the range.
        // Swallowing it here would change what the pipeline counts as invalid.
        List<VideoFrame> withNull = Arrays.asList(
                new VideoFrame(0, 0.0, new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB)),
                null,
                new VideoFrame(2, 0.2, new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB)));

        assertEquals(List.of(0, -1, 2), indicesOf(new FrameRange(withNull, null, null)));
    }

    @Test
    public void rejectsABackwardsRange() {
        assertThrows(IllegalArgumentException.class, () -> new FrameRange(clip(3), 5.0, 1.0));
        assertThrows(NullPointerException.class, () -> new FrameRange(null, null, null));
    }
}
