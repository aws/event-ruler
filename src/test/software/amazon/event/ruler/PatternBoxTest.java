package software.amazon.event.ruler;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

import static java.util.Arrays.asList;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static software.amazon.event.ruler.SubRuleInvariants.patternsOf;

public class PatternBoxTest {

    private static final List<String> KEYS = asList("a", "b", "c");
    private static final List<String> VALUES = asList("1", "2", "3");
    private static final int MULTI_CUT_SEEDS = 2000;
    private static final int CUTS_PER_SEED = 4;
    private static final int LONG_LIST_SIZE = 32000;
    private static final int LONG_LIST_DELETED_SIZE = 7999;

    private static Map<String, List<Patterns>> rule(final String... fields) {
        final Map<String, List<Patterns>> rule = new HashMap<>();
        for (final String field : fields) {
            final String[] keyAndValues = field.split("=");
            final List<Patterns> patterns = new ArrayList<>();
            for (final String value : keyAndValues[1].split(",")) {
                patterns.add(Patterns.exactMatch(value));
            }
            rule.put(keyAndValues[0], patterns);
        }
        return rule;
    }

    private static PatternBox box(final String... fields) {
        return PatternBox.forAdd("r", rule(fields));
    }

    private static PatternBox.Lookup delete(final String... fields) {
        return PatternBox.Lookup.forDelete(rule(fields)).get();
    }

    private static Patterns[] patterns(final String... values) {
        final Patterns[] patterns = new Patterns[values.length];
        for (int i = 0; i < values.length; i++) {
            patterns[i] = Patterns.exactMatch(values[i]);
        }
        return patterns;
    }

    @Test
    public void WHEN_BoxIsMadeForAdd_THEN_KeysAreSortedAndPatternsAreDistinctClonesInOrder() {
        final Patterns x = Patterns.exactMatch("x");
        final Map<String, List<Patterns>> rule = new HashMap<>();
        rule.put("b", asList(Patterns.exactMatch("2"), Patterns.exactMatch("1"), Patterns.exactMatch("2")));
        rule.put("a", Collections.singletonList(x));

        final PatternBox box = PatternBox.forAdd("r", rule);

        assertEquals(2, box.keyCount());
        assertEquals("a", box.key(0));
        assertEquals("b", box.key(1));
        assertFalse(box.isTerminal(0));
        assertTrue(box.isTerminal(1));
        assertEquals(asList(patterns("x")), patternsOf(box, 0));
        assertNotSame(x, box.pattern(0, 0));
        assertEquals(asList(patterns("2", "1")), patternsOf(box, 1));
    }

    @Test
    public void WHEN_FirstFieldOfAddHasNoPattern_THEN_AddIsRejected() {
        assertAddIsRejected("a");
    }

    @Test
    public void WHEN_LastFieldOfAddHasNoPattern_THEN_AddIsRejected() {
        assertAddIsRejected("c");
    }

    private static void assertAddIsRejected(final String emptyKey) {
        final Map<String, List<Patterns>> rule = rule("a=x", "b=1", "c=p");
        rule.put(emptyKey, Collections.emptyList());
        try {
            PatternBox.forAdd("r", rule);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertEquals("Rule 'r' has an empty pattern list for field '" + emptyKey + "'", expected.getMessage());
        }
    }

    @Test
    public void WHEN_FieldOfDeleteHasNoPattern_THEN_DeleteNamesNothing() {
        final Map<String, List<Patterns>> rule = rule("a=x");
        rule.put("b", Collections.emptyList());
        assertFalse(PatternBox.Lookup.forDelete(rule).isPresent());
    }

    @Test
    public void WHEN_DeleteHasOtherFields_THEN_NoSplit() {
        assertFalse(delete("a=x").splitWhenNamingPartOf(box("a=x", "b=1")).isPresent());
        assertFalse(delete("a=x", "c=1").splitWhenNamingPartOf(box("a=x", "b=1")).isPresent());
        assertFalse(delete("a=x", "b=1", "c=p").splitWhenNamingPartOf(box("a=x", "b=1")).isPresent());
    }

