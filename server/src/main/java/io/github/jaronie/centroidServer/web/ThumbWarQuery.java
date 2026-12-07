package io.github.jaronie.centroidServer.web;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import io.github.jaronie.centroidServer.exception.ApiException;
import io.github.jaronie.centroidServer.service.JobRunner.ThumbWarParams;

/**
 * Reads the two-thumb parameters of {@code POST /process/{filename}}
 * (guide.md 3.3) and checks them, so every mistake is a 400 before a job
 * exists.
 *
 * <p>{@code p1Seed} and {@code p2Seed} are the user's clicks on each player's
 * HAND, as {@code X,Y} in full-size video pixels. P1 is the left player. With
 * neither seed the request is a plain single-target run, exactly as before.
 */
final class ThumbWarQuery {

    private static final Pattern POINT = Pattern.compile("^\\d+,\\d+$");
    private static final Pattern RECT = Pattern.compile("^\\d+,\\d+,\\d+,\\d+$");

    /** Every option besides the seeds; none of them means anything without seeds. */
    private static final List<String> OPTIONS = List.of(
            "crop", "scale", "start", "end", "minSize", "tipRadius", "pinLine",
            "pinHold", "leadMargin", "pinDistance", "colorCue");

    private ThumbWarQuery() {
    }

    /** The parameters, or null for a single-target run. Throws a 400 on bad input. */
    static ThumbWarParams parse(Map<String, String> query) {
        String p1 = value(query, "p1Seed");
        String p2 = value(query, "p2Seed");

        if (p1 == null && p2 == null) {
            for (String option : OPTIONS) {
                if (value(query, option) != null) {
                    throw ApiException.badRequest(option + " needs p1Seed and p2Seed.");
                }
            }
            return null;
        }
        if (p1 == null || p2 == null) {
            throw ApiException.badRequest("p1Seed and p2Seed must be given together.");
        }
        point("p1Seed", p1);
        point("p2Seed", p2);

        String crop = value(query, "crop");
        if (crop != null && !RECT.matcher(crop).matches()) {
            throw ApiException.badRequest("crop must be X,Y,W,H, such as 100,200,640,480.");
        }

        Double scale = decimal(query, "scale");
        if (scale != null && (scale <= 0 || scale > 1)) {
            throw ApiException.badRequest("scale must be greater than 0 and at most 1.");
        }
        Double start = notNegative("start", decimal(query, "start"));
        Double end = notNegative("end", decimal(query, "end"));
        if (start != null && end != null && end <= start) {
            throw ApiException.badRequest("end must be after start.");
        }
        Double pinHold = decimal(query, "pinHold");
        if (pinHold != null && pinHold <= 0) {
            throw ApiException.badRequest("pinHold must be greater than 0.");
        }

        String colorCue = value(query, "colorCue");
        if (colorCue != null && !colorCue.equals("auto") && !colorCue.equals("off")) {
            throw ApiException.badRequest("colorCue must be auto or off.");
        }

        return new ThumbWarParams(p1, p2, crop, scale, start, end,
                notNegative("minSize", whole(query, "minSize")),
                notNegative("tipRadius", whole(query, "tipRadius")),
                notNegative("pinLine", whole(query, "pinLine")),
                pinHold,
                notNegative("leadMargin", whole(query, "leadMargin")),
                notNegative("pinDistance", whole(query, "pinDistance")),
                colorCue);
    }

    private static void point(String name, String value) {
        if (!POINT.matcher(value).matches()) {
            throw ApiException.badRequest(name + " must be X,Y in video pixels, such as 146,1028.");
        }
    }

    /** The trimmed value, or null when it is absent or blank. */
    private static String value(Map<String, String> query, String name) {
        String v = query.get(name);
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static Double decimal(Map<String, String> query, String name) {
        String v = value(query, name);
        if (v == null) {
            return null;
        }
        try {
            double d = Double.parseDouble(v);
            if (!Double.isFinite(d)) {
                throw new NumberFormatException();
            }
            return d;
        } catch (NumberFormatException e) {
            throw ApiException.badRequest(name + " must be a number.");
        }
    }

    private static Integer whole(Map<String, String> query, String name) {
        String v = value(query, name);
        if (v == null) {
            return null;
        }
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw ApiException.badRequest(name + " must be an integer.");
        }
    }

    private static <T extends Number> T notNegative(String name, T value) {
        if (value != null && value.doubleValue() < 0) {
            throw ApiException.badRequest(name + " must be zero or greater.");
        }
        return value;
    }
}
