package software.amazon.event.ruler;

import org.junit.Test;
import org.junit.function.ThrowingRunnable;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

import static java.util.Arrays.asList;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static software.amazon.event.ruler.PermutationsGenerator.generateAllPermutations;

public class MachineDeleteCombinationsTest {

    private static final int MAX_OBJECT_COUNT = 10000;
    private static final int FRESH_MACHINES_FOR_HASH_ORDER = 100;
    private static final String TWO_FIELD_RULE = "{\"a\": [\"x\", \"y\"], \"b\": [\"1\", \"2\"]}";
    private static final String THREE_FIELD_RULE = "{\"a\": [\"x\", \"y\"], \"b\": [\"1\", \"2\"], \"c\": [\"p\", \"q\"]}";
    private static final List<List<String>> THREE_FIELD_VALUES =
            asList(asList("x", "y"), asList("1", "2"), asList("p", "q"));
    private static final List<String> THREE_FIELD_KEYS = asList("a", "b", "c");
    private static final int CHURN_VALUES_PER_FIELD = 10;
    private static final int CHURN_CYCLES = 40;
    private static final int MAX_SUB_RULE_IDS_AHEAD = 20;
    private static final int MAXIMUM_RULE_SIZE = 256;
    // Numeric ranges between two neighbouring doubles, open at both ends. The encoded bounds of the first differ in
    // their last byte, those of the second in their last two, and those of the third in their last eight.
    private static final List<String> RANGES_WITHOUT_NUMBER = asList(
            "{\"numeric\": [\">\", 1, \"<\", 1.0000000000000002]}",
            "{\"numeric\": [\">\", 1.0000000000000282, \"<\", 1.0000000000000284]}",
            "{\"numeric\": [\">\", 0.9999999999999999, \"<\", 1]}");

    private static List<Machine> machinesWithBothReuseModes() {
        return asList(new Machine(), Machine.builder().withAdditionalNameStateReuse(true).build());
    }

    private static Set<String> matches(final Machine machine, final String event) throws Exception {
        return new HashSet<>(machine.rulesForJSONEvent(event));
    }

    private static Set<String> only(final String ruleName) {
        return Collections.singleton(ruleName);
    }

    private static String twoFieldEvent(final String a, final String b) {
        return "{\"a\": \"" + a + "\", \"b\": \"" + b + "\"}";
    }

