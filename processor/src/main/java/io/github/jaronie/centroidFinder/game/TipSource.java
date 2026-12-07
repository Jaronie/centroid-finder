package io.github.jaronie.centroidFinder.game;

/**
 * How a tip was resolved for one frame. Written to the {@code p1src}/{@code p2src}
 * columns of the CSV, frozen in section 3.1 of the guide.
 *
 * <p>These columns exist so that a wrong verdict can be traced to the right
 * half of the system: bad tracking shows up here, bad refereeing does not.
 */
public enum TipSource {

    /** The hands were separate components and this tip came from its own one. */
    SPLIT,

    /** The hands were one blob; the tip came from the geodesic split. Normal during a pin. */
    MERGED,

    /** No believable measurement; the reported point is last position plus velocity. */
    PREDICTED,

    /** Nothing found and prediction has gone stale. The point is (-1,-1). */
    MISSING
}