    @Test
    public void WHEN_DeleteNamesNoPatternOfOneField_THEN_NoSplit() {
        assertFalse(delete("a=x", "b=3").splitWhenNamingPartOf(box("a=x,y", "b=1,2")).isPresent());
        assertFalse(delete("a=x", "b=3").namesCombinationOf(box("a=x,y", "b=1,2")));
    }

    @Test
    public void WHEN_DeleteNamesEveryCombination_THEN_ItNamesEveryCombinationAndThereIsNoSplit() {
        final PatternBox held = box("a=x,y", "b=1,2");
        for (final PatternBox.Lookup delete : asList(delete("a=x,y", "b=1,2"), delete("a=x,y,z", "b=1,2,3"))) {
            assertTrue(delete.namesEveryCombinationOf(held));
            assertFalse(delete.splitWhenNamingPartOf(held).isPresent());
        }
        assertFalse(delete("a=x", "b=1,2").namesEveryCombinationOf(held));
        assertFalse(delete("a=x,y", "b=1,2", "c=p").namesEveryCombinationOf(held));
    }

    @Test
    public void WHEN_DeleteNamesPartOfFirstField_THEN_PivotIsFirstFieldAndNoRest() {
        assertOnePartialField(delete("a=x", "b=1,2", "c=p,q"), 0, patterns("x"));
    }

    @Test
    public void WHEN_DeleteNamesPartOfMiddleField_THEN_PivotIsMiddleFieldAndNoRest() {
        assertOnePartialField(delete("a=x,y", "b=2", "c=p,q"), 1, patterns("2"));
    }

    @Test
    public void WHEN_DeleteNamesPartOfLastField_THEN_PivotIsLastFieldAndNoRest() {
        assertOnePartialField(delete("a=x,y", "b=1,2", "c=q"), 2, patterns("q"));
    }

    private static void assertOnePartialField(final PatternBox.Lookup delete, final int expectedPivot,
                                              final Patterns[] expectedLost) {
        final PatternBox held = box("a=x,y", "b=1,2", "c=p,q");
        final PatternBox.Split split = delete.splitWhenNamingPartOf(held).get();
        assertEquals(expectedPivot, split.pivot());
        assertEquals(asList(expectedLost), patternsOf(split.heldWithLostPatternsAtPivot(), split.pivot()));
        assertEquals(Collections.emptyList(), split.rest());
        assertDeleteIsExact(held, delete);
    }

    @Test
    public void WHEN_DeleteNamesPartOfTwoFields_THEN_OneRestBox() {
        final PatternBox held = box("a=x,y", "b=1,2", "c=p,q");
        final PatternBox.Lookup delete = delete("a=x", "b=1", "c=p,q");
        final PatternBox.Split split = delete.splitWhenNamingPartOf(held).get();
        assertEquals(1, split.rest().size());
        assertDeleteIsExact(held, delete);
    }

    @Test
    public void WHEN_DeleteNamesPartOfEveryField_THEN_RestBoxesAreOneFewerThanFields() {
        final PatternBox held = box("a=x,y", "b=1,2", "c=p,q");
        final PatternBox.Lookup delete = delete("a=x", "b=1", "c=p");
        final PatternBox.Split split = delete.splitWhenNamingPartOf(held).get();
        assertEquals(2, split.rest().size());
        assertDeleteIsExact(held, delete);
    }

    @Test
    public void WHEN_FieldKeepsLargerShare_THEN_ItIsPivot() {
        final PatternBox held = box("a=x,y", "b=1,2,3");
        assertEquals(1, delete("a=x", "b=1").splitWhenNamingPartOf(held).get().pivot());
        assertEquals(0, delete("a=x", "b=1,2").splitWhenNamingPartOf(held).get().pivot());
    }

