package io.github.jaronie.centroidFinder.video;

import java.util.Iterator;
import java.util.NoSuchElementException;

/**
 * The frames of a clip between two timestamps.
 *
 * <p>Wraps any {@code Iterable<VideoFrame>} -- a {@link FrameExtractor} in
 * practice -- and yields only the frames inside the range. Frames before the
 * start are decoded and dropped, because the extractor has no seek; frames
 * after the end stop the iteration rather than being dropped, so {@code --end}
 * on a long video actually saves the decoding.
 *
 * <p>The range is inclusive of both ends, in seconds, and a null bound means
 * "no bound".
 */
public final class FrameRange implements Iterable<VideoFrame> {

    private final Iterable<VideoFrame> source;
    private final Double start;
    private final Double end;

    public FrameRange(Iterable<VideoFrame> source, Double start, Double end) {
        if (source == null) {
            throw new NullPointerException("Source frames cannot be null.");
        }
        if (start != null && end != null && end < start) {
            throw new IllegalArgumentException("End must not come before start: " + start + " to " + end);
        }
        this.source = source;
        this.start = start;
        this.end = end;
    }

    @Override
    public Iterator<VideoFrame> iterator() {
        Iterator<VideoFrame> frames = source.iterator();

        return new Iterator<>() {
            private VideoFrame next;
            private boolean pending;   // not "next != null": null is a value here
            private boolean finished;

            @Override
            public boolean hasNext() {
                if (pending) {
                    return true;
                }
                while (!finished && frames.hasNext()) {
                    VideoFrame candidate = frames.next();
                    // A null frame carries no timestamp, so it cannot be placed
                    // in the range. Pass it through and let the pipeline's
                    // validator deal with it, as it would without a range.
                    if (candidate == null) {
                        next = null;
                        pending = true;
                        return true;
                    }
                    if (end != null && candidate.seconds() > end) {
                        finished = true;
                        return false;
                    }
                    if (start != null && candidate.seconds() < start) {
                        continue;
                    }
                    next = candidate;
                    pending = true;
                    return true;
                }
                return false;
            }

            @Override
            public VideoFrame next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                VideoFrame result = next;
                next = null;
                pending = false;
                return result;
            }
        };
    }
}
