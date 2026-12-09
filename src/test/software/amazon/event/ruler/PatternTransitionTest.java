package software.amazon.event.ruler;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;

public class PatternTransitionTest {

    private final NameState previousNameState = new NameState();
    private final NameState nextNameState = new NameState();
    private final Patterns pattern = Patterns.exactMatch("abc");

    @Test
    public void testGetters() {
        final PatternTransition transition = new PatternTransition(previousNameState, pattern, nextNameState);
        assertSame(previousNameState, transition.getPreviousNameState());
        assertSame(pattern, transition.getPattern());
        assertSame(nextNameState, transition.getNextNameState());
    }

    @Test(expected = NullPointerException.class)
    public void testNextNameStateMustNotBeNull() {
        new PatternTransition(previousNameState, pattern, null);
    }

    @Test
    public void testEquals() {
        final PatternTransition transition = new PatternTransition(previousNameState, pattern, nextNameState);
        assertEquals(transition, new PatternTransition(previousNameState, Patterns.exactMatch("abc"), nextNameState));
        assertNotEquals(transition, new PatternTransition(new NameState(), pattern, nextNameState));
        assertNotEquals(transition, new PatternTransition(previousNameState, Patterns.exactMatch("def"), nextNameState));
        assertNotEquals(transition, new PatternTransition(previousNameState, pattern, new NameState()));
        assertNotEquals(transition, new NameStateWithPattern(nextNameState, pattern));
        assertNotEquals(transition, null);
    }

    @Test
    public void testHashCode() {
        assertEquals(new PatternTransition(previousNameState, pattern, nextNameState).hashCode(),
                new PatternTransition(previousNameState, Patterns.exactMatch("abc"), nextNameState).hashCode());
    }
}