    @Test
    public void WHEN_FieldsKeepSameShare_THEN_LowerIndexIsPivot() {
        assertEquals(0, delete("a=x", "b=1").splitWhenNamingPartOf(box("a=x,y", "b=1,2")).get().pivot());
        assertEquals(0, delete("a=x", "b=1,2").splitWhenNamingPartOf(box("a=x,y", "b=1,2,3,4")).get().pivot());
        assertEquals(1, delete("a=x,y", "b=1", "c=p").splitWhenNamingPartOf(box("a=x,y", "b=1,2", "c=p,q")).get().pivot());
    }

    @Test
    public void WHEN_BoxHasEachListOfOtherBox_THEN_ItContainsOtherBox() {
        assertTrue(box("a=x,y", "b=1,2").contains(box("a=y", "b=1,2")));
        assertTrue(box("a=x,y", "b=1,2").contains(box("a=x,y", "b=1,2")));
        assertFalse(box("a=x,y", "b=1,2").contains(box("a=y", "b=3")));
        assertFalse(box("a=y", "b=1,2").contains(box("a=x,y", "b=1,2")));
        assertFalse(box("a=x,y", "b=1").contains(box("a=x", "b=1,2")));
        assertFalse(box("a=x,y", "b=1,2").contains(box("a=x,z", "b=1,2")));
        assertFalse(box("a=x,y", "b=1,2").contains(box("a=x")));
        assertFalse(box("a=x,y", "b=1,2").contains(box("a=x", "c=1")));
    }

    @Test
    public void WHEN_EveryDeleteOfEveryHeldBoxOverThreeValuesIsSplit_THEN_PartsAreExact() {
        final List<List<String>> subLists = nonEmptySubLists(VALUES);
        final List<PatternBox> boxes = new ArrayList<>();
        for (final List<String> a : subLists) {
            for (final List<String> b : subLists) {
                for (final List<String> c : subLists) {
                    boxes.add(box("a=" + String.join(",", a), "b=" + String.join(",", b), "c=" + String.join(",", c)));
                }
            }
        }
        final List<Map<String, List<Patterns>>> deletes = new ArrayList<>();
        for (final PatternBox box : boxes) {
            deletes.add(ruleOf(box));
        }
        int splits = 0;
        for (final PatternBox held : boxes) {
            for (final Map<String, List<Patterns>> deleteRule : deletes) {
                final PatternBox.Lookup delete = PatternBox.Lookup.forDelete(deleteRule).get();
                final Set<List<Patterns>> deleted = combinations(PatternBox.forAdd("r", deleteRule));
                assertEquals(held + " - " + deleteRule, !Collections.disjoint(combinations(held), deleted),
                        delete.namesCombinationOf(held));
                assertDeleteIsExact(held, delete);
                if (delete.splitWhenNamingPartOf(held).isPresent()) {
                    splits++;
                }
            }
        }
        assertTrue(splits > 0);
    }

    @Test
    public void WHEN_DeleteNamesFewOrManyPatternsOfLongList_THEN_PartsAreExact() {
        final PatternBox held = box("a=v0,v1,v2,v3,v4,v5,v6,v7,v8,v9,v10,v11", "b=1,2");
        for (final String deletedValues : asList("v0", "v11", "v5,w", "v3,v7", "v11,v0", "v1,v6,v10",
                "v0,v1,v2,v3,v4,v5,v6,v7,v8,v9,v10,v11")) {
            for (final String deletedB : asList("1", "1,2")) {
                final PatternBox.Lookup delete = delete("a=" + deletedValues, "b=" + deletedB);
                assertDeleteIsExact(held, delete);
            }
        }
    }

    @Test
    public void WHEN_DeleteNamesTwoOrThreePatternsOfLongList_THEN_KeptAndLostPatternsAreInHeldOrder() {
        final PatternBox held = box("a=v0,v1,v2,v3,v4,v5,v6,v7,v8,v9", "b=1");
        assertPartsAtFirstField(held, delete("a=v8,v2", "b=1"),
                patterns("v0", "v1", "v3", "v4", "v5", "v6", "v7", "v9"), patterns("v2", "v8"));
        assertPartsAtFirstField(held, delete("a=v8,v5,v2", "b=1"),
                patterns("v0", "v1", "v3", "v4", "v6", "v7", "v9"), patterns("v2", "v5", "v8"));
    }

