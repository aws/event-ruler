package software.amazon.event.ruler;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static java.util.Arrays.asList;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Bounds the work of single addPatternRule and deletePatternRule calls by counting the calls that they make on
 * their patterns and on their rule name. No test reads a clock. The class cannot count what a call does with
 * sub-rules, which it reads by their ids: the sub-rules that a search reads.
 */
public class MachineUpdateCostTest {

    private static final AtomicLong PATTERN_EQUALS = new AtomicLong();
    private static final AtomicLong PATTERN_HASH_CODES = new AtomicLong();
    private static final AtomicLong PATTERN_VALUE_READS = new AtomicLong();
    private static final AtomicLong NAME_CALLS = new AtomicLong();

    private static final class CountingPattern extends ValuePatterns {

        CountingPattern(final String value) {
            super(MatchType.EXACT, value);
        }

        // A ByteMachine reads the value once each time it looks a pattern up, adds it or deletes it.
        @Override
        public String pattern() {
            PATTERN_VALUE_READS.incrementAndGet();
            return super.pattern();
        }

        @Override
        public boolean equals(final Object o) {
            PATTERN_EQUALS.incrementAndGet();
            return super.equals(o);
        }

        @Override
        public int hashCode() {
            PATTERN_HASH_CODES.incrementAndGet();
            return super.hashCode();
        }
    }

    private static final class CountingName {

        private final String name;

        CountingName(final String name) {
            this.name = name;
        }

        @Override
        public boolean equals(final Object o) {
            NAME_CALLS.incrementAndGet();
            return o instanceof CountingName && name.equals(((CountingName) o).name);
        }

        @Override
        public int hashCode() {
            NAME_CALLS.incrementAndGet();
            return name.hashCode();
        }
    }

    private interface Update {
        void run(GenericMachine<CountingName> machine);
    }

    // Runs the setup and then the measured call on a machine of each reuse mode, and gives the counts of the
    // measured call to the check.
    private static void measure(final Update setup, final Update measured, final Runnable check) {
        for (final boolean isReuse : asList(false, true)) {
            final GenericMachine<CountingName> machine =
                    GenericMachine.<CountingName>builder().withAdditionalNameStateReuse(isReuse).build();
            setup.run(machine);
            PATTERN_EQUALS.set(0);
            PATTERN_HASH_CODES.set(0);
            PATTERN_VALUE_READS.set(0);
            NAME_CALLS.set(0);
            measured.run(machine);
            try {
                check.run();
            } catch (final AssertionError e) {
                throw new AssertionError("additionalNameStateReuse=" + isReuse + ": " + e.getMessage(), e);
            }
        }
    }

    private static CountingName name(final String name) {
        return new CountingName(name);
    }

    private static List<Patterns> values(final String prefix, final int from, final int to) {
        final List<Patterns> patterns = new ArrayList<>();
        for (int i = from; i < to; i++) {
            patterns.add(new CountingPattern("\"" + prefix + i + "\""));
        }
        return patterns;
    }

    private static List<Patterns> commonValueAnd(final int index) {
        final List<Patterns> patterns = values("common", 0, 1);
        patterns.addAll(values("w", index, index + 1));
        return patterns;
    }

    private static Map<String, List<Patterns>> rule(final String key, final List<Patterns> patterns) {
        final Map<String, List<Patterns>> rule = new HashMap<>();
        rule.put(key, patterns);
        return rule;
    }

    private static Map<String, List<Patterns>> rule(final String key1, final List<Patterns> patterns1,
                                                    final String key2, final List<Patterns> patterns2) {
        final Map<String, List<Patterns>> rule = rule(key1, patterns1);
        rule.put(key2, patterns2);
        return rule;
    }

    private static void assertAtMost(final String what, final long bound, final long count) {
        assertTrue(what + ": " + count + " calls, at most " + bound + " expected", count <= bound);
    }

    @Test
    public void WHEN_DeleteNamesManyPatternsOfLongList_THEN_EachPatternIsComparedFewTimes() {
        final int held = 1024;
        final int deleted = 255;
        measure(machine -> machine.addPatternRule(name("r"), rule("a", values("v", 0, held))),
                machine -> machine.deletePatternRule(name("r"), rule("a", values("v", 0, deleted))),
                // A search for each named pattern among the patterns of the sub-rule would exceed the bound.
                () -> assertAtMost("equals of patterns", 4 * (held + deleted), PATTERN_EQUALS.get()));
    }

    @Test
    public void WHEN_DeleteNamesOnePatternOfLongList_THEN_PatternsOfSubRuleAreNotHashed() {
        final int held = 1024;
        measure(machine -> machine.addPatternRule(name("r"), rule("a", values("v", 0, held))),
                machine -> machine.deletePatternRule(name("r"), rule("a", values("v", 500, 501))),
                // A set of the patterns of the delete would be asked about each pattern of the sub-rule.
                () -> assertAtMost("hashCode of patterns", 64, PATTERN_HASH_CODES.get()));
    }

