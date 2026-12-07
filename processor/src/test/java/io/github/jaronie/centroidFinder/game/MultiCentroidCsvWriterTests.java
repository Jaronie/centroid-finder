package io.github.jaronie.centroidFinder.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.jaronie.centroidFinder.image.Coordinate;

public class MultiCentroidCsvWriterTests {

    @TempDir
    Path folder;

    private static FrameTips frame(double seconds, int x1, int y1, TipSource s1,
                                   int x2, int y2, TipSource s2) {
        return new FrameTips(seconds,
                new TipResult(Player.P1, new Coordinate(x1, y1), s1),
                new TipResult(Player.P2, new Coordinate(x2, y2), s2));
    }

    @Test
    public void writesTheFrozenHeader() throws IOException {
        Path file = folder.resolve("tracks.csv");
        try (MultiCentroidCsvWriter writer = new MultiCentroidCsvWriter(file, true)) {
            writer.write(frame(0, 1, 2, TipSource.SPLIT, 3, 4, TipSource.SPLIT), GameState.NEUTRAL);
        }

        assertEquals("seconds,p1x,p1y,p1src,p2x,p2y,p2src,state",
                Files.readAllLines(file).get(0));
    }

    @Test
    public void writesARowExactlyAsSectionThreeOneSpecifies() throws IOException {
        Path file = folder.resolve("tracks.csv");
        try (MultiCentroidCsvWriter writer = new MultiCentroidCsvWriter(file, false)) {
            writer.write(frame(12.4, 304, 163, TipSource.MERGED, 307, 93, TipSource.MERGED),
                    GameState.P2_PINNING);
        }

        assertEquals(List.of("12.400,304,163,MERGED,307,93,MERGED,P2_PINNING"),
                Files.readAllLines(file));
    }

    @Test
    public void writesMissingTipsAsMinusOne() throws IOException {
        Path file = folder.resolve("tracks.csv");
        try (MultiCentroidCsvWriter writer = new MultiCentroidCsvWriter(file, false)) {
            writer.write(new FrameTips(6.907,
                    TipResult.missing(Player.P1),
                    new TipResult(Player.P2, new Coordinate(306, 93), TipSource.MERGED)),
                    GameState.P2_PINNING);
            writer.writeMissing(6.940, GameState.P2_PINNING);
        }

        assertEquals(List.of("6.907,-1,-1,MISSING,306,93,MERGED,P2_PINNING",
                             "6.940,-1,-1,MISSING,-1,-1,MISSING,P2_PINNING"),
                Files.readAllLines(file));
    }

    @Test
    public void formatsTimestampsLikeTheExistingWriter() throws IOException {
        // Three decimals, Locale.ROOT, so the two CSVs parse the same way.
        Path file = folder.resolve("tracks.csv");
        try (MultiCentroidCsvWriter writer = new MultiCentroidCsvWriter(file, false)) {
            writer.write(frame(1.0 / 3, 1, 1, TipSource.SPLIT, 2, 2, TipSource.SPLIT), GameState.NEUTRAL);
        }

        assertTrue(Files.readAllLines(file).get(0).startsWith("0.333,"),
                Files.readAllLines(file).get(0));
    }

    @Test
    public void everyRowHasEightFields() throws IOException {
        Path file = folder.resolve("tracks.csv");
        try (MultiCentroidCsvWriter writer = new MultiCentroidCsvWriter(file, true)) {
            for (int i = 0; i < 5; i++) {
                writer.write(frame(i / 30.0, i, i, TipSource.PREDICTED, i, i, TipSource.SPLIT),
                        GameState.P1_LEADING);
            }
        }

        for (String line : Files.readAllLines(file)) {
            assertEquals(8, line.split(",", -1).length, line);
        }
    }

    @Test
    public void rejectsAMissingTipThatStillCarriesAPosition() {
        // The -1,-1 convention and the MISSING marker have to agree, or the
        // frontend cannot trust either of them.
        assertThrows(IllegalArgumentException.class,
                () -> new TipResult(Player.P1, new Coordinate(10, 10), TipSource.MISSING));
        assertThrows(IllegalArgumentException.class,
                () -> new TipResult(Player.P1, TipResult.NONE, TipSource.MERGED));
    }

    @Test
    public void rejectsNullInput() throws IOException {
        Path file = folder.resolve("tracks.csv");
        try (MultiCentroidCsvWriter writer = new MultiCentroidCsvWriter(file, false)) {
            assertThrows(NullPointerException.class, () -> writer.write(null, GameState.NEUTRAL));
            assertThrows(NullPointerException.class,
                    () -> writer.write(frame(0, 1, 1, TipSource.SPLIT, 2, 2, TipSource.SPLIT), null));
        }
    }
}
