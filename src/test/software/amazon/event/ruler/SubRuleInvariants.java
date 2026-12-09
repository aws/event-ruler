package software.amazon.event.ruler;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

final class SubRuleInvariants {

    private SubRuleInvariants() { }

    /**
     * Checks that the machine has an entry of a sub-rule exactly where the patterns of the sub-rule lead, and that
     * the generator counts exactly the given rule names that it has registered and exactly their sub-rules.
     *
     * @param machine the machine
     * @param ruleNames every rule name that the machine may hold
     * @param keys every key that a rule of the machine may have
     * @param context a text for the failure message
     */
    static void assertEntriesArePathsOfSubRules(final GenericMachine<?> machine, final Collection<?> ruleNames,
                                                final Collection<String> keys, final String context) {
        final SubRuleContext.Generator generator = machine.getSubRuleContextGenerator();
        final Set<Entry> entriesOfSubRules = new HashSet<>();
        final Set<Patterns> patternsOfSubRules = new HashSet<>();
        int registeredNames = 0;
        int subRuleCount = 0;
        for (final Object ruleName : ruleNames) {
            final Set<SubRuleContext> subRules = generator.liveIdsOfName(ruleName);
            if (subRules == null) {
                continue;
            }
            registeredNames++;
            subRuleCount += subRules.size();
            for (final SubRuleContext subRule : subRules) {
                addPaths(generator, machine.getStartState(), 0, subRule, keys, entriesOfSubRules, context);
                for (int keyIndex = 0; keyIndex < generator.getKeyCount(subRule); keyIndex++) {
                    patternsOfSubRules.addAll(generator.getPatterns(subRule, keyIndex));
                }
            }
        }
        assertEquals(context, registeredNames, generator.getRuleCount());
        assertEquals(context, subRuleCount, generator.getSubRuleCount());
        assertEquals(context, entriesOfSubRules,
                entriesInMachine(machine, new HashSet<>(keys), patternsOfSubRules));
    }

    private static void addPaths(final SubRuleContext.Generator generator, final NameState state,
                                 final int keyIndex, final SubRuleContext subRule, final Collection<String> keys,
                                 final Set<Entry> entries, final String context) {
        final boolean isTerminal = keyIndex + 1 == generator.getKeyCount(subRule);
        final List<Patterns> patterns = generator.getPatterns(subRule, keyIndex);
        final String key = keyOfSubRule(state, patterns.get(0), subRule, isTerminal, keys);
        assertNotNull(context + ": a sub-rule of " + subRule.getRuleName() + " has no entry for "
                + patterns.get(0) + " under any key", key);
        final Set<NameState> nameStatesOfSubRule = new HashSet<>();
        for (final Patterns pattern : patterns) {
            boolean found = false;
            for (final NameState nextNameState : GenericMachine.nextNameStates(state, key, pattern)) {
                final Set<SubRuleContext> subRuleIds = nextNameState.getSubRuleIdsForPattern(pattern, isTerminal);
                if (subRuleIds != null && subRuleIds.contains(subRule)) {
                    entries.add(new Entry(nextNameState, pattern, isTerminal, subRule));
                    nameStatesOfSubRule.add(nextNameState);
                    found = true;
                }
            }
            assertTrue(context + ": a sub-rule of " + subRule.getRuleName() + " has no entry for " + key + " "
                    + pattern, found);
        }
        if (!isTerminal) {
            for (final NameState nextNameState : nameStatesOfSubRule) {
                addPaths(generator, nextNameState, keyIndex + 1, subRule, keys, entries, context);
            }
        }
    }

