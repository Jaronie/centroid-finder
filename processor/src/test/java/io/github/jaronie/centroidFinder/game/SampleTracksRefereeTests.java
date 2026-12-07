package io.github.jaronie.centroidFinder.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.github.jaronie.centroidFinder.image.Coordinate;

/**
 * The sample fixture and the referee have to agree, or the fixture is not a
 * usable test input -- it is the only thing the frontend has to render against
 * before real footage exists, and a `state` column the referee would never
 * produce is worse than no fixture at all.
 *
 * <p>The two sides are independent on purpose. The positions in
 * {@code sample-tracks.csv} are authored by hand; its {@code state} column is
 * derived by the Python state machine in {@code sample-tracks.py}, written from
 * section 2d of {@code notes/goals.md}. {@link ThumbWarReferee} is a separate
 * reading of those same rules. This test is what makes the agreement mean
 * something: if either side's understanding of the rules changes, it fails.
 *
 * <p>The parameters below are the ones the fixture's README documents. They are
 * not tuned values -- wave 4 gets those from footage -- so when they change,
 * the fixture is regenerated and this test's constants change with it.
 */
public class SampleTracksRefereeTests {

    private static final String FIXTURE = "/thumbwar/sample-tracks.csv";

    /** Exactly the values recorded in the fixture's README. */
    private static ThumbWarReferee.Config documentedConfig() {
        return new ThumbWarReferee.Config(125, 40, 3.0, 12, 0.25);
    }

    private record Row(double seconds, TipResult p1, TipResult p2, GameState state) {}

