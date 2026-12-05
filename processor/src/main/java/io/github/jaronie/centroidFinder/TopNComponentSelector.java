package io.github.jaronie.centroidFinder;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Selects the largest N components that meet a minimum pixel count.
 *
 * <p>{@link LargestComponentSelector} answers "which blob is the subject",
 * which is the right question when there is one subject. Here there are two
 * hands that are sometimes one blob and sometimes two, and the pipeline needs
 * to know which -- that is the difference between SPLIT and MERGED in the CSV.
 * Counting qualifying components answers it; the minimum size is what stops a
 * speck of mis-thresholded background from being counted as a hand.
 */
public final class TopNComponentSelector {

    private final int limit;
    private final int minimumSize;

    /**
     * @param limit       how many components to return at most; must be positive
     * @param minimumSize smallest component that counts; must be positive
     */
    public TopNComponentSelector(int limit, int minimumSize) {
        if (limit < 1) {
            throw new IllegalArgumentException("Limit must be positive: " + limit);
        }
        if (minimumSize < 1) {
            throw new IllegalArgumentException("Minimum component size must be positive: " + minimumSize);
        }
        this.limit = limit;
        this.minimumSize = minimumSize;
    }

    public int limit() {
        return limit;
    }

    public int minimumSize() {
        return minimumSize;
    }

    /**
     * The qualifying components, largest first, at most {@code limit} of them.
     *
     * <p>Ties keep the order the group finder produced, which is already
     * Group's natural ordering, so the result is deterministic frame to frame.
     */
    public List<Group> select(List<Group> groups) {
        Objects.requireNonNull(groups, "Groups cannot be null.");
        return groups.stream()
                .filter(group -> group.size() >= minimumSize)
                .sorted(Comparator.comparingInt(Group::size).reversed())
                .limit(limit)
                .toList();
    }

    /** How many components meet the minimum, up to the limit. */
    public int count(List<Group> groups) {
        return select(groups).size();
    }
}
