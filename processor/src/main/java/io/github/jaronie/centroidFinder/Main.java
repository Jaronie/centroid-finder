package io.github.jaronie.centroidFinder;

import io.github.jaronie.centroidFinder.app.ThumbWarApp;
import io.github.jaronie.centroidFinder.app.VideoSummaryApp;

/**
 * The jar's entry point, which picks between the one-target and two-thumb apps.
 *
 * <p>Section 3.2 of the guide freezes a single command -- {@code java -jar
 * centroidFinder.jar ...} -- for both, and the server launches the jar that
 * way. The two apps are kept separate because one of them is tested and in
 * use, so the choice is made here instead of inside either of them.
 *
 * <p>The signal is {@code --seed}, which is required for a two-thumb run and
 * meaningless to the old one. An existing command line has no seeds and
 * therefore behaves exactly as it did.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        if (isThumbWar(args)) {
            ThumbWarApp.main(args);
        } else {
            VideoSummaryApp.main(args);
        }
    }

    /** Whether these arguments ask for two-thumb tracking. */
    public static boolean isThumbWar(String[] args) {
        if (args == null) {
            return false;
        }
        for (String arg : args) {
            if (arg != null && (arg.startsWith("--seed=") || arg.startsWith("--preview-frame="))) {
                return true;
            }
        }
        return false;
    }
}
