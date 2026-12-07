package io.github.jaronie.centroidFinder.game;

/**
 * Both players' tips for one frame, with the frame's timestamp. One of these
 * becomes exactly one CSV row.
 *
 * @param seconds the frame timestamp, as the extractor reported it
 * @param p1      P1's tip
 * @param p2      P2's tip
 */
public record FrameTips(double seconds, TipResult p1, TipResult p2) {

    public FrameTips {
        if (p1 == null || p2 == null) {
            throw new NullPointerException("Both tips are required.");
        }
    }

    /** Both tips missing, for a frame nothing could be read from. */
    public static FrameTips missing(double seconds) {
        return new FrameTips(seconds, TipResult.missing(Player.P1), TipResult.missing(Player.P2));
    }
}
