package io.github.jaronie.centroidServer.service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import io.github.jaronie.centroidServer.config.AppProperties;
import io.github.jaronie.centroidServer.config.AsyncConfig;

/**
 * Launches centroidFinder.jar as a separate OS process and records the outcome.
 *
 * <p>This is the class that satisfies the assignment's central constraint: the
 * server reaches the processor only as a subprocess, never by importing it.
 *
 * <p>This MUST be its own bean rather than a method on JobService. See run().
 */
@Component
public class JobRunner {

    private static final Logger log = LoggerFactory.getLogger(JobRunner.class);
    private static final long TIMEOUT_MINUTES = 30;

    private final AppProperties props;
    private final JobService jobs;

    public JobRunner(AppProperties props, JobService jobs) {
        this.props = props;
        this.jobs = jobs;
    }

    /**
     * Runs one job. Returns to the caller immediately.
     *
     * <p>@Async is implemented with a proxy: other beans receive a wrapper around
     * this object, and the wrapper is what diverts the call onto a pool thread.
     * A call that does not pass through that wrapper runs normally, on the
     * caller's thread. That is why this cannot live on JobService: JobService
     * calling its own @Async method would bypass the proxy and block the request
     * until the whole video finished, returning a late 202 that looks correct in
     * every other respect.
     *
     * <p>The whole body is wrapped in try/catch because an exception escaping an
     * @Async void method has no caller to propagate to. The job would sit in
     * "processing" forever.
     */
    /**
     * The optional parameters of a two-thumb run, straight from the HTTP
     * request. Everything is nullable: what is not given is not passed, and
     * the jar applies its own default.
     *
     * <p>Seeds, crop and pinLine are in FULL-FRAME source coordinates, which is
     * the same convention the jar and the UI already use, so none of them has
     * to be recomputed when scale changes.
     *
     * @param p1Seed      "X,Y" for P1's seed click
     * @param p2Seed      "X,Y" for P2's seed click
     * @param crop        "X,Y,W,H"
     * @param scale       decode scale
     * @param start       first timestamp to process
     * @param end         last timestamp to process
     * @param minSize     smallest blob counted as a hand
     * @param tipRadius   how much of a thumb end is averaged into its point
     * @param pinLine     y below which a pin can be declared
     * @param pinHold     seconds a pin must hold to win
     * @param leadMargin  y difference before the leader changes
     * @param pinDistance how close the tips must be to count as a pin
     * @param colorCue    "auto" or "off"
     */
    public record ThumbWarParams(String p1Seed, String p2Seed, String crop, Double scale,
                                 Double start, Double end, Integer minSize, Integer tipRadius,
                                 Integer pinLine, Double pinHold, Integer leadMargin,
                                 Integer pinDistance, String colorCue) {

        /** A single-target run: no seeds, so the jar's old positional CLI is used. */
        public static ThumbWarParams none() {
            return new ThumbWarParams(null, null, null, null, null, null, null, null,
                    null, null, null, null, null);
        }

        /** Whether this is a two-thumb run. Both seeds are required for one. */
        public boolean isThumbWar() {
            return p1Seed != null && p2Seed != null;
        }
    }

    /** A single-target run, as before the two-thumb flags existed. */
    @Async(AsyncConfig.JOB_EXECUTOR)
    public void run(String jobId, String filename, String targetColor, int threshold) {
        runWith(jobId, filename, targetColor, threshold, ThumbWarParams.none());
    }

    /**
     * Runs one job with the two-thumb parameters.
     *
     * <p>Not @Async itself: the four-argument overload above carries the
     * annotation and the proxying it depends on. See its comment -- a call
     * that does not pass through the proxy runs on the caller's thread, which
     * would block the request until the video finished.
     */
    @Async(AsyncConfig.JOB_EXECUTOR)
    public void run(String jobId, String filename, String targetColor, int threshold,
                    ThumbWarParams params) {
        runWith(jobId, filename, targetColor, threshold,
                params == null ? ThumbWarParams.none() : params);
    }

    private void runWith(String jobId, String filename, String targetColor, int threshold,
                         ThumbWarParams params) {
        log.info("Job {} starting for {}", jobId, filename);
        try {
            Path output = props.resultFile(filename);
            Path logFile = props.jobLogFile(jobId);
            Files.createDirectories(output.getParent());
            Files.createDirectories(logFile.getParent());

            List<String> command = new ArrayList<>(List.of(
                    "java", "-jar", props.jarFile().toString(),
                    props.videoFile(filename).toString(),
                    targetColor,
                    String.valueOf(threshold),
                    output.toString()));
            addThumbWarFlags(command, params);

            log.debug("Job {} command: {}", jobId, command);

            // Both streams go to a per-job log file. Since the jar reports
            // failures on stderr while still exiting 0, that file is often the
            // only evidence of what went wrong.
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(logFile.toFile())
                    .start();

            if (!process.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                fail(jobId, "Error processing video: timed out after " + TIMEOUT_MINUTES + " minutes");
                return;
            }

            int exitCode = process.exitValue();

            // The exit code alone is NOT trustworthy. Every failure path in
            // VideoSummaryApp prints to stderr and then returns from main, which
            // is a normal exit. So success means: exited cleanly AND left a
            // non-empty CSV behind.
            if (exitCode != 0) {
                fail(jobId, "Error processing video: processor exited with code " + exitCode);
                return;
            }
            if (!Files.exists(output) || Files.size(output) == 0) {
                fail(jobId, "Error processing video: no output was produced. See " + logFile.getFileName());
                return;
            }

            jobs.markDone(jobId, props.resultUrl(filename));
            log.info("Job {} done -> {}", jobId, props.resultUrl(filename));

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail(jobId, "Error processing video: interrupted");
        } catch (Exception e) {
            log.error("Job {} failed unexpectedly", jobId, e);
            fail(jobId, "Error processing video: " + e.getMessage());
        }
    }

    /**
     * Appends the two-thumb flags, in the order section 3.2 of the guide lists
     * them. Anything null is left off entirely so the jar's own default
     * applies -- passing an empty value would be a parse error, not a default.
     */
    static void addThumbWarFlags(List<String> command, ThumbWarParams params) {
        if (!params.isThumbWar()) {
            return;
        }
        command.add("--seed=P1:" + params.p1Seed());
        command.add("--seed=P2:" + params.p2Seed());
        add(command, "--crop", params.crop());
        add(command, "--scale", params.scale());
        add(command, "--start", params.start());
        add(command, "--end", params.end());
        add(command, "--min-size", params.minSize());
        add(command, "--tip-radius", params.tipRadius());
        add(command, "--pin-line", params.pinLine());
        add(command, "--pin-hold", params.pinHold());
        add(command, "--lead-margin", params.leadMargin());
        add(command, "--pin-distance", params.pinDistance());
        add(command, "--color-cue", params.colorCue());
    }

    private static void add(List<String> command, String flag, Object value) {
        if (value != null) {
            command.add(flag + "=" + value);
        }
    }

    private void fail(String jobId, String message) {
        log.warn("Job {} failed: {}", jobId, message);
        jobs.markFailed(jobId, message);
    }
}
