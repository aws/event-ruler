package software.amazon.event.ruler;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static java.util.Arrays.asList;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NameStateTest {

    final SubRuleContext c1 = new SubRuleContext(1, "c1");
    final SubRuleContext c2 = new SubRuleContext(2, "c2");
    final SubRuleContext c3 = new SubRuleContext(3, "c3");
    final SubRuleContext c4 = new SubRuleContext(4, "c4");

    @Test
    public void testAddSubRule() {
        NameState nameState = new NameState();
        nameState.addSubRule(c1, Patterns.exactMatch("a"), true);
        nameState.addSubRule(c2, Patterns.exactMatch("b"), true);
        nameState.addSubRule(c3, Patterns.exactMatch("a"), true);

        assertEquals(new HashSet<>(asList(c1, c3)),
                nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("a")));
        assertEquals(new HashSet<>(Collections.singletonList(c2)), nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("b")));
        assertNull(nameState.getNonTerminalSubRuleIdsForPattern(Patterns.exactMatch("a")));
    }

    @Test
    public void testDeleteSubRule() {
        NameState nameState = new NameState();
        nameState.addSubRule(c1, Patterns.exactMatch("a"), true);
        nameState.addSubRule(c2, Patterns.exactMatch("b"), true);

        assertEquals(new HashSet<>(Collections.singletonList(c1)), nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("a")));
        assertEquals(new HashSet<>(Collections.singletonList(c2)), nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("b")));
        nameState.deleteSubRule(c1, Patterns.exactMatch("b"), true);
        assertEquals(new HashSet<>(Collections.singletonList(c1)), nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("a")));
        assertEquals(new HashSet<>(Collections.singletonList(c2)), nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("b")));
        nameState.deleteSubRule(c2, Patterns.exactMatch("b"), true);
        assertEquals(new HashSet<>(Collections.singletonList(c1)), nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("a")));
        assertNull(nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("b")));
        nameState.deleteSubRule(c2, Patterns.exactMatch("a"), true);
        assertEquals(new HashSet<>(Collections.singletonList(c1)), nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("a")));
        assertNull(nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("b")));
        nameState.deleteSubRule(c1, Patterns.exactMatch("a"), false);
        assertEquals(new HashSet<>(Collections.singletonList(c1)), nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("a")));
        assertNull(nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("b")));
        nameState.deleteSubRule(c1, Patterns.exactMatch("a"), true);
        assertNull(nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("a")));
        assertNull(nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("b")));
    }

    @Test
    public void testGetTerminalPatterns() {
        NameState nameState = new NameState();
        nameState.addSubRule(c1, Patterns.exactMatch("a"), true);
        nameState.addSubRule(c2, Patterns.exactMatch("b"), false);
        nameState.addSubRule(c3, Patterns.exactMatch("a"), false);
        nameState.addSubRule(c4, Patterns.exactMatch("c"), true);

        Set<Patterns> expectedPatterns = new HashSet<>(Arrays.asList(
                Patterns.exactMatch("a"), Patterns.exactMatch("c")));
        assertEquals(expectedPatterns, nameState.getTerminalPatterns());
    }

    @Test
    public void testGetNonTerminalPatterns() {
        NameState nameState = new NameState();
        nameState.addSubRule(c1, Patterns.exactMatch("a"), false);
        nameState.addSubRule(c2, Patterns.exactMatch("b"), true);
        nameState.addSubRule(c3, Patterns.exactMatch("a"), true);
        nameState.addSubRule(c4, Patterns.exactMatch("c"), false);

        Set<Patterns> expectedPatterns = new HashSet<>(Arrays.asList(
                Patterns.exactMatch("a"), Patterns.exactMatch("c")));
        assertEquals(expectedPatterns, nameState.getNonTerminalPatterns());
    }

    @Test
    public void testGetTerminalSubRuleIdsForPattern() {
        NameState nameState = new NameState();
        nameState.addSubRule(c1, Patterns.exactMatch("a"), false);
        nameState.addSubRule(c2, Patterns.exactMatch("a"), true);
        nameState.addSubRule(c3, Patterns.exactMatch("b"), false);
        nameState.addSubRule(c4, Patterns.exactMatch("a"), true);

        assertEquals(new HashSet<>(Arrays.asList(c2, c4)),
                nameState.getTerminalSubRuleIdsForPattern(Patterns.exactMatch("a")));
    }

    @Test
    public void testGetNonTerminalSubRuleIdsForPattern() {
        NameState nameState = new NameState();
        nameState.addSubRule(c1, Patterns.exactMatch("a"), true);
        nameState.addSubRule(c2, Patterns.exactMatch("a"), false);
        nameState.addSubRule(c3, Patterns.exactMatch("a"), false);
        nameState.addSubRule(c4, Patterns.exactMatch("b"), false);

        assertEquals(new HashSet<>(Arrays.asList(c2, c3)),
                nameState.getNonTerminalSubRuleIdsForPattern(Patterns.exactMatch("a")));
    }

    @Test
    public void testGetSubRuleIdsForPattern() {
        NameState nameState = new NameState();
        nameState.addSubRule(c1, Patterns.exactMatch("a"), true);
        nameState.addSubRule(c2, Patterns.exactMatch("a"), false);

        assertEquals(new HashSet<>(Collections.singletonList(c1)),
                nameState.getSubRuleIdsForPattern(Patterns.exactMatch("a"), true));
        assertEquals(new HashSet<>(Collections.singletonList(c2)),
                nameState.getSubRuleIdsForPattern(Patterns.exactMatch("a"), false));
        assertNull(nameState.getSubRuleIdsForPattern(Patterns.exactMatch("b"), true));
        assertNull(nameState.getSubRuleIdsForPattern(Patterns.exactMatch("b"), false));
    }

    @Test
    public void testHasSubRuleUntilItsLastPatternIsDeleted() {
        NameState nameState = new NameState();
        assertFalse(nameState.hasSubRule(c1));
        nameState.addSubRule(c1, Patterns.exactMatch("a"), false);
        nameState.addSubRule(c1, Patterns.exactMatch("b"), false);
        nameState.addSubRule(c2, Patterns.exactMatch("a"), true);

        nameState.deleteSubRule(c1, Patterns.exactMatch("a"), false);
        assertTrue(nameState.hasSubRule(c1));

        nameState.deleteSubRule(c1, Patterns.exactMatch("b"), false);
        assertFalse(nameState.hasSubRule(c1));
        assertTrue(nameState.hasSubRule(c2));
    }

    @Test
    public void testNextNameStateWithAdditionalNameStateReuse() {
        NameState nameState = new NameState();
        NameState nextNameState = new NameState();
        nameState.addNextNameState("key", nextNameState);
        assertEquals(nextNameState, nameState.getNextNameState("key"));
        nameState.removeNextNameState("key");
        assertNull(nameState.getNextNameState("key"));
    }
}
