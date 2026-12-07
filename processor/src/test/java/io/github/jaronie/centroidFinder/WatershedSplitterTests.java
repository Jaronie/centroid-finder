package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import org.junit.jupiter.api.Test;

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
        // Seeded at the TIPS, the way ThumbSplitFollower seeds it: the last
        // tracked tip sits on the visible tip piece, so that piece floods first.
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
        // Why seeds are tips and not bases: seeded at P1's BASE, the tip piece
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

    @Test
    public void followerFindsThePinnedTipWhereTheHighestPointRuleCouldNot() {
        // The exact failure: P1's real tip is lower than P2's thumb, so "the
        // highest skin pixel near P1" was always P2's thumb. Searching only
        // P1's own region finds P1's thumb instead.
        ThumbSplitFollower follower = new ThumbSplitFollower(
                new ThumbSplitFollower.Config(40, 60, 10));
        follower.start(new Coordinate(130, 75), new Coordinate(105, 42));

        FrameTips tips = follower.update(pinned(), 0.0);

        assertFalse(tips.p1().isMissing());
        assertFalse(tips.p2().isMissing());
        assertTrue(tips.p1().point().y() >= 70,
                "P1's tip is on P1's flat thumb, not up on P2's: " + tips.p1().point());
        assertTrue(tips.p2().point().y() < tips.p1().point().y(),
                "P2 is on top, so P2's tip is higher: " + tips.p2().point() + " vs " + tips.p1().point());
    }
}