    // The generator keeps the patterns of a sub-rule for each of its keys, and not the keys. The key of a sub-rule
    // at a NameState is the one under which its first pattern there leads to an entry of the sub-rule. An entry
    // under another key is found by the comparison with the entries in the machine.
    private static String keyOfSubRule(final NameState state, final Patterns pattern, final SubRuleContext subRule,
                                       final boolean isTerminal, final Collection<String> keys) {
        for (final String key : keys) {
            for (final NameState nextNameState : GenericMachine.nextNameStates(state, key, pattern)) {
                final Set<SubRuleContext> subRuleIds = nextNameState.getSubRuleIdsForPattern(pattern, isTerminal);
                if (subRuleIds != null && subRuleIds.contains(subRule)) {
                    return key;
                }
            }
        }
        return null;
    }

    private static Set<Entry> entriesInMachine(final GenericMachine<?> machine, final Set<String> keysOfSubRules,
                                               final Set<Patterns> patternsOfSubRules) {
        final Set<Entry> entries = new HashSet<>();
        for (final NameState nameState : nameStatesInMachine(machine, keysOfSubRules, patternsOfSubRules)) {
            addEntries(nameState, entries);
        }
        return entries;
    }

    private static Set<NameState> nameStatesInMachine(final GenericMachine<?> machine,
                                                      final Set<String> keysOfSubRules,
                                                      final Set<Patterns> patternsOfSubRules) {
        final Set<Object> objects = new HashSet<>();
        final Set<NameState> nameStates = new HashSet<>(Collections.singleton(machine.getStartState()));
        final Set<Patterns> patterns = new HashSet<>(patternsOfSubRules);
        final Set<String> keys = new HashSet<>(keysOfSubRules);
        int previousSize = -1;
        while (previousSize != nameStates.size() + patterns.size() + keys.size()) {
            previousSize = nameStates.size() + patterns.size() + keys.size();
            for (final NameState nameState : new ArrayList<>(nameStates)) {
                nameState.gatherObjects(objects, Integer.MAX_VALUE);
            }
            for (final Object object : objects) {
                if (object instanceof NameState) {
                    nameStates.add((NameState) object);
                } else if (object instanceof Patterns) {
                    patterns.add((Patterns) object);
                }
            }
            for (final NameState nameState : nameStates) {
                keys.addAll(nameState.getValueTransitionKeys());
            }
            for (final NameState nameState : new ArrayList<>(nameStates)) {
                for (final String key : keys) {
                    for (final Patterns pattern : patterns) {
                        nameStates.addAll(GenericMachine.nextNameStates(nameState, key, pattern));
                    }
                }
            }
        }
        return nameStates;
    }

    private static void addEntries(final NameState nameState, final Set<Entry> entries) {
        for (final boolean isTerminal : new boolean[] {true, false}) {
            final Set<Patterns> patterns = isTerminal ? nameState.getTerminalPatterns()
                    : nameState.getNonTerminalPatterns();
            for (final Patterns pattern : patterns) {
                for (final SubRuleContext subRule : nameState.getSubRuleIdsForPattern(pattern, isTerminal)) {
                    entries.add(new Entry(nameState, pattern, isTerminal, subRule));
                }
            }
        }
    }

    private static final class Entry {
        private final NameState nameState;
        private final Patterns pattern;
        private final boolean isTerminal;
        private final SubRuleContext subRule;

        private Entry(final NameState nameState, final Patterns pattern, final boolean isTerminal,
                      final SubRuleContext subRule) {
            this.nameState = nameState;
            this.pattern = pattern;
            this.isTerminal = isTerminal;
            this.subRule = subRule;
        }

        @Override
        public boolean equals(final Object o) {
            if (!(o instanceof Entry)) {
                return false;
            }
            final Entry other = (Entry) o;
            return nameState == other.nameState && pattern.equals(other.pattern) && isTerminal == other.isTerminal
                    && subRule.equals(other.subRule);
        }

        @Override
        public int hashCode() {
            return Objects.hash(System.identityHashCode(nameState), pattern, isTerminal, subRule);
        }

        @Override
        public String toString() {
            return "NameState@" + Integer.toHexString(System.identityHashCode(nameState)) + " " + pattern
                    + (isTerminal ? " terminal " : " non-terminal ") + subRule.getRuleName() + "/" + subRule.hashCode();
        }
    }
}