    private static void assertPartsAtFirstField(final PatternBox held, final PatternBox.Lookup delete,
                                                final Patterns[] expectedKept, final Patterns[] expectedLost) {
        final PatternBox.Split split = delete.splitWhenNamingPartOf(held).get();
        assertEquals(asList(expectedKept), patternsOf(split.kept(), 0));
        assertEquals(asList(expectedLost), patternsOf(split.heldWithLostPatternsAtPivot(), 0));
    }

    @Test
    public void WHEN_DeleteNamesNearlyQuarterOfLongList_THEN_SplitComparesEachPatternFewTimes() {
        final List<Patterns> heldPatterns = new ArrayList<>();
        final List<Patterns> deletedPatterns = new ArrayList<>();
        for (int i = 0; i < LONG_LIST_SIZE; i++) {
            heldPatterns.add(new EqualsCountingPatterns("v" + i));
            if (i % 4 == 0 && deletedPatterns.size() < LONG_LIST_DELETED_SIZE) {
                deletedPatterns.add(new EqualsCountingPatterns("v" + i));
            }
        }
        final Map<String, List<Patterns>> heldRule = new HashMap<>();
        heldRule.put("a", heldPatterns);
        heldRule.put("b", Collections.singletonList(Patterns.exactMatch("1")));
        final Map<String, List<Patterns>> deleteRule = new HashMap<>();
        deleteRule.put("a", deletedPatterns);
        deleteRule.put("b", Collections.singletonList(Patterns.exactMatch("1")));
        final PatternBox held = PatternBox.forAdd("r", heldRule);
        final PatternBox.Lookup delete = PatternBox.Lookup.forDelete(deleteRule).get();
        EqualsCountingPatterns.equalsCalls = 0;

        final PatternBox.Split split = delete.splitWhenNamingPartOf(held).get();

        assertEquals(LONG_LIST_SIZE - LONG_LIST_DELETED_SIZE, split.kept().patternCount(0));
        assertTrue(String.valueOf(EqualsCountingPatterns.equalsCalls),
                EqualsCountingPatterns.equalsCalls <= 4L * (LONG_LIST_SIZE + LONG_LIST_DELETED_SIZE));
    }

    private static final class EqualsCountingPatterns extends ValuePatterns {
        private static long equalsCalls;

        private EqualsCountingPatterns(final String value) {
            super(MatchType.EXACT, value);
        }

        @Override
        public boolean equals(final Object o) {
            equalsCalls++;
            return super.equals(o);
        }

        @Override
        public int hashCode() {
            return super.hashCode();
        }
    }

    @Test
    public void WHEN_BoxesAreCutSeveralTimes_THEN_TheyHoldTheCombinationsThatNoCutNamed() {
        final Random random = new Random(0);
        for (int seed = 0; seed < MULTI_CUT_SEEDS; seed++) {
            List<PatternBox> boxes = new ArrayList<>(asList(randomBox(random), randomBox(random)));
            final Set<List<Patterns>> expected = new HashSet<>();
            for (final PatternBox box : boxes) {
                expected.addAll(combinations(box));
            }
            for (int cut = 0; cut < CUTS_PER_SEED; cut++) {
                final PatternBox deleteBox = randomBox(random);
                expected.removeAll(combinations(deleteBox));
                final PatternBox.Lookup delete = PatternBox.Lookup.forDelete(ruleOf(deleteBox)).get();
                final List<PatternBox> cutBoxes = new ArrayList<>();
                for (final PatternBox box : boxes) {
                    final Optional<PatternBox.Split> split = delete.splitWhenNamingPartOf(box);
                    if (split.isPresent()) {
                        cutBoxes.add(split.get().kept());
                        cutBoxes.addAll(split.get().rest());
                    } else if (!delete.namesEveryCombinationOf(box)) {
                        cutBoxes.add(box);
                    }
                }
                boxes = cutBoxes;
                final Set<List<Patterns>> actual = new HashSet<>();
                for (final PatternBox box : boxes) {
                    actual.addAll(combinations(box));
                }
                assertEquals("seed " + seed + " cut " + cut, expected, actual);
            }
        }
    }

