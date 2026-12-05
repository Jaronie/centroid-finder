package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class MultiTargetPipelineTests {

    @TempDir
    Path folder;

    private static final double FPS = 30.0;

    private static final MultiTargetPipeline.Setup SETUP = new MultiTargetPipeline.Setup(
            0, 0, MaskFixtures.WIDTH, MaskFixtures.HEIGHT,
            new Coordinate(10, 80), new Coordinate(150, 80), 50);

    private static VideoFrame frameOf(int index, int[][] cells) {
        return new VideoFrame(index, index / FPS, MaskFixtures.asFrame(cells));
    }

    /** Thumbs rotating through each other, as a list of frames. */
    private static List<VideoFrame> crossingClip() {
        List<VideoFrame> frames = new ArrayList<>();
        for (int i = 0; i <= 16; i++) {
            frames.add(frameOf(i, MaskFixtures.crossing(130 - i * 5.0, 50 + i * 5.0).cells()));
        }
        return frames;
    }

    private List<String> run(List<VideoFrame> frames) throws IOException {
        return run(frames, GameReferee.NEUTRAL);
    }

    private List<String> run(List<VideoFrame> frames, GameReferee referee) throws IOException {
        Path file = folder.resolve("tracks.csv");
        try (MultiCentroidCsvWriter csv = new MultiCentroidCsvWriter(file, false)) {
            new MultiTargetPipeline(MaskFixtures.binarizer(), SETUP, new AnchorLocator(),
                    new ThumbTipFinder(6), new TipTracker(),
                    new FrameValidator(MaskFixtures.WIDTH, MaskFixtures.HEIGHT),
                    referee, csv)
                    .run(frames);
        }
        return Files.readAllLines(file);
    }

    @Test
    public void writesExactlyOneRowPerFrame() throws IOException {
        List<VideoFrame> frames = crossingClip();

        List<String> rows = run(frames);

        assertEquals(frames.size(), rows.size());
    }

    @Test
    public void everyRowIsInTheFrozenFormat() throws IOException {
        List<String> rows = run(crossingClip());

        for (String row : rows) {
            String[] fields = row.split(",", -1);
            assertEquals(8, fields.length, row);
            assertTrue(fields[0].matches("\\d+\\.\\d{3}"), "timestamp: " + row);
            TipSource.valueOf(fields[3]);
            TipSource.valueOf(fields[6]);
            GameState.valueOf(fields[7]);
        }
    }

    @Test
    public void timestampsComeFromTheFramesAndStayInOrder() throws IOException {
        List<String> rows = run(crossingClip());

        double previous = -1;
        for (String row : rows) {
            double seconds = Double.parseDouble(row.split(",")[0]);
            assertTrue(seconds > previous, "timestamps must increase: " + row);
            previous = seconds;
        }
        assertEquals(0.0, Double.parseDouble(rows.get(0).split(",")[0]));
    }

    @Test
    public void findsBothThumbsOnEveryFrameOfACrossing() throws IOException {
        // The wave 2 gate in miniature: two tracks that stay apart and stay
        // believed for a whole clip in which the thumbs cross.
        List<String> rows = run(crossingClip());

        for (String row : rows) {
            String[] f = row.split(",");
            assertEquals("MERGED", f[3], row);
            assertEquals("MERGED", f[6], row);
            int gap = Math.abs(Integer.parseInt(f[1]) - Integer.parseInt(f[4]));
            assertTrue(gap >= 4, "the two tracks should not collapse onto one thumb: " + row);
        }
    }

    @Test
    public void marksSeparateHandsSplitAndClaspedHandsMerged() throws IOException {
        List<VideoFrame> frames = List.of(
                frameOf(0, MaskFixtures.separated().cells()),
                frameOf(1, MaskFixtures.separated().cells()),
                frameOf(2, MaskFixtures.merged().cells()));

        List<String> rows = run(frames);

        assertEquals("SPLIT", rows.get(0).split(",")[3]);
        assertEquals("MERGED", rows.get(2).split(",")[3]);
    }

    @Test
    public void anInvalidFrameStillGetsARowSoTheTimeAxisHasNoHole() throws IOException {
        List<VideoFrame> frames = new ArrayList<>(List.of(
                frameOf(0, MaskFixtures.merged().cells()),
                new VideoFrame(1, 1 / FPS, new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB)),
                frameOf(2, MaskFixtures.merged().cells())));

        List<String> rows = run(frames);

        assertEquals(3, rows.size());
        assertEquals("PREDICTED", rows.get(1).split(",")[3],
                "a dropped frame should coast, not vanish");
    }

    @Test
    public void aNullFrameIsCountedButCannotBeWritten() throws IOException {
        List<VideoFrame> frames = Arrays.asList(
                frameOf(0, MaskFixtures.merged().cells()),
                null,
                frameOf(2, MaskFixtures.merged().cells()));

        Path file = folder.resolve("nulls.csv");
        MultiTargetPipeline.Summary summary;
        try (MultiCentroidCsvWriter csv = new MultiCentroidCsvWriter(file, false)) {
            summary = new MultiTargetPipeline(MaskFixtures.binarizer(), SETUP, new AnchorLocator(),
                    new ThumbTipFinder(6), new TipTracker(),
                    new FrameValidator(MaskFixtures.WIDTH, MaskFixtures.HEIGHT),
                    GameReferee.NEUTRAL, csv)
                    .run(frames);
        }

        assertEquals(3, summary.frames());
        assertEquals(1, summary.invalidFrames());
        assertEquals(2, Files.readAllLines(file).size(), "a null frame has no timestamp to write");
    }

    @Test
    public void anEmptyFrameYieldsMissingRatherThanAnException() throws IOException {
        int[][] blank = MaskFixtures.canvas();
        List<VideoFrame> frames = List.of(frameOf(0, blank), frameOf(1, blank));

        List<String> rows = run(frames);

        assertEquals(2, rows.size());
        for (String row : rows) {
            assertEquals("MISSING", row.split(",")[3], row);
            assertTrue(row.contains("-1,-1,MISSING"), row);
        }
    }

    @Test
    public void thePipelineRecoversWhenTheHandsComeBack() throws IOException {
        List<VideoFrame> frames = List.of(
                frameOf(0, MaskFixtures.merged().cells()),
                frameOf(1, MaskFixtures.canvas()),
                frameOf(2, MaskFixtures.merged().cells()));

        List<String> rows = run(frames);

        assertEquals("MERGED", rows.get(2).split(",")[3],
                "a measured frame after a gap should be believed again");
    }

    @Test
    public void theRefereeDecidesTheStateColumnAndNothingElseDoes() throws IOException {
        GameReferee alwaysPinning = tips -> GameState.P2_PINNING;

        List<String> rows = run(List.of(frameOf(0, MaskFixtures.merged().cells())), alwaysPinning);

        assertEquals("P2_PINNING", rows.get(0).split(",")[7]);
    }

    @Test
    public void summaryCountsWhatItSaysItCounts() throws IOException {
        List<VideoFrame> frames = List.of(
                frameOf(0, MaskFixtures.merged().cells()),
                frameOf(1, MaskFixtures.canvas()),
                frameOf(2, MaskFixtures.merged().cells()));

        Path file = folder.resolve("summary.csv");
        MultiTargetPipeline.Summary summary;
        try (MultiCentroidCsvWriter csv = new MultiCentroidCsvWriter(file, false)) {
            summary = new MultiTargetPipeline(MaskFixtures.binarizer(), SETUP, new AnchorLocator(),
                    new ThumbTipFinder(6), new TipTracker(),
                    new FrameValidator(MaskFixtures.WIDTH, MaskFixtures.HEIGHT),
                    GameReferee.NEUTRAL, csv)
                    .run(frames);
        }

        assertEquals(3, summary.frames());
        assertEquals(0, summary.invalidFrames());
        assertEquals(1, summary.framesWithoutTips());
    }
}