    private static List<Row> fixture() throws Exception {
        List<Row> rows = new ArrayList<>();
        try (InputStream in = SampleTracksRefereeTests.class.getResourceAsStream(FIXTURE)) {
            if (in == null) {
                throw new IllegalStateException("Fixture missing from the classpath: " + FIXTURE);
            }
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8));
            assertEquals(MultiCentroidCsvWriter.HEADER, reader.readLine(),
                    "the fixture must be in the frozen 3.1 format");
            String line;
            while ((line = reader.readLine()) != null) {
                String[] f = line.split(",", -1);
                rows.add(new Row(Double.parseDouble(f[0]),
                        tip(Player.P1, f[1], f[2], f[3]),
                        tip(Player.P2, f[4], f[5], f[6]),
                        GameState.valueOf(f[7])));
            }
        }
        return rows;
    }

    private static TipResult tip(String player, String x, String y, String src) {
        TipSource source = TipSource.valueOf(src);
        return source == TipSource.MISSING
                ? TipResult.missing(player)
                : new TipResult(player,
                        new Coordinate(Integer.parseInt(x), Integer.parseInt(y)), source);
    }

    // ------------------------------------------------------------- the contract

    @Test
    public void therefereeReproducesEveryStateInTheFixture() throws Exception {
        List<Row> rows = fixture();
        ThumbWarReferee referee = new ThumbWarReferee(documentedConfig());

        List<String> disagreements = new ArrayList<>();
        for (Row row : rows) {
            GameState got = referee.judge(new FrameTips(row.seconds(), row.p1(), row.p2()));
            if (got != row.state()) {
                disagreements.add(String.format(
                        "%.3f: fixture says %s, referee says %s", row.seconds(), row.state(), got));
            }
        }

        assertEquals(List.of(), disagreements,
                disagreements.size() + " of " + rows.size() + " rows disagree");
    }

    @Test
    public void theFixtureIsTheSizeAndShapeItsReadmeDescribes() throws Exception {
        List<Row> rows = fixture();

        assertEquals(299, rows.size());
        assertEquals(0.0, rows.get(0).seconds());
        assertTrue(rows.get(rows.size() - 1).seconds() > 9.9,
                "the clip should run just under 10s, ended at " + rows.get(rows.size() - 1).seconds());
    }

    // ---- The three things the fixture exists to exercise, asserted as outcomes
    // ---- rather than row numbers, so re-authoring the positions cannot quietly
    // ---- turn it into 299 rows of NEUTRAL.

    @Test
    public void theRefereeSeesABrokenPinAndThenAHeldOneThatWins() throws Exception {
        ThumbWarReferee referee = new ThumbWarReferee(documentedConfig());

        List<GameState> seen = new ArrayList<>();
        Double wonAt = null;
        for (Row row : fixture()) {
            GameState state = referee.judge(new FrameTips(row.seconds(), row.p1(), row.p2()));
            if (seen.isEmpty() || seen.get(seen.size() - 1) != state) {
                seen.add(state);
            }
            if (wonAt == null && state == GameState.P2_WINS) {
                wonAt = row.seconds();
            }
        }

        assertTrue(seen.contains(GameState.P1_PINNING),
                "P1's pin should be declared: " + seen);
        assertTrue(seen.indexOf(GameState.P1_PINNING) < seen.indexOf(GameState.P2_PINNING),
                "P1 pins first, then P2: " + seen);
        assertTrue(seen.contains(GameState.P2_WINS), "P2 should win: " + seen);
        assertEquals(GameState.P2_WINS, seen.get(seen.size() - 1),
                "a win is terminal, so it must be the last state");

        // P1's pin is broken short of the 3s hold, so it must never become a win.
        assertTrue(!seen.contains(GameState.P1_WINS),
                "P1 held the pin for about 0.5s and must not win: " + seen);
        assertTrue(wonAt > 8.0 && wonAt < 8.5,
                "P2's pin starts around 5.2s and holds 3s, so the win lands near 8.2s, got " + wonAt);
    }

    @Test
    public void aTipMissingMidPinDoesNotResetTheHold() throws Exception {
        // The fixture drops P1's tip for two frames at 6.91 while P2 is pinning.
        // Inside missingTolerance that must not interrupt the pin -- if it did,
        // the hold timer would restart and the win would never land.
        ThumbWarReferee referee = new ThumbWarReferee(documentedConfig());

        Set<GameState> statesWhileATipWasMissing = EnumSet.noneOf(GameState.class);
        for (Row row : fixture()) {
            GameState state = referee.judge(new FrameTips(row.seconds(), row.p1(), row.p2()));
            if (row.p1().isMissing() || row.p2().isMissing()) {
                statesWhileATipWasMissing.add(state);
            }
        }

        assertEquals(Set.of(GameState.P2_PINNING), statesWhileATipWasMissing,
                "the pin should carry straight through the missing frames");
    }

    @Test
    public void theLeadDoesNotFlickerDuringTheScramble() throws Exception {
        // 3.6-4.4 is a near-tie. Without the release threshold the lead would
        // change several times a second here, which is the whole reason
        // leadMargin needs a second number.
        ThumbWarReferee referee = new ThumbWarReferee(documentedConfig());

        int changes = 0;
        GameState previous = null;
        for (Row row : fixture()) {
            GameState state = referee.judge(new FrameTips(row.seconds(), row.p1(), row.p2()));
            if (row.seconds() >= 3.6 && row.seconds() < 4.4) {
                if (previous != null && state != previous) {
                    changes++;
                }
                previous = state;
            }
        }

        assertTrue(changes <= 2, "the lead changed " + changes + " times during the scramble");
    }

    @Test
    public void aPinLineBetweenTheTwoTipsMakesAPinImpossible() throws Exception {
        // Why the README's pinLine is 125 and not 145. The spec's test is that
        // BOTH tips are below the line, and the pinning thumb sits on top of the
        // pinned one -- so a line drawn in the gap between them, which is the
        // natural-sounding reading, can never be satisfied. This is recorded as
        // a test because it cost an afternoon to find.
        ThumbWarReferee referee = new ThumbWarReferee(
                new ThumbWarReferee.Config(145, 40, 3.0, 12, 0.25));

        Set<GameState> seen = EnumSet.noneOf(GameState.class);
        for (Row row : fixture()) {
            seen.add(referee.judge(new FrameTips(row.seconds(), row.p1(), row.p2())));
        }

        assertEquals(Set.of(GameState.NEUTRAL, GameState.P1_LEADING, GameState.P2_LEADING), seen,
                "with the line above the pinning thumb, no pin can ever be declared");
    }
}
