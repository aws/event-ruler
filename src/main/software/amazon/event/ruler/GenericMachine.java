package software.amazon.event.ruler;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

import javax.annotation.Nonnull;

import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.databind.JsonNode;

/**
 *  Represents a state machine used to match name/value patterns to rules.
 *  The machine is thread safe. The concurrency strategy is:
 *  Multi-thread access assumed, single-thread update enforced by synchronized on
 *  addRule/deleteRule.
 *  ConcurrentHashMap and ConcurrentSkipListSet are used so that writer and readers can be in tables
 *  simultaneously. So all changes the writer made could be synced to and viable by all readers (in other threads).
 *  A match that runs while addRule or deleteRule changes the machine can see a partly applied change, e.g. a
 *  half-built rule. This has no side impact on rulesForEvent, because each step of routing checks the next State and
 *  the transition map before it moves forward. A match that starts after the call returns sees the result.
 *
 *  T is a type representing a Rule name, it should be an immutable class.
 */
public class GenericMachine<T> {
    /**
     * This could be increased but is an initial control
     */
    private static final int MAXIMUM_RULE_SIZE = 256;

    /**
     * Configuration for the Machine.
     */
    private final GenericMachineConfiguration configuration;

    /**
     * The start state of matching and adding rules.
     */
    private final NameState startState = new NameState();

    /**
     * A Map of all reference counts for each step in field name separated by "." used by current rules.
     * when reference count is 0, we could safely remove the key from map.
     * Use ConcurrentHashMap to support concurrent access.
     * For example, if we get rule { "a" : { "b" : [ 123 ] } }, the flatten field name is "a.b", the step name
     * will be "a" and "b", which will be tracked in this map.
     */
    private final Map<String, Integer> fieldStepsUsedRefCount = new ConcurrentHashMap<>();

    /**
     * Generate context for a sub-rule that can be passed through relevant methods.
     */
    private final SubRuleContext.Generator subRuleContextGenerator = new SubRuleContext.Generator();

    @Deprecated
    public GenericMachine() {
        this(builder().buildConfig());
    }

    protected GenericMachine(GenericMachineConfiguration configuration) {
        this.configuration = configuration;
    }

    /**
     * Return any rules that match the fields in the event in a way that is Array-Consistent (thus trailing "AC" on
     *  names of implementing classes). Array-Consistent means that we reject matches where fields which are members
     *  of different elements of the same JSON array in the event are matched.
     * @param jsonEvent The JSON representation of the event
     * @return list of rule names that match. The list may be empty but never null.
     */
    @SuppressWarnings("unchecked")
    public List<T> rulesForJSONEvent(final String jsonEvent) throws Exception {
        if (configuration.isUseStructuredMatching()) {
            return (List<T>) StructuredFinder.matchRules(jsonEvent, this, subRuleContextGenerator);
        }
        final Event event = new Event(jsonEvent, this);
        return (List<T>) ACFinder.matchRules(event, this, subRuleContextGenerator);
    }

    @SuppressWarnings("unchecked")
    public List<T> rulesForJSONEvent(final JsonNode eventRoot) {
        if (configuration.isUseStructuredMatching()) {
            return (List<T>) StructuredFinder.matchRules(eventRoot, this, subRuleContextGenerator);
        }
        final Event event = new Event(eventRoot, this);
        return (List<T>) ACFinder.matchRules(event, this, subRuleContextGenerator);
    }

    /**
     * Return any rules that match the fields in the event.
     *
     * @param jsonEvent The JSON representation of the event
     * @return list of rule names that match. The list may be empty but never null.
     * @deprecated The rulesForJSONEvent version provides array-consistent matching, which is probably what your users want.
     */
    @Deprecated
    @SuppressWarnings("unchecked")
    public List<T> rulesForEvent(final String jsonEvent) {
        return (List<T>) Finder.rulesForEvent(Event.flatten(jsonEvent), this, subRuleContextGenerator);
    }

    /**
     * Return any rules that match the fields in the event.
     *
     * @param event the fields are those from the JSON expression of the event, sorted by key.
     * @return list of rule names that match. The list may be empty but never null.
     */
    @SuppressWarnings("unchecked")
    public List<T> rulesForEvent(final List<String> event) {
        return (List<T>) Finder.rulesForEvent(event, this, subRuleContextGenerator);
    }

    /**
     * Return any rules that match the fields in the parsed Json event.
     *
     * @param eventRoot the root node of the parsed JSON.
     * @return list of rule names that match. The list may be empty but never null.
     * @deprecated The rulesForJSONEvent version provides array-consistent matching, which is probably what your users want.
     */
    @Deprecated
    @SuppressWarnings("unchecked")
    public List<T> rulesForEvent(final JsonNode eventRoot) {
        return (List<T>) Finder.rulesForEvent(Event.flatten(eventRoot), this, subRuleContextGenerator);
    }

    /**
     * Return any rules that match the fields in the event.
     *
     * @param event the fields are those from the JSON expression of the event, sorted by key.
     * @return list of rule names that match. The list may be empty but never null.
     */
    @SuppressWarnings("unchecked")
    public List<T> rulesForEvent(final String[] event) {
        return (List<T>) Finder.rulesForEvent(event, this, subRuleContextGenerator);
    }

    /**
     * The root state for the machine
     *
     * @return the root state, null if the machine has no rules in it
     */
    final NameState getStartState() {
        return startState;
    }

    final SubRuleContext.Generator getSubRuleContextGenerator() {
        return subRuleContextGenerator;
    }