    @Test
    public void WHEN_DeleteNamesOneCombinationOfTwoFields_THEN_OnlyThatCombinationStopsMatching() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", TWO_FIELD_RULE);
            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"2\"]}");
            assertEntriesArePathsOfSubRules(machine);

            assertEquals(only("r"), matches(machine, twoFieldEvent("y", "2")));
            assertEquals(only("r"), matches(machine, twoFieldEvent("x", "1")));
            assertEquals(only("r"), matches(machine, twoFieldEvent("y", "1")));
            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", "2")));

            machine.deleteRule("r", TWO_FIELD_RULE);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_OneOfTwoAddsOfSameNameIsDeleted_THEN_CombinationsOfOnlyTheOtherAddStillMatch() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", "{\"a\": [\"x\", \"y\"], \"b\": [\"1\"]}");
            machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"1\", \"2\"]}");
            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\", \"2\"]}");
            assertEntriesArePathsOfSubRules(machine);

            assertEquals(only("r"), matches(machine, twoFieldEvent("y", "1")));
            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", "1")));
            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", "2")));

            machine.deleteRule("r", "{\"a\": [\"y\"], \"b\": [\"1\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteNamesPartOfFirstField_THEN_OnlyNamedCombinationsStopMatching() throws Exception {
        assertThreeFieldDelete("{\"a\": [\"x\"], \"b\": [\"1\", \"2\"], \"c\": [\"p\", \"q\"]}",
                asList("x"), asList("1", "2"), asList("p", "q"));
    }

    @Test
    public void WHEN_DeleteNamesPartOfMiddleField_THEN_OnlyNamedCombinationsStopMatching() throws Exception {
        assertThreeFieldDelete("{\"a\": [\"x\", \"y\"], \"b\": [\"1\"], \"c\": [\"p\", \"q\"]}",
                asList("x", "y"), asList("1"), asList("p", "q"));
    }

    @Test
    public void WHEN_DeleteNamesPartOfLastField_THEN_OnlyNamedCombinationsStopMatching() throws Exception {
        assertThreeFieldDelete("{\"a\": [\"x\", \"y\"], \"b\": [\"1\", \"2\"], \"c\": [\"p\"]}",
                asList("x", "y"), asList("1", "2"), asList("p"));
    }

    @Test
    public void WHEN_DeleteNamesPartOfTwoFields_THEN_OnlyNamedCombinationsStopMatching() throws Exception {
        assertThreeFieldDelete("{\"a\": [\"x\"], \"b\": [\"1\"], \"c\": [\"p\", \"q\"]}",
                asList("x"), asList("1"), asList("p", "q"));
        assertThreeFieldDelete("{\"a\": [\"x\", \"y\"], \"b\": [\"1\"], \"c\": [\"p\"]}",
                asList("x", "y"), asList("1"), asList("p"));
    }

    @Test
    public void WHEN_DeleteNamesPartOfEveryField_THEN_OnlyNamedCombinationStopsMatching() throws Exception {
        assertThreeFieldDelete("{\"a\": [\"x\"], \"b\": [\"1\"], \"c\": [\"p\"]}",
                asList("x"), asList("1"), asList("p"));
    }

    private static void assertThreeFieldDelete(final String delete, final List<String> deletedA,
                                               final List<String> deletedB, final List<String> deletedC)
            throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", THREE_FIELD_RULE);
            machine.deleteRule("r", delete);
            assertEntriesArePathsOfSubRules(machine);
            assertThreeFieldRuleHolds(machine, combination -> !(deletedA.contains(combination.get(0))
                    && deletedB.contains(combination.get(1)) && deletedC.contains(combination.get(2))));
            machine.deleteRule("r", THREE_FIELD_RULE);
            assertTrue(delete, machine.isEmpty());
        }
    }

    private static void assertThreeFieldRuleHolds(final Machine machine, final Predicate<List<String>> isHeld)
            throws Exception {
        for (final List<String> combination : CartesianProduct.of(THREE_FIELD_VALUES)) {
            assertEquals(combination.toString(), isHeld.test(combination) ? only("r") : Collections.emptySet(),
                    matches(machine, event(THREE_FIELD_KEYS, combination)));
        }
    }

    private static void assertEntriesArePathsOfSubRules(final Machine machine) {
        SubRuleInvariants.assertEntriesArePathsOfSubRules(machine, asList("r", "q", "p", "r1", "r2"),
                asList("a", "b", "c", "f", "g"), "");
    }

    private static String event(final List<String> keys, final List<String> values) {
        final StringBuilder event = new StringBuilder("{");
        for (int i = 0; i < keys.size(); i++) {
            event.append(i == 0 ? "" : ", ").append('"').append(keys.get(i)).append("\": \"")
                    .append(values.get(i)).append('"');
        }
        return event.append('}').toString();
    }

    @Test
    public void WHEN_DeleteIsRepeated_THEN_SecondDeleteChangesNothing() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", THREE_FIELD_RULE);
            final String delete = "{\"a\": [\"x\"], \"b\": [\"1\"], \"c\": [\"p\"]}";
            machine.deleteRule("r", delete);
            final int objectCount = machine.approximateObjectCount(MAX_OBJECT_COUNT);

            machine.deleteRule("r", delete);

            assertEquals(objectCount, machine.approximateObjectCount(MAX_OBJECT_COUNT));
            assertThreeFieldRuleHolds(machine, combination -> !combination.equals(asList("x", "1", "p")));
            machine.deleteRule("r", THREE_FIELD_RULE);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteNamesNoCombinationOfName_THEN_MachineIsUnchanged() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", TWO_FIELD_RULE);
            machine.addRule("q", "{\"a\": [\"z\"], \"b\": [\"1\"]}");
            final int objectCount = machine.approximateObjectCount(MAX_OBJECT_COUNT);

            machine.deleteRule("r", "{\"a\": [\"z\"], \"b\": [\"1\"]}");
            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"3\"]}");
            machine.deleteRule("p", TWO_FIELD_RULE);

            assertEquals(objectCount, machine.approximateObjectCount(MAX_OBJECT_COUNT));
            assertEquals(only("q"), matches(machine, twoFieldEvent("z", "1")));
            assertEquals(only("r"), matches(machine, twoFieldEvent("x", "2")));
            machine.deleteRule("r", TWO_FIELD_RULE);
            machine.deleteRule("q", "{\"a\": [\"z\"], \"b\": [\"1\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteHasOtherFields_THEN_SubRuleWithOtherFieldsStays() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", "{\"a\": [\"x\"]}");
            machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");

            machine.deleteRule("r", "{\"a\": [\"x\"]}");

            assertEquals(Collections.emptySet(), matches(machine, "{\"a\": \"x\"}"));
            assertEquals(only("r"), matches(machine, twoFieldEvent("x", "1")));

            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteHasOrBranches_THEN_EachBranchRemovesItsCombinations() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", TWO_FIELD_RULE);
            machine.addRule("r", "{\"c\": [\"p\"]}");

            machine.deleteRule("r", "{\"$or\": [{\"a\": [\"x\"], \"b\": [\"1\"]}, {\"a\": [\"y\"], \"b\": [\"2\"]}, "
                    + "{\"c\": [\"p\"]}]}");
            assertEntriesArePathsOfSubRules(machine);

            assertEquals(only("r"), matches(machine, twoFieldEvent("x", "2")));
            assertEquals(only("r"), matches(machine, twoFieldEvent("y", "1")));
            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", "1")));
            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("y", "2")));
            assertEquals(Collections.emptySet(), matches(machine, "{\"c\": \"p\"}"));

            machine.deleteRule("r", TWO_FIELD_RULE);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_OrDeleteIsReadFromReaderOrInputStream_THEN_EachBranchRemovesItsCombinations() throws Exception {
        final String orDelete = "{\"$or\": [{\"a\": [\"x\"], \"b\": [\"1\"]}, {\"a\": [\"y\"], \"b\": [\"2\"]}]}";
        for (final boolean fromReader : new boolean[] {true, false}) {
            for (final Machine machine : machinesWithBothReuseModes()) {
                machine.addRule("r", TWO_FIELD_RULE);

                if (fromReader) {
                    machine.deleteRule("r", new StringReader(orDelete));
                } else {
                    machine.deleteRule("r", new ByteArrayInputStream(orDelete.getBytes(StandardCharsets.UTF_8)));
                }

                assertEquals(only("r"), matches(machine, twoFieldEvent("x", "2")));
                assertEquals(only("r"), matches(machine, twoFieldEvent("y", "1")));
                assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", "1")));
                assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("y", "2")));
                machine.deleteRule("r", TWO_FIELD_RULE);
                assertTrue(machine.isEmpty());
            }
        }
    }

    @Test
    public void WHEN_DeleteNamesExistsFalseOfField_THEN_ValueOfSameFieldStillMatches() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            final String rule = "{\"a\": [\"x\", \"y\"], \"b\": [\"1\", {\"exists\": false}]}";
            machine.addRule("r", rule);

            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [{\"exists\": false}]}");
            assertEntriesArePathsOfSubRules(machine);

            assertEquals(Collections.emptySet(), matches(machine, "{\"a\": \"x\"}"));
            assertEquals(only("r"), matches(machine, "{\"a\": \"y\"}"));
            assertEquals(only("r"), matches(machine, twoFieldEvent("x", "1")));
            assertEquals(only("r"), matches(machine, twoFieldEvent("y", "1")));

            machine.deleteRule("r", rule);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteNamesOneCombinationOfWildcardThatTwoNamesShare_THEN_OtherNameAndCombinationsStay()
            throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            final String rule = "{\"a\": [{\"wildcard\": \"*bar*\"}], \"b\": [\"1\", \"2\"]}";
            machine.addRule("r1", rule);
            machine.addRule("r2", rule);

            machine.deleteRule("r1", "{\"a\": [{\"wildcard\": \"*bar*\"}], \"b\": [\"2\"]}");
            assertEntriesArePathsOfSubRules(machine);

            assertEquals(new HashSet<>(asList("r1", "r2")), matches(machine, twoFieldEvent("foobar", "1")));
            assertEquals(only("r2"), matches(machine, twoFieldEvent("foobar", "2")));

            machine.deleteRule("r1", rule);
            machine.deleteRule("r2", rule);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteNamesNumberThatCompilesToTwoPatterns_THEN_OnlyThatNumberStopsMatching() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            final String rule = "{\"a\": [7, 8], \"b\": [\"1\", \"2\"]}";
            machine.addRule("r", rule);

            machine.deleteRule("r", "{\"a\": [7], \"b\": [\"1\"]}");
            assertEntriesArePathsOfSubRules(machine);

            assertEquals(Collections.emptySet(), matches(machine, "{\"a\": 7, \"b\": \"1\"}"));
            assertEquals(only("r"), matches(machine, "{\"a\": 7, \"b\": \"2\"}"));
            assertEquals(only("r"), matches(machine, "{\"a\": 8, \"b\": \"1\"}"));

            machine.deleteRule("r", rule);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_NameAddedAgainWithMoreValues_THEN_NewValuesMatchAndOneDeleteEmptiesMachine() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");
            machine.addRule("r", "{\"a\": [\"x\", \"y\"], \"b\": [\"1\"]}");

            assertEquals(only("r"), matches(machine, twoFieldEvent("y", "1")));

            machine.deleteRule("r", "{\"a\": [\"x\", \"y\"], \"b\": [\"1\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_ManySubRulesOfNameShareFirstValue_THEN_DeleteRemovesOnlyTheNamedCombinations() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            for (int i = 0; i < 4; i++) {
                machine.addRule("r", "{\"a\": [\"s\"], \"b\": [\"" + i + "\"], \"c\": [\"p\", \"q\"]}");
            }

            machine.deleteRule("r", "{\"a\": [\"s\"], \"b\": [\"1\", \"2\"], \"c\": [\"q\"]}");
            assertEntriesArePathsOfSubRules(machine);

            for (int i = 0; i < 4; i++) {
                final boolean deleted = i == 1 || i == 2;
                assertEquals(only("r"), matches(machine, "{\"a\": \"s\", \"b\": \"" + i + "\", \"c\": \"p\"}"));
                assertEquals(deleted ? Collections.emptySet() : only("r"),
                        matches(machine, "{\"a\": \"s\", \"b\": \"" + i + "\", \"c\": \"q\"}"));
            }
            for (int i = 0; i < 4; i++) {
                machine.deleteRule("r", "{\"a\": [\"s\"], \"b\": [\"" + i + "\"], \"c\": [\"p\", \"q\"]}");
            }
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteCannotFindEntryOfExactValueBesideWildcard_THEN_MatchStillReturnsEveryLiveRule()
            throws Exception {
        for (int i = 0; i < FRESH_MACHINES_FOR_HASH_ORDER; i++) {
            for (final Machine machine : machinesWithBothReuseModes()) {
                machine.addRule("r1", "{\"f\": [\"abc\"]}");
                machine.addRule("r2", "{\"f\": [{\"wildcard\": \"a*\"}]}");
                machine.addRule("r3", "{\"f\": [\"abc\"]}");

                machine.deleteRule("r3", "{\"f\": [\"abc\"]}");

                assertEquals("machine " + i, new HashSet<>(asList("r1", "r2")), matches(machine, "{\"f\": \"abc\"}"));
                machine.deleteRule("r1", "{\"f\": [\"abc\"]}");
                machine.deleteRule("r2", "{\"f\": [{\"wildcard\": \"a*\"}]}");
                assertTrue("machine " + i, machine.isEmpty());
            }
        }
    }

    @Test
    public void WHEN_SameNameAddsExactValueAgainBesideWildcardAndPartOfItIsDeleted_THEN_OnlyThatCombinationStops()
            throws Exception {
        for (int i = 0; i < FRESH_MACHINES_FOR_HASH_ORDER; i++) {
            for (final Machine machine : machinesWithBothReuseModes()) {
                machine.addRule("r", "{\"f\": [\"abc\"], \"g\": [\"1\"]}");
                machine.addRule("r", "{\"f\": [{\"wildcard\": \"a*\"}], \"g\": [\"1\"]}");
                machine.addRule("r", "{\"f\": [\"abc\"], \"g\": [\"1\", \"2\"]}");

                machine.deleteRule("r", "{\"f\": [\"abc\"], \"g\": [\"2\"]}");

                assertEquals("machine " + i, only("r"), matches(machine, "{\"f\": \"abc\", \"g\": \"1\"}"));
                assertEquals("machine " + i, only("r"), matches(machine, "{\"f\": \"ax\", \"g\": \"1\"}"));
                assertEquals("machine " + i, Collections.emptySet(),
                        matches(machine, "{\"f\": \"abc\", \"g\": \"2\"}"));
                assertEntriesArePathsOfSubRules(machine);
                machine.deleteRule("r", "{\"f\": [\"abc\"], \"g\": [\"1\", \"2\"]}");
                machine.deleteRule("r", "{\"f\": [{\"wildcard\": \"a*\"}], \"g\": [\"1\"]}");
                assertTrue("machine " + i, machine.isEmpty());
            }
        }
    }

    @Test
    public void WHEN_DeleteCannotFindEntryOfValueBesideIgnoreCaseValue_THEN_MatchStillReturnsEveryLiveRule()
            throws Exception {
        for (int i = 0; i < FRESH_MACHINES_FOR_HASH_ORDER; i++) {
            for (final Machine machine : machinesWithBothReuseModes()) {
                machine.addRule("r1", "{\"a\": [\"×\"]}");
                machine.addRule("r2", "{\"a\": [{\"equals-ignore-case\": \"é\"}]}");
                for (final String name : asList("r3", "r5", "r6")) {
                    machine.addRule(name, "{\"a\": [\"×\"]}");
                }
                for (final String name : asList("r3", "r5", "r6")) {
                    machine.deleteRule(name, "{\"a\": [\"×\"]}");
                }
                machine.addRule("r4", "{\"b\": [\"1\"]}");

                assertEquals("machine " + i, new HashSet<>(asList("r1", "r4")),
                        matches(machine, "{\"a\": \"×\", \"b\": \"1\"}"));
                machine.deleteRule("r1", "{\"a\": [\"×\"]}");
                machine.deleteRule("r2", "{\"a\": [{\"equals-ignore-case\": \"é\"}]}");
                machine.deleteRule("r4", "{\"b\": [\"1\"]}");
                assertTrue("machine " + i, machine.isEmpty());
            }
        }
    }

    @Test
    public void WHEN_OneSubRuleOfNameIsDeleted_THEN_MatchStillReturnsNameBesideOtherName() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");
            machine.addRule("r", "{\"c\": [\"p\"]}");
            machine.addRule("q", "{\"c\": [\"p\"]}");

            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");

            assertEquals(new HashSet<>(asList("q", "r")), matches(machine, "{\"c\": \"p\"}"));
            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", "1")));
            assertEquals(2, machine.getSubRuleContextGenerator().getRuleCount());
            assertEquals(1, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());
            assertEntriesArePathsOfSubRules(machine);
            machine.deleteRule("r", "{\"c\": [\"p\"]}");
            machine.deleteRule("q", "{\"c\": [\"p\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_NameIsDeleted_THEN_MatchStillReturnsOtherName() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", TWO_FIELD_RULE);
            machine.addRule("q", "{\"a\": [\"x\"]}");
            machine.addRule("p", "{\"b\": [\"1\"]}");

            machine.deleteRule("r", TWO_FIELD_RULE);
            machine.deleteRule("p", "{\"b\": [\"1\"]}");

            assertEquals(only("q"), matches(machine, twoFieldEvent("x", "1")));
            machine.addRule("p", "{\"b\": [\"1\"]}");
            assertEquals(new HashSet<>(asList("p", "q")), matches(machine, twoFieldEvent("x", "1")));
            machine.deleteRule("q", "{\"a\": [\"x\"]}");
            machine.deleteRule("p", "{\"b\": [\"1\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteNamesPartOfFirstFieldOnly_THEN_NoNewSubRuleIsMade() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", THREE_FIELD_RULE);
            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\", \"2\"], \"c\": [\"p\", \"q\"]}");
            machine.deleteRule("r", "{\"a\": [\"y\"], \"b\": [\"1\"], \"c\": [\"p\", \"q\"]}");

            assertEquals(1, subRuleIdsInMachine(machine).size());
            assertEntriesArePathsOfSubRules(machine);
            assertThreeFieldRuleHolds(machine,
                    combination -> combination.get(0).equals("y") && combination.get(1).equals("2"));
            machine.deleteRule("r", THREE_FIELD_RULE);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteNamesPartOfTwoOrThreeFields_THEN_NameHasOneSubRuleForEachKeptBlock() throws Exception {
        assertSubRuleCountAfterDelete("{\"a\": [\"x\"], \"b\": [\"1\"], \"c\": [\"p\", \"q\"]}", 2);
        assertSubRuleCountAfterDelete("{\"a\": [\"x\"], \"b\": [\"1\"], \"c\": [\"p\"]}", 3);
    }

    private static void assertSubRuleCountAfterDelete(final String delete, final int expectedSubRules)
            throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", THREE_FIELD_RULE);
            machine.deleteRule("r", delete);

            assertEquals(delete, expectedSubRules, subRuleIdsInMachine(machine).size());
            assertEquals(delete, expectedSubRules,
                    machine.getSubRuleContextGenerator().liveIdsOfName("r").size());
            assertEntriesArePathsOfSubRules(machine);
            machine.deleteRule("r", THREE_FIELD_RULE);
            assertTrue(delete, machine.isEmpty());
        }
    }

    @Test
    public void WHEN_SubRuleThatDeleteDoesNotChangeHoldsTheRest_THEN_NoNewSubRuleIsMade() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", TWO_FIELD_RULE);
            machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"1\", \"3\"]}");

            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"2\"]}");

            assertEntriesArePathsOfSubRules(machine);
            assertEquals(2, subRuleIdsInMachine(machine).size());
            assertEquals(only("r"), matches(machine, twoFieldEvent("x", "1")));
            assertEquals(only("r"), matches(machine, twoFieldEvent("x", "3")));
            assertEquals(only("r"), matches(machine, twoFieldEvent("y", "2")));
            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", "2")));
            machine.deleteRule("r", TWO_FIELD_RULE);
            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\", \"3\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_NameHoldsTwoSubRulesAndAddIsCoveredByOne_THEN_NoNewSubRuleIsMade() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", TWO_FIELD_RULE);
            machine.addRule("r", "{\"c\": [\"p\"]}");

            machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");

            assertEquals(2, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());
            assertEntriesArePathsOfSubRules(machine);
            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");
            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", "1")));
            assertEquals(only("r"), matches(machine, twoFieldEvent("y", "1")));
            machine.deleteRule("r", TWO_FIELD_RULE);
            machine.deleteRule("r", "{\"c\": [\"p\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_NameHoldsTwoSubRulesAndAddHasValueThatNoSubRuleHolds_THEN_NewSubRuleIsMade() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");
            machine.addRule("r", "{\"c\": [\"p\"]}");

            machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"2\"]}");

            assertEquals(3, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());
            assertEntriesArePathsOfSubRules(machine);
            assertEquals(only("r"), matches(machine, twoFieldEvent("x", "2")));
            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\", \"2\"]}");
            machine.deleteRule("r", "{\"c\": [\"p\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_FullRuleIsAddedAgainAfterEachPointDelete_THEN_SubRuleCountStaysBounded() throws Exception {
        final List<String> values = new ArrayList<>();
        for (int i = 0; i < CHURN_VALUES_PER_FIELD; i++) {
            values.add("v" + i);
        }
        final List<String> keys = asList("a", "b", "c");
        final String fullRule = "{\"a\": " + jsonList(values) + ", \"b\": " + jsonList(values) + ", \"c\": "
                + jsonList(values) + "}";
        for (final Machine machine : machinesWithBothReuseModes()) {
            final Random random = new Random(1);
            for (int cycle = 0; cycle < CHURN_CYCLES; cycle++) {
                machine.addRule("r", fullRule);
                final List<String> point = asList(values.get(random.nextInt(values.size())),
                        values.get(random.nextInt(values.size())), values.get(random.nextInt(values.size())));
                machine.deleteRule("r", "{\"a\": [\"" + point.get(0) + "\"], \"b\": [\"" + point.get(1)
                        + "\"], \"c\": [\"" + point.get(2) + "\"]}");

                final String context = "cycle " + cycle;
                assertTrue(context, machine.getSubRuleContextGenerator().liveIdsOfName("r").size() <= keys.size() + 1);
                assertEquals(context, Collections.emptySet(), matches(machine, event(keys, point)));
                assertEntriesArePathsOfSubRules(machine);
            }
            machine.deleteRule("r", fullRule);
            assertTrue(machine.isEmpty());
        }
    }

    private static String jsonList(final List<String> values) {
        final StringBuilder json = new StringBuilder("[");
        for (final String value : values) {
            json.append(json.length() == 1 ? "" : ", ").append('"').append(value).append('"');
        }
        return json.append(']').toString();
    }

    private static Set<SubRuleContext> subRuleIdsInMachine(final Machine machine) {
        final Set<Object> objects = new HashSet<>();
        machine.getStartState().gatherObjects(objects, MAX_OBJECT_COUNT);
        final Set<SubRuleContext> subRuleIds = new HashSet<>();
        for (final Object object : objects) {
            if (object instanceof SubRuleContext) {
                subRuleIds.add((SubRuleContext) object);
            }
        }
        return subRuleIds;
    }

    @Test
    public void WHEN_DeleteNamesPartOfSubRule_THEN_SetsOfSubRulesAreReplacedNotChanged() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("q", TWO_FIELD_RULE);
            machine.addRule("r", TWO_FIELD_RULE);
            final SubRuleContext subRuleOfR = machine.getSubRuleContextGenerator().liveIdsOfName("r").iterator().next();
            final Set<SubRuleContext> setAtX = subRuleIdsAt(machine, false, "x");
            final Set<SubRuleContext> setAtY = subRuleIdsAt(machine, false, "y");
            final Set<SubRuleContext> setAtY1 = subRuleIdsAt(machine, true, "y", "1");
            final Set<SubRuleContext> setAtY2 = subRuleIdsAt(machine, true, "y", "2");
            final Set<SubRuleContext> setBefore = new HashSet<>(setAtX);
            assertEquals(2, setBefore.size());

            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"2\"]}");

            // The sub-rule of r leaves x, and a new sub-rule of r holds x and 1. A set that the delete changes is
            // replaced, so a match that read it before the delete still reads it as it was. A set that the delete
            // does not change stays the same object.
            assertEquals(setBefore, setAtX);
            assertEquals(setBefore, setAtY1);
            assertFalse(subRuleIdsAt(machine, false, "x").contains(subRuleOfR));
            assertEquals(2, subRuleIdsAt(machine, false, "x").size());
            assertEquals(3, subRuleIdsAt(machine, true, "y", "1").size());
            assertSame(setAtY, subRuleIdsAt(machine, false, "y"));
            assertSame(setAtY2, subRuleIdsAt(machine, true, "y", "2"));
            assertEquals(setBefore, setAtY);
            assertEquals(setBefore, setAtY2);
            assertEntriesArePathsOfSubRules(machine);
            machine.deleteRule("r", TWO_FIELD_RULE);
            machine.deleteRule("q", TWO_FIELD_RULE);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteOfPartRemovesSubRuleWhoseRestAnotherSubRuleHolds_THEN_SetsOfSubRulesAreReplacedNotChanged()
            throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", "{\"a\": [\"y\"], \"b\": [\"1\", \"2\", \"3\"]}");
            machine.addRule("r", TWO_FIELD_RULE);
            final Set<SubRuleContext> setAtX = subRuleIdsAt(machine, false, "x");
            assertEquals(1, setAtX.size());
            final SubRuleContext subRule = setAtX.iterator().next();
            final Set<SubRuleContext> setAtY = subRuleIdsAt(machine, false, "y");
            final Set<SubRuleContext> setAtY2 = subRuleIdsAt(machine, true, "y", "2");
            final Set<SubRuleContext> setAtYBefore = new HashSet<>(setAtY);
            final Set<SubRuleContext> setAtY2Before = new HashSet<>(setAtY2);
            assertTrue(setAtY.contains(subRule));
            assertTrue(setAtY2.contains(subRule));

            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");

            // The other sub-rule of r holds the combinations of y that the sub-rule keeps, so the sub-rule is
            // removed whole, although the delete names only a part of it.
            assertEquals(setAtYBefore, setAtY);
            assertEquals(setAtY2Before, setAtY2);
            assertFalse(subRuleIdsAt(machine, false, "y").contains(subRule));
            assertFalse(subRuleIdsAt(machine, true, "y", "2").contains(subRule));
            assertEquals(only("r"), matches(machine, twoFieldEvent("x", "2")));
            assertEquals(only("r"), matches(machine, twoFieldEvent("y", "2")));
            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", "1")));
            assertEntriesArePathsOfSubRules(machine);
            machine.deleteRule("r", "{\"a\": [\"x\", \"y\"], \"b\": [\"1\", \"2\", \"3\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteNamesValueOfOneFieldRule_THEN_SetOfSubRulesOfValueIsReplacedNotChanged() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("q", "{\"a\": [\"x\", \"y\"]}");
            machine.addRule("r", "{\"a\": [\"x\", \"y\"]}");
            final Set<SubRuleContext> setAtX = subRuleIdsAt(machine, true, "x");
            final Set<SubRuleContext> setAtY = subRuleIdsAt(machine, true, "y");
            final Set<SubRuleContext> setBefore = new HashSet<>(setAtX);
            assertEquals(2, setBefore.size());

            machine.deleteRule("r", "{\"a\": [\"x\"]}");

            // The sub-rule of r leaves x and keeps y, and no new sub-rule is made. The set of x that the machine
            // held is as it was, and another set is in its place.
            assertEquals(setBefore, setAtX);
            assertEquals(1, subRuleIdsAt(machine, true, "x").size());
            assertSame(setAtY, subRuleIdsAt(machine, true, "y"));
            assertEquals(1, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());
            assertEquals(only("q"), matches(machine, "{\"a\": \"x\"}"));
            assertEquals(new HashSet<>(asList("q", "r")), matches(machine, "{\"a\": \"y\"}"));
            assertEntriesArePathsOfSubRules(machine);
            machine.deleteRule("r", "{\"a\": [\"y\"]}");
            machine.deleteRule("q", "{\"a\": [\"x\", \"y\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteNamesEveryPatternOfSubRule_THEN_SetsOfSubRulesAreChangedNotReplaced() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("q", TWO_FIELD_RULE);
            machine.addRule("r", TWO_FIELD_RULE);
            final Set<SubRuleContext> setAtX = subRuleIdsAt(machine, false, "x");
            final Set<SubRuleContext> setAtX1 = subRuleIdsAt(machine, true, "x", "1");
            assertEquals(2, setAtX.size());
            assertEquals(2, setAtX1.size());

            machine.deleteRule("r", TWO_FIELD_RULE);

            // The sets that the machine held are in their places, without the sub-rule of r.
            assertSame(setAtX, subRuleIdsAt(machine, false, "x"));
            assertSame(setAtX1, subRuleIdsAt(machine, true, "x", "1"));
            assertEquals(machine.getSubRuleContextGenerator().liveIdsOfName("q"), setAtX);
            assertEquals(machine.getSubRuleContextGenerator().liveIdsOfName("q"), setAtX1);
            machine.deleteRule("q", TWO_FIELD_RULE);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_AddHoldsNoSubRuleOfItsName_THEN_SetsOfSubRulesAreChangedNotReplaced() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("q", TWO_FIELD_RULE);
            final Set<SubRuleContext> setAtX = subRuleIdsAt(machine, false, "x");
            final Set<SubRuleContext> setAtX1 = subRuleIdsAt(machine, true, "x", "1");
            assertEquals(1, setAtX.size());
            assertEquals(1, setAtX1.size());

            machine.addRule("r", TWO_FIELD_RULE);

            // The sets that the machine held are in their places, with the sub-rule of r.
            assertSame(setAtX, subRuleIdsAt(machine, false, "x"));
            assertSame(setAtX1, subRuleIdsAt(machine, true, "x", "1"));
            assertEquals(2, setAtX.size());
            assertEquals(2, setAtX1.size());
            machine.deleteRule("r", TWO_FIELD_RULE);
            machine.deleteRule("q", TWO_FIELD_RULE);
            assertTrue(machine.isEmpty());
        }
    }

    private static final class RecordingNameState extends NameState {
        private final Patterns recorded;
        private final boolean isTerminalRecorded;
        private final List<Integer> subRulesAddedByCall = new ArrayList<>();
        private final List<Integer> subRulesDeletedByCall = new ArrayList<>();

        RecordingNameState(final Patterns recorded) {
            this(recorded, false);
        }

        RecordingNameState(final Patterns recorded, final boolean isTerminalRecorded) {
            this.recorded = recorded;
            this.isTerminalRecorded = isTerminalRecorded;
        }

        @Override
        void addSubRulesToCopyOfSet(final Collection<SubRuleContext> subRuleIds, final Patterns pattern,
                                    final boolean isTerminal) {
            if (isTerminal == isTerminalRecorded && recorded.equals(pattern)) {
                subRulesAddedByCall.add(subRuleIds.size());
            }
            super.addSubRulesToCopyOfSet(subRuleIds, pattern, isTerminal);
        }

        @Override
        boolean deleteSubRulesFromCopyOfSet(final Collection<SubRuleContext> subRuleIds, final Patterns pattern,
                                            final boolean isTerminal) {
            if (isTerminal == isTerminalRecorded && recorded.equals(pattern)) {
                subRulesDeletedByCall.add(subRuleIds.size());
            }
            return super.deleteSubRulesFromCopyOfSet(subRuleIds, pattern, isTerminal);
        }
    }

    // Makes the value x of the field a lead to a NameState that records the calls on the set of x. The rule q puts
    // the field into the machine first.
    private static RecordingNameState recordingNameStateOfX(final Machine machine) throws Exception {
        final Patterns x = Patterns.exactMatch("\"x\"");
        final RecordingNameState nameState = new RecordingNameState(x);
        machine.addRule("q", "{\"a\": [\"z\"]}");
        assertSame(nameState, machine.getStartState().getTransitionOn("a").addPattern(x, nameState));
        return nameState;
    }

    @Test
    public void WHEN_DeleteOfPartPutsSeveralNewSubRulesBehindOneValue_THEN_OneCallPutsThemOnSetOfValue()
            throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            final RecordingNameState nameStateOfX = recordingNameStateOfX(machine);
            machine.addRule("r", THREE_FIELD_RULE);

            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"], \"c\": [\"p\"]}");

            // Two new sub-rules of r hold x: one with 2, and one with 1 and q. One call puts both on the set of x.
            assertEquals(Collections.singletonList(2), nameStateOfX.subRulesAddedByCall);
            assertThreeFieldRuleHolds(machine, values -> !values.equals(asList("x", "1", "p")));
            machine.deleteRule("r", THREE_FIELD_RULE);
            machine.deleteRule("q", "{\"a\": [\"z\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteOfPartPutsSeveralNewSubRulesBehindOneValueOfLastField_THEN_OneCallPutsThemOnSetOfValue()
            throws Exception {
        final Patterns x = Patterns.exactMatch("\"x\"");
        final Patterns one = Patterns.exactMatch("\"1\"");
        final Patterns two = Patterns.exactMatch("\"2\"");
        final Patterns q = Patterns.exactMatch("\"q\"");
        final String ruleOfS = "{\"a\": [\"x\"], \"b\": [\"1\", \"2\"], \"c\": [\"z\"]}";
        for (final Machine machine : machinesWithBothReuseModes()) {
            // The rule s puts x, and behind it 1 and 2, into the machine first. The value q of the field c then
            // leads on from them to a NameState that records the calls on the terminal set of q.
            machine.addRule("s", ruleOfS);
            final NameState afterX = machine.getStartState().getTransitionOn("a").findAllPatterns(x).iterator().next();
            final NameState afterOne = afterX.getTransitionOn("b").findAllPatterns(one).iterator().next();
            assertSame(afterOne, afterX.getTransitionOn("b").findAllPatterns(two).iterator().next());
            final RecordingNameState nameStateOfQ = new RecordingNameState(q, true);
            assertSame(nameStateOfQ, afterOne.getTransitionOn("c").addPattern(q, nameStateOfQ));
            machine.addRule("r", THREE_FIELD_RULE);

            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"], \"c\": [\"p\"]}");

            // Two new sub-rules of r hold x with q: one with 2, and one with 1. One call puts both on the set of q.
            assertEquals(Collections.singletonList(2), nameStateOfQ.subRulesAddedByCall);
            assertThreeFieldRuleHolds(machine, values -> !values.equals(asList("x", "1", "p")));
            machine.deleteRule("r", THREE_FIELD_RULE);
            machine.deleteRule("s", ruleOfS);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_AddHoldsSeveralSubRulesBehindOneValue_THEN_SetOfValueIsCopiedOnce() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            final RecordingNameState nameStateOfX = recordingNameStateOfX(machine);
            for (final String b : asList("1", "2", "3")) {
                machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"" + b + "\"]}");
            }

            machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"1\", \"2\", \"3\"]}");

            // The oldest sub-rule of r takes the patterns of the add. One call takes the two others off the set of x.
            assertEquals(1, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());
            assertEquals(Collections.singletonList(2), nameStateOfX.subRulesDeletedByCall);
            for (final String b : asList("1", "2", "3")) {
                assertEquals(only("r"), matches(machine, twoFieldEvent("x", b)));
            }
            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\", \"2\", \"3\"]}");
            machine.deleteRule("q", "{\"a\": [\"z\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_AddHoldsSeveralSubRulesBehindOneValueOfLastField_THEN_OneCallTakesThemOffSetOfValue()
            throws Exception {
        final Patterns z = Patterns.exactMatch("\"z\"");
        final String ruleOfQ = "{\"a\": [\"1\", \"2\", \"3\"], \"b\": [\"y\"]}";
        final String whole = "{\"a\": [\"1\", \"2\", \"3\"], \"b\": [\"z\"]}";
        for (final Machine machine : machinesWithBothReuseModes()) {
            // The rule q puts 1, 2 and 3 into the machine first, so that the three lead to one NameState. The value
            // z of the field b then leads on from it to a NameState that records the calls on the terminal set of z.
            machine.addRule("q", ruleOfQ);
            final ByteMachine matcherOfA = machine.getStartState().getTransitionOn("a");
            final NameState afterOne = matcherOfA.findAllPatterns(Patterns.exactMatch("\"1\"")).iterator().next();
            assertSame(afterOne, matcherOfA.findAllPatterns(Patterns.exactMatch("\"2\"")).iterator().next());
            assertSame(afterOne, matcherOfA.findAllPatterns(Patterns.exactMatch("\"3\"")).iterator().next());
            final RecordingNameState nameStateOfZ = new RecordingNameState(z, true);
            assertSame(nameStateOfZ, afterOne.getTransitionOn("b").addPattern(z, nameStateOfZ));
            for (final String a : asList("1", "2", "3")) {
                machine.addRule("r", "{\"a\": [\"" + a + "\"], \"b\": [\"z\"]}");
            }
            assertEquals(3, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());

            machine.addRule("r", whole);

            // The oldest sub-rule of r takes the patterns of the add. One call takes the two others off the set of z.
            assertEquals(1, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());
            assertEquals(Collections.singletonList(2), nameStateOfZ.subRulesDeletedByCall);
            for (final String a : asList("1", "2", "3")) {
                assertEquals(only("r"), matches(machine, twoFieldEvent(a, "z")));
            }
            machine.deleteRule("r", whole);
            machine.deleteRule("q", ruleOfQ);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_AnotherSubRuleHoldsSomeCombinationsThatSubRuleKeeps_THEN_SubRuleKeepsThemAll() throws Exception {
        // The other sub-rule of r holds y with one of 1 and 2, and not with both.
        for (final String valueOfOtherSubRule : asList("1", "2")) {
            for (final Machine machine : machinesWithBothReuseModes()) {
                final String otherSubRule = "{\"a\": [\"y\"], \"b\": [\"" + valueOfOtherSubRule + "\", \"3\"]}";
                machine.addRule("r", TWO_FIELD_RULE);
                final SubRuleContext subRule =
                        machine.getSubRuleContextGenerator().liveIdsOfName("r").iterator().next();
                machine.addRule("r", otherSubRule);

                machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"2\"]}");

                final Set<SubRuleContext> subRulesOfR = machine.getSubRuleContextGenerator().liveIdsOfName("r");
                assertEquals(otherSubRule, 3, subRulesOfR.size());
                assertTrue(otherSubRule, subRulesOfR.contains(subRule));
                assertEquals(otherSubRule, Collections.singletonList(Patterns.exactMatch("\"y\"")),
                        machine.getSubRuleContextGenerator().getPatterns(subRule, 0));
                assertEquals(otherSubRule, asList(Patterns.exactMatch("\"1\""), Patterns.exactMatch("\"2\"")),
                        machine.getSubRuleContextGenerator().getPatterns(subRule, 1));
                for (final String b : asList("1", "2", "3")) {
                    assertEquals(otherSubRule + ", " + b, only("r"), matches(machine, twoFieldEvent("y", b)));
                }
                assertEquals(otherSubRule, only("r"), matches(machine, twoFieldEvent("x", "1")));
                assertEquals(otherSubRule, Collections.emptySet(), matches(machine, twoFieldEvent("x", "2")));
                assertEntriesArePathsOfSubRules(machine);
                machine.deleteRule("r", TWO_FIELD_RULE);
                machine.deleteRule("r", otherSubRule);
                assertTrue(otherSubRule, machine.isEmpty());
            }
        }
    }

    @Test
    public void WHEN_AnotherSubRuleHoldsAllCombinationsThatSubRuleKeeps_THEN_SubRuleIsRemovedWhole() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", "{\"a\": [\"y\"], \"b\": [\"1\", \"2\", \"3\"]}");
            final SubRuleContext otherSubRule =
                    machine.getSubRuleContextGenerator().liveIdsOfName("r").iterator().next();
            machine.addRule("r", TWO_FIELD_RULE);
            assertEquals(2, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());

            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");

            // Of the sub-rule that the second add made, the delete leaves y with 1 and 2, which the other sub-rule
            // holds, and x with 2, which becomes a new sub-rule.
            final Set<SubRuleContext> subRulesOfR = machine.getSubRuleContextGenerator().liveIdsOfName("r");
            assertEquals(2, subRulesOfR.size());
            assertTrue(subRulesOfR.contains(otherSubRule));
            for (final SubRuleContext subRule : subRulesOfR) {
                if (!subRule.equals(otherSubRule)) {
                    assertEquals(Collections.singletonList(Patterns.exactMatch("\"x\"")),
                            machine.getSubRuleContextGenerator().getPatterns(subRule, 0));
                    assertEquals(Collections.singletonList(Patterns.exactMatch("\"2\"")),
                            machine.getSubRuleContextGenerator().getPatterns(subRule, 1));
                }
            }
            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", "1")));
            assertEquals(only("r"), matches(machine, twoFieldEvent("x", "2")));
            for (final String b : asList("1", "2", "3")) {
                assertEquals(b, only("r"), matches(machine, twoFieldEvent("y", b)));
            }
            assertEntriesArePathsOfSubRules(machine);
            machine.deleteRule("r", "{\"a\": [\"x\", \"y\"], \"b\": [\"1\", \"2\", \"3\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteNamesValueThatAnotherNameHolds_THEN_RuleLeavesNothingBehindThatValue() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("q", "{\"a\": [\"x\"], \"b\": [\"9\"]}");
            machine.addRule("p", "{\"a\": [\"y\"], \"b\": [\"8\"]}");
            machine.addRule("r", TWO_FIELD_RULE);

            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\", \"2\"]}");

            // The rule q keeps the value x in the machine, so what r left behind it would stay reachable.
            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", "1")));
            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", "2")));
            assertEquals(only("q"), matches(machine, twoFieldEvent("x", "9")));
            assertEquals(only("r"), matches(machine, twoFieldEvent("y", "1")));
            assertEquals(only("r"), matches(machine, twoFieldEvent("y", "2")));
            assertEquals(only("p"), matches(machine, twoFieldEvent("y", "8")));
            assertEntriesArePathsOfSubRules(machine);
            machine.deleteRule("r", "{\"a\": [\"y\"], \"b\": [\"1\", \"2\"]}");
            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("y", "1")));
            machine.deleteRule("q", "{\"a\": [\"x\"], \"b\": [\"9\"]}");
            machine.deleteRule("p", "{\"a\": [\"y\"], \"b\": [\"8\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteNamesOneOfThreeValuesThatAnotherNameHolds_THEN_RuleLeavesNothingBehindThatValue()
            throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            // Without additional NameState reuse, the value x, which q adds first, leads to a NameState of its own,
            // and r keeps two values where one value leads to that NameState. An add gives a new value the
            // NameState of the value before it in its list, so x is the last of the list.
            machine.addRule("q", "{\"a\": [\"x\"], \"b\": [\"9\"]}");
            machine.addRule("r", "{\"a\": [\"y\", \"z\", \"x\"], \"b\": [\"1\", \"2\"]}");

            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\", \"2\"]}");

            for (final String b : asList("1", "2")) {
                assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", b)));
                assertEquals(only("r"), matches(machine, twoFieldEvent("y", b)));
                assertEquals(only("r"), matches(machine, twoFieldEvent("z", b)));
            }
            assertEquals(only("q"), matches(machine, twoFieldEvent("x", "9")));
            assertEntriesArePathsOfSubRules(machine);
            machine.deleteRule("r", "{\"a\": [\"y\", \"z\"], \"b\": [\"1\", \"2\"]}");
            machine.deleteRule("q", "{\"a\": [\"x\"], \"b\": [\"9\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    // The set of the sub-rules of the last value, as the machine holds it. The values are one for each of the first
    // fields of TWO_FIELD_RULE, and each of them leads to one NameState.
    private static Set<SubRuleContext> subRuleIdsAt(final Machine machine, final boolean isTerminal,
                                                    final String... values) {
        final List<String> keys = asList("a", "b");
        NameState nameState = machine.getStartState();
        Set<SubRuleContext> subRuleIds = null;
        for (int i = 0; i < values.length; i++) {
            final Patterns pattern = Patterns.exactMatch("\"" + values[i] + "\"");
            final Set<NameState> nextNameStates = nameState.getTransitionOn(keys.get(i)).findAllPatterns(pattern);
            assertEquals(1, nextNameStates.size());
            nameState = nextNameStates.iterator().next();
            subRuleIds = nameState.getSubRuleIdsForPattern(pattern, isTerminal && i + 1 == values.length);
        }
        assertNotNull(subRuleIds);
        return subRuleIds;
    }

    @Test
    public void WHEN_DeleteNamesPartOfSubRule_THEN_MatchReturnsRuleNameObjectOfAdd() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            final String nameOfAdd = String.valueOf(new char[] {'r'});
            final String nameOfDelete = String.valueOf(new char[] {'r'});
            machine.addRule(nameOfAdd, TWO_FIELD_RULE);

            machine.deleteRule(nameOfDelete, "{\"a\": [\"x\"], \"b\": [\"2\"]}");

            for (final String event : asList(twoFieldEvent("x", "1"), twoFieldEvent("y", "1"),
                    twoFieldEvent("y", "2"))) {
                final List<String> rules = machine.rulesForJSONEvent(event);
                assertEquals(event, 1, rules.size());
                assertSame(event, nameOfAdd, rules.get(0));
            }
            machine.deleteRule("r", TWO_FIELD_RULE);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_AddHoldsSubRulesOfName_THEN_OldestTakesItsPatternsAndOthersAreRemoved() throws Exception {
        for (int idsAhead = 0; idsAhead <= MAX_SUB_RULE_IDS_AHEAD; idsAhead++) {
            for (final Machine machine : machinesWithBothReuseModes()) {
                useSubRuleIds(machine, idsAhead);
                final String context = "ids ahead " + idsAhead;
                machine.addRule("q", TWO_FIELD_RULE);
                machine.addRule("r", TWO_FIELD_RULE);
                final SubRuleContext oldest =
                        machine.getSubRuleContextGenerator().liveIdsOfName("r").iterator().next();
                machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");
                assertEquals(context, 2, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());
                assertFalse(context, subRuleIdsAt(machine, false, "x").contains(oldest));

                machine.addRule("r", TWO_FIELD_RULE);

                // The sub-rule that the first add made holds the whole rule again, and the sub-rule that the
                // delete made is gone.
                assertEquals(context, Collections.singleton(oldest),
                        machine.getSubRuleContextGenerator().liveIdsOfName("r"));
                assertSame(context, oldest, machine.getSubRuleContextGenerator().liveIdsOfName("r").iterator().next());
                assertEquals(context, asList(Patterns.exactMatch("\"x\""), Patterns.exactMatch("\"y\"")),
                        machine.getSubRuleContextGenerator().getPatterns(oldest, 0));
                assertEquals(context, asList(Patterns.exactMatch("\"1\""), Patterns.exactMatch("\"2\"")),
                        machine.getSubRuleContextGenerator().getPatterns(oldest, 1));
                assertTrue(context, subRuleIdsAt(machine, false, "x").contains(oldest));
                for (final List<String> combination
                        : CartesianProduct.of(asList(asList("x", "y"), asList("1", "2")))) {
                    assertEquals(context + " " + combination, new HashSet<>(asList("q", "r")),
                            matches(machine, twoFieldEvent(combination.get(0), combination.get(1))));
                }
                assertEntriesArePathsOfSubRules(machine);
                machine.deleteRule("r", TWO_FIELD_RULE);
                machine.deleteRule("q", TWO_FIELD_RULE);
                assertTrue(context, machine.isEmpty());
            }
        }
    }

    // An add finds the sub-rules that it holds in the order of a HashSet, which changes with their ids.
    private static void useSubRuleIds(final Machine machine, final int count) throws Exception {
        for (int i = 0; i < count; i++) {
            machine.addRule("p", "{\"f\": [\"v\"]}");
            machine.deleteRule("p", "{\"f\": [\"v\"]}");
        }
    }

    @Test
    public void WHEN_AddHoldsSubRulesOfName_THEN_SetsOfSubRulesAreReplacedNotChanged() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("q", TWO_FIELD_RULE);
            machine.addRule("r", TWO_FIELD_RULE);
            final SubRuleContext oldest = machine.getSubRuleContextGenerator().liveIdsOfName("r").iterator().next();
            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");
            final Set<SubRuleContext> setAtX = subRuleIdsAt(machine, false, "x");
            final Set<SubRuleContext> setAtY = subRuleIdsAt(machine, false, "y");
            final Set<SubRuleContext> setAtY1 = subRuleIdsAt(machine, true, "y", "1");
            final Set<SubRuleContext> setAtY2 = subRuleIdsAt(machine, true, "y", "2");
            final Set<SubRuleContext> setAtXBefore = new HashSet<>(setAtX);
            final Set<SubRuleContext> setAtYBefore = new HashSet<>(setAtY);
            final Set<SubRuleContext> setAtY2Before = new HashSet<>(setAtY2);
            assertEquals(2, setAtXBefore.size());
            assertFalse(setAtXBefore.contains(oldest));
            assertEquals(3, setAtY2Before.size());

            machine.addRule("r", TWO_FIELD_RULE);

            // A set that held the sub-rule that the delete made, or that the first sub-rule came to, is as it was,
            // and another set is in its place. A set that the add does not change stays the same object.
            assertEquals(setAtXBefore, setAtX);
            assertTrue(subRuleIdsAt(machine, false, "x").contains(oldest));
            assertEquals(setAtY2Before, setAtY2);
            assertEquals(2, subRuleIdsAt(machine, true, "y", "2").size());
            assertSame(setAtY, subRuleIdsAt(machine, false, "y"));
            assertSame(setAtY1, subRuleIdsAt(machine, true, "y", "1"));
            assertEquals(setAtYBefore, setAtY);
            machine.deleteRule("r", TWO_FIELD_RULE);
            machine.deleteRule("q", TWO_FIELD_RULE);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_AddHoldsSubRulesOfName_THEN_MatchReturnsRuleNameObjectOfOldestSubRule() throws Exception {
        for (int idsAhead = 0; idsAhead <= MAX_SUB_RULE_IDS_AHEAD; idsAhead++) {
            for (final Machine machine : machinesWithBothReuseModes()) {
                useSubRuleIds(machine, idsAhead);
                final String nameOfFirstAdd = String.valueOf(new char[] {'r'});
                machine.addRule(nameOfFirstAdd, "{\"a\": [\"x\"], \"b\": [\"1\"]}");
                machine.addRule(String.valueOf(new char[] {'r'}), "{\"a\": [\"y\"], \"b\": [\"2\"]}");

                machine.addRule(String.valueOf(new char[] {'r'}), TWO_FIELD_RULE);

                assertEquals(1, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());
                for (final List<String> combination
                        : CartesianProduct.of(asList(asList("x", "y"), asList("1", "2")))) {
                    final String context = "ids ahead " + idsAhead + " " + combination;
                    final List<String> rules =
                            machine.rulesForJSONEvent(twoFieldEvent(combination.get(0), combination.get(1)));
                    assertEquals(context, 1, rules.size());
                    assertSame(context, nameOfFirstAdd, rules.get(0));
                }
                machine.deleteRule("r", TWO_FIELD_RULE);
                assertTrue(machine.isEmpty());
            }
        }
    }

    @Test
    public void WHEN_AddHoldsSeveralSubRulesOfName_THEN_OneSubRuleIsLeftAndOtherSubRulesStay() throws Exception {
        for (int i = 0; i < FRESH_MACHINES_FOR_HASH_ORDER; i++) {
            for (final Machine machine : machinesWithBothReuseModes()) {
                machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"], \"c\": [\"p\"]}");
                machine.addRule("r", "{\"a\": [\"y\"], \"b\": [\"2\"], \"c\": [\"q\"]}");
                machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"2\"], \"c\": [\"p\", \"q\"]}");
                machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");
                machine.addRule("r", "{\"a\": [\"z\"], \"b\": [\"1\"], \"c\": [\"p\"]}");
                machine.addRule("q", "{\"a\": [\"x\"], \"b\": [\"1\"], \"c\": [\"p\"]}");
                assertEquals(5, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());

                machine.addRule("r", THREE_FIELD_RULE);

                // The rule holds the first three sub-rules of r. The sub-rule with two fields, the sub-rule with
                // the value z and the sub-rule of q stay.
                final String context = "machine " + i;
                assertEquals(context, 3, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());
                assertEquals(context, 1, machine.getSubRuleContextGenerator().liveIdsOfName("q").size());
                for (final List<String> combination : CartesianProduct.of(THREE_FIELD_VALUES)) {
                    assertEquals(context + " " + combination,
                            combination.equals(asList("x", "1", "p")) ? new HashSet<>(asList("q", "r")) : only("r"),
                            matches(machine, event(THREE_FIELD_KEYS, combination)));
                }
                assertEquals(context, only("r"), matches(machine, twoFieldEvent("x", "1")));
                assertEquals(context, only("r"), matches(machine, event(THREE_FIELD_KEYS, asList("z", "1", "p"))));
                assertEntriesArePathsOfSubRules(machine);
                machine.deleteRule("r", THREE_FIELD_RULE);
                assertEquals(context, 2, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());
                machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");
                machine.deleteRule("r", "{\"a\": [\"z\"], \"b\": [\"1\"], \"c\": [\"p\"]}");
                machine.deleteRule("q", "{\"a\": [\"x\"], \"b\": [\"1\"], \"c\": [\"p\"]}");
                assertTrue(context, machine.isEmpty());
            }
        }
    }

    @Test
    public void WHEN_AddHasSameKeyCountAndPatternsAsSubRuleOfOtherKeys_THEN_ThatSubRuleStaysAsItIs()
            throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", "{\"a\": [\"x\"], \"c\": [\"1\"]}");
            machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");
            machine.addRule("r", "{\"a\": [\"y\"], \"b\": [\"2\"]}");
            machine.addRule("q", "{\"a\": [\"x\"], \"b\": [\"1\"]}");

            machine.addRule("r", TWO_FIELD_RULE);

            // The rule holds the two sub-rules of r with the keys a and b, and not the one with the keys a and c,
            // which is the oldest and has no pattern that the rule lacks.
            assertEquals(2, machine.getSubRuleContextGenerator().liveIdsOfName("r").size());
            assertEquals(only("r"), matches(machine, "{\"a\": \"x\", \"c\": \"1\"}"));
            assertEquals(Collections.emptySet(), matches(machine, "{\"a\": \"y\", \"c\": \"1\"}"));
            assertEquals(only("r"), matches(machine, twoFieldEvent("y", "1")));
            assertEquals(new HashSet<>(asList("q", "r")), matches(machine, twoFieldEvent("x", "1")));
            assertEntriesArePathsOfSubRules(machine);
            machine.deleteRule("r", TWO_FIELD_RULE);
            machine.deleteRule("r", "{\"a\": [\"x\"], \"c\": [\"1\"]}");
            machine.deleteRule("q", "{\"a\": [\"x\"], \"b\": [\"1\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_AddNamesValueTwice_THEN_DeleteOfThatValueRemovesIt() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", "{\"a\": [\"x\", \"y\", \"x\"], \"b\": [\"1\", \"1\"]}");

            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");

            assertEquals(Collections.emptySet(), matches(machine, twoFieldEvent("x", "1")));
            assertEquals(only("r"), matches(machine, twoFieldEvent("y", "1")));
            assertEntriesArePathsOfSubRules(machine);
            machine.deleteRule("r", "{\"a\": [\"y\", \"y\"], \"b\": [\"1\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteHasNullRuleName_THEN_MachineIsUnchanged() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", TWO_FIELD_RULE);
            final int objectCount = machine.approximateObjectCount(MAX_OBJECT_COUNT);

            machine.deleteRule((String) null, TWO_FIELD_RULE);
            machine.deleteRule((String) null, "{\"a\": [\"x\"], \"b\": [\"1\"]}");

            assertEquals(objectCount, machine.approximateObjectCount(MAX_OBJECT_COUNT));
            assertEquals(only("r"), matches(machine, twoFieldEvent("x", "1")));
            machine.deleteRule("r", TWO_FIELD_RULE);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_RuleHasEmptyPatternListOnLastField_THEN_AddIsRejectedAndMachineIsUnchanged() throws Exception {
        assertAddIsRejectedAndMachineIsUnchanged(twoFieldPatternRule(
                Collections.singletonList(Patterns.exactMatch("x")), Collections.emptyList()), "b");
    }

    @Test
    public void WHEN_RuleHasEmptyPatternListOnFirstField_THEN_AddIsRejectedAndMachineIsUnchanged() throws Exception {
        assertAddIsRejectedAndMachineIsUnchanged(twoFieldPatternRule(
                Collections.emptyList(), Collections.singletonList(Patterns.exactMatch("1"))), "a");
    }

    private static Map<String, List<Patterns>> twoFieldPatternRule(final List<Patterns> aPatterns,
                                                                   final List<Patterns> bPatterns) {
        final Map<String, List<Patterns>> rule = new HashMap<>();
        rule.put("a", aPatterns);
        rule.put("b", bPatterns);
        return rule;
    }

    private static void assertAddIsRejectedAndMachineIsUnchanged(final Map<String, List<Patterns>> rule,
                                                                 final String emptyField) throws Exception {
        final String otherRule = "{\"a\": [\"x\"], \"b\": [\"1\"]}";
        final Machine machine = new Machine();
        assertAddIsRejected(machine, rule, emptyField);
        assertTrue(machine.isEmpty());

        machine.addRule("r", otherRule);
        final int objectCount = machine.approximateObjectCount(MAX_OBJECT_COUNT);
        assertAddIsRejected(machine, rule, emptyField);
        assertEquals(objectCount, machine.approximateObjectCount(MAX_OBJECT_COUNT));
        assertEquals(Collections.singletonList("r"), machine.rulesForJSONEvent("{\"a\": \"x\", \"b\": \"1\"}"));
        machine.deleteRule("r", otherRule);
        assertTrue(machine.isEmpty());
    }

    private static void assertAddIsRejected(final Machine machine, final Map<String, List<Patterns>> rule,
                                            final String emptyField) {
        try {
            machine.addPatternRule("r", rule);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertEquals("Rule 'r' has an empty pattern list for field '" + emptyField + "'", expected.getMessage());
        }
    }

    @Test
    public void WHEN_DeleteHasEmptyPatternList_THEN_MachineIsUnchanged() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", TWO_FIELD_RULE);
            final int objectCount = machine.approximateObjectCount(MAX_OBJECT_COUNT);

            machine.deletePatternRule("r", twoFieldPatternRule(
                    Collections.singletonList(Patterns.exactMatch("x")), Collections.emptyList()));

            assertEquals(objectCount, machine.approximateObjectCount(MAX_OBJECT_COUNT));
            assertEquals(only("r"), matches(machine, twoFieldEvent("x", "2")));
            machine.deleteRule("r", TWO_FIELD_RULE);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteAsksAgainWhereDeletedWildcardLeads_THEN_NamedCombinationLeavesEverySubRule()
            throws Exception {
        final String rule = "{\"a\": [{\"wildcard\": \"a*c\"}, \"x\"], \"b\": [{\"wildcard\": \"*b*\"}, \"1\"], "
                + "\"c\": [\"7\", \"8\"]}";
        final String wildcardsWith = "{\"a\": [{\"wildcard\": \"a*c\"}], \"b\": [{\"wildcard\": \"*b*\"}], \"c\": ";
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("q", "{\"a\": [\"x\"]}");
            machine.addRule("r", rule);
            machine.deleteRule("r", "{\"a\": [{\"wildcard\": \"a*c\"}, \"x\"], \"b\": [{\"wildcard\": \"*b*\"}], "
                    + "\"c\": [\"7\"]}");
            // Without additional NameState reuse the wildcards lead this add to NameStates of its own, so two
            // sub-rules of r hold the combinations that the next two deletes name.
            machine.addRule("r", rule);
            machine.deleteRule("r", wildcardsWith + "[\"7\"]}");

            machine.deleteRule("r", wildcardsWith + "[\"8\"]}");

            assertEquals(Collections.emptySet(), matches(machine, event(THREE_FIELD_KEYS, asList("abc", "b", "8"))));
            assertEquals(Collections.emptySet(), matches(machine, event(THREE_FIELD_KEYS, asList("abc", "b", "7"))));
            assertEquals(only("r"), matches(machine, event(THREE_FIELD_KEYS, asList("abc", "1", "8"))));
            assertEquals(only("r"), matches(machine, event(THREE_FIELD_KEYS, asList("abc", "1", "7"))));
            for (final List<String> combination : CartesianProduct.of(asList(asList("b", "1"), asList("7", "8")))) {
                assertEquals(combination.toString(), new HashSet<>(asList("q", "r")),
                        matches(machine, event(THREE_FIELD_KEYS, asList("x", combination.get(0), combination.get(1)))));
            }
            machine.deleteRule("r", rule);
            machine.deleteRule("q", "{\"a\": [\"x\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteNamesPartOfSubRuleWithStarAlone_THEN_OnlyNamedCombinationsStopMatching() throws Exception {
        // The star without quotation marks is no JSON string. It matches every value.
        final Patterns star = Patterns.wildcardMatch("*");
        final Patterns x = Patterns.exactMatch("\"x\"");
        final List<Patterns> oneAndTwo = asList(Patterns.exactMatch("\"1\""), Patterns.exactMatch("\"2\""));
        for (final List<Patterns> starAndX : asList(asList(star, x), asList(x, star))) {
            for (final Machine machine : machinesWithBothReuseModes()) {
                machine.addPatternRule("r", twoFieldPatternRule(starAndX, oneAndTwo));

                machine.deletePatternRule("r", twoFieldPatternRule(Collections.singletonList(x),
                        Collections.singletonList(Patterns.exactMatch("\"1\""))));

                // The star still holds x with 1.
                for (final List<String> combination : CartesianProduct.of(asList(asList("x", "z"), asList("1", "2")))) {
                    assertEquals(starAndX + " " + combination, only("r"),
                            matches(machine, twoFieldEvent(combination.get(0), combination.get(1))));
                }
                machine.deletePatternRule("r", twoFieldPatternRule(starAndX, oneAndTwo));
                assertEquals(starAndX.toString(), Collections.emptySet(), matches(machine, twoFieldEvent("z", "2")));
                assertTrue(starAndX.toString(), machine.isEmpty());
            }
        }
    }

    @Test
    public void WHEN_RuleWithAnythingButWildcardOfStarAloneIsDeleted_THEN_MachineIsEmpty() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addPatternRule("r", Collections.singletonMap("a",
                    Collections.singletonList(Patterns.anythingButWildcard("*"))));
            assertFalse(machine.isEmpty());

            machine.deletePatternRule("r", Collections.singletonMap("a",
                    Collections.singletonList(Patterns.anythingButWildcard("*"))));

            assertEquals(Collections.emptySet(), matches(machine, "{\"a\": \"q\"}"));
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_RangesWithEqualBoundsAreNumbersAndAddresses_THEN_EachIsDeletedAsItWasAdded() throws Exception {
        final Range addresses = CIDR.cidr("192.0.2.0/24");
        final Map<String, List<Patterns>> addressRule =
                Collections.singletonMap("ip", Collections.singletonList(addresses));
        final Map<String, List<Patterns>> numberRule = Collections.singletonMap("n", Collections.singletonList(
                Range.between(addresses.bottom, addresses.openBottom, addresses.top, addresses.openTop)));
        assertEquals(addressRule.get("ip"), numberRule.get("n"));
        for (final boolean isAddressFirst : asList(true, false)) {
            for (final Machine machine : machinesWithBothReuseModes()) {
                machine.addPatternRule("r", isAddressFirst ? addressRule : numberRule);
                machine.addPatternRule("q", isAddressFirst ? numberRule : addressRule);
                final String context = "address first " + isAddressFirst;
                assertEquals(context, only(isAddressFirst ? "r" : "q"), matches(machine, "{\"ip\": \"192.0.2.150\"}"));
                assertEquals(context, Collections.emptySet(), matches(machine, "{\"ip\": \"198.51.100.4\"}"));

                machine.deletePatternRule(isAddressFirst ? "r" : "q", addressRule);

                assertEquals(context, Collections.emptySet(), matches(machine, "{\"ip\": \"192.0.2.150\"}"));
                assertFalse(context, machine.isEmpty());
                machine.deletePatternRule(isAddressFirst ? "q" : "r", numberRule);
                assertTrue(context, machine.isEmpty());
            }
        }
    }

    @Test
    public void WHEN_DeleteNamesAddressRangeAndNumberRangeWithEqualBounds_THEN_RuleWithOneOfThemIsDeleted()
            throws Exception {
        final Range addresses = CIDR.cidr("192.0.2.0/24");
        final Range numbers = Range.between(addresses.bottom, addresses.openBottom, addresses.top, addresses.openTop);
        final List<Patterns> addressFirst = asList(addresses, numbers);
        final List<Patterns> numberFirst = asList(numbers, addresses);
        for (final Patterns added : addressFirst) {
            for (final List<Patterns> both : asList(addressFirst, numberFirst)) {
                for (final Machine machine : machinesWithBothReuseModes()) {
                    final String context = "added " + added + ", deleted " + both;
                    machine.addPatternRule("r", Collections.singletonMap("ip", Collections.singletonList(added)));
                    assertFalse(context, machine.isEmpty());

                    machine.deletePatternRule("r", Collections.singletonMap("ip", both));

                    assertEquals(context, Collections.emptySet(), matches(machine, "{\"ip\": \"192.0.2.150\"}"));
                    assertTrue(context, machine.isEmpty());
                }
            }
        }
    }

    @Test
    public void WHEN_DeleteNamesPartOfRuleWithAddressRangesBesideNumberRangesWithEqualBounds_THEN_RestStillMatches()
            throws Exception {
        final Range first = CIDR.cidr("192.0.2.0/24");
        final Range second = CIDR.cidr("198.51.100.0/24");
        final Map<String, List<Patterns>> numberRule = Collections.singletonMap("n", asList(
                Range.between(first.bottom, first.openBottom, first.top, first.openTop),
                Range.between(second.bottom, second.openBottom, second.top, second.openTop)));
        final List<Patterns> one = Collections.singletonList(Patterns.exactMatch("\"1\""));
        final List<Patterns> oneAndTwo = asList(Patterns.exactMatch("\"1\""), Patterns.exactMatch("\"2\""));
        final Map<String, List<Patterns>> addressRule = new HashMap<>();
        addressRule.put("ip", asList(first, second));
        addressRule.put("k", oneAndTwo);
        final Map<String, List<Patterns>> part = new HashMap<>();
        part.put("ip", Collections.singletonList(first));
        part.put("k", one);
        for (final boolean isNumberRuleFirst : asList(true, false)) {
            for (final Machine machine : machinesWithBothReuseModes()) {
                final String context = "number rule first " + isNumberRuleFirst;
                machine.addPatternRule(isNumberRuleFirst ? "q" : "r", isNumberRuleFirst ? numberRule : addressRule);
                machine.addPatternRule(isNumberRuleFirst ? "r" : "q", isNumberRuleFirst ? addressRule : numberRule);

                machine.deletePatternRule("r", part);

                assertEquals(context, Collections.emptySet(),
                        matches(machine, "{\"ip\": \"192.0.2.150\", \"k\": \"1\"}"));
                assertEquals(context, only("r"), matches(machine, "{\"ip\": \"192.0.2.150\", \"k\": \"2\"}"));
                assertEquals(context, only("r"), matches(machine, "{\"ip\": \"198.51.100.4\", \"k\": \"1\"}"));
                assertEquals(context, only("r"), matches(machine, "{\"ip\": \"198.51.100.4\", \"k\": \"2\"}"));
                machine.deletePatternRule("r", addressRule);
                machine.deletePatternRule("q", numberRule);
                assertTrue(context, machine.isEmpty());
            }
        }
    }

    @Test
    public void WHEN_AddThatHoldsSubRulesTakesLastSubRuleOffNameState_THEN_FieldsOfThatNameStateAreReleased()
            throws Exception {
        final String wildcardOrV = "{\"a\": [{\"wildcard\": \"x*y\"}, \"v\"], ";
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", "{\"a\": [\"v\"], \"b\": [\"1\"]}");
            machine.addRule("r", wildcardOrV + "\"b\": [\"2\"]}");

            // Without additional NameState reuse the wildcard leads this add to a NameState of its own. The
            // sub-rule of the second add is removed, and nothing is left behind the NameState of its wildcard.
            machine.addRule("r", wildcardOrV + "\"b\": [\"1\", \"2\"]}");

            for (final List<String> combination : CartesianProduct.of(asList(asList("xzy", "v"), asList("1", "2")))) {
                assertEquals(combination.toString(), only("r"),
                        matches(machine, twoFieldEvent(combination.get(0), combination.get(1))));
            }
            machine.deleteRule("r", wildcardOrV + "\"b\": [\"1\", \"2\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_RuleHasMostFieldsThatRuleMayHave_THEN_AddAndDeleteTakeItAndRefuseOneFieldMore()
            throws Exception {
        final String rule = "{" + fieldsOfRule(MAXIMUM_RULE_SIZE) + "}";
        final String ruleWithOneFieldMore = "{" + fieldsOfRule(MAXIMUM_RULE_SIZE + 1) + "}";
        final String event = rule.replace("[\"v\"]", "\"v\"");
        final Map<String, List<String>> mapWithOneFieldMore = new HashMap<>();
        for (int i = 0; i <= MAXIMUM_RULE_SIZE; i++) {
            mapWithOneFieldMore.put("f" + i, Collections.singletonList("v"));
        }
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", rule);
            assertEquals(only("r"), matches(machine, event));
            assertSizeIsRefused("add", "r", () -> machine.addRule("r", ruleWithOneFieldMore));
            assertSizeIsRefused("delete", "r", () -> machine.deleteRule("r", ruleWithOneFieldMore));
            assertSizeIsRefused("delete of a map", "r", () -> machine.deleteRule("r", mapWithOneFieldMore));
            assertEquals(only("r"), matches(machine, event));

            machine.deleteRule("r", rule);
            assertEquals(Collections.emptySet(), matches(machine, event));
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_OrDeleteHasBranchThatIsRefused_THEN_DeleteThrowsAndMachineIsUnchanged()
            throws Exception {
        final String refused = "{" + fieldsOfRule(MAXIMUM_RULE_SIZE + 1) + "}";
        final String valid = "{\"a\": [\"x\"]}";
        for (final boolean isValidFirst : asList(true, false)) {
            final String delete =
                    "{\"$or\": [" + (isValidFirst ? valid + ", " + refused : refused + ", " + valid) + "]}";
            for (final String form : asList("String", "Reader", "InputStream")) {
                final Machine machine = new Machine();
                machine.addRule("r", "{\"a\": [\"x\", \"y\"]}");
                final int objectCount = machine.approximateObjectCount(MAX_OBJECT_COUNT);
                final String context = (isValidFirst ? "valid branch first, " : "refused branch first, ") + form;
                assertSizeIsRefused(context, "r", () -> deleteRuleAs(form, machine, "r", delete));
                assertEquals(context, objectCount, machine.approximateObjectCount(MAX_OBJECT_COUNT));
                assertEquals(context, only("r"), matches(machine, "{\"a\": \"x\"}"));
                assertEquals(context, only("r"), matches(machine, "{\"a\": \"y\"}"));
            }
        }
    }

    private static String fieldsOfRule(final int count) {
        final List<String> fields = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            fields.add("\"f" + i + "\": [\"v\"]");
        }
        return String.join(", ", fields);
    }

    private static void assertSizeIsRefused(final String context, final String name, final ThrowingRunnable call) {
        assertEquals(context, "Size of rule '" + name + "' exceeds max value of " + MAXIMUM_RULE_SIZE,
                assertThrows(context, RuntimeException.class, call).getMessage());
    }

    private static void deleteRuleAs(final String form, final Machine machine, final String name, final String json)
            throws Exception {
        if ("String".equals(form)) {
            machine.deleteRule(name, json);
        } else if ("Reader".equals(form)) {
            machine.deleteRule(name, new StringReader(json));
        } else {
            machine.deleteRule(name, new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
        }
    }

    @Test
    public void WHEN_RuleIsDeletedAsJson_THEN_DeletePatternRuleIsCalledOnceForEachAlternative() throws Exception {
        final String plain = "{\"a\": [\"x\"]}";
        final String or = "{\"$or\": [{\"a\": [\"x\"]}, {\"b\": [\"y\"]}]}";
        final String oversized = "{" + fieldsOfRule(MAXIMUM_RULE_SIZE + 1) + "}";
        for (final String form : asList("String", "Reader", "InputStream")) {
            final List<Map<String, List<Patterns>>> calls = new ArrayList<>();
            final List<Boolean> isLockHeldAtCall = new ArrayList<>();
            final Machine machine = new Machine() {
                @Override
                public void deletePatternRule(final String name, final Map<String, List<Patterns>> namevals) {
                    calls.add(namevals);
                    isLockHeldAtCall.add(Thread.holdsLock(this));
                    super.deletePatternRule(name, namevals);
                }
            };
            machine.addRule("r", plain);
            machine.addRule("s", or);

            for (final boolean isOversizedFirst : asList(false, true)) {
                final String refused =
                        "{\"$or\": [" + (isOversizedFirst ? oversized + ", " + plain : plain + ", " + oversized) + "]}";
                final String context = form + (isOversizedFirst ? ", oversized first" : ", oversized second");
                assertSizeIsRefused(context, "s", () -> deleteRuleAs(form, machine, "s", refused));
                assertEquals(context, Collections.emptyList(), calls);
            }
            deleteRuleAs(form, machine, "r", plain);
            assertEquals(form, 1, calls.size());
            assertEquals(form, Collections.singleton("a"), calls.get(0).keySet());
            deleteRuleAs(form, machine, "s", or);
            assertEquals(form, 3, calls.size());
            assertEquals(form, Collections.singleton("a"), calls.get(1).keySet());
            assertEquals(form, Collections.singleton("b"), calls.get(2).keySet());
            // As from an add: an override that takes a lock of its own takes it before the machine's on every path.
            assertEquals(form, asList(false, false, false), isLockHeldAtCall);
            assertTrue(form, machine.isEmpty());
        }
    }

    @Test
    public void WHEN_SubclassDoesNotDeleteInDeletePatternRule_THEN_DeleteOfJsonKeepsRule() throws Exception {
        final String or = "{\"$or\": [{\"a\": [\"x\"]}, {\"b\": [\"y\"]}]}";
        for (final String form : asList("String", "Reader", "InputStream")) {
            final List<Map<String, List<Patterns>>> calls = new ArrayList<>();
            final Machine machine = new Machine() {
                @Override
                public void deletePatternRule(final String name, final Map<String, List<Patterns>> namevals) {
                    calls.add(namevals);
                }
            };
            machine.addRule("r", or);

            deleteRuleAs(form, machine, "r", or);

            assertEquals(form, 2, calls.size());
            assertEquals(form, only("r"), matches(machine, "{\"a\": \"x\"}"));
            assertEquals(form, only("r"), matches(machine, "{\"b\": \"y\"}"));
        }
    }

    @Test
    public void WHEN_DeletePatternRuleTakesSubRuleOffNameState_THEN_LockOfMachineIsHeld() throws Exception {
        final Patterns x = Patterns.exactMatch("\"x\"");
        for (final Machine machine : machinesWithBothReuseModes()) {
            final List<Boolean> isLockHeldAtChange = new ArrayList<>();
            final NameState nameStateOfX = new NameState() {
                @Override
                boolean deleteSubRule(final SubRuleContext subRuleId, final Patterns pattern,
                                      final boolean isTerminal) {
                    isLockHeldAtChange.add(Thread.holdsLock(machine));
                    return super.deleteSubRule(subRuleId, pattern, isTerminal);
                }
            };
            machine.addRule("q", "{\"a\": [\"z\"]}");
            assertSame(nameStateOfX, machine.getStartState().getTransitionOn("a").addPattern(x, nameStateOfX));
            machine.addRule("r", "{\"a\": [\"x\"]}");

            machine.deletePatternRule("r", Collections.singletonMap("a", Collections.singletonList(x)));

            assertFalse(isLockHeldAtChange.isEmpty());
            assertFalse(isLockHeldAtChange.contains(false));
            assertEquals(Collections.emptySet(), matches(machine, "{\"a\": \"x\"}"));
            machine.deleteRule("q", "{\"a\": [\"z\"]}");
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteHasNullPatternBehindPatternOfRule_THEN_DeleteThrowsAndMachineIsUnchanged()
            throws Exception {
        final List<Patterns> x = Collections.singletonList(Patterns.exactMatch("\"x\""));
        final List<Patterns> xAndNull = asList(Patterns.exactMatch("\"x\""), null);
        final List<Patterns> one = Collections.singletonList(Patterns.exactMatch("\"1\""));
        final List<Patterns> oneAndNull = asList(Patterns.exactMatch("\"1\""), null);
        final List<Map<String, List<Patterns>>> deletes = asList(Collections.singletonMap("a", xAndNull),
                twoFieldPatternRule(xAndNull, one), twoFieldPatternRule(x, oneAndNull));
        for (int i = 0; i < deletes.size(); i++) {
            final String rule = i == 0 ? "{\"a\": [\"x\", \"y\"]}" : TWO_FIELD_RULE;
            for (final Machine machine : machinesWithBothReuseModes()) {
                machine.addRule("r", rule);
                final int objectCount = machine.approximateObjectCount(MAX_OBJECT_COUNT);
                final String context = "delete " + i;

                try {
                    machine.deletePatternRule("r", deletes.get(i));
                    fail(context + ": expected NullPointerException");
                } catch (NullPointerException expected) {
                    // The delete looks for the sub-rules of every pattern before it changes one.
                }

                assertEquals(context, objectCount, machine.approximateObjectCount(MAX_OBJECT_COUNT));
                for (final List<String> combination : CartesianProduct.of(asList(asList("x", "y"), asList("1", "2")))) {
                    assertEquals(context + " " + combination, only("r"),
                            matches(machine, twoFieldEvent(combination.get(0), combination.get(1))));
                }
                machine.deleteRule("r", rule);
                assertTrue(context, machine.isEmpty());
            }
        }
    }

    @Test
    public void WHEN_DeleteCannotLookUpPatternWhereNoSubRuleOfNameLeads_THEN_DeleteReturnsAndNothingChanges()
            throws Exception {
        final List<Patterns> x = Collections.singletonList(Patterns.exactMatch("\"x\""));
        final List<Patterns> unparsable = Collections.singletonList(Patterns.wildcardMatch("a**b"));
        final Map<String, List<Patterns>> withNullList = new HashMap<>();
        withNullList.put("a", x);
        withNullList.put("b", null);
        final List<Map<String, List<Patterns>>> deletes = asList(withNullList,
                twoFieldPatternRule(x, asList(Patterns.exactMatch("\"1\""), null)), twoFieldPatternRule(x, unparsable));
        for (int i = 0; i < deletes.size(); i++) {
            for (final Machine machine : machinesWithBothReuseModes()) {
                final String context = "delete " + i;
                // Only the sub-rule of q is on the transition of a=x, so no delete under another name reads the
                // patterns of b.
                machine.addRule("r", "{\"a\": [\"y\"], \"b\": [\"1\"]}");
                machine.addRule("q", "{\"a\": [\"x\"], \"b\": [\"1\"]}");
                final int objectCount = machine.approximateObjectCount(MAX_OBJECT_COUNT);

                machine.deletePatternRule("r", deletes.get(i));
                machine.deletePatternRule("never added", deletes.get(i));
                machine.deletePatternRule(null, deletes.get(i));

                assertEquals(context, objectCount, machine.approximateObjectCount(MAX_OBJECT_COUNT));
                assertEquals(context, only("q"), matches(machine, twoFieldEvent("x", "1")));
                assertEquals(context, only("r"), matches(machine, twoFieldEvent("y", "1")));
            }
        }
    }

    @Test
    public void WHEN_AnyPartOfAnyRuleOfThreeFieldsIsDeleted_THEN_ExactlyTheNamedCombinationsStopMatching()
            throws Exception {
        final List<String> keys = asList("a", "b", "c");
        final List<String> values = asList("\"1\"", "\"2\"", "\"3\"");
        // The 343 rules that give each key one, two or three of the values, each as a mask of its values for
        // each key, and the 27 events with one value for each key.
        final List<int[]> masks = new ArrayList<>();
        final List<Map<String, List<String>>> rules = new ArrayList<>();
        for (int a = 1; a < 8; a++) {
            for (int b = 1; b < 8; b++) {
                for (int c = 1; c < 8; c++) {
                    final int[] mask = {a, b, c};
                    final Map<String, List<String>> rule = new HashMap<>();
                    for (int k = 0; k < keys.size(); k++) {
                        final List<String> valuesOfKey = new ArrayList<>();
                        for (int v = 0; v < values.size(); v++) {
                            if ((mask[k] & 1 << v) != 0) {
                                valuesOfKey.add(values.get(v));
                            }
                        }
                        rule.put(keys.get(k), valuesOfKey);
                    }
                    masks.add(mask);
                    rules.add(rule);
                }
            }
        }
        final List<int[]> eventValues = new ArrayList<>();
        final List<String> events = new ArrayList<>();
        for (int a = 0; a < 3; a++) {
            for (int b = 0; b < 3; b++) {
                for (int c = 0; c < 3; c++) {
                    eventValues.add(new int[] {a, b, c});
                    events.add("{\"a\": " + values.get(a) + ", \"b\": " + values.get(b) + ", \"c\": "
                            + values.get(c) + "}");
                }
            }
        }
        for (final boolean isReuse : asList(false, true)) {
            for (int added = 0; added < rules.size(); added++) {
                for (int deleted = 0; deleted < rules.size(); deleted++) {
                    final Machine machine = Machine.builder().withAdditionalNameStateReuse(isReuse).build();
                    machine.addRule("r", rules.get(added));
                    machine.deleteRule("r", rules.get(deleted));
                    int keptCombinations = 0;
                    for (int e = 0; e < events.size(); e++) {
                        boolean isAdded = true;
                        boolean isDeleted = true;
                        for (int k = 0; k < keys.size(); k++) {
                            isAdded &= (masks.get(added)[k] & 1 << eventValues.get(e)[k]) != 0;
                            isDeleted &= (masks.get(deleted)[k] & 1 << eventValues.get(e)[k]) != 0;
                        }
                        if ((isAdded && !isDeleted) != !machine.rulesForJSONEvent(events.get(e)).isEmpty()) {
                            fail("reuse " + isReuse + ", add " + rules.get(added) + ", delete " + rules.get(deleted)
                                    + ", event " + events.get(e) + ": " + machine.rulesForJSONEvent(events.get(e)));
                        }
                        if (isAdded && !isDeleted) {
                            keptCombinations++;
                        }
                    }
                    // No two sub-rules hold the same combination: together they hold as many as are kept.
                    final SubRuleContext.Generator generator = machine.getSubRuleContextGenerator();
                    int combinationsOfSubRules = 0;
                    for (final SubRuleContext subRuleId : generator.liveIdsOfName("r")) {
                        int combinations = 1;
                        for (int k = 0; k < keys.size(); k++) {
                            combinations *= generator.getPatterns(subRuleId, k).size();
                        }
                        combinationsOfSubRules += combinations;
                    }
                    if (combinationsOfSubRules != keptCombinations) {
                        fail("reuse " + isReuse + ", add " + rules.get(added) + ", delete " + rules.get(deleted)
                                + ": the sub-rules hold " + combinationsOfSubRules + " combinations, and "
                                + keptCombinations + " are kept");
                    }
                    machine.deleteRule("r", rules.get(added));
                    if (!machine.isEmpty()) {
                        fail("reuse " + isReuse + ", add " + rules.get(added) + ", delete " + rules.get(deleted)
                                + ": not empty after the delete of the whole rule");
                    }
                }
            }
        }
    }

    // A match takes no lock, so a call on another thread can change the machine between two steps of the match.
    // This NameState makes such a call on the matching thread, at one point of the match: the first time that it is
    // asked for the matcher of a field, which is after the match took the sub-rules that led to it as its
    // candidates and before the match reads the next field.
    private static final class CallDuringMatchNameState extends NameState {
        private Runnable callAtNextField;

        @Override
        ByteMachine getTransitionOn(final String token) {
            final Runnable call = callAtNextField;
            if (call != null) {
                callAtNextField = null;
                call.run();
            }
            return super.getTransitionOn(token);
        }
    }

    @Test
    public void WHEN_DeleteEmptiesSetThatMatchHoldsAsCandidates_THEN_MatchReturnsNoRuleThatEventDoesNotMatch()
            throws Exception {
        // In each case only w has the value x of a, and the event has x with u's values of the other fields: no
        // rule matches it. With two fields the emptied set is met where the rules of a last field are collected,
        // with three where the candidates of the next field are chosen.
        final String[][] cases = {
                {"{\"a\": [\"y\"], \"b\": [\"3\"]}", "{\"a\": [\"x\"], \"b\": [\"1\"]}",
                        "{\"a\": \"x\", \"b\": \"3\"}", "{\"a\": \"y\", \"b\": \"3\"}"},
                {"{\"a\": [\"y\"], \"b\": [\"1\"], \"c\": [\"7\"]}",
                        "{\"a\": [\"x\"], \"b\": [\"1\"], \"c\": [\"8\"]}",
                        "{\"a\": \"x\", \"b\": \"1\", \"c\": \"7\"}", "{\"a\": \"y\", \"b\": \"1\", \"c\": \"7\"}"}};
        for (final String[] rulesAndEvents : cases) {
            final String u = rulesAndEvents[0];
            final String w = rulesAndEvents[1];
            final String eventOfNoRule = rulesAndEvents[2];
            final String eventOfU = rulesAndEvents[3];
            for (final String matcher : asList("structured", "not structured", "deprecated")) {
                // With additional NameState reuse every value of a leads to one NameState, which is given here.
                final Machine machine = Machine.builder().withAdditionalNameStateReuse(true)
                        .withStructuredMatching(!"not structured".equals(matcher)).build();
                final CallDuringMatchNameState nameStateOfA = new CallDuringMatchNameState();
                machine.getStartState().addNextNameState("a", nameStateOfA);
                machine.addRule("u", u);
                machine.addRule("w", w);
                final String context = matcher + ", " + w;
                assertEquals(context, Collections.emptyList(), rulesFor(machine, matcher, eventOfNoRule));

                // The delete names every pattern of w's one sub-rule, and takes it out of its sets in place.
                nameStateOfA.callAtNextField = () -> {
                    try {
                        machine.deleteRule("w", w);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                };
                final List<String> matched = rulesFor(machine, matcher, eventOfNoRule);

                assertNull(context, nameStateOfA.callAtNextField);
                assertEquals(context, Collections.emptyList(), matched);
                assertEquals(context, Collections.singletonList("u"), rulesFor(machine, matcher, eventOfU));
                machine.deleteRule("u", u);
                assertTrue(context, machine.isEmpty());
            }
        }
    }

    @Test
    public void WHEN_DeleteOfOnePatternLeavesByteMachineOfFieldEmpty_THEN_DeleteOfRuleReturnsInEachOrderOfItsList() {
        // The delete of one of the two patterns leaves the ByteMachine of the field empty. The delete of the rule then
        // has no ByteMachine to take the other one out of.
        final Patterns[] added = {Patterns.wildcardMatch("1*"), Patterns.exactMatch("10")};
        for (final Patterns[] deleted : generateAllPermutations(added.clone())) {
            for (int i = 0; i < FRESH_MACHINES_FOR_HASH_ORDER; i++) {
                for (final Machine machine : machinesWithBothReuseModes()) {
                    machine.addPatternRule("r", Collections.singletonMap("c", asList(added)));

                    machine.deletePatternRule("r", Collections.singletonMap("c", asList(deleted)));

                    assertTrue(asList(deleted).toString(), machine.isEmpty());
                }
            }
        }
    }

    @Test
    public void WHEN_DeleteListsPatternsOfFieldInAnOrder_THEN_ByteMachineLosesThemInThatOrderOnEveryMachine() {
        // What the ByteMachine of field b holds after it lost these three patterns can depend on the order in which
        // it lost them. The rule name has the three patterns from one add, and from two adds, so that one delete
        // takes them from two sub-rules.
        final Patterns wildcardWithoutQuotes = Patterns.wildcardMatch("*0");
        final Patterns wildcardWithQuotes = Patterns.wildcardMatch("\"*0*\"");
        final Patterns block = CIDR.cidr("192.168.0.0/16");
        final Patterns[] patternsOfB = {wildcardWithoutQuotes, wildcardWithQuotes, block};
        final List<List<List<Patterns>>> addsOfB = new ArrayList<>();
        addsOfB.add(Collections.singletonList(asList(patternsOfB)));
        addsOfB.add(asList(asList(wildcardWithoutQuotes, wildcardWithQuotes), Collections.singletonList(block)));
        addsOfB.add(asList(Collections.singletonList(block), asList(wildcardWithoutQuotes, wildcardWithQuotes)));
        for (final List<List<Patterns>> adds : addsOfB) {
            for (final Patterns[] deletedOfB : generateAllPermutations(patternsOfB.clone())) {
                final String context = adds + ", " + asList(deletedOfB);
                final boolean isBlockBeforeWildcard =
                        asList(deletedOfB).indexOf(block) < asList(deletedOfB).indexOf(wildcardWithoutQuotes);
                Boolean isEmptyOnFirstMachine = null;
                for (int i = 0; i < FRESH_MACHINES_FOR_HASH_ORDER; i++) {
                    final Machine machine = new Machine();
                    for (final List<Patterns> patternsOfAdd : adds) {
                        machine.addPatternRule("r", ruleOfAddressAndB(patternsOfAdd));
                    }

                    machine.deletePatternRule("r", ruleOfAddressAndB(asList(deletedOfB)));

                    if (isEmptyOnFirstMachine == null) {
                        isEmptyOnFirstMachine = machine.isEmpty();
                    }
                    assertEquals(context, isEmptyOnFirstMachine, machine.isEmpty());
                    if (isBlockBeforeWildcard) {
                        assertTrue(context, machine.isEmpty());
                    }
                }
            }
        }
    }

    @Test
    public void WHEN_DeleteListsPatternsOfFirstFieldInAnOrder_THEN_ByteMachineLosesThemInThatOrderOnEveryMachine() {
        // As above, with the three patterns on the first field of the rule and one pattern on its last field.
        final Patterns wildcardWithoutQuotes = Patterns.wildcardMatch("*0");
        final Patterns wildcardWithQuotes = Patterns.wildcardMatch("\"*0*\"");
        final Patterns block = CIDR.cidr("192.168.0.0/16");
        final Patterns[] patternsOfA = {wildcardWithoutQuotes, wildcardWithQuotes, block};
        for (final Patterns[] deletedOfA : generateAllPermutations(patternsOfA.clone())) {
            final String context = asList(deletedOfA).toString();
            final boolean isBlockBeforeWildcard =
                    asList(deletedOfA).indexOf(block) < asList(deletedOfA).indexOf(wildcardWithoutQuotes);
            Boolean isEmptyOnFirstMachine = null;
            for (int i = 0; i < FRESH_MACHINES_FOR_HASH_ORDER; i++) {
                final Machine machine = new Machine();
                machine.addPatternRule("r", ruleOfAAndAddress(asList(patternsOfA)));

                machine.deletePatternRule("r", ruleOfAAndAddress(asList(deletedOfA)));

                if (isEmptyOnFirstMachine == null) {
                    isEmptyOnFirstMachine = machine.isEmpty();
                }
                assertEquals(context, isEmptyOnFirstMachine, machine.isEmpty());
                if (isBlockBeforeWildcard) {
                    assertTrue(context, machine.isEmpty());
                }
            }
        }
    }

    private static Map<String, List<Patterns>> ruleOfAAndAddress(final List<Patterns> patternsOfA) {
        return twoFieldPatternRule(patternsOfA, Collections.singletonList(CIDR.cidr("2001:db8::/32")));
    }

    @Test
    public void WHEN_DeleteListsPatternsOfField_THEN_ItsByteMachineIsAskedToDeleteThemInOrderOfList() throws Exception {
        // The ByteMachine of the first field of the rule records what it is asked to delete. The rule name has the
        // three patterns from three adds, so one delete takes them from three sub-rules. The ranges are a number
        // range and an address range with other bounds, and then with equal bounds, which are equal patterns.
        final Range addresses = CIDR.cidr("192.0.2.0/24");
        final Patterns other = Patterns.exactMatch("\"q\"");
        for (final Range numbers : asList(Range.greaterThan("4"),
                Range.between(addresses.bottom, addresses.openBottom, addresses.top, addresses.openTop))) {
            final Patterns[] patternsOfIp = {numbers, other, addresses};
            for (final Patterns[] deletedOfIp : generateAllPermutations(patternsOfIp.clone())) {
                final Machine machine = new Machine();
                // A rule that no delete names keeps the ByteMachine in its NameState.
                machine.addRule("kept", "{\"ip\": [\"kept\"]}");
                machine.addPatternRule("r", ruleOfIpAndK(Collections.singletonList(numbers), "\"a\""));
                machine.addPatternRule("r", ruleOfIpAndK(Collections.singletonList(other), "\"b\""));
                machine.addPatternRule("r", ruleOfIpAndK(Collections.singletonList(addresses), "\"c\""));
                final RecordingByteMachine recorder = recordDeletes(machine.getStartState(), "ip");

                machine.deletePatternRule("r", ruleOfIpAndK(asList(deletedOfIp), "\"a\"", "\"b\"", "\"c\""));

                // Ranges of the two kinds with equal bounds are equal, and their texts differ.
                assertEquals(asList(deletedOfIp).toString(), recorder.deleted.toString());
            }
        }
    }

    @Test
    public void WHEN_AddWidensSubRule_THEN_ByteMachineIsAskedToDeleteLeftPatternsInOrderOfAddsList() throws Exception {
        // The third add holds the second sub-rule of the name, which leaves the NameState that the wildcard led it
        // to. The ByteMachine of field b in that NameState records what it is asked to delete.
        final String withWildcard = "{\"a\": [{\"wildcard\": \"x*y\"}, \"v\"], ";
        for (final List<String> order : asList(asList("4", "3", "2"), asList("2", "4", "3"), asList("3", "2", "4"))) {
            final Machine machine = new Machine();
            machine.addRule("r", "{\"a\": [\"v\"], \"b\": [\"1\"]}");
            machine.addRule("r", withWildcard + "\"b\": [\"2\", \"3\", \"4\"]}");
            final List<RecordingByteMachine> recorders = new ArrayList<>();
            for (final NameState nameState : machine.getStartState().getTransitionOn("a")
                    .findAllPatterns(Patterns.wildcardMatch("\"x*y\""))) {
                final RecordingByteMachine recorder = recordDeletes(nameState, "b");
                recorders.add(recorder);
            }
            assertEquals(1, recorders.size());
            final List<Patterns> expected = new ArrayList<>();
            final List<String> valuesOfB = new ArrayList<>(order);
            valuesOfB.add("1");
            for (final String value : order) {
                expected.add(Patterns.exactMatch('"' + value + '"'));
            }

            machine.addRule("r", withWildcard + "\"b\": " + jsonList(valuesOfB) + "}");

            assertEquals(order.toString(), expected, recorders.get(0).deleted);
            // The deleted patterns are the objects of the add's list, which the widened sub-rule now holds, and not
            // the equal objects of the sub-rule that left.
            final SubRuleContext.Generator generator = machine.getSubRuleContextGenerator();
            assertEquals(1, generator.liveIdsOfName("r").size());
            final List<Patterns> patternsOfB =
                    generator.getPatterns(generator.liveIdsOfName("r").iterator().next(), 1);
            for (int i = 0; i < order.size(); i++) {
                assertSame(order.toString(), patternsOfB.get(i), recorders.get(0).deleted.get(i));
            }
        }
    }

    // Stands in a NameState in the place of a ByteMachine, and records the patterns that it is asked to delete. It
    // does not hand a match on, so no test matches an event behind it.
    private static final class RecordingByteMachine extends ByteMachine {
        private final ByteMachine held;
        private final List<Patterns> deleted;

        // Recorders that get one list record into it in the order of the calls.
        RecordingByteMachine(final ByteMachine held, final List<Patterns> deleted) {
            this.held = held;
            this.deleted = deleted;
        }

        @Override
        NameState addPattern(final Patterns pattern, final NameState nameState) {
            return held.addPattern(pattern, nameState);
        }

        @Override
        Set<NameState> findAllPatterns(final Patterns pattern) {
            return held.findAllPatterns(pattern);
        }

        @Override
        void deletePattern(final Patterns pattern) {
            deleted.add(pattern);
            held.deletePattern(pattern);
        }

        @Override
        boolean isEmpty() {
            return held.isEmpty();
        }
    }

    private static RecordingByteMachine recordDeletes(final NameState state, final String key) {
        return recordDeletes(state, key, new ArrayList<>());
    }

    private static RecordingByteMachine recordDeletes(final NameState state, final String key,
                                                      final List<Patterns> deleted) {
        final RecordingByteMachine recorder = new RecordingByteMachine(state.getTransitionOn(key), deleted);
        state.addTransition(key, recorder);
        return recorder;
    }

    @Test
    public void WHEN_DeleteListsPatternsOfFieldBehindTwoNameStates_THEN_EachByteMachineIsAskedToDeleteThemInOrderOfList()
            throws Exception {
        // The two rules of the name differ in field a, so the three values of field b are in two ByteMachines.
        final String[] named = {"1", "2", "3"};
        for (final String[] listOfDelete : generateAllPermutations(named.clone())) {
            final Machine machine = new Machine();
            machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"1\", \"2\", \"3\"]}");
            machine.addRule("r", "{\"a\": [\"y\"], \"b\": [\"1\", \"2\", \"3\"]}");
            final ByteMachine byteMachineOfA = machine.getStartState().getTransitionOn("a");
            final Set<NameState> nameStates = new HashSet<>(byteMachineOfA.findAllPatterns(Patterns.exactMatch("\"x\"")));
            nameStates.addAll(byteMachineOfA.findAllPatterns(Patterns.exactMatch("\"y\"")));
            assertEquals(2, nameStates.size());
            final List<RecordingByteMachine> recorders = new ArrayList<>();
            for (final NameState nameState : nameStates) {
                recorders.add(recordDeletes(nameState, "b"));
            }
            final List<Patterns> expected = new ArrayList<>();
            for (final String value : listOfDelete) {
                expected.add(Patterns.exactMatch('"' + value + '"'));
            }

            machine.deleteRule("r", "{\"a\": [\"x\", \"y\"], \"b\": " + jsonList(asList(listOfDelete)) + "}");

            for (final RecordingByteMachine recorder : recorders) {
                assertEquals(asList(listOfDelete).toString(), expected, recorder.deleted);
            }
        }
    }

    @Test
    public void WHEN_DeleteListsAnythingButListsOfField_THEN_ItsByteMachineIsAskedToDeleteThemInOrderOfList() {
        final Patterns firstList = Patterns.anythingButWildcard(new LinkedHashSet<>(asList("*a*", "*b*")));
        final Patterns secondList = Patterns.anythingButPrefix(new LinkedHashSet<>(asList("c", "d")));
        final Patterns value = Patterns.exactMatch("\"q\"");
        final Patterns[] patternsOfA = {firstList, secondList, value};
        for (final Patterns[] deletedOfA : generateAllPermutations(patternsOfA.clone())) {
            final Machine machine = new Machine();
            // A rule that no delete names keeps the ByteMachine in its NameState.
            machine.addPatternRule("kept", Collections.singletonMap("a",
                    Collections.singletonList(Patterns.exactMatch("\"kept\""))));
            machine.addPatternRule("r", Collections.singletonMap("a", asList(patternsOfA)));
            final RecordingByteMachine recorder = recordDeletes(machine.getStartState(), "a");

            machine.deletePatternRule("r", Collections.singletonMap("a", asList(deletedOfA)));

            assertEquals(asList(deletedOfA).toString(), deletedOfA.length, recorder.deleted.size());
            for (int i = 0; i < deletedOfA.length; i++) {
                assertSame(asList(deletedOfA).toString(), deletedOfA[i], recorder.deleted.get(i));
            }
        }
    }

    @Test
    public void WHEN_DeleteNamesRuleOfThreeFields_THEN_PatternsOfEachLaterFieldAreDeletedFirst() throws Exception {
        final Machine machine = new Machine();
        final List<Patterns> deleted = new ArrayList<>();
        // A rule that no delete names keeps the ByteMachine of field a in its NameState.
        machine.addRule("kept", "{\"a\": [\"kept\"]}");
        machine.addRule("r", "{\"a\": [\"v\"], \"b\": [\"w\"], \"c\": [\"1\", \"2\"]}");
        final RecordingByteMachine recorderOfA = recordDeletes(machine.getStartState(), "a", deleted);
        final Set<NameState> nameStatesOfV = recorderOfA.findAllPatterns(Patterns.exactMatch("\"v\""));
        assertEquals(1, nameStatesOfV.size());
        final RecordingByteMachine recorderOfB = recordDeletes(nameStatesOfV.iterator().next(), "b", deleted);
        final Set<NameState> nameStatesOfW = recorderOfB.findAllPatterns(Patterns.exactMatch("\"w\""));
        assertEquals(1, nameStatesOfW.size());
        recordDeletes(nameStatesOfW.iterator().next(), "c", deleted);

        machine.deleteRule("r", "{\"a\": [\"v\"], \"b\": [\"w\"], \"c\": [\"2\", \"1\"]}");

        assertEquals(asList(Patterns.exactMatch("\"2\""), Patterns.exactMatch("\"1\""), Patterns.exactMatch("\"w\""),
                Patterns.exactMatch("\"v\"")), deleted);
    }

    @Test
    public void WHEN_DeleteOfPartReachesTwoSubRules_THEN_ByteMachineIsAskedToDeleteNamedPatternsInOrderOfList()
            throws Exception {
        // Each of the two sub-rules of the name keeps a value of field a that the delete does not name.
        final String[] named = {"1", "2", "3"};
        for (final String[] listOfDelete : generateAllPermutations(named.clone())) {
            final Machine machine = new Machine();
            machine.addRule("r", "{\"a\": [\"1\", \"2\", \"kept1\"], \"b\": [\"x\"]}");
            machine.addRule("r", "{\"a\": [\"3\", \"kept2\"], \"b\": [\"x\"]}");
            final RecordingByteMachine recorder = recordDeletes(machine.getStartState(), "a");
            final List<Patterns> expected = new ArrayList<>();
            for (final String value : listOfDelete) {
                expected.add(Patterns.exactMatch('"' + value + '"'));
            }

            machine.deleteRule("r", "{\"a\": " + jsonList(asList(listOfDelete)) + ", \"b\": [\"x\"]}");

            assertEquals(2, machine.getSubRuleContextGenerator().getSubRuleCount());
            assertEquals(asList(listOfDelete).toString(), expected, recorder.deleted);
        }
    }

    @Test
    public void WHEN_DeletedPatternLeadsToTwoNameStates_THEN_ItsByteMachineIsAskedToDeleteItOnce() throws Exception {
        // On the default builder a wildcard that is added again leads to a second NameState, so it has two
        // transitions from the start state.
        final String wildcard = "{\"wildcard\": \"x*y\"}";
        final Machine machine = new Machine();
        // A rule that no delete names keeps the ByteMachine in its NameState.
        machine.addRule("kept", "{\"a\": [\"kept\"]}");
        machine.addRule("r", "{\"a\": [" + wildcard + "], \"b\": [\"1\"]}");
        machine.addRule("r", "{\"a\": [" + wildcard + "], \"b\": [\"2\"]}");
        final RecordingByteMachine recorder = recordDeletes(machine.getStartState(), "a");
        assertEquals(2, recorder.findAllPatterns(Patterns.wildcardMatch("\"x*y\"")).size());

        machine.deleteRule("r", "{\"a\": [" + wildcard + "], \"b\": [\"1\", \"2\"]}");

        assertEquals(Collections.singletonList(Patterns.wildcardMatch("\"x*y\"")), recorder.deleted);
    }

    @Test
    public void WHEN_DeleteListsPatternEqualToOneOfAdd_THEN_ByteMachineIsAskedToDeletePatternOfDeletesList()
            throws Exception {
        // Two anything-but patterns with equal sets of values are equal patterns and two objects.
        final Patterns added = Patterns.anythingButWildcard(new HashSet<>(asList("*aa*", "*a*")));
        final Patterns deleted = Patterns.anythingButWildcard(new HashSet<>(asList("*aa*", "*a*")));
        final Patterns other = Patterns.exactMatch("\"x\"");
        // The first delete takes the whole sub-rule, the second one a part of its patterns.
        for (final List<Patterns> addedOfA : asList(Collections.singletonList(added), asList(added, other))) {
            final Machine machine = new Machine();
            // A rule that no delete names keeps the ByteMachine in its NameState.
            machine.addRule("kept", "{\"a\": [\"kept\"]}");
            machine.addPatternRule("r", ruleOfAAndAddress(addedOfA));
            final RecordingByteMachine recorder = recordDeletes(machine.getStartState(), "a");
            final Patterns equalCopy = (Patterns) deleted.clone();

            machine.deletePatternRule("r", ruleOfAAndAddress(asList(deleted, equalCopy)));

            assertEquals(1, recorder.deleted.size());
            assertSame(deleted, recorder.deleted.get(0));
        }
    }

    @Test
    public void WHEN_RulesOfNameHoldAnythingButListInTwoOrders_THEN_DeletesWithTextsOfAddsEmptyMachine()
            throws Exception {
        final String first = "{\"c\": [" + ANYTHING_BUT_IN_FIRST_ORDER + ", \"x\"]}";
        final String second = "{\"c\": [" + ANYTHING_BUT_IN_SECOND_ORDER + ", \"y\"]}";
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", first);
            machine.addRule("r", second);

            machine.deleteRule("r", second);
            assertEquals(only("r"), matches(machine, "{\"c\": \"x\"}"));
            assertEquals(Collections.emptySet(), matches(machine, "{\"c\": \"y\"}"));

            machine.deleteRule("r", first);
            assertTrue(machine.isEmpty());
        }
    }

    private static final String ANYTHING_BUT_IN_FIRST_ORDER =
            "{\"anything-but\": {\"wildcard\": [\"*aa*\", \"*a*\"]}}";
    private static final String ANYTHING_BUT_IN_SECOND_ORDER =
            "{\"anything-but\": {\"wildcard\": [\"*a*\", \"*aa*\"]}}";

    @Test
    public void WHEN_AnythingButListComesAsTextInTwoOrders_THEN_ItsPatternsHoldEqualValuesInTwoOrders()
            throws Exception {
        // The compiler collects the values of such a list in a HashSet, so two orders of the text give two orders of
        // the values only for some strings. The tests with these two texts rest on it.
        final List<String> first = valuesOfAnythingButList(ANYTHING_BUT_IN_FIRST_ORDER);
        final List<String> second = valuesOfAnythingButList(ANYTHING_BUT_IN_SECOND_ORDER);
        assertEquals(new HashSet<>(first), new HashSet<>(second));
        assertFalse(first + ", " + second, first.equals(second));
    }

    private static List<String> valuesOfAnythingButList(final String list) throws Exception {
        final Patterns pattern = JsonRuleCompiler.compile("{\"c\": [" + list + "]}").get(0).get("c").get(0);
        return new ArrayList<>(((AnythingButValuesSet) pattern).getValues());
    }

    @Test
    public void WHEN_DeleteListsAnythingButListOfSecondFieldInOtherOrderThanAdd_THEN_MachineIsEmpty()
            throws Exception {
        final String added = "{\"a\": [\"k\"], \"c\": [" + ANYTHING_BUT_IN_FIRST_ORDER + "]}";
        final String deleted = "{\"a\": [\"k\"], \"c\": [" + ANYTHING_BUT_IN_SECOND_ORDER + "]}";
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", added);

            machine.deleteRule("r", deleted);

            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_RulesOfNameHoldAnythingButListOfSecondFieldInTwoOrders_THEN_DeletesOfBothEmptyMachine()
            throws Exception {
        final String first = "{\"a\": [\"k\"], \"c\": [" + ANYTHING_BUT_IN_FIRST_ORDER + ", \"x\"]}";
        final String second = "{\"a\": [\"k\"], \"c\": [" + ANYTHING_BUT_IN_SECOND_ORDER + ", \"y\"]}";
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", first);
            machine.addRule("r", second);

            machine.deleteRule("r", second);
            assertEquals(Collections.singleton("r"), matches(machine, "{\"a\": \"k\", \"c\": \"x\"}"));
            assertEquals(Collections.emptySet(), matches(machine, "{\"a\": \"k\", \"c\": \"y\"}"));

            machine.deleteRule("r", first);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_AddRemovesSubRuleThatHoldsAnythingButListInOtherOrder_THEN_DeleteOfRuleEmptiesMachine()
            throws Exception {
        // The third add holds the second sub-rule of the name, which leaves the NameState that the wildcard led it
        // to. The ByteMachine of field b in that NameState holds the list of the second add, and the third add
        // brings an equal list with its values in the other order. The test runs one order of the lists: the third
        // add and the delete hold the list in the second order.
        final String withWildcard = "{\"a\": [{\"wildcard\": \"x*y\"}, \"v\"], ";
        final String third = withWildcard + "\"b\": [" + ANYTHING_BUT_IN_SECOND_ORDER + ", \"2\", \"1\"]}";
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", "{\"a\": [\"v\"], \"b\": [\"1\"]}");
            machine.addRule("r", withWildcard + "\"b\": [" + ANYTHING_BUT_IN_FIRST_ORDER + ", \"2\"]}");

            machine.addRule("r", third);
            assertEquals(Collections.singleton("r"), matches(machine, "{\"a\": \"xzy\", \"b\": \"1\"}"));

            machine.deleteRule("r", third);
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_DeleteListsPartOfPatternsOfField_THEN_ItsByteMachineIsAskedToDeleteThemInOrderOfList() {
        // The sub-rule stays, with the pattern of field a that the delete does not name, and leaves the
        // transitions of the three that it names.
        final Patterns wildcardWithoutQuotes = Patterns.wildcardMatch("*0");
        final Patterns wildcardWithQuotes = Patterns.wildcardMatch("\"*0*\"");
        final Patterns block = CIDR.cidr("192.168.0.0/16");
        final Patterns kept = Patterns.exactMatch("\"kept\"");
        final Patterns[] deletedOfA = {wildcardWithoutQuotes, wildcardWithQuotes, block};
        for (final Patterns[] listOfDelete : generateAllPermutations(deletedOfA.clone())) {
            final Machine machine = new Machine();
            machine.addPatternRule("r", ruleOfAAndAddress(asList(wildcardWithoutQuotes, wildcardWithQuotes, block,
                    kept)));
            final RecordingByteMachine recorder = recordDeletes(machine.getStartState(), "a");

            machine.deletePatternRule("r", ruleOfAAndAddress(asList(listOfDelete)));

            assertEquals(asList(listOfDelete), recorder.deleted);
        }
    }

    @Test
    public void WHEN_DeleteListsPartOfPatternsOfFieldInAnOrder_THEN_ByteMachineLosesThemInThatOrderOnEveryMachine() {
        final Patterns wildcardWithoutQuotes = Patterns.wildcardMatch("*0");
        final Patterns wildcardWithQuotes = Patterns.wildcardMatch("\"*0*\"");
        final Patterns block = CIDR.cidr("192.168.0.0/16");
        final Patterns kept = Patterns.exactMatch("\"kept\"");
        final Patterns[] deletedOfA = {wildcardWithoutQuotes, wildcardWithQuotes, block};
        for (final Patterns[] listOfDelete : generateAllPermutations(deletedOfA.clone())) {
            final String context = asList(listOfDelete).toString();
            final boolean isBlockBeforeWildcard =
                    asList(listOfDelete).indexOf(block) < asList(listOfDelete).indexOf(wildcardWithoutQuotes);
            Boolean isEmptyOnFirstMachine = null;
            for (int i = 0; i < FRESH_MACHINES_FOR_HASH_ORDER; i++) {
                final Machine machine = new Machine();
                machine.addPatternRule("r", ruleOfAAndAddress(asList(wildcardWithoutQuotes, wildcardWithQuotes,
                        block, kept)));

                machine.deletePatternRule("r", ruleOfAAndAddress(asList(listOfDelete)));
                machine.deletePatternRule("r", ruleOfAAndAddress(Collections.singletonList(kept)));

                if (isEmptyOnFirstMachine == null) {
                    isEmptyOnFirstMachine = machine.isEmpty();
                }
                assertEquals(context, isEmptyOnFirstMachine, machine.isEmpty());
                if (isBlockBeforeWildcard) {
                    assertTrue(context, machine.isEmpty());
                }
            }
        }
    }

    @Test
    public void WHEN_DeleteListsPartOfPatternsOfLaterField_THEN_ItsByteMachineIsAskedToDeleteThemInOrderOfList() {
        // The second sub-rule of the name keeps the value v of field a, and leaves the NameState that the wildcard
        // led it to. The ByteMachine of field b in that NameState records what it is asked to delete. The pattern
        // of b that the delete does not name stays there, for the new sub-rule of the wildcard.
        final Patterns wildcardWithoutQuotes = Patterns.wildcardMatch("*0");
        final Patterns wildcardWithQuotes = Patterns.wildcardMatch("\"*0*\"");
        final Patterns block = CIDR.cidr("192.168.0.0/16");
        final Patterns kept = Patterns.exactMatch("\"kept\"");
        final Patterns wildcardOfA = Patterns.wildcardMatch("\"x*y\"");
        final Patterns v = Patterns.exactMatch("\"v\"");
        final Patterns[] deletedOfB = {wildcardWithoutQuotes, wildcardWithQuotes, block};
        for (final Patterns[] listOfDelete : generateAllPermutations(deletedOfB.clone())) {
            final Machine machine = new Machine();
            machine.addPatternRule("r", twoFieldPatternRule(Collections.singletonList(v),
                    Collections.singletonList(Patterns.exactMatch("\"1\""))));
            machine.addPatternRule("r", twoFieldPatternRule(asList(wildcardOfA, v),
                    asList(wildcardWithoutQuotes, wildcardWithQuotes, block, kept)));
            final ByteMachine byteMachineOfA = machine.getStartState().getTransitionOn("a");
            final Set<NameState> nameStatesOfWildcard = byteMachineOfA.findAllPatterns(wildcardOfA);
            assertEquals(1, nameStatesOfWildcard.size());
            assertFalse(nameStatesOfWildcard.equals(byteMachineOfA.findAllPatterns(v)));
            final NameState nameStateOfWildcard = nameStatesOfWildcard.iterator().next();
            final RecordingByteMachine recorder = recordDeletes(nameStateOfWildcard, "b");

            machine.deletePatternRule("r", twoFieldPatternRule(Collections.singletonList(wildcardOfA),
                    asList(listOfDelete)));

            assertEquals(asList(listOfDelete), recorder.deleted);
        }
    }

    @Test
    public void WHEN_DeleteOfPartRemovesSubRuleWhoseRestAnotherSubRuleHolds_THEN_ByteMachineIsAskedToDeleteInOrderOfList() {
        // The second sub-rule of the name holds the combination that the first one would keep, so the delete
        // removes the first one whole.
        final Patterns wildcardWithoutQuotes = Patterns.wildcardMatch("*0");
        final Patterns wildcardWithQuotes = Patterns.wildcardMatch("\"*0*\"");
        final Patterns block = CIDR.cidr("192.168.0.0/16");
        final Patterns kept = Patterns.exactMatch("\"kept\"");
        final Patterns other = Patterns.exactMatch("\"other\"");
        final Patterns[] deletedOfA = {wildcardWithoutQuotes, wildcardWithQuotes, block};
        for (final Patterns[] listOfDelete : generateAllPermutations(deletedOfA.clone())) {
            final Machine machine = new Machine();
            machine.addPatternRule("r", ruleOfAAndAddress(asList(wildcardWithoutQuotes, wildcardWithQuotes, block,
                    kept)));
            machine.addPatternRule("r", ruleOfAAndAddress(asList(kept, other)));
            final RecordingByteMachine recorder = recordDeletes(machine.getStartState(), "a");
            assertEquals(2, machine.getSubRuleContextGenerator().getSubRuleCount());

            machine.deletePatternRule("r", ruleOfAAndAddress(asList(listOfDelete)));

            assertEquals(1, machine.getSubRuleContextGenerator().getSubRuleCount());
            assertEquals(asList(listOfDelete), recorder.deleted);
        }
    }

    private static Map<String, List<Patterns>> ruleOfAddressAndB(final List<Patterns> patternsOfB) {
        return twoFieldPatternRule(Collections.singletonList(CIDR.cidr("2001:db8::/32")), patternsOfB);
    }

    @Test
    public void WHEN_DeleteListsNumberRangeBeforeAddressRangeWithEqualBounds_THEN_MachineIsEmpty() {
        // An address range and a number range with equal bounds are equal patterns, and are two patterns of a
        // ByteMachine. The three patterns come from three adds.
        final Range addresses = CIDR.cidr("192.0.2.0/24");
        final Range numbers =
                Range.between(addresses.bottom, addresses.openBottom, addresses.top, addresses.openTop);
        final Patterns other = Patterns.exactMatch("\"q\"");
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addPatternRule("r", ruleOfIpAndK(Collections.singletonList(numbers), "\"a\""));
            machine.addPatternRule("r", ruleOfIpAndK(Collections.singletonList(other), "\"b\""));
            machine.addPatternRule("r", ruleOfIpAndK(Collections.singletonList(addresses), "\"c\""));

            machine.deletePatternRule("r",
                    ruleOfIpAndK(asList(numbers, other, addresses), "\"a\"", "\"b\"", "\"c\""));

            assertTrue(machine.isEmpty());
        }
    }

    private static Map<String, List<Patterns>> ruleOfIpAndK(final List<Patterns> patternsOfIp, final String... k) {
        final List<Patterns> patternsOfK = new ArrayList<>();
        for (final String value : k) {
            patternsOfK.add(Patterns.exactMatch(value));
        }
        final Map<String, List<Patterns>> rule = new HashMap<>();
        rule.put("ip", patternsOfIp);
        rule.put("k", patternsOfK);
        return rule;
    }

    @Test
    public void WHEN_RuleIsDeletedBesideRuleOnSameNameState_THEN_AddOfWildcardThatEndsInStarReturns() {
        final Map<String, List<Patterns>> deleted = ruleOfAddressAndB(asList(Patterns.wildcardMatch("*0"),
                Patterns.wildcardMatch("\"*0*\""), CIDR.cidr("192.168.0.0/16")));
        final Map<String, List<Patterns>> added = twoFieldPatternRule(
                Collections.singletonList(Patterns.exactMatch("100")),
                Collections.singletonList(Patterns.wildcardMatch("1*")));
        for (int i = 0; i < FRESH_MACHINES_FOR_HASH_ORDER; i++) {
            // With NameState reuse, the rules share the NameState behind field a, and so the ByteMachine of field b.
            final Machine machine = Machine.builder().withAdditionalNameStateReuse(true).build();
            machine.addPatternRule("deleted", deleted);
            machine.addPatternRule("kept", Collections.singletonMap("a",
                    Collections.singletonList(Range.greaterThanOrEqualTo("20"))));
            machine.deletePatternRule("deleted", deleted);

            machine.addPatternRule("added", added);
        }
    }

    @SuppressWarnings("deprecation")
    private static List<String> rulesFor(final Machine machine, final String matcher, final String event)
            throws Exception {
        return "deprecated".equals(matcher) ? machine.rulesForEvent(event) : machine.rulesForJSONEvent(event);
    }

    @Test
    public void WHEN_AnythingButListThatFieldHoldsIsAddedWithAnotherNameState_THEN_AddReturns()
            throws Exception {
        // With NameState reuse the deleted rule has the only pattern of the NameMatcher of field b, and the machine
        // then forgets the next NameState of the field. The kept rule's anything-but list stays in the field's
        // ByteMachine, and the added rule brings that list again with another NameState.
        final String oneBranch = "{\"a\": [null], \"b\": [{\"anything-but\": {\"wildcard\": \"*\"}}, {\"exists\": false}],"
                + " \"c\": [{\"wildcard\": \"a*\"}]}";
        final String twoBranches = "{\"$or\": [{\"a\": [null], \"b\": [{\"anything-but\": {\"wildcard\": \"*\"}}],"
                + " \"c\": [{\"wildcard\": \"a*\"}]}, " + oneBranch + "]}";
        final String kept = "{\"a\": [{\"wildcard\": \"*b\"}], \"b\": [{\"anything-but\": {\"wildcard\": [\"*\", \"*b\"]}}]}";
        final String added = "{\"a\": [{\"anything-but\": {\"wildcard\": [\"*b\"]}}],"
                + " \"b\": [{\"anything-but\": {\"wildcard\": [\"*\", \"*b\"]}}]}";
        // A rule between the delete and the add, which gives field b a next NameState again.
        final String between = "{\"a\": [null], \"b\": [\"other\"]}";
        for (final String deleted : asList(oneBranch, twoBranches)) {
            for (final boolean hasRuleBetween : asList(false, true)) {
                for (final boolean isStructuredMatching : asList(true, false)) {
                    final String context = deleted + ", " + hasRuleBetween;
                    final Machine machine = Machine.builder().withAdditionalNameStateReuse(true)
                            .withStructuredMatching(isStructuredMatching).build();
                    machine.addRule("deleted", deleted);
                    machine.addRule("kept", kept);
                    machine.deleteRule("deleted", deleted);
                    if (hasRuleBetween) {
                        machine.addRule("between", between);
                    }

                    machine.addRule("added", added);

                    assertEquals(context, Collections.emptySet(), matches(machine, "{\"a\": null, \"c\": \"abc\"}"));
                    assertEquals(context, hasRuleBetween ? Collections.singleton("between") : Collections.emptySet(),
                            matches(machine, "{\"a\": null, \"b\": \"other\"}"));
                    machine.deleteRule("kept", kept);
                    machine.deleteRule("added", added);
                    if (hasRuleBetween) {
                        machine.deleteRule("between", between);
                    }
                    assertTrue(context, machine.isEmpty());
                }
            }
        }
    }

    @Test
    public void WHEN_AnythingButListIsAddedAgainToByteMachineThatHoldsIt_THEN_AddReturns() throws Exception {
        // The third rule brings the list to a ByteMachine that holds it for the first one.
        final String list = "{\"anything-but\": {\"wildcard\": [\"*\", \"*b\"]}}";
        final String star = "{\"anything-but\": {\"wildcard\": \"*\"}}";
        final List<String> rules = asList(
                "{\"a\": [\"ab\"], \"b\": [{\"exists\": true}, " + list + ", {\"equals-ignore-case\": \"AB\"}]}",
                "{\"a\": [51, {\"numeric\": [\"<\", 10]}], \"b\": [{\"prefix\": \"a\"}, " + star + "]}",
                "{\"a\": [{\"prefix\": \"a\"}, \"ab\", null], \"b\": [" + list
                        + ", {\"anything-but\": [\"a\", \"held\"]}, {\"prefix\": \"a\"}]}");
        for (final Machine machine : machinesWithBothReuseModes()) {
            for (int i = 0; i < rules.size(); i++) {
                machine.addRule("r" + i, rules.get(i));
            }

            for (int i = 0; i < rules.size(); i++) {
                machine.deleteRule("r" + i, rules.get(i));
            }
            assertTrue(machine.isEmpty());
        }
    }

    @Test
    public void WHEN_AnythingButWildcardListIsAddedUnderTwoRuleNames_THEN_MatchesAndComplexityAreThoseOfTwoRules()
            throws Exception {
        // The second add brings a list that the ByteMachine of the field holds.
        final String[] lists = {"[\"*\", \"*b\"]", "[\"a*\", \"*b\", \"*c*\"]"};
        final int[] complexityOfOneRule = {2, 4};
        final int[] complexityOfTwoRules = {3, 6};
        final boolean[] matchesDigits = {false, true};
        final MachineComplexityEvaluator evaluator = new MachineComplexityEvaluator(1000);
        final Set<String> both = new HashSet<>(asList("r1", "r2"));
        for (int i = 0; i < lists.length; i++) {
            final String rule = "{\"b\": [{\"anything-but\": {\"wildcard\": " + lists[i] + "}}]}";
            for (final Machine machine : machinesWithBothReuseModes()) {
                machine.addRule("r1", rule);
                assertEquals(rule, complexityOfOneRule[i], machine.evaluateComplexity(evaluator));

                machine.addRule("r2", rule);

                assertEquals(rule, complexityOfTwoRules[i], machine.evaluateComplexity(evaluator));
                assertEquals(rule, matchesDigits[i] ? both : Collections.emptySet(),
                        matches(machine, "{\"b\": \"12\"}"));
                assertEquals(rule, Collections.emptySet(), matches(machine, "{\"b\": \"xb\"}"));
                assertEquals(rule, Collections.emptySet(), matches(machine, "{\"b\": \"ab\"}"));
                machine.deleteRule("r1", rule);
                assertEquals(rule, matchesDigits[i] ? only("r2") : Collections.emptySet(),
                        matches(machine, "{\"b\": \"12\"}"));
                assertEquals(rule, Collections.emptySet(), matches(machine, "{\"b\": \"xb\"}"));
                machine.deleteRule("r2", rule);
                assertTrue(rule, machine.isEmpty());
            }
        }
    }

    @Test
    public void WHEN_AddHoldsEarlierAddsOfNameBesideRangeWithoutNumber_THEN_EveryCombinationMatches()
            throws Exception {
        for (final String range : RANGES_WITHOUT_NUMBER) {
            final String third = "{\"a\": [\"x\", \"y\"], \"b\": [\"1\", \"2\", " + range + "]}";
            for (final Machine machine : machinesWithBothReuseModes()) {
                machine.addRule("r", "{\"a\": [\"x\"], \"b\": [\"1\"]}");
                machine.addRule("r", "{\"a\": [\"y\"], \"b\": [\"2\", " + range + "]}");

                machine.addRule("r", third);

                for (final String a : asList("x", "y")) {
                    for (final String b : asList("1", "2")) {
                        assertEquals(range, only("r"), matches(machine, twoFieldEvent(a, b)));
                    }
                }
                assertEquals(range, Collections.emptySet(), matches(machine, twoFieldEvent("z", "1")));
                assertEquals(range, Collections.emptySet(), matches(machine, "{\"a\": \"x\", \"b\": 1}"));
                machine.deleteRule("r", third);
                for (final String a : asList("x", "y")) {
                    for (final String b : asList("1", "2")) {
                        assertEquals(range, Collections.emptySet(), matches(machine, twoFieldEvent(a, b)));
                    }
                }
            }
        }
    }

    @Test
    public void WHEN_DeleteNamesPartOfListThatHoldsRangeWithoutNumber_THEN_RestOfListMatchesUntilItIsDeleted()
            throws Exception {
        for (final String range : RANGES_WITHOUT_NUMBER) {
            for (final Machine machine : machinesWithBothReuseModes()) {
                machine.addRule("r", "{\"x\": [" + range + ", \"x\", \"y\"]}");

                machine.deleteRule("r", "{\"x\": [\"x\"]}");

                assertEquals(range, Collections.emptySet(), matches(machine, "{\"x\": \"x\"}"));
                assertEquals(range, only("r"), matches(machine, "{\"x\": \"y\"}"));
                machine.deleteRule("r", "{\"x\": [" + range + ", \"y\"]}");
                assertEquals(range, Collections.emptySet(), matches(machine, "{\"x\": \"y\"}"));
                assertEquals(range, Collections.emptySet(), matches(machine, "{\"x\": 1}"));
            }
        }
    }

    @Test
    public void WHEN_RangeHoldsOnlyOneOfItsBounds_THEN_RuleMatchesItUntilItIsDeleted() throws Exception {
        final String[][] rangesAndNumbers = {
            {"{\"numeric\": [\">\", 1, \"<=\", 1.0000000000000002]}", "1.0000000000000002"},
            {"{\"numeric\": [\">=\", 1, \"<\", 1.0000000000000002]}", "1"}};
        for (final String[] rangeAndNumber : rangesAndNumbers) {
            final String rule = "{\"x\": [" + rangeAndNumber[0] + ", \"y\"]}";
            final String event = "{\"x\": " + rangeAndNumber[1] + "}";
            for (final Machine machine : machinesWithBothReuseModes()) {
                machine.addRule("r", rule);
                assertEquals(rule, only("r"), matches(machine, event));

                machine.deleteRule("r", "{\"x\": [\"y\"]}");
                assertEquals(rule, only("r"), matches(machine, event));

                machine.deleteRule("r", rule);
                assertEquals(rule, Collections.emptySet(), matches(machine, event));
            }
        }
    }
}