    @Test
    public void WHEN_DeleteNamesPartOfLongListWhoseValuesLeadToNameStatesOfTheirOwn_THEN_EachPatternIsHashedFewTimes() {
        final int held = 512;
        final int deleted = 256;
        measure(machine -> {
                    // Without NameState reuse, a value that another rule added first leads to a NameState of its own.
                    for (int i = 0; i < held; i++) {
                        machine.addPatternRule(name("n" + i), rule("a", values("v", i, i + 1), "b", values("w", 0, 1)));
                    }
                    machine.addPatternRule(name("r"), rule("a", values("v", 0, held), "b", values("w", 0, 1)));
                },
                machine -> machine.deletePatternRule(name("r"),
                        rule("a", values("v", 0, deleted), "b", values("w", 0, 1))),
                // A read of every kept pattern for each of those NameStates would exceed the bound.
                () -> assertAtMost("hashCode of patterns", 32 * held, PATTERN_HASH_CODES.get()));
    }

    @Test
    public void WHEN_AddIsBesideManySubRulesOfName_THEN_ItIsComparedWithFewOfThem() {
        final int subRules = 512;
        measure(machine -> {
                    for (int i = 0; i < subRules; i++) {
                        machine.addPatternRule(name("r"), rule("a", values("x", 0, 1), "b", commonValueAnd(i)));
                    }
                },
                // Every sub-rule of r is on both transitions that the add shares with them, and the add holds none
                // of them.
                machine -> machine.addPatternRule(name("r"),
                        rule("a", values("x", 0, 1), "b", commonValueAnd(subRules))),
                () -> assertAtMost("equals and hashCode of patterns", subRules,
                        PATTERN_EQUALS.get() + PATTERN_HASH_CODES.get()));
    }

    @Test
    public void WHEN_AddHoldsManySubRulesOfName_THEN_EachIsLookedForOnTransitionsOfItsOwnPatterns() {
        final int subRules = 256;
        measure(machine -> {
                    for (int i = 0; i < subRules; i++) {
                        machine.addPatternRule(name("r"), rule("a", values("x", 0, 1), "b", values("w", i, i + 1)));
                    }
                },
                machine -> machine.addPatternRule(name("r"),
                        rule("a", values("x", 0, 1), "b", values("w", 0, subRules))),
                // A search for each sub-rule on every transition of b would exceed the bound on equals.
                () -> {
                    assertAtMost("equals of patterns", 32 * subRules, PATTERN_EQUALS.get());
                    assertAtMost("hashCode of patterns", 64 * subRules, PATTERN_HASH_CODES.get());
                });
    }

    @Test
    public void WHEN_ManyRuleNamesShareFirstValue_THEN_DeleteHashesAndComparesFewRuleNames() {
        final int ruleNames = 512;
        measure(machine -> {
                    for (int i = 0; i < ruleNames; i++) {
                        machine.addPatternRule(name("n" + i), rule("a", values("x", 0, 1), "b", values("w", i, i + 1)));
                    }
                },
                machine -> machine.deletePatternRule(name("n300"),
                        rule("a", values("x", 0, 1), "b", values("w", 300, 301))),
                () -> assertAtMost("equals and hashCode of rule names", 32, NAME_CALLS.get()));
    }

    @Test
    public void WHEN_DeleteSplitsSubRule_THEN_EachPatternIsLookedUpFewTimes() {
        final int patternsPerKey = 4;
        measure(machine -> machine.addPatternRule(name("r"),
                        rule("a", values("x", 0, patternsPerKey), "b", values("y", 0, patternsPerKey))),
                machine -> machine.deletePatternRule(name("r"), rule("a", values("x", 1, 2), "b", values("y", 1, 2))),
                // The delete looks up the named pattern and the first kept pattern of the first key, and each
                // pattern of the last key. It keeps where a pattern leads for the length of the call: without that
                // it looks up the named pattern four times and the first pattern of the last key twice.
                () -> assertAtMost("value reads of patterns", patternsPerKey + 2, PATTERN_VALUE_READS.get()));
    }

    @Test
    public void WHEN_CountsAreTaken_THEN_MachineStillMatches() throws Exception {
        final GenericMachine<CountingName> machine = GenericMachine.<CountingName>builder().build();
        machine.addPatternRule(name("r"), rule("a", values("x", 0, 2), "b", values("y", 0, 2)));
        machine.deletePatternRule(name("r"), rule("a", values("x", 0, 1), "b", values("y", 0, 1)));

        assertEquals(0, machine.rulesForJSONEvent("{\"a\": \"x0\", \"b\": \"y0\"}").size());
        assertEquals(1, machine.rulesForJSONEvent("{\"a\": \"x0\", \"b\": \"y1\"}").size());
        assertEquals(1, machine.rulesForJSONEvent("{\"a\": \"x1\", \"b\": \"y0\"}").size());
        machine.deletePatternRule(name("r"), rule("a", values("x", 0, 2), "b", values("y", 0, 2)));
        assertTrue(machine.isEmpty());
    }
}
