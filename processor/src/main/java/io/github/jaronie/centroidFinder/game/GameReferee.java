package io.github.jaronie.centroidFinder.game;

/**
 * Decides the {@code state} column from a frame's tips.
 *
 * <p>The seam between the two halves of the project. The imaging side answers
 * where the thumbs are; this interface is where the answer to "who is winning"
 * is plugged in. {@code ThumbWarReferee} is Jaron's implementation of it, and
 * nothing in the imaging code depends on anything but this one method -- so the
 * pipeline can be built, run and tested before the referee exists.
 */
@FunctionalInterface
public interface GameReferee {

    /**
     * The verdict for one frame. Implementations are stateful across frames --
     * a pin has to be held to count -- so frames must be passed in order.
     */
    GameState judge(FrameTips tips);

    /**
     * A referee that never calls anything, for runs where only the tracking
     * matters. Every row gets NEUTRAL, which is honest: no verdict was reached
     * because nobody was refereeing.
     */
    GameReferee NEUTRAL = tips -> GameState.NEUTRAL;
}