    /**
     * Check to see whether a field step name is actually used in any rule.
     *
     * @param stepName the field step name to check
     * @return true if the field is used in any rule, false otherwise
     */
    boolean isFieldStepUsed(final String stepName) {
        if (fieldStepsUsedRefCount.get(stepName) != null) {
            return true;
        }
        // We need split step name further with "." to check each sub step individually to cover the case if customer
        // use the "." internally in field of event, e.g. rule: {"a.b" : [123]} and {"a" : { "b" : [123] }} will both
        // result "a" and "b" being added into fieldStepsUsedRefCount map in addPatternRule API, at that time, we
        // cannot distinguish the "." is from original event or added by us when we flatten the event, but they are
        // both possible to match some rules, so we do this check.
        // The main reason we decided to put "recordStep" work in addPatternRule API is this API have been used by many
        // customer directly already and we want them to get the same performance boost.
        if (stepName.contains(".")) {
            String[] steps = stepName.split("\\.");
            return Arrays.stream(steps).allMatch(step -> (fieldStepsUsedRefCount.get(step) != null));
        }
        return false;
    }

    /**
     * Add a rule to the machine.  A rule is a set of names, each of which is associated with one or more values.
     *
     * "synchronized" here is to ensure that only one thread is updating the machine at any point in time.
     * This method relies on the caller not changing the arguments while it is exiting - but once it has completed,
     *  this library has no dependence on those structures.
     * Multiple rules with the same name may be incrementally added, producing an "or" relationship with
     *  relationship with previous namevals added for that name. E.g.
     *   addRule r1  with namevalue {a,[1]}, then call again with r1 {a,[2]}, it will have same effect call addRule with
     *   r1 {a, [1,2]}
     *
     * @param name ARN of the rule
     * @param namevals names and values which make up the rule
     * @throws IllegalArgumentException if the value list of a field is empty
     */
    public void addRule(final T name, final Map<String, List<String>> namevals) {
        final Map<String, List<Patterns>> patternMap = new HashMap<>();
        for (final Map.Entry<String, List<String>> nameVal : namevals.entrySet()) {
            patternMap.put(nameVal.getKey(), nameVal.getValue().stream().map(Patterns::exactMatch).
                    collect(Collectors.toList()));
        }
        addPatternRule(name, patternMap);
    }

    /**
     * Add a rule to the machine. A rule is a set of names, each of which
     * is associated with one or more value-patterns. These can be simple values (like "1", "a", "true")
     * or more sophisticated (like {anything-but : "1", range: { ... } })
     *
     * @param name ARN of the rule4
     * @param namevals names and values which make up the rule
     * @throws IllegalArgumentException if the pattern list of a field is empty
     */
    public void addPatternRule(final T name, final Map<String, List<Patterns>> namevals) {
        checkRuleSize(name, namevals);
        final PatternBox box = PatternBox.forAdd(name, namevals);
        synchronized(this) {
            addSubRule(name, box);
        }
    }

    private static void checkRuleSize(final Object name, final Map<String, List<Patterns>> namevals) {
        if (namevals.size() > MAXIMUM_RULE_SIZE) {
            throw new RuntimeException("Size of rule '" + name + "' exceeds max value of " + MAXIMUM_RULE_SIZE);
        }
    }

    /**
     * Delete value combinations from a rule name. Only one thread changes the machine at a time.
     * This method relies on the caller not changing the arguments while it is executing - but once it has completed,
     *  this library has no dependence on those structures.
     * A rule name holds a set of value combinations: each sub-rule that addPatternRule added holds every combination
     *  of one pattern per field. This method removes the combinations of namevals from each sub-rule of the name
     *  that has the same fields, also when another add of the same name holds them. The other combinations stay.
     *  For example, after r1 {a, [1,2]}, a delete of r1 {a, [1]} leaves r1 {a, [2]}. A delete that names no
     *  combination of the name, for example a delete that is done again, changes nothing.
     *
     * @param name ARN of the rule
     * @param namevals names and values which make up the rule
     */
    public void deletePatternRule(final T name, final Map<String, List<Patterns>> namevals) {
        deletePatternRules(name, Collections.singletonList(namevals));
    }

    private void deletePatternRules(final T name, final List<Map<String, List<Patterns>>> subRules) {
        final List<PatternBox.Lookup> deletes = new ArrayList<>(subRules.size());
        for (final Map<String, List<Patterns>> namevals : subRules) {
            checkRuleSize(name, namevals);
            PatternBox.Lookup.forDelete(namevals).ifPresent(deletes::add);
        }
        if (deletes.isEmpty()) {
            return;
        }
        synchronized(this) {
            final List<String> deletedKeys = new ArrayList<>();
            for (final PatternBox.Lookup deleted : deletes) {
                deleteCombinations(name, deleted, deletedKeys);
            }
            checkAndDeleteUsedFields(deletedKeys);
        }
    }

    public void deleteRule(final T name, final Map<String, List<String>> namevals) {
        final Map<String, List<Patterns>> patternMap = new HashMap<>();
        for (final Map.Entry<String, List<String>> nameVal : namevals.entrySet()) {
            patternMap.put(nameVal.getKey(), nameVal.getValue().stream().map(Patterns::exactMatch)
                    .collect(Collectors.toList()));
        }
        deletePatternRule(name, patternMap);
    }

    private void deleteCombinations(final T name, final PatternBox.Lookup deleted, final List<String> deletedKeys) {
        for (final SubRuleContext held : candidateSubRules(name, deleted)) {
            final PatternBox heldBox = subRuleContextGenerator.getBox(held);
            if (deleted.namesEveryCombinationOf(heldBox)) {
                unregisterEverythingFrom(getStartState(), 0, heldBox, held, deletedKeys);
                subRuleContextGenerator.retire(held);
            } else {
                deleted.splitWhenNamingPartOf(heldBox).ifPresent(
                        split -> registerRestBeforeUnregisteringHeld(name, deleted, held, heldBox, split, deletedKeys));
            }
        }
    }

