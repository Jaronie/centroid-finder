package io.github.jaronie.centroidFinder.app;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import io.github.jaronie.centroidFinder.image.Coordinate;
import io.github.jaronie.centroidFinder.tracking.RednessShareBinarizer;
import io.github.jaronie.centroidFinder.video.FrameExtractor;
import io.github.jaronie.centroidFinder.video.VideoFrame;

/**
 * Runs a recorded clip through the thumb-war CLI exactly as the JAR would and
 * reports who it says won.
 *
 * <p>It calls {@link ThumbWarApp#main} and reads the CSV that writes, so the
 * scoreboard measures the real command, not a copy of it.
 *
 * <p>The clips are gitignored, so callers check {@link #footageAvailable()}
 * and skip when they are absent.
 */
public final class ClipHarness {

    /** Where the recorded clips live, relative to {@code processor/}. */
    private static final Path VIDEOS = Path.of("..", "server", "data", "videos");

    private ClipHarness() {}

    // ------------------------------------------------------------ expectations

    /** One row of clips.tsv. */
    public record Expectation(String file, String expected, String note) {

        /** Not a typical round: shown, but left out of the score. */
        public boolean edgeCase() { return expected.startsWith("EDGE:"); }

        /** The expected verdict, without any EDGE: prefix. */
        public String verdict() { return edgeCase() ? expected.substring(5) : expected; }
    }

    public static List<Expectation> expectations() {
        List<Expectation> out = new ArrayList<>();
        for (String[] f : rows("/thumbwar/clips.tsv", 3)) {
            out.add(new Expectation(f[0], f[1], f.length > 2 ? f[2] : ""));
        }
        return out;
    }

    public static boolean footageAvailable() {
        return Files.isDirectory(VIDEOS);
    }

    public static Path clip(String file) {
        return VIDEOS.resolve(file);
    }

    public static boolean has(String file) {
        return Files.isReadable(clip(file));
    }

    // ---------------------------------------------------------- the clicks

    /** Two hand clicks, in source pixels. */
    public record Hands(Coordinate p1, Coordinate p2) {}

    /** The user's hand clicks for a clip, from handclicks.tsv, or null. */
    public static Hands clickedHands(String file) {
        for (String[] f : rows("/thumbwar/handclicks.tsv", 6)) {
            if (f[0].equals(file)) {
                return new Hands(new Coordinate(Integer.parseInt(f[2]), Integer.parseInt(f[3])),
                        new Coordinate(Integer.parseInt(f[4]), Integer.parseInt(f[5])));
            }
        }
        return null;
    }

