package io.github.jaronie.centroidServer.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The command line JobRunner builds for a two-thumb job.
 *
 * <p>Separate from {@link JobRunnerTest}, which launches the real jar and is
 * tagged integration for it. Flag assembly needs neither a jar nor ffmpeg, and
 * it is the part that has to move in lockstep with section 3.2 of the guide,
 * so it is worth having a test that runs every time.
 */
class JobRunnerCommandTest {

    private static List<String> flagsFor(JobRunner.ThumbWarParams params) {
        List<String> command = new ArrayList<>();
        JobRunner.addThumbWarFlags(command, params);
        return command;
    }

    private static JobRunner.ThumbWarParams seedsOnly() {
        return new JobRunner.ThumbWarParams("210,215", "430,200", null, null, null, null,
                null, null, null, null, null, null, null);
    }

    @Test
    @DisplayName("a single-target job gets no new flags at all")
    void singleTargetIsUnchanged() {
        assertEquals(List.of(), flagsFor(JobRunner.ThumbWarParams.none()));
    }

    @Test
    @DisplayName("one seed without the other is not a thumb-war run")
    void bothSeedsAreRequired() {
        JobRunner.ThumbWarParams halfSeeded = new JobRunner.ThumbWarParams("10,10", null, null,
                null, null, null, null, null, null, null, null, null, null);

        assertFalse(halfSeeded.isThumbWar());
        assertEquals(List.of(), flagsFor(halfSeeded));
    }

    @Test
    @DisplayName("seeds are passed in the frozen --seed=P1:X,Y form")
    void seedsUseTheFrozenSyntax() {
        assertEquals(List.of("--seed=P1:210,215", "--seed=P2:430,200"), flagsFor(seedsOnly()));
    }

    @Test
    @DisplayName("parameters that were not given are left off, not passed empty")
    void absentParametersAreOmitted() {
        List<String> flags = flagsFor(seedsOnly());

        for (String flag : flags) {
            assertFalse(flag.endsWith("="), "empty value would be a parse error, not a default: " + flag);
        }
        assertEquals(2, flags.size());
    }

    @Test
    @DisplayName("every parameter reaches the jar under its frozen flag name")
    void everyParameterIsPassedThrough() {
        JobRunner.ThumbWarParams full = new JobRunner.ThumbWarParams(
                "210,215", "430,200", "190,60,260,200", 0.5, 24.0, 29.5,
                400, 6, 145, 3.0, 12, 40, "off");

        List<String> flags = flagsFor(full);

        assertTrue(flags.containsAll(List.of(
                "--seed=P1:210,215", "--seed=P2:430,200",
                "--crop=190,60,260,200", "--scale=0.5",
                "--start=24.0", "--end=29.5",
                "--min-size=400", "--tip-radius=6",
                "--pin-line=145", "--pin-hold=3.0",
                "--lead-margin=12", "--pin-distance=40",
                "--color-cue=off")), flags.toString());
        assertEquals(13, flags.size());
    }

    @Test
    @DisplayName("the seeds come first, so a malformed later flag cannot hide a missing seed")
    void seedsComeFirst() {
        List<String> flags = flagsFor(new JobRunner.ThumbWarParams("1,2", "3,4", "0,0,10,10",
                null, null, null, null, null, null, null, null, null, null));

        assertTrue(flags.get(0).startsWith("--seed=P1:"));
        assertTrue(flags.get(1).startsWith("--seed=P2:"));
    }
}
