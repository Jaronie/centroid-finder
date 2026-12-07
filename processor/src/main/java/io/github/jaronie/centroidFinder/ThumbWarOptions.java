package io.github.jaronie.centroidFinder;

import java.util.ArrayList;
import java.util.List;

/**
 * The parsed command line for {@link ThumbWarApp}, exactly as frozen in
 * section 3.2 of the guide.
 *
 * <p>Parsing lives in its own type so it can be tested without a video file.
 * Every failure is an {@link IllegalArgumentException} carrying a message
 * meant for a person: the app prints it and stops.
 *
 * <p><b>Coordinates are source pixels.</b> Seeds, the crop and
 * {@code --pin-line} are all given in the original video's coordinates and
 * stay meaningful when {@code --scale} changes, which is the whole reason the
 * existing crop options work that way.
 *
 * @param video        path to the input video
 * @param targetColor  skin colour as 0xRRGGBB
 * @param threshold    colour distance below which a pixel counts as skin
 * @param outputCsv    where the CSV goes
 * @param inset        symmetric crop margin, or null
 * @param crop         explicit crop rectangle {x,y,w,h}, or null
 * @param scale        decode scale, 0 to 1
 * @param p1Seed       P1's seed click, in source pixels
 * @param p2Seed       P2's seed click, in source pixels
 * @param start        first timestamp to process, or null for the beginning
 * @param end          last timestamp to process, or null for the end
 * @param minSize      smallest blob counted as a hand
 * @param tipRadius    how much of the end of a thumb is averaged into its point
 * @param previewFrame single frame to report as JSON, or null for a full run
 * @param referee      the referee's parameters, passed through untouched
 * @param colorCue     whether the optional colour cue may be used
 * @param colorMetric  how colour distance is measured when binarizing
 */
