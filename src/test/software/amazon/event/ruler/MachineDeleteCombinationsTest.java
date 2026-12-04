package software.amazon.event.ruler;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

import static java.util.Arrays.asList;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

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
    public void WHEN_DeleteKeepsCombinationsThroughSameEntry_THEN_EntrySetIsNotReplaced() throws Exception {
        for (final Machine machine : machinesWithBothReuseModes()) {
            machine.addRule("r", TWO_FIELD_RULE);
            final Set<SubRuleContext> liveSetAtX = nonTerminalSubRuleIdsAtFirstField(machine, "x");
            assertNotNull(liveSetAtX);

            machine.deleteRule("r", "{\"a\": [\"x\"], \"b\": [\"2\"]}");

            assertSame(liveSetAtX, nonTerminalSubRuleIdsAtFirstField(machine, "x"));
            assertFalse(liveSetAtX.isEmpty());
            machine.deleteRule("r", TWO_FIELD_RULE);
            assertTrue(machine.isEmpty());
        }
    }

    private static Set<SubRuleContext> nonTerminalSubRuleIdsAtFirstField(final Machine machine, final String value) {
        final Patterns pattern = Patterns.exactMatch("\"" + value + "\"");
        final Set<NameState> nextNameStates = machine.getStartState().getTransitionOn("a").findAllPatterns(pattern);
        assertEquals(1, nextNameStates.size());
        return nextNameStates.iterator().next().getNonTerminalSubRuleIdsForPattern(pattern);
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
}
