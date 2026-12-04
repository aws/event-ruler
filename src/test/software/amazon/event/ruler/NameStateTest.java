package software.amazon.event.ruler;

import org.junit.Test;

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import static java.util.Arrays.asList;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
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
    public void testAddSubRulesToCopyOfSetLeavesSetAsItWas() {
        for (boolean isTerminal : asList(true, false)) {
            NameState nameState = new NameState();
            nameState.addSubRule(c1, Patterns.exactMatch("a"), isTerminal);
            Set<SubRuleContext> set = nameState.getSubRuleIdsForPattern(Patterns.exactMatch("a"), isTerminal);

            nameState.addSubRulesToCopyOfSet(asList(c2, c3), Patterns.exactMatch("a"), isTerminal);
            nameState.addSubRulesToCopyOfSet(Collections.singleton(c4), Patterns.exactMatch("b"), isTerminal);

            assertEquals(Collections.singleton(c1), set);
            assertEquals(new HashSet<>(asList(c1, c2, c3)),
                    nameState.getSubRuleIdsForPattern(Patterns.exactMatch("a"), isTerminal));
            assertEquals(Collections.singleton(c4),
                    nameState.getSubRuleIdsForPattern(Patterns.exactMatch("b"), isTerminal));

            Set<SubRuleContext> setWithAll = nameState.getSubRuleIdsForPattern(Patterns.exactMatch("a"), isTerminal);
            nameState.addSubRulesToCopyOfSet(asList(c3, c2), Patterns.exactMatch("a"), isTerminal);
            assertSame(setWithAll, nameState.getSubRuleIdsForPattern(Patterns.exactMatch("a"), isTerminal));
        }
    }

    @Test
    public void testDeleteSubRulesFromCopyOfSetLeavesSetAsItWas() {
        for (boolean isTerminal : asList(true, false)) {
            NameState nameState = new NameState();
            nameState.addSubRule(c1, Patterns.exactMatch("a"), isTerminal);
            nameState.addSubRule(c2, Patterns.exactMatch("a"), isTerminal);
            nameState.addSubRule(c3, Patterns.exactMatch("a"), isTerminal);
            Set<SubRuleContext> set = nameState.getSubRuleIdsForPattern(Patterns.exactMatch("a"), isTerminal);

            assertFalse(nameState.deleteSubRulesFromCopyOfSet(Collections.singleton(c4), Patterns.exactMatch("a"),
                    isTerminal));
            assertFalse(nameState.deleteSubRulesFromCopyOfSet(asList(c1, c2), Patterns.exactMatch("b"), isTerminal));
            assertSame(set, nameState.getSubRuleIdsForPattern(Patterns.exactMatch("a"), isTerminal));
            assertTrue(nameState.deleteSubRulesFromCopyOfSet(asList(c1, c4, c2), Patterns.exactMatch("a"),
                    isTerminal));

            assertEquals(new HashSet<>(asList(c1, c2, c3)), set);
            Set<SubRuleContext> setOfLastSubRule =
                    nameState.getSubRuleIdsForPattern(Patterns.exactMatch("a"), isTerminal);
            assertEquals(Collections.singleton(c3), setOfLastSubRule);

            assertTrue(nameState.deleteSubRulesFromCopyOfSet(Collections.singleton(c3), Patterns.exactMatch("a"),
                    isTerminal));

            assertEquals(Collections.singleton(c3), setOfLastSubRule);
            assertNull(nameState.getSubRuleIdsForPattern(Patterns.exactMatch("a"), isTerminal));
            assertTrue(nameState.isEmpty());
        }
    }

    @Test
    public void testAddSubRulesToCopyOfSetPutsNoSetInPlaceBetweenSubRules() {
        for (boolean isTerminal : asList(true, false)) {
            NameState nameState = new NameState();
            nameState.addSubRule(c1, Patterns.exactMatch("a"), isTerminal);
            List<Integer> sizesRead = new ArrayList<>();

            nameState.addSubRulesToCopyOfSet(readingSizeOfSetBeforeEach(asList(c2, c3), nameState, isTerminal,
                    sizesRead), Patterns.exactMatch("a"), isTerminal);

            // A set of two sub-rules is one that the call put in place after c2 and before c3.
            assertFalse(sizesRead.isEmpty());
            assertFalse(sizesRead.contains(2));
            assertEquals(new HashSet<>(asList(c1, c2, c3)),
                    nameState.getSubRuleIdsForPattern(Patterns.exactMatch("a"), isTerminal));
        }
    }

    @Test
    public void testDeleteSubRulesFromCopyOfSetPutsNoSetInPlaceBetweenSubRules() {
        for (boolean isTerminal : asList(true, false)) {
            NameState nameState = new NameState();
            nameState.addSubRule(c1, Patterns.exactMatch("a"), isTerminal);
            nameState.addSubRule(c2, Patterns.exactMatch("a"), isTerminal);
            nameState.addSubRule(c3, Patterns.exactMatch("a"), isTerminal);
            List<Integer> sizesRead = new ArrayList<>();

            assertTrue(nameState.deleteSubRulesFromCopyOfSet(readingSizeOfSetBeforeEach(asList(c2, c3), nameState,
                    isTerminal, sizesRead), Patterns.exactMatch("a"), isTerminal));

            // A set of two sub-rules is one that the call put in place after c2 and before c3.
            assertFalse(sizesRead.isEmpty());
            assertFalse(sizesRead.contains(2));
            assertEquals(Collections.singleton(c1),
                    nameState.getSubRuleIdsForPattern(Patterns.exactMatch("a"), isTerminal));
        }
    }

    private static Collection<SubRuleContext> readingSizeOfSetBeforeEach(final List<SubRuleContext> subRules,
                                                                         final NameState nameState,
                                                                         final boolean isTerminal,
                                                                         final List<Integer> sizesRead) {
        return new AbstractCollection<SubRuleContext>() {
            @Override
            public Iterator<SubRuleContext> iterator() {
                final Iterator<SubRuleContext> iterator = subRules.iterator();
                return new Iterator<SubRuleContext>() {
                    @Override
                    public boolean hasNext() {
                        return iterator.hasNext();
                    }

                    @Override
                    public SubRuleContext next() {
                        sizesRead.add(nameState.getSubRuleIdsForPattern(Patterns.exactMatch("a"), isTerminal).size());
                        return iterator.next();
                    }
                };
            }

            @Override
            public int size() {
                return subRules.size();
            }
        };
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
