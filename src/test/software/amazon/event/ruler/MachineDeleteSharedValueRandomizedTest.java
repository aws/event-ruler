package software.amazon.event.ruler;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class MachineDeleteSharedValueRandomizedTest {

    private static final String[] TEMPLATES = {
            "\"{V}\"",
            "{\"equals-ignore-case\": \"{V}\"}",
            "{\"prefix\": \"{V}\"}",
            "{\"prefix\": {\"equals-ignore-case\": \"{V}\"}}",
            "{\"suffix\": \"{V}\"}",
            "{\"suffix\": {\"equals-ignore-case\": \"{V}\"}}",
            "{\"anything-but\": {\"equals-ignore-case\": [\"{V}\"]}}",
            "{\"suffix\": {\"equals-ignore-case\": \"{V}\"}}, {\"prefix\": \"{V}\"}",
    };

    private static final String[] TEMPLATES_WITH_WILDCARDS = {
            "\"{V}\"",
            "{\"prefix\": \"{V}\"}",
            "{\"suffix\": \"{V}\"}",
            "{\"wildcard\": \"{V}*\"}",
            "{\"wildcard\": \"*{V}\"}",
            "{\"wildcard\": \"z*{V}\"}",
            "{\"prefix\": \"{V}\"}, {\"wildcard\": \"*{V}\"}",
    };

    private static final String[] RULE_VALUE_ALPHABET = { "é", "x", "1", "次" };
    private static final String[] EVENT_VALUE_ALPHABET = { "é", "É", "x", "X", "1", "次" };
    private static final String[] WILDCARD_RULE_VALUE_ALPHABET = { "z", "x", "1" };
    private static final String[] WILDCARD_EVENT_VALUE_ALPHABET = { "z", "x", "1", "y" };
    private static final String[] CASE_SET_RULE_VALUE_ALPHABET = { "\u212A", "k", "\u017F", "S", "\u0131", "I", "x" };
    private static final String[] CASE_SET_EVENT_VALUE_ALPHABET =
            { "k", "K", "\u212A", "s", "S", "\u017F", "i", "I", "\u0131", "x" };
    private static final String[] SHARED_FIRST_BYTE_RULE_VALUE_ALPHABET = { "×", "é" };
    private static final String[] SHARED_FIRST_BYTE_EVENT_VALUE_ALPHABET = { "×", "é", "É" };
    private static final String FIELD = "a";
    private static final int MAX_RULE_VALUE_LENGTH = 2;
    private static final int MAX_EVENT_VALUE_LENGTH = 3;
    private static final int MAX_CASE_SET_EVENT_VALUE_LENGTH = 2;
    private static final int MIN_RULES_PER_MACHINE = 2;
    private static final int MAX_RULES_PER_MACHINE = 5;
    private static final int RULE_VALUES_TO_SHARE = 2;
    private static final String[] RULE_NAMES_ADDED_AGAIN = { "r0", "r1" };
    private static final int MIN_OPERATIONS_PER_MACHINE = 2;
    private static final int MAX_OPERATIONS_PER_MACHINE = 6;
    private static final int MAX_PATTERNS_PER_ADD = 2;
    private static final int MACHINES_PER_SEED = 300;
    private static final long FIRST_SEED = 0L;
    private static final long LAST_SEED = 9L;

    @Test
    public void WHEN_RulesThatShareValuesAreDeleted_THEN_MachineMatchesUnionOfRemainingSingleRuleMachines()
            throws Exception {
        assertDeletesForAllSeeds(TEMPLATES, allValues(RULE_VALUE_ALPHABET, 1, MAX_RULE_VALUE_LENGTH),
                allValues(EVENT_VALUE_ALPHABET, 0, MAX_EVENT_VALUE_LENGTH));
    }

    @Test
    public void WHEN_RulesWithCaseSetMembersOfDifferentByteLengthsAreDeleted_THEN_MachineMatchesUnionOfRemaining()
            throws Exception {
        assertDeletesForAllSeeds(TEMPLATES, allValues(CASE_SET_RULE_VALUE_ALPHABET, 1, MAX_RULE_VALUE_LENGTH),
                allValues(CASE_SET_EVENT_VALUE_ALPHABET, 0, MAX_CASE_SET_EVENT_VALUE_LENGTH));
    }

    @Test
    public void WHEN_RulesWithCaselessAndCasedCharactersOnSameFirstByteAreDeleted_THEN_MachineMatchesUnionOfRemaining()
            throws Exception {
        assertDeletesForAllSeeds(TEMPLATES, allValues(SHARED_FIRST_BYTE_RULE_VALUE_ALPHABET, 1, MAX_RULE_VALUE_LENGTH),
                allValues(SHARED_FIRST_BYTE_EVENT_VALUE_ALPHABET, 0, MAX_EVENT_VALUE_LENGTH));
    }

    @Test
    public void WHEN_RulesThatShareValuesWithWildcardRulesAreDeleted_THEN_MachineMatchesUnionOfRemaining()
            throws Exception {
        assertDeletesForAllSeeds(TEMPLATES_WITH_WILDCARDS,
                allValues(WILDCARD_RULE_VALUE_ALPHABET, 1, MAX_RULE_VALUE_LENGTH),
                allValues(WILDCARD_EVENT_VALUE_ALPHABET, 0, MAX_EVENT_VALUE_LENGTH));
    }

    @Test
    public void WHEN_RuleNamesAreAddedAgainAndSomeValuesAreDeleted_THEN_EachNameMatchesThroughPatternsItStillHolds()
            throws Exception {
        assertRuleNamesAddedAgainForAllSeeds(TEMPLATES, allValues(RULE_VALUE_ALPHABET, 1, MAX_RULE_VALUE_LENGTH),
                allValues(EVENT_VALUE_ALPHABET, 0, MAX_EVENT_VALUE_LENGTH));
    }

    @Test
    public void WHEN_RuleNamesAreAddedAgainBesideWildcardRules_THEN_EachNameMatchesThroughPatternsItStillHolds()
            throws Exception {
        assertRuleNamesAddedAgainForAllSeeds(TEMPLATES_WITH_WILDCARDS,
                allValues(WILDCARD_RULE_VALUE_ALPHABET, 1, MAX_RULE_VALUE_LENGTH),
                allValues(WILDCARD_EVENT_VALUE_ALPHABET, 0, MAX_EVENT_VALUE_LENGTH));
    }

    private static void assertDeletesForAllSeeds(final String[] templates, final List<String> ruleValues,
                                                 final List<String> eventValues) throws Exception {
        final Map<Patterns, Machine> singlePatternMachines = new HashMap<>();
        assertForAllSeeds((context, random) -> assertDeletes(context, random, templates, ruleValues, eventValues,
                singlePatternMachines));
    }

    private static void assertRuleNamesAddedAgainForAllSeeds(final String[] templates, final List<String> ruleValues,
                                                             final List<String> eventValues) throws Exception {
        final Map<Patterns, Machine> singlePatternMachines = new HashMap<>();
        assertForAllSeeds((context, random) -> assertRuleNamesAddedAgain(context, random, templates, ruleValues,
                eventValues, singlePatternMachines));
    }

    private static void assertForAllSeeds(final MachineAssertion assertion) throws Exception {
        for (long seed = FIRST_SEED; seed <= LAST_SEED; seed++) {
            final Random random = new Random(seed);
            for (int m = 0; m < MACHINES_PER_SEED; m++) {
                assertion.assertMachine("seed=" + seed + " machine=" + m, random);
            }
        }
    }

    private static void assertDeletes(final String context, final Random random, final String[] templates,
                                      final List<String> ruleValues, final List<String> eventValues,
                                      final Map<Patterns, Machine> singlePatternMachines) throws Exception {
        final List<String> values = pickRuleValuesToShare(random, ruleValues);
        final int ruleCount = randomCount(random, MIN_RULES_PER_MACHINE, MAX_RULES_PER_MACHINE);
        final List<Rule> rules = new ArrayList<>();
        for (int r = 0; r < ruleCount; r++) {
            final String template = templates[random.nextInt(templates.length)];
            final String value = values.get(random.nextInt(values.size()));
            rules.add(new Rule("r" + r, template.replace("{V}", value)));
        }

        final Machine machine = new Machine();
        for (final Rule rule : rules) {
            machine.addRule(rule.name, rule.json);
        }
        assertUnion(context + " rules=" + rules, machine, patternsOfRules(rules), eventValues, singlePatternMachines);
        assertSubRulesAreOnlyOnNameStatesThatTheirPatternsLeadTo(context + " rules=" + rules, machine,
                patternsOfRules(rules));

        Collections.shuffle(rules, random);
        final int deleted = 1 + random.nextInt(rules.size() - 1);
        for (final Rule rule : rules.subList(0, deleted)) {
            machine.deleteRule(rule.name, rule.json);
        }
        final List<Rule> remaining = rules.subList(deleted, rules.size());
        assertUnion(context + " after delete, remaining=" + remaining, machine, patternsOfRules(remaining),
                eventValues, singlePatternMachines);
        assertSubRulesAreOnlyOnNameStatesThatTheirPatternsLeadTo(context + " after delete, remaining=" + remaining,
                machine, patternsOfRules(remaining));

        for (final Rule rule : remaining) {
            machine.deleteRule(rule.name, rule.json);
        }
        assertTrue(context + " not empty after deleting all, rules=" + rules, machine.isEmpty());
    }

    private static void assertRuleNamesAddedAgain(final String context, final Random random,
                                                  final String[] templates, final List<String> ruleValues,
                                                  final List<String> eventValues,
                                                  final Map<Patterns, Machine> singlePatternMachines)
            throws Exception {
        final List<String> values = pickRuleValuesToShare(random, ruleValues);
        final Map<String, Set<String>> nameToAddedPatterns = new TreeMap<>();
        final Map<String, Set<Patterns>> nameToPatterns = new TreeMap<>();
        final List<String> operations = new ArrayList<>();
        final Machine machine = new Machine();
        final int operationCount = randomCount(random, MIN_OPERATIONS_PER_MACHINE, MAX_OPERATIONS_PER_MACHINE);
        for (int o = 0; o < operationCount; o++) {
            final String name = RULE_NAMES_ADDED_AGAIN[random.nextInt(RULE_NAMES_ADDED_AGAIN.length)];
            final Set<String> addedPatterns = nameToAddedPatterns.computeIfAbsent(name, n -> new LinkedHashSet<>());
            final Set<Patterns> patterns = nameToPatterns.computeIfAbsent(name, n -> new HashSet<>());
            final Operation operation = nextOperation(random, addedPatterns);
            if (operation == Operation.DELETE_SOME_VALUES) {
                final String json = ruleJson(someOf(random, addedPatterns));
                machine.deleteRule(name, json);
                patterns.removeAll(patternsOf(json));
                operations.add("delete " + name + " " + json);
            } else {
                final List<Set<String>> subRules = subRulesToAdd(operation, random, templates, values, addedPatterns);
                final String json = ruleJsonOfSubRules(subRules);
                machine.addRule(name, json);
                subRules.forEach(addedPatterns::addAll);
                patterns.addAll(patternsOf(json));
                operations.add("add " + name + " " + json);
            }
        }

        final String withOperations = context + " operations=" + operations;
        assertUnion(withOperations, machine, nameToPatterns, eventValues, singlePatternMachines);
        assertSubRulesAreOnlyOnNameStatesThatTheirPatternsLeadTo(withOperations, machine, nameToPatterns);
        for (final Map.Entry<String, Set<String>> entry : nameToAddedPatterns.entrySet()) {
            machine.deleteRule(entry.getKey(), ruleJson(entry.getValue()));
        }
        assertTrue(withOperations + " not empty after deleting all", machine.isEmpty());
    }

    private static int randomCount(final Random random, final int min, final int max) {
        return min + random.nextInt(max - min + 1);
    }

    private static Set<String> randomPatterns(final Random random, final String[] templates,
                                              final List<String> values, final int maxPatternCount) {
        final Set<String> patterns = new LinkedHashSet<>();
        final int patternCount = 1 + random.nextInt(maxPatternCount);
        for (int p = 0; p < patternCount; p++) {
            patterns.add(randomPattern(random, templates, values));
        }
        return patterns;
    }

    private static Operation nextOperation(final Random random, final Set<String> addedPatterns) {
        final Operation operation = Operation.values()[random.nextInt(Operation.values().length)];
        final boolean hasNothingToDelete = operation == Operation.DELETE_SOME_VALUES && addedPatterns.isEmpty();
        return hasNothingToDelete ? Operation.ADD : operation;
    }

    private static List<Set<String>> subRulesToAdd(final Operation operation, final Random random,
                                                   final String[] templates, final List<String> values,
                                                   final Set<String> addedPatterns) {
        switch (operation) {
            case ADD:
                return Collections.singletonList(randomPatterns(random, templates, values, MAX_PATTERNS_PER_ADD));
            case ADD_WITH_ONE_MORE_VALUE:
                final Set<String> superset = new LinkedHashSet<>(addedPatterns);
                superset.add(randomPattern(random, templates, values));
                return Collections.singletonList(superset);
            case ADD_DOLLAR_OR_SUB_RULES_THAT_SHARE_A_VALUE:
                final String sharedPattern = randomPattern(random, templates, values);
                return Arrays.asList(setOf(sharedPattern, randomPattern(random, templates, values)),
                        setOf(sharedPattern, randomPattern(random, templates, values)));
            default:
                throw new IllegalArgumentException("Not an add operation: " + operation);
        }
    }

    private static String randomPattern(final Random random, final String[] templates, final List<String> values) {
        return templates[random.nextInt(templates.length)].replace("{V}", values.get(random.nextInt(values.size())));
    }

    private static List<String> someOf(final Random random, final Set<String> patterns) {
        final List<String> some = new ArrayList<>();
        for (final String pattern : patterns) {
            if (random.nextBoolean()) {
                some.add(pattern);
            }
        }
        if (some.isEmpty()) {
            some.add(new ArrayList<>(patterns).get(random.nextInt(patterns.size())));
        }
        return some;
    }

    private static Set<String> setOf(final String... patterns) {
        return new LinkedHashSet<>(Arrays.asList(patterns));
    }

    private static List<String> pickRuleValuesToShare(final Random random, final List<String> ruleValues) {
        final List<String> values = new ArrayList<>();
        for (int i = 0; i < RULE_VALUES_TO_SHARE; i++) {
            values.add(ruleValues.get(random.nextInt(ruleValues.size())));
        }
        if (random.nextBoolean()) {
            final String value = values.get(0);
            values.add(value.substring(0, value.offsetByCodePoints(0, 1)));
        }
        return values;
    }

    private static void assertUnion(final String context, final Machine machine,
                                    final Map<String, Set<Patterns>> nameToPatterns, final List<String> values,
                                    final Map<Patterns, Machine> singlePatternMachines) throws Exception {
        for (final String value : values) {
            final String event = "{\"" + FIELD + "\": \"" + value + "\"}";
            final Set<String> expected = new TreeSet<>();
            for (final Map.Entry<String, Set<Patterns>> entry : nameToPatterns.entrySet()) {
                for (final Patterns pattern : entry.getValue()) {
                    if (!singlePatternMachine(pattern, singlePatternMachines).rulesForJSONEvent(event).isEmpty()) {
                        expected.add(entry.getKey());
                    }
                }
            }
            assertEquals(context + " value=" + value, expected, new TreeSet<>(machine.rulesForJSONEvent(event)));
        }
    }

    private static void assertSubRulesAreOnlyOnNameStatesThatTheirPatternsLeadTo(final String context,
            final Machine machine, final Map<String, Set<Patterns>> nameToPatterns) {
        final ByteMachine byteMachine = machine.getStartState().getTransitionOn(FIELD);
        if (byteMachine == null) {
            assertTrue("names hold patterns but the machine has no ByteMachine: " + context + " patterns="
                    + nameToPatterns, nameToPatterns.values().stream().allMatch(Set::isEmpty));
            return;
        }
        final Set<NameState> nameStates = reachableNameStates(byteMachine);
        for (final Map.Entry<String, Set<Patterns>> entry : nameToPatterns.entrySet()) {
            final String name = entry.getKey();
            for (final Patterns pattern : entry.getValue()) {
                final Set<NameState> nameStatesWithRule = new HashSet<>();
                for (final NameState nameState : nameStates) {
                    final Set<SubRuleContext> subRules = nameState.getTerminalSubRuleIdsForPattern(pattern);
                    if (subRules != null && subRules.stream().anyMatch(s -> name.equals(s.getRuleName()))) {
                        nameStatesWithRule.add(nameState);
                    }
                }
                final Set<NameState> nameStatesOfPattern = byteMachine.findAllPatterns(pattern);
                final String message = "a sub-rule is only on NameStates that its pattern leads to, and on at least "
                        + "one: " + context + " rule=" + name + " pattern=" + pattern + " NameStates with the rule="
                        + nameStatesWithRule + " NameStates of the pattern=" + nameStatesOfPattern;
                assertTrue(message, !nameStatesWithRule.isEmpty()
                        && nameStatesOfPattern.containsAll(nameStatesWithRule));
            }
        }
    }

    private static Set<NameState> reachableNameStates(final ByteMachine byteMachine) {
        final Set<NameState> nameStates = new HashSet<>();
        for (final ByteState state : ByteMachineTest.reachableByteStates(byteMachine)) {
            for (final ByteTransition transition : state.getTransitions()) {
                for (final SingleByteTransition single : transition.expand()) {
                    for (final ByteMatch match : single.getMatches()) {
                        nameStates.add(match.getNextNameState());
                    }
                }
            }
        }
        return nameStates;
    }

    private static Machine singlePatternMachine(final Patterns pattern,
                                                final Map<Patterns, Machine> singlePatternMachines) {
        Machine machine = singlePatternMachines.get(pattern);
        if (machine == null) {
            machine = new Machine();
            machine.addPatternRule("single", Collections.singletonMap(FIELD, Collections.singletonList(pattern)));
            singlePatternMachines.put(pattern, machine);
        }
        return machine;
    }

    private static Map<String, Set<Patterns>> patternsOfRules(final List<Rule> rules) throws Exception {
        final Map<String, Set<Patterns>> nameToPatterns = new TreeMap<>();
        for (final Rule rule : rules) {
            nameToPatterns.computeIfAbsent(rule.name, name -> new HashSet<>()).addAll(patternsOf(rule.json));
        }
        return nameToPatterns;
    }

    private static Set<Patterns> patternsOf(final String json) throws Exception {
        final Set<Patterns> patterns = new HashSet<>();
        for (final Map<String, List<Patterns>> subRule : JsonRuleCompiler.compile(json)) {
            patterns.addAll(subRule.get(FIELD));
        }
        return patterns;
    }

    private static String ruleJson(final Collection<String> patterns) {
        return "{" + fieldJson(FIELD, patterns) + "}";
    }

    private static String fieldJson(final String field, final Collection<String> patterns) {
        return "\"" + field + "\": [" + String.join(", ", patterns) + "]";
    }

    private static String ruleJsonOfSubRules(final List<Set<String>> subRules) {
        final List<String> subRuleJsons = new ArrayList<>();
        for (final Set<String> subRule : subRules) {
            subRuleJsons.add(ruleJson(subRule));
        }
        return orOfSubRules(subRuleJsons);
    }

    private static String orOfSubRules(final List<String> subRuleJsons) {
        if (subRuleJsons.size() == 1) {
            return subRuleJsons.get(0);
        }
        return "{\"$or\": [" + String.join(", ", subRuleJsons) + "]}";
    }

    private static List<String> allValues(final String[] alphabet, final int minLength, final int maxLength) {
        final List<String> values = new ArrayList<>();
        List<String> previousLength = Collections.singletonList("");
        if (minLength == 0) {
            values.add("");
        }
        for (int length = 1; length <= maxLength; length++) {
            final List<String> currentLength = new ArrayList<>();
            for (final String prefix : previousLength) {
                for (final String character : alphabet) {
                    currentLength.add(prefix + character);
                }
            }
            if (length >= minLength) {
                values.addAll(currentLength);
            }
            previousLength = currentLength;
        }
        return values;
    }

    private enum Operation {
        ADD,
        ADD_WITH_ONE_MORE_VALUE,
        ADD_DOLLAR_OR_SUB_RULES_THAT_SHARE_A_VALUE,
        DELETE_SOME_VALUES
    }

    private interface MachineAssertion {
        void assertMachine(String context, Random random) throws Exception;
    }

    private static final class Rule {
        private final String name;
        private final String json;

        private Rule(final String name, final String pattern) {
            this.name = name;
            this.json = ruleJson(Collections.singletonList(pattern));
        }

        @Override
        public String toString() {
            return name + "=" + json;
        }
    }
}
