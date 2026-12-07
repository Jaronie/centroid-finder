package io.github.jaronie.centroidFinder.game;

/**
 * The referee's verdict for one frame, written to the {@code state} column.
 *
 * <p>The enum lives here because {@link MultiCentroidCsvWriter} cannot compile
 * without it, but the state machine that decides between these values is
 * {@code ThumbWarReferee}, which is Jaron's. Nothing in the imaging code reads
 * this type -- it is carried from the referee to the CSV and no further.
 */
public enum GameState {
    NEUTRAL,
    P1_LEADING,
    P2_LEADING,
    P1_PINNING,
    P2_PINNING,
    P1_WINS,
    P2_WINS
}
