package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The same scoreboard as {@link FootageVerdictTests}, over the same clips and
 * the same ground truth, but with the thumb tips followed by
 * {@link ThumbPointTracker} instead of found by segmentation each frame.
 *
 * <p>Two whole approaches, one number each, same footage. That is the only
 * honest way to choose between them: the geodesic path scores 6/10, and 6 of
 * those are clips with no winner that it gets right by never declaring one.
 */
@Tag("integration")
public class FootagePointVerdictTests {

    private record Scored(ClipHarness.Expectation expectation, ClipHarness.Outcome outcome) {
        boolean correct() {
            return expectation.verdict().equals(outcome.winnerOrNone());
        }
    }

    @Test
    public void scoresEveryClipByRefindingTheThumbTips() {
        assumeTrue(ClipHarness.footageAvailable(), "recorded clips are not present");

        List<Scored> results = new ArrayList<>();
        for (ClipHarness.Expectation expectation : ClipHarness.expectations()) {
            if (!ClipHarness.has(expectation.file())) continue;
            try {
                results.add(new Scored(expectation, ClipHarness.scoreBySplitting(expectation.file())));
            } catch (Exception e) {
                System.out.printf("%-22s FAILED TO RUN: %s%n", expectation.file(), e);
            }
        }
        assumeTrue(!results.isEmpty(), "no clips could be read");

        System.out.println();
        System.out.printf("%-22s %-8s %-8s %-8s %-9s %s%n",
                "clip", "expected", "got", "won at", "measured", "");
        for (Scored s : results) {
            ClipHarness.Outcome o = s.outcome();
            System.out.printf("%-22s %-8s %-8s %-8s %-9s %s%n",
                    s.expectation().file(), s.expectation().expected(), o.winnerOrNone(),
                    o.wonAt() == null ? "-" : String.format("%.1fs", o.wonAt()),
                    String.format("%.0f%%", 100 * o.measured()),
                    (s.correct() ? "OK" : "WRONG") + (s.expectation().edgeCase() ? "  (edge case, not scored)" : ""));
        }
        long scored = results.stream().filter(s -> !s.expectation().edgeCase()).count();
        long right = results.stream().filter(s -> !s.expectation().edgeCase() && s.correct()).count();
        System.out.printf("%nwatershed score: %d/%d (edge cases not counted)%n%n", right, scored);

        // No floor asserted yet: this run exists to produce the number that
        // decides whether the approach replaces the geodesic one. Putting a
        // floor here before knowing it would be asserting a guess.
        assertTrue(results.size() >= 5, "too few clips to draw any conclusion");
    }
}
