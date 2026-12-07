package io.github.jaronie.centroidFinder;

/**
 * Colour distance with brightness divided out, for skin under uneven light.
 *
 * <p>{@link EuclideanColorDistance} measures colours as points in RGB, so
 * turning a light down moves a colour a long way. Skin is the worst case: a
 * hand lit from one side spans an enormous RGB range, and on the wave 4
 * footage the shadowed side of the clasp -- the part holding the thumbs --
 * ends up further from lit skin than the background wall is:
 *
 * <pre>
 *                        RGB dist   chromaticity dist
 *   lit skin                    0                0.00
 *   shadowed clasp             72                0.68
 *   deep shadow skin          134                4.47
 *   WALL, in shadow            56                8.37
 *   WALL, lit                  76                9.53
 * </pre>
 *
 * <p>In RGB, skin spans 0--134 while the wall sits at 56--76, inside that
 * range: no threshold separates them, which is why those clips produced
 * fragmented masks with the clasp punched out. Dividing each channel by the
 * pixel's total brightness leaves skin at 0--4.5 and the wall at 8.4--9.5,
 * roughly a factor of two apart, lit and shadowed alike.
 *
 * <p>It also helps with two players at once: melanin changes how much light
 * skin reflects far more than it changes the proportions, so two different
 * people's hands sit closer together here than in RGB. That matters because
 * identity must never come from colour (section 1 of the guide) -- one target
 * colour has to cover both players.
 *
 * <p><b>Distances are scaled by 255</b> so thresholds are in the same rough
 * range as the RGB ones callers already know; on the measured footage the
 * skin/wall boundary lands near 17.
 *
 * <p><b>Where it is weak.</b> Chromaticity is a ratio, so it gets noisy as a
 * pixel approaches black -- a handful of counts of sensor noise swings the
 * proportions. Near-black pixels are therefore unreliable here in a way they
 * are not in RGB, and a very dark scene is a reason to prefer the euclidean
 * metric. Exactly black has no chromaticity at all and is treated as neutral
 * grey, which is far from skin and so reads as background.
 */
public class ChromaticityColorDistance implements ColorDistanceFinder {

    /**
     * Chromaticity distances are tiny next to RGB ones; this puts them on a
     * comparable scale so an existing threshold slider stays usable.
     */
    public static final double SCALE = 255.0;

    /** Grey: the convention for a pixel with no brightness to take a ratio of. */
    private static final double NEUTRAL = 1.0 / 3.0;

    /**
     * Distance between two 0xRRGGBB colours, ignoring how bright each one is.
     *
     * <p>Only the red and green shares are compared: the three shares sum to
     * one, so the blue share carries no further information and including it
     * would just scale the result.
     */
    @Override
    public double distance(int colorA, int colorB) {
        int redA = (colorA >> 16) & 0xFF, greenA = (colorA >> 8) & 0xFF, blueA = colorA & 0xFF;
        int redB = (colorB >> 16) & 0xFF, greenB = (colorB >> 8) & 0xFF, blueB = colorB & 0xFF;

        int sumA = redA + greenA + blueA;
        int sumB = redB + greenB + blueB;

        double redShareA = sumA == 0 ? NEUTRAL : (double) redA / sumA;
        double greenShareA = sumA == 0 ? NEUTRAL : (double) greenA / sumA;
        double redShareB = sumB == 0 ? NEUTRAL : (double) redB / sumB;
        double greenShareB = sumB == 0 ? NEUTRAL : (double) greenB / sumB;

        double dRed = redShareA - redShareB;
        double dGreen = greenShareA - greenShareB;
        return SCALE * Math.sqrt(dRed * dRed + dGreen * dGreen);
    }
}
