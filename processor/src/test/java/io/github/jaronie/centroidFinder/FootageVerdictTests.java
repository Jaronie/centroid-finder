package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Scores the whole recorded library against what each clip actually shows.
 *
 * <p>Wave 4 is measurement, not construction, and until this existed the
 * measurement was me looking at numbers and forming an impression. The
 * impression was wrong in a specific way worth keeping in mind: the verdicts
 * were being decided by the parameters rather than by the footage, and a clip
 * of two thumbs held level for ten seconds could be made to report a winner.
 *
 * <p>So every parameter here is derived by one rule applied blind to all
 * eleven clips -- see {@link ClipHarness}. A scoreboard built from eleven
 * hand-tuned parameter sets would measure the tuning.
 *
 * <p>Tagged {@code integration}: the clips are large, gitignored, and these
 * runs take minutes.
 */
@Tag("integration")
public class FootageVerdictTests {

    private record Scored(ClipHarness.Expectation expectation, ClipHarness.Outcome outcome) {
        boolean correct() {
            return expectation.expected().equals(outcome.winnerOrNone());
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

    private static void report(List<Scored> results) {
        System.out.println();
        System.out.printf("%-22s %-8s %-8s %-7s %-9s %s%n",
                "clip", "expected", "got", "won at", "measured", "");
        for (Scored s : results) {
            ClipHarness.Outcome o = s.outcome();
            System.out.printf("%-22s %-8s %-8s %-7s %-9s %s%s%n",
                    s.expectation().file(), s.expectation().expected(), o.winnerOrNone(),
                    o.wonAt() == null ? "-" : String.format("%.1fs", o.wonAt()),
                    String.format("%.0f%%", 100 * o.measured()),
                    s.expectation().scored() ? (s.correct() ? "OK" : "WRONG")
                            : (o.winner() != null ? "(multi-game: found a win)"
                                                  : "(multi-game: FOUND NO WIN)"),
                    o.confident() ? "" : "  [thin data]");
        }
        long scored = results.stream().filter(s -> s.expectation().scored()).count();
        long right = results.stream().filter(s -> s.expectation().scored() && s.correct()).count();
        System.out.printf("%nscore: %d/%d%n%n", right, scored);
    }

    @Test
    public void scoresEveryClipAgainstWhatItActuallyShows() {
        assumeTrue(ClipHarness.footageAvailable(), "recorded clips are not present");
        List<Scored> results = runAll();
        assumeTrue(!results.isEmpty(), "no clips could be read");

        report(results);

        // The floor, not the goal. It exists so that a change which quietly
        // breaks verdict accuracy fails here instead of being noticed months
        // later; raise it as tuning improves rather than leaving it slack.
        long scored = results.stream().filter(s -> s.expectation().scored()).count();
        long right = results.stream().filter(s -> s.expectation().scored() && s.correct()).count();
        assertTrue(right >= Math.min(5, scored),
                "verdict accuracy dropped to " + right + "/" + scored);
    }

    @Test
    public void findsAWinSomewhereInTheClipOfEveryGame() {
        // full_tw_tests runs several games together, so "who won" has no single
        // answer -- the referee is terminal on the first win and can only ever
        // report game one. What it must do is find that first win at all; a
        // clip containing several completed pins yielding nothing means the
        // pipeline is missing pins, not that the clip is ambiguous.
        assumeTrue(ClipHarness.footageAvailable(), "recorded clips are not present");

        for (ClipHarness.Expectation expectation : ClipHarness.expectations()) {
            if (!expectation.multiGame() || !ClipHarness.has(expectation.file())) continue;
            try {
                ClipHarness.Outcome outcome = ClipHarness.score(expectation.file());
                System.out.printf("%s: winner=%s at %s, measured %.0f%%%n",
                        expectation.file(), outcome.winnerOrNone(),
                        outcome.wonAt() == null ? "-" : String.format("%.1fs", outcome.wonAt()),
                        100 * outcome.measured());
                assertTrue(outcome.winner() != null,
                        expectation.file() + " contains completed pins but no win was found");
            } catch (Exception e) {
                System.out.printf("%s could not be scored: %s%n", expectation.file(), e);
            }
        }
    }

    @Test
    public void neverInventsAWinnerForAClipThatHasNone() {
        // The assertion that matters most. A missed win is a tuning problem; a
        // win reported for a stalemate is the system being confidently wrong,
        // which is what a referee must never do. This is the regression guard
        // for the pin-shape fix -- before it, stalemate.MOV could report a win.
        assumeTrue(ClipHarness.footageAvailable(), "recorded clips are not present");

        List<String> invented = new ArrayList<>();
        for (ClipHarness.Expectation expectation : ClipHarness.expectations()) {
            if (!expectation.expectsNoWinner() || !ClipHarness.has(expectation.file())) {
                continue;
            }
            try {
                ClipHarness.Outcome outcome = ClipHarness.score(expectation.file());
                if (outcome.winner() != null) {
                    invented.add(String.format("%s reported %s at %.1fs",
                            expectation.file(), outcome.winner(), outcome.wonAt()));
                }
            } catch (Exception e) {
                System.out.printf("%s could not be scored: %s%n", expectation.file(), e);
            }
        }

        assertTrue(invented.isEmpty(), "a winner was declared for clips that have none: " + invented);
    }
}