    private void registerRestBeforeUnregisteringHeld(final T name, final PatternBox.Lookup deleted,
                                                     final SubRuleContext held, final PatternBox heldBox,
                                                     final PatternBox.Split split, final List<String> deletedKeys) {
        for (final PatternBox restBox : split.rest()) {
            if (!isCoveredBySubRuleThatDeleteDoesNotChange(name, restBox, held, deleted)) {
                copyEntriesOfSubRule(getStartState(), 0, restBox, held, subRuleContextGenerator.generate(name, restBox));
            }
        }
        unregisterLostPatternsAtPivot(heldBox, split, held, deletedKeys);
        subRuleContextGenerator.replaceBox(held, split.kept());
    }

    private Collection<SubRuleContext> candidateSubRules(final T name, final PatternBox.Lookup deleted) {
        final Set<SubRuleContext> subRulesOfName = subRuleContextGenerator.liveIdsOfName(name);
        if (subRulesOfName == null) {
            return Collections.emptyList();
        }
        if (hasNoMoreSubRulesThanFirstFieldPatterns(subRulesOfName, deleted)) {
            return copyOfAllSubRulesOfName(subRulesOfName);
        }
        return subRulesAtEveryEntryOfDelete(subRulesOfName, deleted);
    }

    private static boolean hasNoMoreSubRulesThanFirstFieldPatterns(final Set<SubRuleContext> subRulesOfName,
                                                                   final PatternBox.Lookup deleted) {
        return subRulesOfName.size() <= deleted.patterns(0).size();
    }

    private static Collection<SubRuleContext> copyOfAllSubRulesOfName(final Set<SubRuleContext> subRulesOfName) {
        return new ArrayList<>(subRulesOfName);
    }

    private Collection<SubRuleContext> subRulesAtEveryEntryOfDelete(final Set<SubRuleContext> subRulesOfName,
                                                                   final PatternBox.Lookup deleted) {
        final List<List<Set<SubRuleContext>>> subRuleIdsForEachKey = subRuleIdsAtEntriesOfDelete(deleted);
        if (subRuleIdsForEachKey.isEmpty()) {
            return Collections.emptyList();
        }
        final int fewestKeyIndex = fewestEntriesKeyIndex(subRuleIdsForEachKey);
        final Set<SubRuleContext> candidates = new HashSet<>();
        for (final Set<SubRuleContext> subRuleIds : subRuleIdsForEachKey.get(fewestKeyIndex)) {
            for (final SubRuleContext subRuleId : subRuleIds) {
                if (subRulesOfName.contains(subRuleId)
                        && isAtEntryOfEveryKey(subRuleId, subRuleIdsForEachKey, fewestKeyIndex)) {
                    candidates.add(subRuleId);
                }
            }
        }
        return candidates;
    }

    private static int fewestEntriesKeyIndex(final List<List<Set<SubRuleContext>>> subRuleIdsForEachKey) {
        int fewestKeyIndex = 0;
        int fewestCount = Integer.MAX_VALUE;
        for (int keyIndex = 0; keyIndex < subRuleIdsForEachKey.size(); keyIndex++) {
            int count = 0;
            for (final Set<SubRuleContext> subRuleIds : subRuleIdsForEachKey.get(keyIndex)) {
                count += subRuleIds.size();
            }
            if (count < fewestCount) {
                fewestCount = count;
                fewestKeyIndex = keyIndex;
            }
        }
        return fewestKeyIndex;
    }

    private List<List<Set<SubRuleContext>>> subRuleIdsAtEntriesOfDelete(final PatternBox.Lookup deleted) {
        final List<List<Set<SubRuleContext>>> subRuleIdsForEachKey = new ArrayList<>(deleted.keyCount());
        Set<NameState> states = Collections.singleton(getStartState());
        for (int keyIndex = 0; keyIndex < deleted.keyCount(); keyIndex++) {
            final String key = deleted.key(keyIndex);
            final boolean isTerminal = keyIndex + 1 == deleted.keyCount();
            final List<Set<SubRuleContext>> subRuleIdsForKey = new ArrayList<>();
            final Set<NameState> nextStates = new HashSet<>();
            for (final NameState state : states) {
                for (final Patterns pattern : deleted.patterns(keyIndex)) {
                    for (final NameState nextNameState : nextNameStates(state, key, pattern)) {
                        final Set<SubRuleContext> subRuleIds =
                                nextNameState.getSubRuleIdsForPattern(pattern, isTerminal);
                        if (subRuleIds != null) {
                            subRuleIdsForKey.add(subRuleIds);
                            nextStates.add(nextNameState);
                        }
                    }
                }
            }
            if (subRuleIdsForKey.isEmpty()) {
                return Collections.emptyList();
            }
            subRuleIdsForEachKey.add(subRuleIdsForKey);
            states = nextStates;
        }
        return subRuleIdsForEachKey;
    }

