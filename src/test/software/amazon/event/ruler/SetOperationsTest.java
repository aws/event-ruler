package software.amazon.event.ruler;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static software.amazon.event.ruler.SetOperations.intersection;

public class SetOperationsTest {

    @Test
    public void testIntersection() {
        Set<String> set1 = new HashSet<>(Arrays.asList("a", "b", "c"));
        Set<String> set2 = new HashSet<>(Arrays.asList("b", "c", "d"));

        Set<String> result = new HashSet<>();
        intersection(set1, set2, result);

        assertEquals(new HashSet<>(Arrays.asList("b", "c")), result);
    }

    @Test
    public void testIntersectionDifferentResultType() {
        String indexString = "abcd";
        Set<String> set1 = new HashSet<>(Arrays.asList("a", "b", "c"));
        Set<String> set2 = new HashSet<>(Arrays.asList("b", "c", "d"));

        Set<Integer> result = new HashSet<>();
        intersection(set1, set2, result, s -> indexString.indexOf(s));

        assertEquals(new HashSet<>(Arrays.asList(1, 2)), result);
    }

    @Test
    public void testIntersectionWhenSizeOfFirstSetChangesDuringCall() {
        Set<String> set1 = setWithSizes(Arrays.asList("a", "b"), 2, 9);
        Set<String> set2 = new HashSet<>(Arrays.asList("b", "c", "d"));

        Set<String> result = new HashSet<>();
        intersection(set1, set2, result);

        assertEquals(Collections.singleton("b"), result);
    }

    @Test
    public void testIntersectionWhenSizeOfSecondSetChangesDuringCall() {
        Set<String> set1 = new HashSet<>(Arrays.asList("a", "b", "c", "d"));
        Set<String> set2 = setWithSizes(Arrays.asList("b", "e"), 9, 2);

        Set<String> result = new HashSet<>();
        intersection(set1, set2, result);

        assertEquals(Collections.singleton("b"), result);
    }

    @Test
    public void testIntersectionWalksSmallerSetAndAsksLargerOne() {
        for (boolean isSmallerFirst : Arrays.asList(true, false)) {
            Set<String> smaller = new HashSet<>(Arrays.asList("a", "b"));
            Set<String> larger = new HashSet<String>(Arrays.asList("b", "c", "d")) {
                @Override
                public Iterator<String> iterator() {
                    throw new AssertionError("the larger set is walked");
                }
            };

            Set<String> result = new HashSet<>();
            intersection(isSmallerFirst ? smaller : larger, isSmallerFirst ? larger : smaller, result);

            assertEquals(Collections.singleton("b"), result);
        }
    }

    @Test
    public void testIntersectionReadsSizeOfEachSetOnce() {
        for (boolean isSmallerFirst : Arrays.asList(true, false)) {
            Set<String> smaller = setWithSizeToReadOnce(Arrays.asList("a", "b"));
            Set<String> larger = setWithSizeToReadOnce(Arrays.asList("b", "c", "d"));

            Set<String> result = new HashSet<>();
            intersection(isSmallerFirst ? smaller : larger, isSmallerFirst ? larger : smaller, result);

            assertEquals(Collections.singleton("b"), result);
        }
    }

    private static Set<String> setWithSizeToReadOnce(final List<String> elements) {
        return new HashSet<String>(elements) {
            private boolean isRead;

            @Override
            public int size() {
                if (isRead) {
                    throw new AssertionError("the size of a set is read twice");
                }
                isRead = true;
                return super.size();
            }
        };
    }

    private static Set<String> setWithSizes(final List<String> elements, final int firstSize, final int laterSize) {
        return new HashSet<String>(elements) {
            private boolean isRead;

            @Override
            public int size() {
                final int size = isRead ? laterSize : firstSize;
                isRead = true;
                return size;
            }
        };
    }
}
