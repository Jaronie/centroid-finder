package io.github.jaronie.centroidFinder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

public class TopNComponentSelectorTests {

    private static Group group(int size) {
        return new Group(size, new Coordinate(size, size));
    }

    @Test
    public void takesTheLargestQualifyingComponentsLargestFirst() {
        List<Group> groups = List.of(group(50), group(300), group(120));

        List<Group> top = new TopNComponentSelector(2, 10).select(groups);

        assertEquals(List.of(group(300), group(120)), top);
    }

    @Test
    public void dropsComponentsBelowTheMinimum() {
        List<Group> groups = List.of(group(300), group(9), group(4));

        assertEquals(1, new TopNComponentSelector(2, 10).count(groups));
    }

    @Test
    public void countingTwoHandsIsTheWholePointOfIt() {
        // One blob means the hands are clasped: MERGED. Two means SPLIT.
        TopNComponentSelector selector = new TopNComponentSelector(2, 100);

        assertEquals(2, selector.count(List.of(group(900), group(800))));
        assertEquals(1, selector.count(List.of(group(1700), group(20))));
        assertEquals(0, selector.count(List.of(group(20), group(5))));
    }

    @Test
    public void neverReturnsMoreThanTheLimit() {
        List<Group> many = List.of(group(900), group(800), group(700), group(600));

        assertEquals(2, new TopNComponentSelector(2, 1).select(many).size());
        assertTrue(new TopNComponentSelector(10, 1).select(many).size() == 4);
    }

    @Test
    public void handlesAnEmptyFrame() {
        assertEquals(List.of(), new TopNComponentSelector(2, 10).select(List.of()));
        assertEquals(0, new TopNComponentSelector(2, 10).count(List.of()));
    }

    @Test
    public void rejectsNonsense() {
        assertThrows(IllegalArgumentException.class, () -> new TopNComponentSelector(0, 10));
        assertThrows(IllegalArgumentException.class, () -> new TopNComponentSelector(2, 0));
        assertThrows(NullPointerException.class, () -> new TopNComponentSelector(2, 10).select(null));
    }
}
