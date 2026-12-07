package io.github.jaronie.centroidFinder.tracking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import org.junit.jupiter.api.Test;

import io.github.jaronie.centroidFinder.image.Coordinate;

/**
 * Two thumbs of the SAME skin colour touching, so a colour mask sees one blob.
 * The only thing separating them is a slightly darker line where they meet --
 * which is what real footage gives you.
 */
public class WatershedSplitterTests {

    private static final Color SKIN = new Color(190, 130, 115);
    private static final Color CREASE = new Color(150, 100, 88);   // darker, still skin-coloured
    private static final Color WALL = new Color(190, 175, 158);

    /**
     * P2's thumb lies diagonally across P1's. P1's tip pokes out to the lower
     * right of it -- the case from p3_wins_p1.
     */
    private static BufferedImage pinned() {
        BufferedImage image = new BufferedImage(200, 160, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(WALL);
        g.fillRect(0, 0, 200, 160);
        g.setColor(SKIN);
        g.fillRect(0, 100, 200, 60);                 // the two fists along the bottom
        g.fillRoundRect(60, 70, 80, 30, 20, 20);     // P1's thumb, lying flat, tip at the right
        g.fillRoundRect(90, 40, 30, 62, 20, 20);     // P2's thumb, upright, on top of it
        g.setColor(CREASE);
        g.drawRect(90, 40, 30, 60);                  // the line where P2's thumb sits on P1's
        g.drawLine(60, 100, 140, 100);               // and where the thumbs meet the fists
        g.dispose();
        return image;
    }

    @Test
    public void theColourMaskAloneSeesOneBlob() {
        // Documents the problem being solved: both thumbs are skin.
        RednessShareBinarizer skin = new RednessShareBinarizer();
        BufferedImage image = pinned();
        assertTrue(skin.isSkin(image.getRGB(70, 85)), "P1's thumb is skin");
        assertTrue(skin.isSkin(image.getRGB(105, 55)), "P2's thumb is skin");
        assertTrue(skin.isSkin(image.getRGB(90, 40)), "and so is the crease between them");
    }

    @Test
    public void splitsTheThumbsAlongTheCrease() {
        // Seeded at the tips: the visible tip piece floods first.
        BufferedImage image = pinned();
        WatershedSplitter.Split split = WatershedSplitter.split(image, new RednessShareBinarizer(),
                0, 0, 200, 160, new Coordinate(132, 85), new Coordinate(105, 45));

        assertEquals(WatershedSplitter.FIRST, split.labelAt(135, 85),
                "P1's tip, poking out to the right of P2's thumb, is P1's");
        assertEquals(WatershedSplitter.SECOND, split.labelAt(105, 50), "P2's thumb");
        assertEquals(WatershedSplitter.SECOND, split.labelAt(105, 80),
                "P2's thumb where it lies on top of P1's is P2's, not P1's");
    }

    @Test
    public void aPieceCutOffFromItsSeedGoesToWhoeverReachesItMoreEasily() {
        // A single seed at P1's BASE is not enough: the tip piece
        // on the far side of P2's thumb is only reachable through P2's thumb
        // or the fists, and P2 gets there first. Documented, not a goal.
        WatershedSplitter.Split split = WatershedSplitter.split(pinned(), new RednessShareBinarizer(),
                0, 0, 200, 160, new Coordinate(65, 85), new Coordinate(105, 50));

        assertEquals(WatershedSplitter.SECOND, split.labelAt(135, 85));
    }

    @Test
    public void theWallIsNobodys() {
        WatershedSplitter.Split split = WatershedSplitter.split(pinned(), new RednessShareBinarizer(),
                0, 0, 200, 160, new Coordinate(65, 85), new Coordinate(105, 50));

        assertEquals(WatershedSplitter.NONE, split.labelAt(20, 20));
    }

    @Test
    public void withOneSeedEverythingConnectedGoesToIt() {
        WatershedSplitter.Split split = WatershedSplitter.split(pinned(), new RednessShareBinarizer(),
                0, 0, 200, 160, new Coordinate(65, 85), null);

        assertEquals(WatershedSplitter.FIRST, split.labelAt(105, 50));
    }

    // ------------------------------------------------- loose skin guardrails

    private static final Color SHADOW_SKIN = new Color(110, 70, 72);   // blue >= green: fails the strict test
    private static final Color REDDISH_WALL = new Color(160, 110, 115); // passes only the loose test (blue > green)
    private static final Color PICTURE = new Color(210, 110, 70);       // the orange artwork

    private static BufferedImage handWithShadow() {
        BufferedImage image = new BufferedImage(200, 160, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(WALL);
        g.fillRect(0, 0, 200, 160);
        g.setColor(SKIN);
        g.fillRect(20, 60, 100, 80);               // a hand
        g.setColor(SHADOW_SKIN);
        g.fillRect(60, 90, 10, 10);                // a shadow patch inside it
        g.setColor(REDDISH_WALL);
        g.fillRect(120, 60, 60, 80);               // wall-ish area right against the hand
        g.setColor(PICTURE);
        g.fillRect(140, 0, 50, 40);                // the picture, apart from the hand
        g.dispose();
        return image;
    }

    @Test
    public void theStrictTestDropsShadowedSkin() {
        assertFalse(new RednessShareBinarizer().isSkin(REDDISH_WALL.getRGB() & 0xFFFFFF),
                "test setup: the wall-ish colour must fail the strict test");
        assertTrue(new RednessShareBinarizer().isLooseSkin(REDDISH_WALL.getRGB() & 0xFFFFFF),
                "test setup: and pass the loose one, or this does not test the reach");
        assertFalse(new RednessShareBinarizer().isSkin(SHADOW_SKIN.getRGB() & 0xFFFFFF));
        assertTrue(new RednessShareBinarizer().isLooseSkin(SHADOW_SKIN.getRGB() & 0xFFFFFF));
    }

    @Test
    public void looseReachFillsAShadowInsideTheHand() {
        WatershedSplitter.Split split = WatershedSplitter.split(handWithShadow(), new RednessShareBinarizer(),
                0, 0, 200, 160, new Coordinate(30, 70), null, 2,
                WatershedSplitter.NO_SIDE_SEEDS, 6);

        assertEquals(WatershedSplitter.FIRST, split.labelAt(65, 95), "the shadow patch is part of the hand");
    }

    @Test
    public void looseReachTakesOnlyAFewPixelsOfWallThatTouchesTheHand() {
        WatershedSplitter.Split split = WatershedSplitter.split(handWithShadow(), new RednessShareBinarizer(),
                0, 0, 200, 160, new Coordinate(30, 70), null, 2,
                WatershedSplitter.NO_SIDE_SEEDS, 6);

        assertEquals(WatershedSplitter.NONE, split.labelAt(140, 100),
                "20px into wall-coloured area is beyond the reach");
    }

    @Test
    public void looseReachNeverJumpsToThePicture() {
        WatershedSplitter.Split split = WatershedSplitter.split(handWithShadow(), new RednessShareBinarizer(),
                0, 0, 200, 160, new Coordinate(30, 70), null, 2,
                WatershedSplitter.NO_SIDE_SEEDS, 6);

        assertEquals(WatershedSplitter.NONE, split.labelAt(160, 20), "the picture does not touch the hand");
    }

    @Test
    public void withoutLooseReachTheShadowStaysAHole() {
        WatershedSplitter.Split split = WatershedSplitter.split(handWithShadow(), new RednessShareBinarizer(),
                0, 0, 200, 160, new Coordinate(30, 70), null, 2,
                WatershedSplitter.NO_SIDE_SEEDS, 0);

        assertEquals(WatershedSplitter.NONE, split.labelAt(65, 95));
    }
}