public record ThumbWarOptions(
        String video, int targetColor, int threshold, String outputCsv,
        Integer inset, int[] crop, double scale,
        Coordinate p1Seed, Coordinate p2Seed,
        Double start, Double end,
        int minSize, int tipRadius,
        Integer previewFrame,
        RefereeOptions referee,
        ColorCue colorCue,
        ColorMetric colorMetric) {

    public static final String USAGE = """
            Usage: java -jar centroidFinder.jar <video> <hexColor> <threshold> [output.csv] \\
                [--inset=N | --crop=X,Y,W,H] [--scale=F] \\
                --seed=P1:X,Y --seed=P2:X,Y \\
                [--start=S] [--end=E] \\
                [--min-size=N] [--tip-radius=PX] \\
                [--pin-line=Y] [--pin-hold=SEC] [--lead-margin=PX] [--pin-distance=PX] \\
                [--color-cue=auto|off] [--color-metric=rgb|chroma] [--preview-frame=N]""";

    public static final int DEFAULT_MIN_SIZE = 400;
    public static final String DEFAULT_OUTPUT = "tracks.csv";

    /** Whether the optional colour cue may break ties. Never decides alone. */
    public enum ColorCue { AUTO, OFF }

    /**
     * How colour distance is measured when deciding what is skin.
     *
     * <p>{@code RGB} is {@link EuclideanColorDistance}, the original and the
     * default, and it is right when the subject is evenly lit. {@code CHROMA}
     * is {@link ChromaticityColorDistance}, which divides brightness out; it is
     * what makes a hand lit from one side read as one object instead of a lit
     * half and a shadowed half. Thresholds are NOT interchangeable between the
     * two -- chroma wants roughly a quarter of the RGB value on the wave 4
     * footage -- so changing this means re-picking the threshold.
     */
    public enum ColorMetric {
        RGB, CHROMA;

        public ColorDistanceFinder finder() {
            return this == CHROMA ? new ChromaticityColorDistance() : new EuclideanColorDistance();
        }
    }

    /**
     * The referee's tuning. Parsed and validated here so a bad value is a 400
     * rather than a crash halfway through a video, but not interpreted here --
     * the state machine that reads these is Jaron's.
     *
     * @param pinLine      y below which a pin can be declared, in source pixels
     * @param pinHold      seconds a pin must hold to win
     * @param leadMargin   y difference before the leader changes
     * @param pinDistance  how close the tips must be to count as a pin
     */
    public record RefereeOptions(Integer pinLine, Double pinHold, Integer leadMargin, Integer pinDistance) {

        public RefereeOptions {
            if (pinHold != null && pinHold < 0) {
                throw new IllegalArgumentException("--pin-hold cannot be negative: " + pinHold);
            }
            if (leadMargin != null && leadMargin < 0) {
                throw new IllegalArgumentException("--lead-margin cannot be negative: " + leadMargin);
            }
            if (pinDistance != null && pinDistance < 0) {
                throw new IllegalArgumentException("--pin-distance cannot be negative: " + pinDistance);
            }
        }

        static RefereeOptions none() {
            return new RefereeOptions(null, null, null, null);
        }
    }

    public ThumbWarOptions {
        if (p1Seed == null || p2Seed == null) {
            throw new IllegalArgumentException(
                    "Both seeds are required: --seed=P1:X,Y --seed=P2:X,Y");
        }
        if (inset != null && crop != null) {
            throw new IllegalArgumentException("Specify at most one of --inset or --crop.");
        }
        if (start != null && end != null && end <= start) {
            throw new IllegalArgumentException("--end must come after --start: " + start + " to " + end);
        }
        if (minSize < 1) {
            throw new IllegalArgumentException("--min-size must be positive: " + minSize);
        }
        if (tipRadius < 0) {
            throw new IllegalArgumentException("--tip-radius cannot be negative: " + tipRadius);
        }
        if (previewFrame != null && previewFrame < 0) {
            throw new IllegalArgumentException("--preview-frame cannot be negative: " + previewFrame);
        }
    }

    /** Whether this run reports one frame as JSON instead of writing a CSV. */
    public boolean isPreview() {
        return previewFrame != null;
    }

    /**
     * Parses a command line.
     *
     * @throws IllegalArgumentException with a message for the user, on anything malformed
     */
    public static ThumbWarOptions parse(String[] args) {
        if (args == null) {
            throw new IllegalArgumentException("No arguments given.\n" + USAGE);
        }

        List<String> positional = new ArrayList<>();
        Integer inset = null;
        int[] crop = null;
        double scale = 1.0;
        Coordinate p1Seed = null;
        Coordinate p2Seed = null;
        Double start = null;
        Double end = null;
        int minSize = DEFAULT_MIN_SIZE;
        int tipRadius = ThumbTipFinder.DEFAULT_TIP_RADIUS;
        Integer previewFrame = null;
        Integer pinLine = null;
        Double pinHold = null;
        Integer leadMargin = null;
        Integer pinDistance = null;
        ColorCue colorCue = ColorCue.AUTO;
        ColorMetric colorMetric = ColorMetric.RGB;

        for (String arg : args) {
            if (!arg.startsWith("--")) {
                positional.add(arg);
                continue;
            }
            String name = arg.contains("=") ? arg.substring(0, arg.indexOf('=')) : arg;
            String value = arg.contains("=") ? arg.substring(arg.indexOf('=') + 1).trim() : "";

            switch (name) {
                case "--inset" -> {
                    requireOnlyOneCrop(inset, crop);
                    inset = wholeNumber(name, value);
                    if (inset < 0) {
                        throw new IllegalArgumentException("--inset cannot be negative: " + value);
                    }
                }
                case "--crop" -> {
                    requireOnlyOneCrop(inset, crop);
                    crop = rectangle(value);
                }
                case "--scale" -> {
                    scale = number(name, value);
                    if (!(scale > 0) || scale > 1) {
                        throw new IllegalArgumentException(
                                "--scale must be greater than 0 and at most 1, but was " + value);
                    }
                }
                case "--seed" -> {
                    Seed seed = seed(value);
                    if (seed.player().equals(Anchor.P1)) {
                        if (p1Seed != null) {
                            throw new IllegalArgumentException("--seed=P1 given twice.");
                        }
                        p1Seed = seed.point();
                    } else {
                        if (p2Seed != null) {
                            throw new IllegalArgumentException("--seed=P2 given twice.");
                        }
                        p2Seed = seed.point();
                    }
                }
                case "--start" -> start = nonNegative(name, value);
                case "--end" -> end = nonNegative(name, value);
                case "--min-size" -> minSize = wholeNumber(name, value);
                case "--tip-radius" -> tipRadius = wholeNumber(name, value);
                case "--preview-frame" -> previewFrame = wholeNumber(name, value);
                case "--pin-line" -> pinLine = wholeNumber(name, value);
                case "--pin-hold" -> pinHold = number(name, value);
                case "--lead-margin" -> leadMargin = wholeNumber(name, value);
                case "--pin-distance" -> pinDistance = wholeNumber(name, value);
                case "--color-metric" -> colorMetric = switch (value.toLowerCase()) {
                    case "rgb" -> ColorMetric.RGB;
                    case "chroma", "chromaticity" -> ColorMetric.CHROMA;
                    default -> throw new IllegalArgumentException(
                            "--color-metric must be rgb or chroma, but was " + value);
                };
                case "--color-cue" -> colorCue = switch (value.toLowerCase()) {
                    case "auto" -> ColorCue.AUTO;
                    case "off" -> ColorCue.OFF;
                    default -> throw new IllegalArgumentException(
                            "--color-cue must be auto or off, but was " + value);
                };
                default -> throw new IllegalArgumentException("Unknown option: " + arg + "\n" + USAGE);
            }
        }

        if (positional.size() < 3) {
            throw new IllegalArgumentException(
                    "A video, a hex colour and a threshold are required.\n" + USAGE);
        }

        int targetColor;
        try {
            targetColor = Integer.parseInt(positional.get(1), 16);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "Invalid hex target colour. Please provide a colour in RRGGBB format.");
        }
        int threshold = wholeNumber("threshold", positional.get(2));

        String output = positional.size() > 3 ? positional.get(3) : DEFAULT_OUTPUT;

        return new ThumbWarOptions(positional.get(0), targetColor, threshold, output,
                inset, crop, scale, p1Seed, p2Seed, start, end, minSize, tipRadius, previewFrame,
                new RefereeOptions(pinLine, pinHold, leadMargin, pinDistance), colorCue, colorMetric);
    }

    private record Seed(String player, Coordinate point) {}

    private static Seed seed(String value) {
        int colon = value.indexOf(':');
        if (colon < 0) {
            throw new IllegalArgumentException("--seed takes a player and a point: --seed=P1:X,Y");
        }
        String player = value.substring(0, colon).trim().toUpperCase();
        if (!player.equals(Anchor.P1) && !player.equals(Anchor.P2)) {
            throw new IllegalArgumentException("--seed player must be P1 or P2, but was " + player);
        }
        String[] parts = value.substring(colon + 1).split(",");
        if (parts.length != 2) {
            throw new IllegalArgumentException("--seed takes two comma-separated numbers: --seed=P1:X,Y");
        }
        int x = wholeNumber("--seed", parts[0].trim());
        int y = wholeNumber("--seed", parts[1].trim());
        if (x < 0 || y < 0) {
            throw new IllegalArgumentException("--seed coordinates cannot be negative: " + value);
        }
        return new Seed(player, new Coordinate(x, y));
    }

    private static int[] rectangle(String value) {
        String[] parts = value.split(",");
        if (parts.length != 4) {
            throw new IllegalArgumentException("--crop takes four comma-separated numbers: --crop=X,Y,WIDTH,HEIGHT");
        }
        int[] rect = new int[4];
        for (int i = 0; i < 4; i++) {
            rect[i] = wholeNumber("--crop", parts[i].trim());
        }
        if (rect[0] < 0 || rect[1] < 0) {
            throw new IllegalArgumentException("--crop origin cannot be negative: " + value);
        }
        if (rect[2] <= 0 || rect[3] <= 0) {
            throw new IllegalArgumentException("--crop size must be positive: " + value);
        }
        return rect;
    }

    private static void requireOnlyOneCrop(Integer inset, int[] crop) {
        if (inset != null || crop != null) {
            throw new IllegalArgumentException("Specify at most one of --inset or --crop.");
        }
    }

    private static int wholeNumber(String name, String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " must be a whole number, but was \"" + value + "\"");
        }
    }

    private static double number(String name, String value) {
        try {
            double parsed = Double.parseDouble(value);
            if (Double.isNaN(parsed) || Double.isInfinite(parsed)) {
                throw new NumberFormatException();
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " must be a number, but was \"" + value + "\"");
        }
    }

    private static double nonNegative(String name, String value) {
        double parsed = number(name, value);
        if (parsed < 0) {
            throw new IllegalArgumentException(name + " cannot be negative: " + value);
        }
        return parsed;
    }
}
