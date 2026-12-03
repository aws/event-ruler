package software.amazon.event.ruler;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

final class SubRuleInvariants {

    private SubRuleInvariants() { }

    static void assertEntriesArePathsOfBoxes(final GenericMachine<?> machine, final Collection<?> ruleNames,
                                             final String context) {
        final SubRuleContext.Generator generator = machine.getSubRuleContextGenerator();
        final Set<Entry> entriesOfBoxes = new HashSet<>();
        final Set<String> keysOfBoxes = new HashSet<>();
        final Set<Patterns> patternsOfBoxes = new HashSet<>();
        int namesWithSubRules = 0;
        for (final Object ruleName : ruleNames) {
            final Set<SubRuleContext> subRules = generator.liveIdsOfName(ruleName);
            if (subRules == null) {
                continue;
            }
            namesWithSubRules++;
            for (final SubRuleContext subRule : subRules) {
                final PatternBox box = generator.getBox(subRule);
                addPaths(machine.getStartState(), 0, box, subRule, entriesOfBoxes, context);
                for (int keyIndex = 0; keyIndex < box.keyCount(); keyIndex++) {
                    keysOfBoxes.add(box.key(keyIndex));
                    patternsOfBoxes.addAll(patternsOf(box, keyIndex));
                }
            }
        }
        assertEquals(context, namesWithSubRules, generator.getRuleCount());
        assertEquals(context, entriesOfBoxes, entriesInMachine(machine, keysOfBoxes, patternsOfBoxes));
    }

    private static void addPaths(final NameState state, final int keyIndex, final PatternBox box,
                                 final SubRuleContext subRule, final Set<Entry> entries, final String context) {
        final String key = box.key(keyIndex);
        final boolean isTerminal = box.isTerminal(keyIndex);
        final Set<NameState> nameStatesOfSubRule = new HashSet<>();
        for (final Patterns pattern : patternsOf(box, keyIndex)) {
            boolean found = false;
            for (final NameState nextNameState : GenericMachine.nextNameStates(state, key, pattern)) {
                final Set<SubRuleContext> subRuleIds = nextNameState.getSubRuleIdsForPattern(pattern, isTerminal);
                if (subRuleIds != null && subRuleIds.contains(subRule)) {
                    entries.add(new Entry(nextNameState, pattern, isTerminal, subRule));
                    nameStatesOfSubRule.add(nextNameState);
                    found = true;
                }
            }
            assertTrue(context + ": " + box + " has no entry for " + key + " " + pattern, found);
        }
        if (!isTerminal) {
            for (final NameState nextNameState : nameStatesOfSubRule) {
                addPaths(nextNameState, keyIndex + 1, box, subRule, entries, context);
            }
        }
    }

    static List<Patterns> patternsOf(final PatternBox box, final int keyIndex) {
        final List<Patterns> patterns = new ArrayList<>(box.patternCount(keyIndex));
        for (int patternIndex = 0; patternIndex < box.patternCount(keyIndex); patternIndex++) {
            patterns.add(box.pattern(keyIndex, patternIndex));
        }
        return patterns;
    }

    private static Set<Entry> entriesInMachine(final GenericMachine<?> machine, final Set<String> keysOfBoxes,
                                               final Set<Patterns> patternsOfBoxes) {
        final Set<Entry> entries = new HashSet<>();
        for (final NameState nameState : nameStatesInMachine(machine, keysOfBoxes, patternsOfBoxes)) {
            addEntries(nameState, entries);
        }
        return entries;
    }

    private static Set<NameState> nameStatesInMachine(final GenericMachine<?> machine, final Set<String> keysOfBoxes,
                                                      final Set<Patterns> patternsOfBoxes) {
        final Set<Object> objects = new HashSet<>();
        final Set<NameState> nameStates = new HashSet<>(Collections.singleton(machine.getStartState()));
        final Set<Patterns> patterns = new HashSet<>(patternsOfBoxes);
        final Set<String> keys = new HashSet<>(keysOfBoxes);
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