    private static PatternBox randomBox(final Random random) {
        final String[] fields = new String[KEYS.size()];
        for (int i = 0; i < KEYS.size(); i++) {
            final List<String> values = new ArrayList<>(VALUES);
            Collections.shuffle(values, random);
            fields[i] = KEYS.get(i) + "=" + String.join(",", values.subList(0, 1 + random.nextInt(values.size())));
        }
        return box(fields);
    }

    private static void assertDeleteIsExact(final PatternBox held, final PatternBox.Lookup delete) {
        final Set<List<Patterns>> expectedKept = new HashSet<>();
        for (final List<Patterns> combination : combinations(held)) {
            if (!isNamedBy(delete, combination)) {
                expectedKept.add(combination);
            }
        }
        final Optional<PatternBox.Split> split = delete.splitWhenNamingPartOf(held);
        assertEquals(held.toString(), expectedKept.isEmpty(), delete.namesEveryCombinationOf(held));
        if (!split.isPresent()) {
            assertTrue(held.toString(), expectedKept.isEmpty() || !delete.namesCombinationOf(held));
            return;
        }
        assertFalse(expectedKept.isEmpty());
        final List<Set<List<Patterns>>> parts = new ArrayList<>();
        parts.add(combinations(split.get().kept()));
        for (final PatternBox rest : split.get().rest()) {
            parts.add(combinations(rest));
        }
        assertTrue(split.get().rest().size() < held.keyCount());
        final Set<List<Patterns>> kept = new HashSet<>();
        int partSizes = 0;
        for (final Set<List<Patterns>> part : parts) {
            assertFalse(part.isEmpty());
            kept.addAll(part);
            partSizes += part.size();
        }
        assertEquals("parts overlap", kept.size(), partSizes);
        assertEquals(held.toString(), expectedKept, kept);
        assertEquals(patternsOf(split.get().heldWithLostPatternsAtPivot(), split.get().pivot()),
                lostAtPivot(held, split.get()));
    }

    private static List<Patterns> lostAtPivot(final PatternBox held, final PatternBox.Split split) {
        final List<Patterns> lost = new ArrayList<>(patternsOf(held, split.pivot()));
        lost.removeAll(patternsOf(split.kept(), split.pivot()));
        return lost;
    }

    private static boolean isNamedBy(final PatternBox.Lookup delete, final List<Patterns> combination) {
        for (int i = 0; i < combination.size(); i++) {
            if (!delete.patterns(i).contains(combination.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static Set<List<Patterns>> combinations(final PatternBox box) {
        final List<List<Patterns>> patternsPerField = new ArrayList<>();
        for (int keyIndex = 0; keyIndex < box.keyCount(); keyIndex++) {
            patternsPerField.add(patternsOf(box, keyIndex));
        }
        return new HashSet<>(CartesianProduct.of(patternsPerField));
    }

    private static Map<String, List<Patterns>> ruleOf(final PatternBox box) {
        final Map<String, List<Patterns>> rule = new HashMap<>();
        for (int keyIndex = 0; keyIndex < box.keyCount(); keyIndex++) {
            rule.put(box.key(keyIndex), patternsOf(box, keyIndex));
        }
        return rule;
    }

    private static List<List<String>> nonEmptySubLists(final List<String> values) {
        final List<List<String>> subLists = new ArrayList<>();
        for (int mask = 1; mask < 1 << values.size(); mask++) {
            final List<String> subList = new ArrayList<>();
            for (int i = 0; i < values.size(); i++) {
                if ((mask & 1 << i) != 0) {
                    subList.add(values.get(i));
                }
            }
            subLists.add(subList);
        }
        return subLists;
    }
}
