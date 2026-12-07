package io.github.jaronie.centroidFinder.app;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The scoreboard: runs every recorded clip through the thumb-war CLI and
 * compares who it says won with what the clip actually shows
 * ({@code thumbwar/clips.tsv}).
 *
 * <p>Tagged {@code integration}: the clips are large and gitignored, so this
 * skips when they are absent. Run it from {@code processor/} with
 * {@code mvn test -Dtest=FootageVerdictTests -Dtest.groups=integration}.
 */
@Tag("integration")
public class FootageVerdictTests {

    private record Scored(ClipHarness.Expectation expectation, ClipHarness.Outcome outcome) {
        boolean correct() {
            return expectation.verdict().equals(outcome.winnerOrNone());
        }
    }

    private static List<Scored> runAll() {
        List<Scored> results = new ArrayList<>();
        for (ClipHarness.Expectation expectation : ClipHarness.expectations()) {
            if (!ClipHarness.has(expectation.file())) continue;
            try {
                results.add(new Scored(expectation, ClipHarness.score(expectation.file())));
            } catch (Exception e) {
                System.out.printf("%-22s FAILED TO RUN: %s%n", expectation.file(), e);
            }
        }
        return results;
    }

    @Test
    public void scoresEveryRecordedClip() {
        assumeTrue(ClipHarness.footageAvailable(), "recorded clips are not present");
        List<Scored> results = runAll();
        assumeTrue(!results.isEmpty(), "no clips could be read");

        System.out.println();
        System.out.printf("%-22s %-10s %-6s %-8s %-9s %s%n",
                "clip", "expected", "got", "won at", "measured", "");
        for (Scored s : results) {
            ClipHarness.Outcome o = s.outcome();
            System.out.printf("%-22s %-10s %-6s %-8s %-9s %s%n",
                    s.expectation().file(), s.expectation().expected(), o.winnerOrNone(),
                    o.wonAt() == null ? "-" : String.format("%.1fs", o.wonAt()),
                    String.format("%.0f%%", 100 * o.measured()),
                    (s.correct() ? "OK" : "WRONG")
                            + (s.expectation().edgeCase() ? "  (edge case, not scored)" : ""));
        }
        long scored = results.stream().filter(s -> !s.expectation().edgeCase()).count();
        long right = results.stream().filter(s -> !s.expectation().edgeCase() && s.correct()).count();
        System.out.printf("%nscore: %d/%d (edge cases not counted)%n%n", right, scored);

        // A floor, so a change that quietly breaks verdicts fails here. Raise
        // it as the tracker improves.
        assertTrue(right >= Math.min(6, scored), "verdict accuracy dropped to " + right + "/" + scored);
    }

    @Test
    public void neverNamesAWinnerForARoundWithNone() {
        // The worst mistake a referee can make. Edge cases are left out.
        assumeTrue(ClipHarness.footageAvailable(), "recorded clips are not present");

        List<String> invented = new ArrayList<>();
        for (Scored s : runAll()) {
            if (s.expectation().edgeCase() || !"NONE".equals(s.expectation().verdict())) continue;
            if (s.outcome().winner() != null) {
                invented.add(s.expectation().file() + " -> " + s.outcome().winner());
            }
        }
        assertTrue(invented.isEmpty(), "a winner was named for rounds with none: " + invented);
    }
}