    /**
     * Stand-in hand clicks for clips nobody has clicked: on the first frame
     * with hands in it, the middle of the left third of the hands for P1 and
     * of the right third for P2.
     */
    public static Hands pickHands(Path video) throws Exception {
        try (FrameExtractor extractor = new FrameExtractor(video.toString(), 0.35)) {
            for (VideoFrame frame : extractor) {
                if (frame == null || frame.image() == null) continue;
                List<int[]> blob = handBlob(frame.image());
                if (blob.size() < 100) continue;
                int minX = Integer.MAX_VALUE, maxX = 0;
                for (int[] p : blob) { minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]); }
                int third = (maxX - minX) / 3;
                long lx = 0, ly = 0, ln = 0, rx = 0, ry = 0, rn = 0;
                for (int[] p : blob) {
                    if (p[0] < minX + third) { lx += p[0]; ly += p[1]; ln++; }
                    else if (p[0] > maxX - third) { rx += p[0]; ry += p[1]; rn++; }
                }
                if (ln == 0 || rn == 0) continue;
                double sx = extractor.scaleX(), sy = extractor.scaleY();
                return new Hands(new Coordinate((int) (lx / ln / sx), (int) (ly / ln / sy)),
                        new Coordinate((int) (rx / rn / sx), (int) (ry / rn / sy)));
            }
        }
        throw new IllegalStateException("no hands to click on in " + video);
    }

    /**
     * The hands: the two biggest skin blobs that do not touch the top of the
     * frame. Arms come in from the sides and bottom; the skin-coloured picture
     * hanging above some players touches the top.
     */
    private static List<int[]> handBlob(BufferedImage image) {
        final int grid = 4;
        RednessShareBinarizer skin = new RednessShareBinarizer();
        int gw = image.getWidth() / grid, gh = image.getHeight() / grid;
        boolean[][] on = new boolean[gh][gw];
        for (int y = 0; y < gh; y++) {
            for (int x = 0; x < gw; x++) on[y][x] = skin.isSkin(image.getRGB(x * grid, y * grid));
        }
        boolean[][] seen = new boolean[gh][gw];
        List<List<int[]>> blobs = new ArrayList<>();
        for (int sy = 0; sy < gh; sy++) {
            for (int sx = 0; sx < gw; sx++) {
                if (!on[sy][sx] || seen[sy][sx]) continue;
                List<int[]> blob = new ArrayList<>();
                boolean touchesTop = false;
                Deque<int[]> queue = new ArrayDeque<>();
                queue.add(new int[] {sx, sy});
                seen[sy][sx] = true;
                while (!queue.isEmpty()) {
                    int[] c = queue.poll();
                    if (c[1] == 0) touchesTop = true;
                    blob.add(new int[] {c[0] * grid, c[1] * grid});
                    for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                        int nx = c[0] + d[0], ny = c[1] + d[1];
                        if (nx >= 0 && nx < gw && ny >= 0 && ny < gh && on[ny][nx] && !seen[ny][nx]) {
                            seen[ny][nx] = true;
                            queue.add(new int[] {nx, ny});
                        }
                    }
                }
                if (!touchesTop) blobs.add(blob);
            }
        }
        blobs.sort((a, b) -> Integer.compare(b.size(), a.size()));
        List<int[]> out = new ArrayList<>();
        if (blobs.isEmpty()) return out;
        out.addAll(blobs.get(0));
        if (blobs.size() > 1 && blobs.get(1).size() >= blobs.get(0).size() / 5) out.addAll(blobs.get(1));
        return out;
    }

    // ------------------------------------------------------------- the run

    /**
     * @param winner   P1, P2, or null when nobody won
     * @param wonAt    seconds the win landed, or null
     * @param measured share of rows where both tips were shown
     */
    public record Outcome(String winner, Double wonAt, double measured, int rows) {
        public String winnerOrNone() { return winner == null ? "NONE" : winner; }
    }

    /** Runs the clip through {@link ThumbWarApp} with its hand clicks and reads the result. */
    public static Outcome score(String file) throws Exception {
        Hands hands = clickedHands(file);
        if (hands == null) hands = pickHands(clip(file));

        Path csv = Files.createTempFile("thumbwar-", ".csv");
        try {
            // The colour and threshold are required by the CLI but not used by
            // the hand tracker; any valid values do.
            ThumbWarApp.main(new String[] {
                    clip(file).toString(), "C08060", "60", csv.toString(),
                    "--seed=P1:" + hands.p1().x() + "," + hands.p1().y(),
                    "--seed=P2:" + hands.p2().x() + "," + hands.p2().y()});

            List<String> lines = Files.readAllLines(csv);
            if (lines.size() < 2) throw new IllegalStateException("the CLI wrote no rows for " + file);
            String winner = null;
            Double wonAt = null;
            int both = 0;
            for (String line : lines.subList(1, lines.size())) {
                String[] f = line.split(",");
                if (!"MISSING".equals(f[3]) && !"MISSING".equals(f[6])) both++;
                if (winner == null && f[7].endsWith("_WINS")) {
                    winner = f[7].substring(0, 2);
                    wonAt = Double.parseDouble(f[0]);
                }
            }
            int rows = lines.size() - 1;
            return new Outcome(winner, wonAt, (double) both / rows, rows);
        } finally {
            Files.deleteIfExists(csv);
        }
    }

    // ---------------------------------------------------------------- files

    /** The non-comment rows of a whitespace-separated resource file. */
    private static List<String[]> rows(String resource, int columns) {
        List<String[]> out = new ArrayList<>();
        try (InputStream in = ClipHarness.class.getResourceAsStream(resource)) {
            if (in == null) return out;
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                out.add(t.split("\\s+", columns));
            }
        } catch (IOException e) {
            throw new IllegalStateException("could not read " + resource, e);
        }
        return out;
    }
}