    private static boolean isAtEntryOfEveryKey(final SubRuleContext subRuleId,
                                               final List<List<Set<SubRuleContext>>> subRuleIdsForEachKey,
                                               final int keyIndexToSkip) {
        for (int keyIndex = 0; keyIndex < subRuleIdsForEachKey.size(); keyIndex++) {
            if (keyIndex != keyIndexToSkip && !isInAny(subRuleId, subRuleIdsForEachKey.get(keyIndex))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isInAny(final SubRuleContext subRuleId, final List<Set<SubRuleContext>> subRuleIdSets) {
        for (final Set<SubRuleContext> subRuleIds : subRuleIdSets) {
            if (subRuleIds.contains(subRuleId)) {
                return true;
            }
        }
        return false;
    }

    private boolean isCoveredBySubRuleThatDeleteDoesNotChange(final T name, final PatternBox restBox,
                                                              final SubRuleContext held,
                                                              final PatternBox.Lookup deleted) {
        for (final SubRuleContext subRule : subRuleIdsAtFewestFirstFieldEntry(restBox, held)) {
            if (Objects.equals(name, subRule.getRuleName())) {
                final PatternBox box = subRuleContextGenerator.getBox(subRule);
                if (box != null && !deleted.namesCombinationOf(box) && box.contains(restBox)) {
                    return true;
                }
            }
        }
        return false;
    }

    private Set<SubRuleContext> subRuleIdsAtFewestFirstFieldEntry(final PatternBox box, final SubRuleContext held) {
        final List<Set<SubRuleContext>> subRuleIdSets = new ArrayList<>();
        final boolean isTerminal = box.isTerminal(0);
        visitEntriesOfSubRule(getStartState(), 0, box, held, (nameState, pattern) ->
                subRuleIdSets.add(nameState.getSubRuleIdsForPattern(pattern, isTerminal)));
        Set<SubRuleContext> fewest = Collections.emptySet();
        for (final Set<SubRuleContext> subRuleIds : subRuleIdSets) {
            if (fewest.isEmpty() || subRuleIds.size() < fewest.size()) {
                fewest = subRuleIds;
            }
        }
        return fewest;
    }

    private void copyEntriesOfSubRule(final NameState state, final int keyIndex, final PatternBox box,
                                      final SubRuleContext source, final SubRuleContext target) {
        final boolean isTerminal = box.isTerminal(keyIndex);
        final Set<NameState> nameStatesOfSource = visitEntriesOfSubRule(state, keyIndex, box, source,
                (nameState, pattern) -> nameState.addSubRule(target, pattern, isTerminal));
        if (!isTerminal) {
            for (final NameState nextNameState : nameStatesOfSource) {
                copyEntriesOfSubRule(nextNameState, keyIndex + 1, box, source, target);
            }
        }
    }

    private static Set<NameState> visitEntriesOfSubRule(final NameState state, final int keyIndex,
                                                        final PatternBox box, final SubRuleContext subRule,
                                                        final BiConsumer<NameState, Patterns> visitor) {
        final String key = box.key(keyIndex);
        final boolean isTerminal = box.isTerminal(keyIndex);
        final Set<NameState> nameStatesOfSubRule = new HashSet<>();
        for (int patternIndex = 0; patternIndex < box.patternCount(keyIndex); patternIndex++) {
            final Patterns pattern = box.pattern(keyIndex, patternIndex);
            for (final NameState nextNameState : nextNameStates(state, key, pattern)) {
                if (holdsSubRule(nextNameState, pattern, isTerminal, subRule)) {
                    visitor.accept(nextNameState, pattern);
                    nameStatesOfSubRule.add(nextNameState);
                }
            }
        }
        return nameStatesOfSubRule;
    }

    private static boolean holdsSubRule(final NameState nameState, final Patterns pattern, final boolean isTerminal,
                                        final SubRuleContext subRule) {
        final Set<SubRuleContext> subRuleIds = nameState.getSubRuleIdsForPattern(pattern, isTerminal);
        return subRuleIds != null && subRuleIds.contains(subRule);
    }

    private void unregisterLostPatternsAtPivot(final PatternBox heldBox, final PatternBox.Split split,
                                               final SubRuleContext held, final List<String> deletedKeys) {
        unregister(getStartState(), 0, heldBox, split.pivot(), split.heldWithLostPatternsAtPivot(), held,
                deletedKeys);
    }

    private void unregisterEverythingFrom(final NameState state, final int keyIndex, final PatternBox box,
                                          final SubRuleContext subRule, final List<String> deletedKeys) {
        unregister(state, keyIndex, box, keyIndex, box, subRule, deletedKeys);
    }

    private void unregister(final NameState state, final int keyIndex, final PatternBox box, final int pivot,
                            final PatternBox lost, final SubRuleContext subRule, final List<String> deletedKeys) {
        if (keyIndex < pivot) {
            for (final NameState nextNameState : visitEntriesOfSubRule(state, keyIndex, box, subRule,
                    (nameState, pattern) -> { })) {
                unregister(nextNameState, keyIndex + 1, box, pivot, lost, subRule, deletedKeys);
            }
            return;
        }
        final List<Set<NameState>> nextNameStatesOfLost = new ArrayList<>(lost.patternCount(keyIndex));
        final Set<NameState> nameStatesThatLostSubRule =
                removeLostEntries(state, keyIndex, lost, subRule, nextNameStatesOfLost);
        if (!box.isTerminal(keyIndex)) {
            for (final NameState nextNameState : nameStatesThatLostSubRule) {
                if (!nextNameState.hasSubRule(subRule)) {
                    unregisterEverythingFrom(nextNameState, keyIndex + 1, box, subRule, deletedKeys);
                }
            }
        }
        deleteUnusedPatterns(state, keyIndex, lost, nextNameStatesOfLost, deletedKeys);
    }

    private Set<NameState> removeLostEntries(final NameState state, final int keyIndex, final PatternBox lost,
                                             final SubRuleContext subRule,
                                             final List<Set<NameState>> nextNameStatesOfLost) {
        final String key = lost.key(keyIndex);
        final boolean isTerminal = lost.isTerminal(keyIndex);
        final Set<NameState> nameStatesThatLostSubRule = new HashSet<>();
        for (int patternIndex = 0; patternIndex < lost.patternCount(keyIndex); patternIndex++) {
            final Patterns pattern = lost.pattern(keyIndex, patternIndex);
            final Set<NameState> nextNameStates = nextNameStates(state, key, pattern);
            nextNameStatesOfLost.add(nextNameStates);
            for (final NameState nextNameState : nextNameStates) {
                if (nextNameState.deleteSubRule(subRule, pattern, isTerminal)) {
                    nameStatesThatLostSubRule.add(nextNameState);
                }
            }
        }
        return nameStatesThatLostSubRule;
    }

    private void deleteUnusedPatterns(final NameState state, final int keyIndex, final PatternBox lost,
                                      final List<Set<NameState>> nextNameStatesOfLost,
                                      final List<String> deletedKeys) {
        final String key = lost.key(keyIndex);
        for (int patternIndex = 0; patternIndex < lost.patternCount(keyIndex); patternIndex++) {
            final Patterns pattern = lost.pattern(keyIndex, patternIndex);
            final Set<NameState> nextNameStates = nextNameStatesOfLost.get(patternIndex);
            if (!nextNameStates.isEmpty() && noNameStateContainsPattern(nextNameStates, pattern)
                    && deletePattern(state, key, pattern)) {
                deletedKeys.add(key);
                state.removeNextNameState(key);
            }
        }
    }

    static Set<NameState> nextNameStates(final NameState state, final String key, final Patterns pattern) {
        if (isNamePattern(pattern)) {
            final NameMatcher<NameState> nameMatcher = state.getKeyTransitionOn(key);
            final NameState nextNameState = nameMatcher == null ? null : nameMatcher.findPattern(pattern);
            return nextNameState == null ? Collections.emptySet() : Collections.singleton(nextNameState);
        }
        final ByteMachine byteMachine = state.getTransitionOn(key);
        return byteMachine == null ? Collections.emptySet() : byteMachine.findAllPatterns(pattern);
    }

    private boolean noNameStateContainsPattern(final Set<NameState> nameStates, final Patterns pattern) {
        for (NameState nameState : nameStates) {
            if (doesNameStateContainPattern(nameState, pattern)) {
                return false;
            }
        }
        return true;
    }

    private boolean doesNameStateContainPattern(final NameState nameState, final Patterns pattern) {
        return nameState.getTerminalPatterns().contains(pattern) ||
                nameState.getNonTerminalPatterns().contains(pattern);
    }

    /**
     * Delete given pattern from either NameMatcher or ByteMachine. Remove the parent NameState's transition to
     * NameMatcher or ByteMachine if empty after pattern deletion.
     *
     * @param parentNameState The NameState transitioning to the NameMatcher or ByteMachine.
     * @param key The key we transition on.
     * @param pattern The pattern to delete.
     * @return True if and only if transition from parent NameState was removed.
     */
    private boolean deletePattern(final NameState parentNameState, final String key, Patterns pattern) {
        if (isNamePattern(pattern)) {
            NameMatcher<NameState> nameMatcher = parentNameState.getKeyTransitionOn(key);
            nameMatcher.deletePattern(pattern);
            if (nameMatcher.isEmpty()) {
                parentNameState.removeKeyTransition(key);
                return true;
            }
        } else {
            ByteMachine byteMachine = parentNameState.getTransitionOn(key);
            byteMachine.deletePattern(pattern);
            if (byteMachine.isEmpty()) {
                parentNameState.removeTransition(key);
                return true;
            }
        }
        return false;
    }

    /**
     * Add a rule to the machine.  A rule is a set of names, each of which
     * is associated with one or more values.
     *
     * @param name ARN of the rule
     * @param json the JSON form of the rule
     */
    public void addRule(final T name, final String json) throws IOException {
        try {
            JsonRuleCompiler.compile(json, configuration.isRuleOverriding(), configuration.isIgnoreTrailingContent()).forEach(rule -> addPatternRule(name, rule));
        } catch (JsonParseException e) {
            addPatternRule(name, RuleCompiler.compile(json, configuration.isRuleOverriding(), configuration.isIgnoreTrailingContent()));
        }
    }

    /**
     * Add a rule to the machine.  A rule is a set of names, each of which
     * is associated with one or more values.
     *
     * @param name ARN of the rule
     * @param json the JSON form of the rule
     */
    public void addRule(final T name, final Reader json) throws IOException {
        try {
            JsonRuleCompiler.compile(json, configuration.isRuleOverriding(), configuration.isIgnoreTrailingContent()).forEach(rule -> addPatternRule(name, rule));
        } catch (JsonParseException e) {
            addPatternRule(name, RuleCompiler.compile(json, configuration.isRuleOverriding(), configuration.isIgnoreTrailingContent()));
        }
    }

    /**
     * Add a rule from the machine.  A rule is a set of names, each of which
     * is associated with one or more values.
     *
     * @param name ARN of the rule
     * @param json the JSON form of the rule
     */
    public void addRule(final T name, final InputStream json) throws IOException {
        try {
            JsonRuleCompiler.compile(json, configuration.isRuleOverriding(), configuration.isIgnoreTrailingContent()).forEach(rule -> addPatternRule(name, rule));
        } catch (JsonParseException e) {
            addPatternRule(name, RuleCompiler.compile(json, configuration.isRuleOverriding(), configuration.isIgnoreTrailingContent()));
        }
    }

    /**
     * Add a rule to the machine.  A rule is a set of names, each of which
     * is associated with one or more values.
     *
     * @param name ARN of the rule
     * @param json the JSON form of the rule
     */
    public void addRule(final T name, final byte[] json) throws IOException {
        try {
            JsonRuleCompiler.compile(json, configuration.isRuleOverriding(), configuration.isIgnoreTrailingContent()).forEach(rule -> addPatternRule(name, rule));
        } catch (JsonParseException e) {
            addPatternRule(name, RuleCompiler.compile(json, configuration.isRuleOverriding(), configuration.isIgnoreTrailingContent()));
        }
    }

    /**
     * Delete a rule from the machine.  A rule is a set of names, each of which
     * is associated with one or more values.
     *
     * @param name ARN of the rule
     * @param json the JSON form of the rule
     */
    public void deleteRule(final T name, final String json) throws IOException {
        try {
            deletePatternRules(name, JsonRuleCompiler.compile(json, configuration.isRuleOverriding(),
                    configuration.isIgnoreTrailingContent()));
        } catch (JsonParseException e) {
            deletePatternRule(name, RuleCompiler.compile(json, configuration.isRuleOverriding(), configuration.isIgnoreTrailingContent()));
        }
    }

    /**
     * Delete a rule from the machine.  A rule is a set of names, each of which
     * is associated with one or more values.
     *
     * @param name ARN of the rule
     * @param json the JSON form of the rule
     */
    public void deleteRule(final T name, final Reader json) throws IOException {
        try {
            deletePatternRules(name, JsonRuleCompiler.compile(json, configuration.isRuleOverriding(),
                    configuration.isIgnoreTrailingContent()));
        } catch (JsonParseException e) {
            deletePatternRule(name, RuleCompiler.compile(json, configuration.isRuleOverriding(), configuration.isIgnoreTrailingContent()));
        }
    }

    /**
     * Delete a rule to the machine.  A rule is a set of names, each of which
     * is associated with one or more values.
     *
     * @param name ARN of the rule
     * @param json the JSON form of the rule
     */
    public void deleteRule(final T name, final InputStream json) throws IOException {
        try {
            deletePatternRules(name, JsonRuleCompiler.compile(json, configuration.isRuleOverriding(),
                    configuration.isIgnoreTrailingContent()));
        } catch (JsonParseException e) {
            deletePatternRule(name, RuleCompiler.compile(json, configuration.isRuleOverriding(), configuration.isIgnoreTrailingContent()));
        }
    }

    private void addSubRule(final T name, final PatternBox box) {
        final List<String> addedKeys = new ArrayList<>();
        final Set<NameStateWithPattern>[] nameStatesForEachKey = new Set[box.keyCount()];
        addStep(getStartState(), box, 0, addedKeys, nameStatesForEachKey);
        if (!isCoveredBySubRuleOfSameName(name, box, nameStatesForEachKey)) {
            final SubRuleContext context = subRuleContextGenerator.generate(name, box);
            for (int i = 0; i < box.keyCount(); i++) {
                for (final NameStateWithPattern nameStateWithPattern : nameStatesForEachKey[i]) {
                    nameStateWithPattern.getNameState().addSubRule(context, nameStateWithPattern.getPattern(),
                            box.isTerminal(i));
                }
            }
            retireSubRulesThatBoxContains(name, box, context, nameStatesForEachKey[0]);
        }
        addIntoUsedFields(addedKeys);
    }

    private void retireSubRulesThatBoxContains(final T name, final PatternBox box, final SubRuleContext added,
                                               final Set<NameStateWithPattern> firstFieldNameStates) {
        final List<SubRuleContext> contained = new ArrayList<>();
        for (final SubRuleContext subRule : sameNameSubRulesAtEntries(name, box, firstFieldNameStates)) {
            if (!subRule.equals(added) && box.contains(subRuleContextGenerator.getBox(subRule))) {
                contained.add(subRule);
            }
        }
        if (contained.isEmpty()) {
            return;
        }
        final List<String> deletedKeys = new ArrayList<>();
        for (final SubRuleContext subRule : contained) {
            unregisterEverythingFrom(getStartState(), 0, subRuleContextGenerator.getBox(subRule), subRule,
                    deletedKeys);
            subRuleContextGenerator.retire(subRule);
        }
        checkAndDeleteUsedFields(deletedKeys);
    }

    private Collection<SubRuleContext> sameNameSubRulesAtEntries(final T name, final PatternBox box,
                                                                 final Set<NameStateWithPattern> firstFieldNameStates) {
        final Set<SubRuleContext> subRulesOfName = subRuleContextGenerator.liveIdsOfName(name);
        if (subRulesOfName.size() == 1) {
            return Collections.emptyList();
        }
        final List<Set<SubRuleContext>> subRuleIdSets = new ArrayList<>(firstFieldNameStates.size());
        int subRuleIdCount = 0;
        for (final NameStateWithPattern nameStateWithPattern : firstFieldNameStates) {
            final Set<SubRuleContext> subRuleIds = getSubRuleIds(nameStateWithPattern, box.isTerminal(0));
            subRuleIdSets.add(subRuleIds);
            subRuleIdCount += subRuleIds.size();
        }
        if (subRulesOfName.size() <= subRuleIdCount) {
            return new ArrayList<>(subRulesOfName);
        }
        final Set<SubRuleContext> sameNameSubRules = new HashSet<>();
        for (final Set<SubRuleContext> subRuleIds : subRuleIdSets) {
            for (final SubRuleContext subRuleId : subRuleIds) {
                if (Objects.equals(name, subRuleId.getRuleName())) {
                    sameNameSubRules.add(subRuleId);
                }
            }
        }
        return sameNameSubRules;
    }

    private boolean isCoveredBySubRuleOfSameName(final T name, final PatternBox box,
                                                 final Set<NameStateWithPattern>[] nameStatesForEachKey) {
        final Set<SubRuleContext> subRuleIdsOfSameName = subRuleContextGenerator.liveIdsOfName(name);
        if (subRuleIdsOfSameName == null) {
            return false;
        }
        final Set<SubRuleContext> candidateSubRuleIds = subRuleIdsOfSameName.size() == 1 ? subRuleIdsOfSameName
                : getFewestSubRuleIds(subRuleIdsOfSameName, box, nameStatesForEachKey);
        for (final SubRuleContext subRuleId : candidateSubRuleIds) {
            if (subRuleIdsOfSameName.contains(subRuleId)
                    && isOnEveryNameState(subRuleId, box, nameStatesForEachKey)) {
                return true;
            }
        }
        return false;
    }

    private static Set<SubRuleContext> getFewestSubRuleIds(final Set<SubRuleContext> subRuleIdsOfSameName,
                                                           final PatternBox box,
                                                           final Set<NameStateWithPattern>[] nameStatesForEachKey) {
        Set<SubRuleContext> fewestSubRuleIds = subRuleIdsOfSameName;
        for (int i = 0; i < nameStatesForEachKey.length; i++) {
            for (final NameStateWithPattern nameStateWithPattern : nameStatesForEachKey[i]) {
                final Set<SubRuleContext> subRuleIds = getSubRuleIds(nameStateWithPattern, box.isTerminal(i));
                if (subRuleIds == null) {
                    return Collections.emptySet();
                }
                if (subRuleIds.size() < fewestSubRuleIds.size()) {
                    fewestSubRuleIds = subRuleIds;
                }
            }
        }
        return fewestSubRuleIds;
    }

    private static boolean isOnEveryNameState(final SubRuleContext subRuleId, final PatternBox box,
                                              final Set<NameStateWithPattern>[] nameStatesForEachKey) {
        for (int i = 0; i < nameStatesForEachKey.length; i++) {
            for (final NameStateWithPattern nameStateWithPattern : nameStatesForEachKey[i]) {
                final Set<SubRuleContext> subRuleIds = getSubRuleIds(nameStateWithPattern, box.isTerminal(i));
                if (subRuleIds == null || !subRuleIds.contains(subRuleId)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static Set<SubRuleContext> getSubRuleIds(final NameStateWithPattern nameStateWithPattern,
                                                     final boolean isTerminal) {
        return nameStateWithPattern.getNameState().getSubRuleIdsForPattern(nameStateWithPattern.getPattern(),
                isTerminal);
    }

    /**
     * Add a step, meaning keys and patterns, to the provided NameState.
     *
     * @param state NameState to add the step to.
     * @param keyIndex The current index for keys.
     * @param addedKeys Pass in an empty list - this tracks keys that have been added.
     */
    private void addStep(final NameState state,
                         final PatternBox box,
                         final int keyIndex,
                         final List<String> addedKeys,
                         final Set<NameStateWithPattern>[] nameStatesForEachKey) {

        final String key = box.key(keyIndex);
        ByteMachine byteMachine = state.getTransitionOn(key);
        NameMatcher<NameState> nameMatcher = state.getKeyTransitionOn(key);

        if (byteMachine == null && hasValuePatterns(box, keyIndex)) {
            byteMachine = new ByteMachine();
            state.addTransition(key, byteMachine);
            addedKeys.add(key);
        }

        if (nameMatcher == null && hasKeyPatterns(box, keyIndex)) {
            nameMatcher = createNameMatcher();
            state.addKeyTransition(key, nameMatcher);
            addedKeys.add(key);
        }
        // for each pattern, we'll provisionally add it to the BMC, which may already have it.  Pass the states
        // list in in case the BMC doesn't already have a next-step for this pattern and needs to make a new one
        NameState lastNextState = null;

        if (configuration.isAdditionalNameStateReuse()) {
            lastNextState = state.getNextNameState(key);
            if (lastNextState == null) {
                lastNextState = new NameState();
                state.addNextNameState(key, lastNextState);
            }
        }

        Set<NameState> nameStates = new HashSet<>();
        if (nameStatesForEachKey[keyIndex] == null) {
            nameStatesForEachKey[keyIndex] = new HashSet<>();
        }
        for (int patternIndex = 0; patternIndex < box.patternCount(keyIndex); patternIndex++) {
            final Patterns pattern = box.pattern(keyIndex, patternIndex);
            if (isNamePattern(pattern)) {
                lastNextState = nameMatcher.addPattern(pattern, lastNextState == null ? new NameState() : lastNextState);
            } else {
                lastNextState = byteMachine.addPattern(pattern, lastNextState);
            }
            nameStates.add(lastNextState);
            nameStatesForEachKey[keyIndex].add(new NameStateWithPattern(lastNextState, pattern));
        }

        if (!box.isTerminal(keyIndex)) {
            for (final NameState nameState : nameStates) {
                addStep(nameState, box, keyIndex + 1, addedKeys, nameStatesForEachKey);
            }
        }
    }

    private static boolean hasValuePatterns(final PatternBox box, final int keyIndex) {
        return hasPatternOfKind(box, keyIndex, false);
    }

    private static boolean hasKeyPatterns(final PatternBox box, final int keyIndex) {
        return hasPatternOfKind(box, keyIndex, true);
    }

    private static boolean hasPatternOfKind(final PatternBox box, final int keyIndex, final boolean isNamePattern) {
        for (int patternIndex = 0; patternIndex < box.patternCount(keyIndex); patternIndex++) {
            if (isNamePattern(box.pattern(keyIndex, patternIndex)) == isNamePattern) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNamePattern(final Patterns pattern) {
        return pattern.type() == MatchType.ABSENT;
    }

    private void addIntoUsedFields(List<String> keys) {
        for (String key : keys) {
            recordFieldStep(key);
        }
    }

    private void checkAndDeleteUsedFields(final List<String> keys) {
        for (String key : keys) {
            eraseFieldStep(key);
        }
    }

    public boolean isEmpty() {
        return startState.isEmpty() && fieldStepsUsedRefCount.isEmpty();
    }

    @Nonnull
    @SuppressWarnings("unchecked")
    private <R> NameMatcher<R> createNameMatcher() {
        return (NameMatcher<R>) new SingleStateNameMatcher();
    }


    private void recordFieldStep(String fieldName) {
        final String [] steps = fieldName.split("\\.");
        for (String step : steps) {
            fieldStepsUsedRefCount.compute(step, (k, v) -> (v == null) ? 1 : v + 1);
        }
    }

    private void eraseFieldStep(String fieldName) {
        final String [] steps = fieldName.split("\\.");
        for (String step : steps) {
            fieldStepsUsedRefCount.compute(step, (k, v) -> (v == 1) ? null : v - 1);
        }
    }

    public int evaluateComplexity(MachineComplexityEvaluator evaluator) {
        return startState.evaluateComplexity(evaluator);
    }

    /**
     * Gives roughly the number of objects within the machine. This is useful to identify large rule-machines
     * that potentially require loads of memory. The method performs all of its calculation at runtime to avoid
     * taking up memory and making the impact of large rule-machines worse. When calculating this value; we
     * consider any transitions, states, byte-machines, and rules. There's are also a checks to ensure we're
     * not stuck in endless loops (that's possible for wildcard matches) or taking a long time for numeric range
     * matchers.
     *
     * NOTEs:
     * 1. As this method is dependent on number of internal objects, as ruler evolves this will also
     * give different results.
     * 2. It will also give you different results based on the order in which you add or remove rules as in
     * some-cases Ruler takes short-cuts for exact matches (see ShortcutTransition for more details).
     * 3. This method isn't thread safe, and so is prefixed with approximate.
     *
     * @param maxObjectCount Caps evaluation of object at this threshold.
     */
    public int approximateObjectCount(int maxObjectCount) {
        final HashSet<Object> objectSet = new HashSet<>();
        startState.gatherObjects(objectSet, maxObjectCount);
        return Math.min(objectSet.size(), maxObjectCount);
    }

    @Deprecated
    /**
     * Use `approximateObjectCount(int maxObjectCount)` instead.
     *
     * Due to unbounded nature of this method, counting can be painfully long.
     */
    public int approximateObjectCount() {
        return approximateObjectCount(Integer.MAX_VALUE);
    }

    @Override
    public String toString() {
        return "GenericMachine{" +
                "startState=" + startState +
                ", fieldStepsUsedRefCount=" + fieldStepsUsedRefCount +
                '}';
    }

    public static <T> Builder<GenericMachine<T>, T> builder() {
        return new Builder<>();
    }

    public static class Builder<M extends GenericMachine<T>, T> {

        /**
         * Normally, NameStates are re-used for a given key subsequence and pattern if this key subsequence and pattern have
         * been previously added, or if a pattern has already been added for the given key subsequence. Hence by default,
         * NameState re-use is opportunistic. But by setting this flag to true, NameState re-use will be forced for a key
         * subsequence. This means that the first pattern being added for a key subsequence will re-use a NameState if that
         * key subsequence has been added before. Meaning each key subsequence has a single NameState. This improves memory
         * utilization exponentially in some cases but does lead to more sub-rules being stored in individual NameStates,
         * which Ruler sometimes iterates over, which can cause a modest runtime performance regression.
         */
        private boolean additionalNameStateReuse = false;

        /**
         * If true, when encountering the same name path in a rule, the compiler will accept the rule and
         * override previously encountered patterns with the latest patterns from the compilation of the
         * last-most occurrence of the name path. For example:
         * <pre>
         * {@code
         *   {
         *     "a": [1, 2]
         *     "a": [3, 4]
         *   }
         * }
         * </pre>
         * Will have the same effect as:
         * <pre>
         *   {@code
         *   {
         *    "a": [3, 4]
         *    }
         * }
         * </pre>
         *
         * When set to false, all rules where paths are overlapping are considered invalid and rejected by the compiler.
         * For retro-compatibility, rule overriding is by default true.
         * @see <a href="https://github.com/aws/event-ruler/issues/22">Undocumented duplicate key behaviour for events and rules</a>
         */
        private boolean ruleOverriding = true;

        /**
         * When true, {@code rulesForJSONEvent()} uses {@link StructuredFinder} (indexed trie walker)
         * instead of {@link ACFinder} (step-queue iteration), providing linear performance on events
         * with large arrays. Default is true since 2.0.0. Set to false to use the previous ACFinder behavior.
         */
        private boolean useStructuredMatching = true;

        /**
         * When true, {@code addRule} and {@code deleteRule} stop reading a rule at its root object's closing
         * brace and ignore anything after it, as every release before 2.2.0 did. Since 2.2.0 the default
         * rejects such rules: a trailing brace, bracket, comma, bare word, or second object after the rule
         * is an error. This option is for a machine rebuilt from a store of rules that were accepted before
         * 2.2.0 and have not yet been re-validated; new rules should be checked with
         * {@link JsonRuleCompiler#check(String)}, which always rejects trailing content.
         */
        private boolean ignoreTrailingContent = false;

        Builder() {}

        public Builder<M,T> withAdditionalNameStateReuse(boolean additionalNameStateReuse) {
            this.additionalNameStateReuse = additionalNameStateReuse;
            return this;
        }

        public Builder<M, T> withOverridesForDuplicateRules(boolean ruleOverriding) {
            this.ruleOverriding = ruleOverriding;
            return this;
        }

        public Builder<M, T> withStructuredMatching(boolean useStructuredMatching) {
            this.useStructuredMatching = useStructuredMatching;
            return this;
        }

        public Builder<M, T> withTrailingContentIgnored(boolean ignoreTrailingContent) {
            this.ignoreTrailingContent = ignoreTrailingContent;
            return this;
        }

        public M build() {
            return (M) new GenericMachine<T>(buildConfig());
        }

        protected GenericMachineConfiguration buildConfig() {
            return new GenericMachineConfiguration(additionalNameStateReuse, ruleOverriding,
                    useStructuredMatching, ignoreTrailingContent);
        }
    }
}

