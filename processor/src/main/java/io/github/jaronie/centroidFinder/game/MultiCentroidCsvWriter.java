package io.github.jaronie.centroidFinder.game;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import io.github.jaronie.centroidFinder.video.CentroidCsvWriter;

/**
 * Writes the two-thumb CSV frozen in section 3.1 of the guide:
 *
 * <pre>seconds,p1x,p1y,p1src,p2x,p2y,p2src,state</pre>
 *
 * <p>One row per frame, so the time axis stays continuous, and (-1,-1) for a
 * tip that is missing -- the same convention {@link CentroidCsvWriter} already
 * uses. Timestamps are formatted identically to that writer, three decimals in
 * {@link Locale#ROOT}, because the frontend parses both.
 *
 * <p>Written beside {@link CentroidCsvWriter} rather than replacing it: the
 * single-target path is tested and in use.
 */
public class MultiCentroidCsvWriter implements AutoCloseable {

    /** The frozen header, exactly as section 3.1 gives it. */
    public static final String HEADER = "seconds,p1x,p1y,p1src,p2x,p2y,p2src,state";

    private final BufferedWriter out;

    public MultiCentroidCsvWriter(Path path, boolean writeHeader) throws IOException {
        this.out = Files.newBufferedWriter(path);
        if (writeHeader) {
            out.write(HEADER);
            out.newLine();
        }
    }

    /**
     * Writes one frame.
     *
     * @param tips  both players' tips for the frame
     * @param state the referee's verdict for the frame
     */
    public void write(FrameTips tips, GameState state) throws IOException {
        if (tips == null) {
            throw new NullPointerException("Tips cannot be null.");
        }
        if (state == null) {
            throw new NullPointerException("State cannot be null.");
        }
        out.write(String.format(Locale.ROOT, "%.3f,%d,%d,%s,%d,%d,%s,%s",
                tips.seconds(),
                tips.p1().point().x(), tips.p1().point().y(), tips.p1().source(),
                tips.p2().point().x(), tips.p2().point().y(), tips.p2().source(),
                state));
        out.newLine();
    }

    /** Writes a frame in which neither tip could be resolved. */
    public void writeMissing(double seconds, GameState state) throws IOException {
        write(FrameTips.missing(seconds), state);
    }

    @Override
    public void close() throws IOException {
        out.close(); // flushes
    }
}
