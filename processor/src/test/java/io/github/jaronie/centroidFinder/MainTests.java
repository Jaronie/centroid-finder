package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class MainTests {

    @Test
    public void anOldCommandLineStillMeansTheOldApp() {
        assertFalse(Main.isThumbWar(new String[] {"clip.mp4", "FF0000", "50", "out.csv"}));
        assertFalse(Main.isThumbWar(new String[] {"clip.mp4", "FF0000", "50",
                "--crop=1,2,3,4", "--scale=0.5"}));
        assertFalse(Main.isThumbWar(new String[] {}));
        assertFalse(Main.isThumbWar(null));
    }

    @Test
    public void seedsOrAPreviewMeanTheTwoThumbApp() {
        assertTrue(Main.isThumbWar(new String[] {"clip.mp4", "B5825F", "80", "--seed=P1:1,2"}));
        assertTrue(Main.isThumbWar(new String[] {"clip.mp4", "B5825F", "80", "--preview-frame=0"}));
    }

    @Test
    public void aSeedAnywhereOnTheLineCounts() {
        assertTrue(Main.isThumbWar(new String[] {"--seed=P2:3,4", "clip.mp4", "B5825F", "80"}));
    }
}
