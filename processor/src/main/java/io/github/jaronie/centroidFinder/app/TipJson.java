package io.github.jaronie.centroidFinder.app;

import java.util.Locale;

import io.github.jaronie.centroidFinder.game.FrameTips;
import io.github.jaronie.centroidFinder.game.TipResult;

/**
 * Renders one frame's tips as JSON on stdout, for {@code --preview-frame}.
 *
 * <p>This is the whole reason live tuning does not need a second
 * implementation of the tip algorithm. The frontend can re-binarize a frame in
 * JavaScript while sliders move, because a binarizer is per-pixel and easy to
 * keep in agreement -- but a BFS through a mask is not, and two copies of it
 * would drift. So the preview endpoint shells out to this instead.
 *
 * <p>Hand-written rather than pulled from a JSON library: the processor has no
 * such dependency today, and this is three fields.
 */
public final class TipJson {

    private TipJson() {
    }

    /**
     * @param frameIndex the frame this came from
     * @param tips       the frame's tips, in source coordinates
     * @param merged     whether the hands were one blob
     */
    public static String of(int frameIndex, FrameTips tips, boolean merged) {
        if (tips == null) {
            throw new NullPointerException("Tips cannot be null.");
        }
        return String.format(Locale.ROOT,
                "{\"frame\":%d,\"seconds\":%.3f,\"merged\":%b,\"p1\":%s,\"p2\":%s}",
                frameIndex, tips.seconds(), merged, tip(tips.p1()), tip(tips.p2()));
    }

    /** A frame that produced nothing, so the caller still gets valid JSON. */
    public static String none(int frameIndex, String reason) {
        return String.format(Locale.ROOT,
                "{\"frame\":%d,\"error\":\"%s\"}", frameIndex, escape(reason));
    }

    private static String tip(TipResult result) {
        if (result.isMissing()) {
            return "{\"found\":false,\"src\":\"MISSING\"}";
        }
        return String.format(Locale.ROOT, "{\"found\":true,\"x\":%d,\"y\":%d,\"src\":\"%s\"}",
                result.point().x(), result.point().y(), result.source());
    }

    private static String escape(String text) {
        return text == null ? "" : text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", " ").replace("\r", " ");
    }
}
