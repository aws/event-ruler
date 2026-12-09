package software.amazon.event.ruler;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class MachineSetOfCombinationsRandomizedTest {

    private static final int SCRIPTS_PER_FAMILY = 300;
    private static final int STEPS_PER_SCRIPT = 8;
    private static final int MAX_PATTERNS_PER_FIELD = 3;
    private static final String[] NAMES = {"r", "q"};
    private static final String[] KEYS = {"a", "b", "c"};
    private static final String ABSENT = null;
    private static final String REFERENCE_NAME_SEPARATOR = "#";

    private static final class Event {
        private final String json;
        private final Map<String, String> values;

        private Event(final String json, final Map<String, String> values) {
            this.json = json;
            this.values = values;
        }
    }

    private static final class Family {
        private final String name;
        private final Map<String, List<String>> patterns = new LinkedHashMap<>();
        private final Map<String, List<String>> eventValues = new LinkedHashMap<>();

        private Family(final String name) {
            this.name = name;
        }
    }

    private static Family exactFamily() {
        final Family family = new Family("exact");
        family.patterns.put("a", Arrays.asList("\"x\"", "\"y\"", "\"z\""));
        family.patterns.put("b", Arrays.asList("\"1\"", "\"2\"", "\"3\""));
        family.patterns.put("c", Arrays.asList("\"p\"", "\"q\""));
        family.eventValues.put("a", Arrays.asList("\"x\"", "\"y\"", "\"z\"", ABSENT));
        family.eventValues.put("b", Arrays.asList("\"1\"", "\"2\"", "\"3\"", ABSENT));
        family.eventValues.put("c", Arrays.asList("\"p\"", "\"q\"", ABSENT));
        return family;
    }

    private static Family mixedFamily() {
        final Family family = new Family("mixed");
        family.patterns.put("a", Arrays.asList("\"x\"", "\"y\"", "{\"prefix\": \"x\"}",
                "{\"equals-ignore-case\": \"W\"}", "{\"wildcard\": \"z*\"}", "{\"exists\": false}"));
        family.patterns.put("b", Arrays.asList("\"1\"", "2", "{\"prefix\": \"1\"}", "{\"exists\": false}"));
        family.patterns.put("c", Arrays.asList("\"p\"", "{\"prefix\": \"p\"}", "{\"equals-ignore-case\": \"Q\"}",
                "{\"wildcard\": \"r*\"}"));
        family.eventValues.put("a", Arrays.asList("\"x\"", "\"y\"", "\"xy\"", "\"w\"", "\"W\"", "\"zz\"", ABSENT));
        family.eventValues.put("b", Arrays.asList("\"1\"", "2", "\"2\"", "\"12\"", ABSENT));
        family.eventValues.put("c", Arrays.asList("\"p\"", "\"pq\"", "\"q\"", "\"Q\"", "\"rs\"", ABSENT));
        return family;
    }

    private static Family sharedPathFamily() {
        final Family family = new Family("shared path");
        family.patterns.put("a", Arrays.asList("\"zz\"", "{\"wildcard\": \"z*\"}", "{\"prefix\": \"z\"}",
                "\"w\"", "{\"equals-ignore-case\": \"W\"}"));
        family.patterns.put("b", Arrays.asList("\"1\"", "\"12\"", "{\"prefix\": \"1\"}"));
        family.patterns.put("c", Arrays.asList("\"pq\"", "{\"wildcard\": \"*q\"}", "{\"prefix\": \"p\"}"));
        family.eventValues.put("a", Arrays.asList("\"zz\"", "\"zy\"", "\"w\"", "\"W\"", ABSENT));
        family.eventValues.put("b", Arrays.asList("\"1\"", "\"12\"", "\"13\"", ABSENT));
        family.eventValues.put("c", Arrays.asList("\"pq\"", "\"rq\"", "\"pr\"", ABSENT));
        return family;
    }

    @Test
    public void WHEN_ExactRulesAreAddedAndDeleted_THEN_MachineHoldsSetOfCombinations() throws Exception {
        runScripts(exactFamily());
    }

    @Test
    public void WHEN_MixedRulesAreAddedAndDeleted_THEN_MachineHoldsSetOfCombinations() throws Exception {
        runScripts(mixedFamily());
    }

    @Test
    public void WHEN_RulesWithSharedPathsAreAddedAndDeleted_THEN_MachineHoldsSetOfCombinations() throws Exception {
        runScripts(sharedPathFamily());
    }

    private static void runScripts(final Family family) throws Exception {
        final List<Event> events = events(family);
        final Map<List<Object>, Boolean> patternAndValueToMatch = new HashMap<>();
        for (final boolean additionalNameStateReuse : new boolean[] {false, true}) {
            for (int seed = 0; seed < SCRIPTS_PER_FAMILY; seed++) {
                runScript(family, events, patternAndValueToMatch, additionalNameStateReuse, seed);
            }
        }
    }

    private static void runScript(final Family family, final List<Event> events,
                                  final Map<List<Object>, Boolean> patternAndValueToMatch,
                                  final boolean additionalNameStateReuse, final int seed) throws Exception {
        final Random random = new Random(seed);
        final Machine machine = Machine.builder().withAdditionalNameStateReuse(additionalNameStateReuse).build();
        final Map<String, Set<Map<String, Patterns>>> held = new HashMap<>();
        final List<Operation> adds = new ArrayList<>();
        final List<Operation> script = new ArrayList<>();
        for (int step = 0; step < STEPS_PER_SCRIPT; step++) {
            final Operation operation = nextOperation(family, random, adds);
            script.add(operation);
            apply(machine, held, operation);
            checkStep(family, events, patternAndValueToMatch, machine, held, additionalNameStateReuse, seed, script);
        }
        for (final Operation add : adds) {
            final Operation delete = Operation.delete(add.name, add.boxes);
            script.add(delete);
            apply(machine, held, delete);
            checkStep(family, events, patternAndValueToMatch, machine, held, additionalNameStateReuse, seed, script);
        }
        final String context = context(family, additionalNameStateReuse, seed, script);
        assertTrue(context, machine.isEmpty());
        assertEquals(context, 1, machine.approximateObjectCount(Integer.MAX_VALUE));
        for (final String name : NAMES) {
            final Set<SubRuleContext> liveIds = machine.getSubRuleContextGenerator().liveIdsOfName(name);
            assertTrue(context, liveIds == null || liveIds.isEmpty());
        }
    }

    private static final class Operation {
        private final boolean isAdd;
        private final String name;
        private final List<Map<String, List<String>>> boxes;

        private Operation(final boolean isAdd, final String name, final List<Map<String, List<String>>> boxes) {
            this.isAdd = isAdd;
            this.name = name;
            this.boxes = boxes;
        }

        private static Operation add(final String name, final List<Map<String, List<String>>> boxes) {
            return new Operation(true, name, boxes);
        }

        private static Operation delete(final String name, final List<Map<String, List<String>>> boxes) {
            return new Operation(false, name, boxes);
        }

        private String rule() {
            final List<String> boxesJson = new ArrayList<>();
            for (final Map<String, List<String>> box : boxes) {
                boxesJson.add(boxJson(box));
            }
            return boxesJson.size() == 1 ? boxesJson.get(0) : "{\"$or\": [" + String.join(", ", boxesJson) + "]}";
        }

        @Override
        public String toString() {
            return (isAdd ? "add " : "delete ") + name + " " + rule();
        }
    }

    private static Operation nextOperation(final Family family, final Random random, final List<Operation> adds) {
        final String name = NAMES[random.nextInt(NAMES.length)];
        final int kind = random.nextInt(10);
        if (adds.isEmpty() || kind < 3) {
            return add(adds, name, Collections.singletonList(randomBox(family, random)));
        }
        if (kind == 3) {
            return add(adds, name, randomOrRule(family, random));
        }
        final Operation earlierAdd = adds.get(random.nextInt(adds.size()));
        if (kind == 4) {
            return add(adds, earlierAdd.name, changeLists(family, random, earlierAdd.boxes));
        }
        if (kind == 5) {
            return Operation.delete(earlierAdd.name, earlierAdd.boxes);
        }
        if (kind == 6) {
            return Operation.delete(earlierAdd.name, changeLists(family, random, earlierAdd.boxes));
        }
        if (kind == 7) {
            return Operation.delete(earlierAdd.name, randomOrRule(family, random));
        }
        if (kind == 8) {
            return Operation.delete(earlierAdd.name, subBoxes(random, earlierAdd.boxes));
        }
        return Operation.delete(name, Collections.singletonList(randomBox(family, random)));
    }

    private static Operation add(final List<Operation> adds, final String name,
                                 final List<Map<String, List<String>>> boxes) {
        final Operation add = Operation.add(name, boxes);
        adds.add(add);
        return add;
    }

    private static Map<String, List<String>> randomBox(final Family family, final Random random) {
        final List<String> keys = new ArrayList<>();
        while (keys.isEmpty()) {
            for (final String key : KEYS) {
                if (random.nextBoolean()) {
                    keys.add(key);
                }
            }
        }
        final Map<String, List<String>> box = new TreeMap<>();
        for (final String key : keys) {
            box.put(key, randomSubList(random, family.patterns.get(key)));
        }
        return box;
    }

    private static List<Map<String, List<String>>> randomOrRule(final Family family, final Random random) {
        return Arrays.asList(randomBox(family, random), randomBox(family, random));
    }

    private static List<Map<String, List<String>>> changeLists(final Family family, final Random random,
                                                               final List<Map<String, List<String>>> boxes) {
        final List<Map<String, List<String>>> changed = new ArrayList<>();
        for (final Map<String, List<String>> box : boxes) {
            final Map<String, List<String>> changedBox = new TreeMap<>();
            for (final Map.Entry<String, List<String>> field : box.entrySet()) {
                final List<String> patterns = random.nextBoolean() ? field.getValue()
                        : randomSubList(random, family.patterns.get(field.getKey()));
                changedBox.put(field.getKey(), patterns);
            }
            changed.add(changedBox);
        }
        return changed;
    }

    private static List<Map<String, List<String>>> subBoxes(final Random random,
                                                            final List<Map<String, List<String>>> boxes) {
        final List<Map<String, List<String>>> parts = new ArrayList<>();
        for (final Map<String, List<String>> box : boxes) {
            final Map<String, List<String>> part = new TreeMap<>();
            for (final Map.Entry<String, List<String>> field : box.entrySet()) {
                part.put(field.getKey(), randomSubList(random, field.getValue()));
            }
            parts.add(part);
        }
        return parts;
    }

    private static List<String> randomSubList(final Random random, final List<String> patterns) {
        final List<String> shuffled = new ArrayList<>(patterns);
        Collections.shuffle(shuffled, random);
        final int size = 1 + random.nextInt(Math.min(MAX_PATTERNS_PER_FIELD, shuffled.size()));
        return new ArrayList<>(shuffled.subList(0, size));
    }

    private static String boxJson(final Map<String, List<String>> box) {
        final StringBuilder json = new StringBuilder("{");
        for (final Map.Entry<String, List<String>> field : box.entrySet()) {
            json.append(json.length() == 1 ? "" : ", ").append('"').append(field.getKey()).append("\": [")
                    .append(String.join(", ", field.getValue())).append(']');
        }
        return json.append('}').toString();
    }

    private static void apply(final Machine machine, final Map<String, Set<Map<String, Patterns>>> held,
                              final Operation operation) throws Exception {
        final String rule = operation.rule();
        final Set<Map<String, Patterns>> combinations = held.computeIfAbsent(operation.name, k -> new HashSet<>());
        for (final Map<String, List<Patterns>> subRule : JsonRuleCompiler.compile(rule)) {
            if (operation.isAdd) {
                combinations.addAll(combinationsOf(subRule));
            } else {
                combinations.removeAll(combinationsOf(subRule));
            }
        }
        if (operation.isAdd) {
            machine.addRule(operation.name, rule);
        } else {
            machine.deleteRule(operation.name, rule);
        }
    }

    private static Set<Map<String, Patterns>> combinationsOf(final Map<String, List<Patterns>> subRule) {
        final List<String> keys = new ArrayList<>(subRule.keySet());
        final List<List<Patterns>> patternsPerField = new ArrayList<>();
        for (final String key : keys) {
            patternsPerField.add(subRule.get(key));
        }
        final Set<Map<String, Patterns>> combinations = new HashSet<>();
        for (final List<Patterns> patterns : CartesianProduct.of(patternsPerField)) {
            final Map<String, Patterns> combination = new HashMap<>();
            for (int i = 0; i < keys.size(); i++) {
                combination.put(keys.get(i), patterns.get(i));
            }
            combinations.add(combination);
        }
        return combinations;
    }

    private static void checkStep(final Family family, final List<Event> events,
                                  final Map<List<Object>, Boolean> patternAndValueToMatch, final Machine machine,
                                  final Map<String, Set<Map<String, Patterns>>> held,
                                  final boolean additionalNameStateReuse, final int seed,
                                  final List<Operation> script) throws Exception {
        final String context = context(family, additionalNameStateReuse, seed, script);
        final Machine reference = referenceMachine(held);
        for (final Event event : events) {
            final Set<String> expected = expectedNames(held, event, patternAndValueToMatch);
            assertEquals(context + " event " + event.json, expected,
                    new HashSet<>(machine.rulesForJSONEvent(event.json)));
            assertEquals(context + " event " + event.json + " (rulesForEvent)", expected,
                    new HashSet<>(machine.rulesForEvent(event.json)));
            final Set<String> namesOfReference = new HashSet<>();
            for (final String referenceName : reference.rulesForJSONEvent(event.json)) {
                namesOfReference.add(referenceName.substring(0, referenceName.indexOf(REFERENCE_NAME_SEPARATOR)));
            }
            assertEquals(context + " event " + event.json + " (machine built from the held combinations)", expected,
                    namesOfReference);
        }
        SubRuleInvariants.assertEntriesArePathsOfSubRules(machine, Arrays.asList(NAMES), Arrays.asList(KEYS), context);
        if (held.values().stream().allMatch(Set::isEmpty)) {
            assertTrue(context, machine.isEmpty());
        }
    }

    // The names that hold a combination whose pattern of each field matches the event. The machine under test is
    // not asked: a machine that drops an add or a delete would otherwise agree with a second machine that drops it
    // too.
    private static Set<String> expectedNames(final Map<String, Set<Map<String, Patterns>>> held, final Event event,
                                             final Map<List<Object>, Boolean> patternAndValueToMatch)
            throws Exception {
        final Set<String> names = new HashSet<>();
        for (final Map.Entry<String, Set<Map<String, Patterns>>> name : held.entrySet()) {
            for (final Map<String, Patterns> combination : name.getValue()) {
                boolean isMatch = true;
                for (final Map.Entry<String, Patterns> field : combination.entrySet()) {
                    isMatch = isMatch && matches(field.getKey(), field.getValue(), event.values.get(field.getKey()),
                            patternAndValueToMatch);
                }
                if (isMatch) {
                    names.add(name.getKey());
                    break;
                }
            }
        }
        return names;
    }

    // Whether one pattern matches one value of a field, read from a machine that holds this pattern alone.
    private static boolean matches(final String key, final Patterns pattern, final String value,
                                   final Map<List<Object>, Boolean> patternAndValueToMatch) throws Exception {
        final List<Object> patternAndValue = Arrays.asList(key, pattern, value);
        Boolean isMatch = patternAndValueToMatch.get(patternAndValue);
        if (isMatch == null) {
            final Machine machine = new Machine();
            machine.addPatternRule("single", Collections.singletonMap(key, Collections.singletonList(pattern)));
            final String event = value == ABSENT ? "{}" : "{\"" + key + "\": " + value + "}";
            isMatch = !machine.rulesForJSONEvent(event).isEmpty();
            patternAndValueToMatch.put(patternAndValue, isMatch);
        }
        return isMatch;
    }

    private static Machine referenceMachine(final Map<String, Set<Map<String, Patterns>>> held) {
        final Machine reference = new Machine();
        int combinationIndex = 0;
        for (final Map.Entry<String, Set<Map<String, Patterns>>> name : held.entrySet()) {
            for (final Map<String, Patterns> combination : name.getValue()) {
                final Map<String, List<Patterns>> rule = new HashMap<>();
                for (final Map.Entry<String, Patterns> field : combination.entrySet()) {
                    rule.put(field.getKey(), Collections.singletonList(field.getValue()));
                }
                reference.addPatternRule(name.getKey() + REFERENCE_NAME_SEPARATOR + combinationIndex++, rule);
            }
        }
        return reference;
    }

    private static List<Event> events(final Family family) {
        final List<List<String>> valuesPerField = new ArrayList<>();
        for (final String key : KEYS) {
            valuesPerField.add(family.eventValues.get(key));
        }
        final List<Event> events = new ArrayList<>();
        for (final List<String> values : CartesianProduct.of(valuesPerField)) {
            final List<String> fields = new ArrayList<>();
            final Map<String, String> valueOfKey = new HashMap<>();
            for (int i = 0; i < KEYS.length; i++) {
                valueOfKey.put(KEYS[i], values.get(i));
                if (values.get(i) != ABSENT) {
                    fields.add("\"" + KEYS[i] + "\": " + values.get(i));
                }
            }
            events.add(new Event("{" + String.join(", ", fields) + "}", valueOfKey));
        }
        return events;
    }

    private static String context(final Family family, final boolean additionalNameStateReuse, final int seed,
                                  final List<Operation> script) {
        return "family " + family.name + " reuse " + additionalNameStateReuse + " seed " + seed + " script "
                + script;
    }
}
