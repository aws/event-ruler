package software.amazon.event.ruler;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static software.amazon.event.ruler.SetOperations.intersection;

/**
 * Adds and deletes the sub-rules of a machine, for addPatternRule() and deletePatternRule() of GenericMachine.
 * A rule name holds a set of combinations of patterns, one pattern for each key. Each sub-rule of the name holds
 * every combination of the patterns that it has for its keys.
 * It takes no lock: the machine calls it with its own lock held.
 */
final class SubRuleUpdater {
    /**
     * A delete that names up to this many patterns for a key looks for each of them among the patterns of a
     * sub-rule. With more, it looks for each pattern of the sub-rule among its own.
     */
    private static final int FEW_PATTERNS_OF_DELETE = 2;

    private final NameState startState;

    private final SubRuleContext.Generator subRuleContextGenerator;

    SubRuleUpdater(final NameState startState, final SubRuleContext.Generator subRuleContextGenerator) {
        this.startState = startState;
        this.subRuleContextGenerator = subRuleContextGenerator;
    }

    /**
     * Deletes the combinations that a delete names from every sub-rule of the rule name that holds one of them.
     *
     * @param keys the keys of namevals, sorted
     * @return each key for which a NameState lost its ByteMachine or NameMatcher, once for each such loss
     */
    List<String> deleteCombinations(final Object ruleName, final List<String> keys,
                                    final Map<String, List<Patterns>> namevals) {
        final List<String> deletedKeys = new ArrayList<>();
        final Map<String, Set<Patterns>> patternSets = new HashMap<>();
        final NameStateLookup lookup = new NameStateLookup();
        final LeftTransitions leftTransitions = new LeftTransitions(keys.size());
        // Every sub-rule is found before one of them is changed, because a delete from a sub-rule can add
        // sub-rules to the rule name.
        for (final SubRuleContext subRuleId : findSubRulesToDeleteFrom(ruleName, keys, namevals, lookup)) {
            deleteFromSubRule(ruleName, subRuleId, keys, namevals, patternSets, lookup, leftTransitions);
        }
        deletePatternsThatNoNameStateReferences(leftTransitions, keys, namevals, lookup, deletedKeys);
        return deletedKeys;
    }

    // The sub-rules of the rule name that hold a combination of the delete: a pattern of the delete leads to each of
    // them for every key.
    private Set<SubRuleContext> findSubRulesToDeleteFrom(final Object ruleName,
                                                         final List<String> keys,
                                                         final Map<String, List<Patterns>> patterns,
                                                         final NameStateLookup lookup) {
        final Set<SubRuleContext> foundSubRuleIds = new HashSet<>();
        final Set<SubRuleContext> subRuleIdsOfSameName =
                ruleName == null ? null : subRuleContextGenerator.liveIdsOfName(ruleName);
        // Each NameState that the patterns of the preceding keys lead to, with the sub-rules of the rule name that
        // they lead there. The start state has no preceding key, and so every sub-rule of the rule name. The
        // sub-rules on the transitions of the first key are then read only where they are the fewer: many rule
        // names can share a value of the first key.
        Map<NameState, Set<SubRuleContext>> candidateSubRuleIds = Collections.singletonMap(startState,
                subRuleIdsOfSameName == null ? Collections.<SubRuleContext>emptySet() : subRuleIdsOfSameName);
        for (int keyIndex = 0; !candidateSubRuleIds.isEmpty(); keyIndex++) {
            final String key = keys.get(keyIndex);
            final boolean isTerminal = keyIndex + 1 == keys.size();
            final Map<NameState, Set<SubRuleContext>> nextCandidateSubRuleIds = new HashMap<>();
            for (final Map.Entry<NameState, Set<SubRuleContext>> entry : candidateSubRuleIds.entrySet()) {
                final NameState state = entry.getKey();
                // matchers are null, we have nothing to delete.
                if (state.getTransitionOn(key) == null && state.getKeyTransitionOn(key) == null) {
                    continue;
                }
                for (final Patterns pattern : patterns.get(key)) {
                    for (final NameState nextNameState : lookup.nextNameStates(state, key, pattern)) {
                        final Set<SubRuleContext> subRuleIds =
                                nextNameState.getSubRuleIdsForPattern(pattern, isTerminal);
                        if (subRuleIds != null) {
                            intersection(subRuleIds, entry.getValue(), isTerminal ? foundSubRuleIds
                                    : nextCandidateSubRuleIds.computeIfAbsent(nextNameState, k -> new HashSet<>()));
                        }
                    }
                }
            }
            nextCandidateSubRuleIds.values().removeIf(Set::isEmpty);
            candidateSubRuleIds = nextCandidateSubRuleIds;
        }
        return foundSubRuleIds;
    }

    // Deletes from a sub-rule the combinations of patterns that a delete names: one pattern of the delete for each
    // key. The combinations that the sub-rule keeps are one block for each key: the patterns of the key that the
    // delete does not name, with the named patterns of the keys before it and every pattern of the keys after it. No
    // two blocks share a combination, and no block holds a combination that the delete names. The sub-rule stays on
    // the transitions of its first block, and each later block becomes a new sub-rule of the same rule name. A
    // sub-rule that does not keep its first block is deleted whole.
    // A delete that names every pattern of the sub-rule changes sets of sub-rules in place: a copy of each set would
    // cost such a delete the number of sub-rules that share its values. Any other delete from the sub-rule changes
    // none in place, so that a concurrent match reads each set as it was or as it is after the change.
    private void deleteFromSubRule(final Object ruleName,
                                   final SubRuleContext subRuleId,
                                   final List<String> keys,
                                   final Map<String, List<Patterns>> namevals,
                                   final Map<String, Set<Patterns>> patternSets,
                                   final NameStateLookup lookup,
                                   final LeftTransitions leftTransitions) {
        final Map<String, List<Patterns>> patterns = new HashMap<>();
        final Map<String, List<Patterns>> named = new HashMap<>();
        final Map<String, List<Patterns>> notNamed = new HashMap<>();
        for (int i = 0; i < keys.size(); i++) {
            final String key = keys.get(i);
            final List<Patterns> patternsOfDelete = namevals.get(key);
            final List<Patterns> namedForKey = new ArrayList<>();
            final List<Patterns> notNamedForKey;
            if (patternsOfDelete.size() <= FEW_PATTERNS_OF_DELETE) {
                notNamedForKey = subRuleContextGenerator.getPatternsWithout(subRuleId, i, patternsOfDelete,
                        namedForKey);
            } else {
                final Set<Patterns> patternSet = patternSets.computeIfAbsent(key, k -> new HashSet<>(patternsOfDelete));
                notNamedForKey = new ArrayList<>();
                for (final Patterns pattern : subRuleContextGenerator.getPatterns(subRuleId, i)) {
                    (patternSet.contains(pattern) ? namedForKey : notNamedForKey).add(pattern);
                }
            }
            patterns.put(key, subRuleContextGenerator.getPatterns(subRuleId, i));
            named.put(key, namedForKey);
            notNamed.put(key, notNamedForKey);
        }

        // Every block is read from the transitions of the sub-rule before the sub-rule leaves any of them.
        final Map<String, List<Patterns>> block = new HashMap<>(patterns);
        final Map<PatternTransition, List<SubRuleContext>>[] newSubRuleIds = new Map[keys.size()];
        int firstBlockKeyIndex = -1;
        boolean keepsFirstBlock = false;
        for (int i = 0; i < keys.size(); i++) {
            final String key = keys.get(i);
            if (notNamed.get(key).isEmpty()) {
                continue;
            }
            block.put(key, notNamed.get(key));
            if (firstBlockKeyIndex < 0) {
                firstBlockKeyIndex = i;
                // The first pattern of each key is tried before every pattern. Its transitions are transitions of
                // the block, so a block that is kept by them is kept, and its other transitions are not read.
                final Map<String, List<Patterns>> firstPatterns = new HashMap<>();
                for (final String keyOfBlock : keys) {
                    firstPatterns.put(keyOfBlock, block.get(keyOfBlock).subList(0, 1));
                }
                keepsFirstBlock = isKept(ruleName, subRuleId, getTransitions(subRuleId, keys, firstPatterns, lookup))
                        || isKept(ruleName, subRuleId, getTransitions(subRuleId, keys, block, lookup));
            } else {
                final Set<PatternTransition>[] blockTransitions = getTransitions(subRuleId, keys, block, lookup);
                if (isKept(ruleName, subRuleId, blockTransitions)) {
                    // The new sub-rule has the rule name object of the sub-rule, and not the equal one of the delete.
                    fileUnderTransitions(
                            subRuleContextGenerator.generate(subRuleId.getRuleName(), keys, block), blockTransitions,
                            newSubRuleIds);
                }
            }
            block.put(key, named.get(key));
        }
        // The new sub-rules go on their transitions together, so that a set that several of them go on is copied
        // once.
        addSubRulesToCopiesOfSets(newSubRuleIds);

        if (firstBlockKeyIndex < 0 || !keepsFirstBlock) {
            // Only a delete that names every pattern of the sub-rule changes sets of sub-rules in place.
            removeSubRule(subRuleId, getTransitions(subRuleId, keys, patterns, lookup), firstBlockKeyIndex >= 0,
                    leftTransitions);
            subRuleContextGenerator.retire(subRuleId);
            return;
        }
        // The new sub-rules are on their transitions. The sub-rule leaves the transitions that its first block does
        // not have, and nothing changes on the transitions that it has.
        final List<Patterns> keptPatterns = notNamed.get(keys.get(firstBlockKeyIndex));
        removeSubRule(subRuleId, getTransitionsToLeave(subRuleId, keys, firstBlockKeyIndex, named, keptPatterns,
                patterns, lookup), true, leftTransitions);
        subRuleContextGenerator.setPatterns(subRuleId, firstBlockKeyIndex, keptPatterns);
    }

    // A block of a sub-rule is kept unless it leads the sub-rule to no terminal NameState, so that none of its
    // combinations matches, or another sub-rule of the rule name already holds its combinations.
    private boolean isKept(final Object ruleName, final SubRuleContext subRuleId,
                           final Set<PatternTransition>[] blockTransitions) {
        return !blockTransitions[blockTransitions.length - 1].isEmpty()
                && !isCoveredBySubRuleOfSameName(ruleName, blockTransitions, subRuleId);
    }

    // The transitions that a sub-rule leaves when, of the key at keyIndex, it keeps only the patterns that a delete
    // does not name, and the delete names every pattern of the keys before it: the transitions of the named
    // patterns of the key, and every transition behind a NameState that no kept pattern of the key leads the
    // sub-rule to. A NameState has one previous NameState, so the sub-rule reaches nothing behind such a NameState
    // any more. The transitions of the kept patterns are not read.
    private Set<PatternTransition>[] getTransitionsToLeave(final SubRuleContext subRuleId,
                                                           final List<String> keys,
                                                           final int keyIndex,
                                                           final Map<String, List<Patterns>> named,
                                                           final List<Patterns> keptPatterns,
                                                           final Map<String, List<Patterns>> patterns,
                                                           final NameStateLookup lookup) {
        final Map<String, List<Patterns>> namedUpToKey = new HashMap<>();
        for (int i = 0; i < keys.size(); i++) {
            namedUpToKey.put(keys.get(i), i <= keyIndex ? named.get(keys.get(i)) : Collections.emptyList());
        }
        final Set<PatternTransition>[] transitions = getTransitions(subRuleId, keys, namedUpToKey, lookup);
        for (int i = 0; i < keyIndex; i++) {
            transitions[i].clear();
        }
        if (keyIndex + 1 < keys.size()) {
            final Set<NameState> nextNameStates = new HashSet<>();
            for (final PatternTransition transition : transitions[keyIndex]) {
                nextNameStates.add(transition.getNextNameState());
            }
            // Each NameState is asked about the kept patterns, or, where fewer patterns lead to it than are kept,
            // about the kept ones among those: the values of a long list can lead to a NameState each.
            Set<Patterns> keptPatternSet = null;
            for (final NameState nextNameState : nextNameStates) {
                final Collection<Patterns> patternsToAsk;
                if (nextNameState.getNonTerminalPatterns().size() < keptPatterns.size()) {
                    if (keptPatternSet == null) {
                        keptPatternSet = new HashSet<>(keptPatterns);
                    }
                    patternsToAsk = new ArrayList<>(nextNameState.getNonTerminalPatterns());
                    patternsToAsk.retainAll(keptPatternSet);
                } else {
                    patternsToAsk = keptPatterns;
                }
                if (!isOnAnyPattern(subRuleId, nextNameState, patternsToAsk)) {
                    collectTransitions(nextNameState, keys, keyIndex + 1, patterns, subRuleId, lookup, transitions);
                }
            }
        }
        return transitions;
    }

    // True if one of the patterns leads the sub-rule to the NameState, which is not a terminal one for it.
    private static boolean isOnAnyPattern(final SubRuleContext subRuleId, final NameState nameState,
                                          final Collection<Patterns> patterns) {
        for (final Patterns pattern : patterns) {
            final Set<SubRuleContext> subRuleIds = nameState.getNonTerminalSubRuleIdsForPattern(pattern);
            if (subRuleIds != null && subRuleIds.contains(subRuleId)) {
                return true;
            }
        }
        return false;
    }

    // With isSetReplaced, no set of sub-rules is changed in place.
    private static void removeSubRule(final SubRuleContext subRuleId,
                                      final Set<PatternTransition>[] transitionsForEachKey,
                                      final boolean isSetReplaced,
                                      final LeftTransitions leftTransitions) {
        final Collection<SubRuleContext> subRuleIds = Collections.singleton(subRuleId);
        for (int i = transitionsForEachKey.length - 1; i >= 0; i--) {
            final boolean isTerminal = i + 1 == transitionsForEachKey.length;
            for (final PatternTransition transition : transitionsForEachKey[i]) {
                if (isSetReplaced) {
                    transition.getNextNameState().deleteSubRulesFromCopyOfSet(subRuleIds, transition.getPattern(),
                            isTerminal);
                } else {
                    transition.getNextNameState().deleteSubRule(subRuleId, transition.getPattern(), isTerminal);
                }
                leftTransitions.add(transition, i);
            }
        }
    }

    // Takes sub-rules off their transitions as removeSubRule does: for each key and transition, the sub-rules that
    // leave it. No set of sub-rules is changed in place.
    private static void removeSubRulesFromCopiesOfSets(
            final Map<PatternTransition, List<SubRuleContext>>[] subRuleIdsForEachKey,
            final LeftTransitions leftTransitions) {
        for (int i = subRuleIdsForEachKey.length - 1; i >= 0; i--) {
            if (subRuleIdsForEachKey[i] == null) {
                continue;
            }
            final boolean isTerminal = i + 1 == subRuleIdsForEachKey.length;
            for (final Map.Entry<PatternTransition, List<SubRuleContext>> entry
                    : subRuleIdsForEachKey[i].entrySet()) {
                final PatternTransition transition = entry.getKey();
                transition.getNextNameState().deleteSubRulesFromCopyOfSet(entry.getValue(), transition.getPattern(),
                        isTerminal);
                leftTransitions.add(transition, i);
            }
        }
    }

    // Deletes, from the transitions that sub-rules left in one call, each pattern that no NameState it leads to still
    // references: the patterns of the later keys first, and those of one key in the order of the call's list.
    // The order in which a ByteMachine loses its patterns can decide what it holds afterwards. A pattern that the
    // call's list does not hold comes after those that it holds.
    // A pattern of the call's list is deleted as the object of that list. An equal pattern that a sub-rule holds
    // can hold its values in another order, and a ByteMachine deletes the values of a pattern in the order in which
    // the pattern holds them.
    private void deletePatternsThatNoNameStateReferences(
            final LeftTransitions leftTransitions, final List<String> keys,
            final Map<String, List<Patterns>> patternsOfCall, final NameStateLookup lookup,
            final List<String> deletedKeys) {
        for (int i = keys.size() - 1; i >= 0; i--) {
            if (leftTransitions.hasNone(i)) {
                continue;
            }
            final String key = keys.get(i);
            for (final Patterns pattern : patternsOfCall.get(key)) {
                deletePatternsThatNoNameStateReferences(leftTransitions.remove(i, pattern), key, pattern, lookup,
                        deletedKeys);
            }
            for (final List<PatternTransition> transitions : leftTransitions.rest(i)) {
                deletePatternsThatNoNameStateReferences(transitions, key, null, lookup, deletedKeys);
            }
        }
    }

    // patternOfCall is the pattern of the call's list that the transitions hold, or null for transitions whose
    // pattern the call's list does not hold.
    private void deletePatternsThatNoNameStateReferences(final List<PatternTransition> transitions,
                                                         final String key,
                                                         final Patterns patternOfCall,
                                                         final NameStateLookup lookup,
                                                         final List<String> deletedKeys) {
        for (final PatternTransition transition : transitions) {
            final NameState state = transition.getPreviousNameState();
            final Patterns pattern = patternOfCall != null ? patternOfCall : transition.getPattern();
            // A pattern that leads from the NameState to several NameStates has a transition for each of them.
            if (!lookup.isDeleted(state, pattern)
                    && GenericMachine.noNameStateContainsPattern(lookup.nextNameStates(state, key, pattern), pattern)) {
                lookup.setDeleted(state, pattern);
                final boolean isTransitionRemoved = GenericMachine.deletePattern(state, key, pattern);
                if (isTransitionRemoved) {
                    deletedKeys.add(key);
                    state.removeNextNameState(key);
                }
            }
        }
    }

    // Files a sub-rule under each of its transitions, for each key, in maps of the caller. The machine does not
    // change.
    private static void fileUnderTransitions(
            final SubRuleContext subRuleId, final Set<PatternTransition>[] transitionsForEachKey,
            final Map<PatternTransition, List<SubRuleContext>>[] subRuleIdsForEachKey) {
        for (int i = 0; i < transitionsForEachKey.length; i++) {
            if (subRuleIdsForEachKey[i] == null) {
                subRuleIdsForEachKey[i] = new HashMap<>();
            }
            for (final PatternTransition transition : transitionsForEachKey[i]) {
                subRuleIdsForEachKey[i].computeIfAbsent(transition, k -> new ArrayList<>()).add(subRuleId);
            }
        }
    }

    // Puts sub-rules on the next NameState of their transitions: for each key and transition, the sub-rules that it
    // gains. One copy with them takes the place of each set of sub-rules that gains some of them.
    private static void addSubRulesToCopiesOfSets(
            final Map<PatternTransition, List<SubRuleContext>>[] subRuleIdsForEachKey) {
        for (int i = 0; i < subRuleIdsForEachKey.length; i++) {
            if (subRuleIdsForEachKey[i] == null) {
                continue;
            }
            final boolean isTerminal = i + 1 == subRuleIdsForEachKey.length;
            for (final Map.Entry<PatternTransition, List<SubRuleContext>> entry
                    : subRuleIdsForEachKey[i].entrySet()) {
                final PatternTransition transition = entry.getKey();
                transition.getNextNameState().addSubRulesToCopyOfSet(entry.getValue(), transition.getPattern(),
                        isTerminal);
            }
        }
    }

    private Set<PatternTransition>[] getTransitions(final SubRuleContext subRuleId,
                                                    final List<String> keys,
                                                    final Map<String, List<Patterns>> patterns,
                                                    final NameStateLookup lookup) {
        final Set<PatternTransition>[] transitionsForEachKey = new Set[keys.size()];
        for (int i = 0; i < keys.size(); i++) {
            transitionsForEachKey[i] = new HashSet<>();
        }
        collectTransitions(startState, keys, 0, patterns, subRuleId, lookup, transitionsForEachKey);
        return transitionsForEachKey;
    }

    private void collectTransitions(final NameState state,
                                    final List<String> keys,
                                    final int keyIndex,
                                    final Map<String, List<Patterns>> patterns,
                                    final SubRuleContext subRuleId,
                                    final NameStateLookup lookup,
                                    final Set<PatternTransition>[] transitionsForEachKey) {
        final String key = keys.get(keyIndex);
        final boolean isTerminal = keyIndex + 1 == keys.size();
        final Set<NameState> nextNameStatesOfSubRule = new HashSet<>();
        for (final Patterns pattern : patterns.get(key)) {
            for (final NameState nextNameState : lookup.nextNameStates(state, key, pattern)) {
                final Set<SubRuleContext> subRuleIds = nextNameState.getSubRuleIdsForPattern(pattern, isTerminal);
                if (subRuleIds != null && subRuleIds.contains(subRuleId)) {
                    transitionsForEachKey[keyIndex].add(new PatternTransition(state, pattern, nextNameState));
                    nextNameStatesOfSubRule.add(nextNameState);
                }
            }
        }
        if (!isTerminal) {
            for (final NameState nextNameState : nextNameStatesOfSubRule) {
                collectTransitions(nextNameState, keys, keyIndex + 1, patterns, subRuleId, lookup,
                        transitionsForEachKey);
            }
        }
    }

    /**
     * Registers the combinations of an add under the rule name.
     *
     * @param keys the keys of patterns, sorted
     * @param transitionsForEachKey for each key, the transitions of its patterns, which are in their matchers
     * @return each key for which a NameState lost its ByteMachine or NameMatcher, once for each such loss
     */
    List<String> addCombinations(final Object ruleName, final List<String> keys,
                                 final Map<String, List<Patterns>> patterns,
                                 final Set<PatternTransition>[] transitionsForEachKey) {
        final List<String> deletedKeys = new ArrayList<>();
        if (!isCoveredBySubRuleOfSameName(ruleName, transitionsForEachKey, null)) {
            final List<SubRuleContext> heldSubRuleIds =
                    findSubRulesHeldBy(ruleName, keys, patterns, transitionsForEachKey);
            if (heldSubRuleIds.isEmpty()) {
                addSubRule(subRuleContextGenerator.generate(ruleName, keys, patterns), transitionsForEachKey, false);
            } else {
                widenOldestSubRule(heldSubRuleIds, keys, patterns, transitionsForEachKey, deletedKeys);
            }
        }
        return deletedKeys;
    }

    // The sub-rules of the rule name on the transitions of a sub-rule to add whose combinations it holds: the ones
    // that have its keys and, for each key, no pattern that it lacks. The sub-rule to add is on no NameState yet.
    // A pattern can lead to more than one NameState, as a wildcard does where the machine does not reuse NameStates.
    // A sub-rule that such a pattern leads to another NameState than the one of the sub-rule to add can be missed,
    // and then stays as it is. Where every pattern leads to one NameState, no sub-rule of a rule name holds every
    // combination of another one: an add widens one of the sub-rules that it holds and removes the others, a
    // sub-rule that another one holds is not added, and a delete keeps no part of a sub-rule that another one holds.
    private List<SubRuleContext> findSubRulesHeldBy(final Object ruleName,
                                                    final List<String> keys,
                                                    final Map<String, List<Patterns>> patterns,
                                                    final Set<PatternTransition>[] transitionsForEachKey) {
        final Set<SubRuleContext> subRuleIdsOfSameName = subRuleContextGenerator.liveIdsOfName(ruleName);
        if (subRuleIdsOfSameName == null || subRuleIdsOfSameName.isEmpty()) {
            return Collections.emptyList();
        }
        // Only the transitions that have a sub-rule are looked at.
        final Set<PatternTransition>[] usedTransitions = new Set[keys.size()];
        boolean hasUnusedTransition = false;
        for (int i = 0; i < keys.size(); i++) {
            final boolean isTerminal = i + 1 == keys.size();
            usedTransitions[i] = new HashSet<>();
            for (final PatternTransition transition : transitionsForEachKey[i]) {
                if (getSubRuleIds(transition, isTerminal) != null) {
                    usedTransitions[i].add(transition);
                }
            }
            if (usedTransitions[i].isEmpty()) {
                return Collections.emptyList();
            }
            hasUnusedTransition |= usedTransitions[i].size() < transitionsForEachKey[i].size();
        }
        // A sub-rule that is on every used transition holds every combination of any other sub-rule on them. Where
        // every pattern leads to one NameState there is then no other one, so only that sub-rule is tried. When
        // every transition is used, there is no such sub-rule: it would hold the sub-rule to add, which is then not
        // added.
        final SubRuleContext onEveryUsedTransition = hasUnusedTransition
                ? findSubRuleOfSameNameOnEveryTransition(ruleName, usedTransitions, null) : null;
        final Collection<SubRuleContext> candidates = onEveryUsedTransition != null
                ? Collections.singletonList(onEveryUsedTransition)
                : getSubRulesOfSameNameOnFewestTransitions(subRuleIdsOfSameName, usedTransitions);
        final List<SubRuleContext> heldSubRuleIds = new ArrayList<>();
        Set<Patterns>[] patternSets = null;
        Map<Patterns, List<PatternTransition>> usedTransitionsOfLastKey = null;
        for (final SubRuleContext subRuleId : candidates) {
            if (subRuleContextGenerator.getKeyCount(subRuleId) != keys.size()
                    || !hasNoMorePatternsForAnyKey(subRuleId, keys, patterns)) {
                continue;
            }
            if (patternSets == null) {
                patternSets = new Set[keys.size()];
                for (int i = 0; i < patternSets.length; i++) {
                    patternSets[i] = new HashSet<>(patterns.get(keys.get(i)));
                }
                usedTransitionsOfLastKey = new HashMap<>();
                for (final PatternTransition transition : usedTransitions[keys.size() - 1]) {
                    usedTransitionsOfLastKey.computeIfAbsent(transition.getPattern(), k -> new ArrayList<>())
                            .add(transition);
                }
            }
            if (hasOnlyPatternsOf(subRuleId, patternSets)
                    && isTerminalOnAnyTransition(subRuleId, usedTransitionsOfLastKey)) {
                heldSubRuleIds.add(subRuleId);
            }
        }
        return heldSubRuleIds;
    }

    // A sub-rule that is terminal on a transition of the last key of a sub-rule to add has the keys of that
    // sub-rule: a NameState has one previous NameState, so the keys that lead to the transition are the same for
    // both. A sub-rule with other keys can have as many keys, and the same patterns for each.
    // The transitions are given by their pattern, so that only the ones of the patterns of the sub-rule are read.
    private boolean isTerminalOnAnyTransition(
            final SubRuleContext subRuleId, final Map<Patterns, List<PatternTransition>> transitionsOfLastKey) {
        final int lastKeyIndex = subRuleContextGenerator.getKeyCount(subRuleId) - 1;
        for (final Patterns pattern : subRuleContextGenerator.getPatterns(subRuleId, lastKeyIndex)) {
            final List<PatternTransition> transitions = transitionsOfLastKey.get(pattern);
            if (transitions == null) {
                continue;
            }
            for (final PatternTransition transition : transitions) {
                if (getSubRuleIds(transition, true).contains(subRuleId)) {
                    return true;
                }
            }
        }
        return false;
    }

    // The sub-rules of the rule name on the transitions of the key that has the fewest sub-rules on its transitions,
    // or every sub-rule of the rule name when those are fewer.
    private static Collection<SubRuleContext> getSubRulesOfSameNameOnFewestTransitions(
            final Set<SubRuleContext> subRuleIdsOfSameName, final Set<PatternTransition>[] transitionsForEachKey) {
        int fewestCount = subRuleIdsOfSameName.size();
        int fewestKeyIndex = -1;
        for (int i = 0; i < transitionsForEachKey.length; i++) {
            final boolean isTerminal = i + 1 == transitionsForEachKey.length;
            int count = 0;
            for (final PatternTransition transition : transitionsForEachKey[i]) {
                count += getSubRuleIds(transition, isTerminal).size();
                if (count >= fewestCount) {
                    break;
                }
            }
            if (count < fewestCount) {
                fewestCount = count;
                fewestKeyIndex = i;
            }
        }
        if (fewestKeyIndex < 0) {
            return subRuleIdsOfSameName;
        }
        final boolean isTerminal = fewestKeyIndex + 1 == transitionsForEachKey.length;
        final Set<SubRuleContext> subRuleIds = new HashSet<>();
        for (final PatternTransition transition : transitionsForEachKey[fewestKeyIndex]) {
            for (final SubRuleContext subRuleId : getSubRuleIds(transition, isTerminal)) {
                if (subRuleIdsOfSameName.contains(subRuleId)) {
                    subRuleIds.add(subRuleId);
                }
            }
        }
        return subRuleIds;
    }

    private boolean hasNoMorePatternsForAnyKey(final SubRuleContext subRuleId, final List<String> keys,
                                               final Map<String, List<Patterns>> patterns) {
        for (int i = 0; i < keys.size(); i++) {
            if (subRuleContextGenerator.getPatterns(subRuleId, i).size() > patterns.get(keys.get(i)).size()) {
                return false;
            }
        }
        return true;
    }

    private boolean hasOnlyPatternsOf(final SubRuleContext subRuleId, final Set<Patterns>[] patternSets) {
        for (int i = 0; i < patternSets.length; i++) {
            for (final Patterns pattern : subRuleContextGenerator.getPatterns(subRuleId, i)) {
                if (!patternSets[i].contains(pattern)) {
                    return false;
                }
            }
        }
        return true;
    }

    // Adds a sub-rule that holds every combination of other sub-rules of its rule name: the oldest of them takes its
    // patterns, and the others are removed. The rule name holds the same combinations as if the sub-rule had been
    // added beside them.
    // The oldest sub-rule stays on its transitions, with its rule name object, and every set of sub-rules that holds
    // it holds it throughout. No set of sub-rules that already exists is changed in place. A concurrent match of a
    // combination that only one of the others held can miss the rule name: it can read that sub-rule for one key
    // and, once the sub-rule is removed, the oldest one for a later key.
    private void widenOldestSubRule(final List<SubRuleContext> heldSubRuleIds,
                                    final List<String> keys,
                                    final Map<String, List<Patterns>> patterns,
                                    final Set<PatternTransition>[] transitionsForEachKey,
                                    final List<String> deletedKeys) {
        SubRuleContext oldest = heldSubRuleIds.get(0);
        for (final SubRuleContext subRuleId : heldSubRuleIds) {
            if (subRuleId.isOlderThan(oldest)) {
                oldest = subRuleId;
            }
        }
        subRuleContextGenerator.setPatterns(oldest, keys, patterns);
        addSubRule(oldest, transitionsForEachKey, true);
        final NameStateLookup lookup = new NameStateLookup();
        final Map<PatternTransition, List<SubRuleContext>>[] otherSubRuleIds = new Map[keys.size()];
        for (final SubRuleContext subRuleId : heldSubRuleIds) {
            if (!subRuleId.equals(oldest)) {
                final Map<String, List<Patterns>> patternsOfSubRule = new HashMap<>();
                for (int i = 0; i < keys.size(); i++) {
                    patternsOfSubRule.put(keys.get(i), subRuleContextGenerator.getPatterns(subRuleId, i));
                }
                fileUnderTransitions(subRuleId, getTransitions(subRuleId, keys, patternsOfSubRule, lookup),
                        otherSubRuleIds);
            }
        }
        // One of the others can be the last sub-rule behind a NameState that the sub-rule to add does not lead to,
        // of a pattern that leads to several. A key that only such a NameState used is then no longer used.
        final LeftTransitions leftTransitions = new LeftTransitions(keys.size());
        removeSubRulesFromCopiesOfSets(otherSubRuleIds, leftTransitions);
        deletePatternsThatNoNameStateReferences(leftTransitions, keys, patterns, lookup, deletedKeys);
        for (final SubRuleContext subRuleId : heldSubRuleIds) {
            if (!subRuleId.equals(oldest)) {
                subRuleContextGenerator.retire(subRuleId);
            }
        }
    }

    // Puts a sub-rule on the next NameState of each of its transitions. With isSetReplaced, a copy with the sub-rule
    // takes the place of each set of sub-rules that gains it.
    private void addSubRule(final SubRuleContext subRuleId,
                            final Set<PatternTransition>[] transitionsForEachKey,
                            final boolean isSetReplaced) {
        final Collection<SubRuleContext> subRuleIds = Collections.singleton(subRuleId);
        for (int i = 0; i < transitionsForEachKey.length; i++) {
            final boolean isTerminal = i + 1 == transitionsForEachKey.length;
            for (final PatternTransition transition : transitionsForEachKey[i]) {
                if (isSetReplaced) {
                    transition.getNextNameState().addSubRulesToCopyOfSet(subRuleIds, transition.getPattern(),
                            isTerminal);
                } else {
                    transition.getNextNameState().addSubRule(subRuleId, transition.getPattern(), isTerminal);
                }
            }
        }
    }

    private boolean isCoveredBySubRuleOfSameName(final Object ruleName,
                                                 final Set<PatternTransition>[] transitionsForEachKey,
                                                 final SubRuleContext exceptSubRuleId) {
        return findSubRuleOfSameNameOnEveryTransition(ruleName, transitionsForEachKey, exceptSubRuleId) != null;
    }

    private SubRuleContext findSubRuleOfSameNameOnEveryTransition(final Object ruleName,
                                                                  final Set<PatternTransition>[] transitionsForEachKey,
                                                                  final SubRuleContext exceptSubRuleId) {
        final Set<SubRuleContext> subRuleIdsOfSameName = subRuleContextGenerator.liveIdsOfName(ruleName);
        if (subRuleIdsOfSameName == null) {
            return null;
        }
        final Set<SubRuleContext> candidateSubRuleIds = subRuleIdsOfSameName.size() == 1 ? subRuleIdsOfSameName
                : getFewestSubRuleIds(subRuleIdsOfSameName, transitionsForEachKey);
        for (final SubRuleContext subRuleId : candidateSubRuleIds) {
            if (!subRuleId.equals(exceptSubRuleId) && subRuleIdsOfSameName.contains(subRuleId)
                    && isOnEveryTransition(subRuleId, transitionsForEachKey)) {
                return subRuleId;
            }
        }
        return null;
    }

    private static Set<SubRuleContext> getFewestSubRuleIds(final Set<SubRuleContext> subRuleIdsOfSameName,
                                                           final Set<PatternTransition>[] transitionsForEachKey) {
        Set<SubRuleContext> fewestSubRuleIds = subRuleIdsOfSameName;
        for (int i = 0; i < transitionsForEachKey.length; i++) {
            final boolean isTerminal = i + 1 == transitionsForEachKey.length;
            for (final PatternTransition transition : transitionsForEachKey[i]) {
                final Set<SubRuleContext> subRuleIds = getSubRuleIds(transition, isTerminal);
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

    private static boolean isOnEveryTransition(final SubRuleContext subRuleId,
                                               final Set<PatternTransition>[] transitionsForEachKey) {
        for (int i = 0; i < transitionsForEachKey.length; i++) {
            final boolean isTerminal = i + 1 == transitionsForEachKey.length;
            for (final PatternTransition transition : transitionsForEachKey[i]) {
                final Set<SubRuleContext> subRuleIds = getSubRuleIds(transition, isTerminal);
                if (subRuleIds == null || !subRuleIds.contains(subRuleId)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static Set<SubRuleContext> getSubRuleIds(final PatternTransition transition, final boolean isTerminal) {
        return transition.getNextNameState().getSubRuleIdsForPattern(transition.getPattern(), isTerminal);
    }

    /**
     * The NameStates that patterns lead to, kept for the length of one deletePatternRule call, or of one
     * addPatternRule call that takes sub-rules off transitions: such a call asks for the same ones several times.
     * A NameState is always asked about with the same key, the one after the keys that lead to it, so the key is
     * not kept.
     * The call deletes patterns from their matchers after its last question about a sub-rule. The answer for a
     * deleted pattern is then that it leads to no NameState.
     */
    private static final class NameStateLookup {

        private static final Set<NameState> DELETED = Collections.unmodifiableSet(new HashSet<>());

        private final Map<NameState, Map<Patterns, Set<NameState>>> nextNameStates = new HashMap<>();
        // An address range and a number range with equal bounds are equal patterns, and where they lead can differ.
        private final Map<NameState, Map<Patterns, Set<NameState>>> nextNameStatesOfAddressRanges = new HashMap<>();

        Set<NameState> nextNameStates(final NameState state, final String key, final Patterns pattern) {
            return answersFor(pattern).computeIfAbsent(state, k -> new HashMap<>())
                    .computeIfAbsent(pattern, k -> GenericMachine.nextNameStates(state, key, pattern));
        }

        void setDeleted(final NameState state, final Patterns pattern) {
            answersFor(pattern).computeIfAbsent(state, k -> new HashMap<>()).put(pattern, DELETED);
        }

        boolean isDeleted(final NameState state, final Patterns pattern) {
            final Map<Patterns, Set<NameState>> answers = answersFor(pattern).get(state);
            return answers != null && answers.get(pattern) == DELETED;
        }

        private Map<NameState, Map<Patterns, Set<NameState>>> answersFor(final Patterns pattern) {
            return isAddressRange(pattern) ? nextNameStatesOfAddressRanges : nextNameStates;
        }
    }

    /**
     * The transitions that sub-rules left in one call, for each key by their pattern. An address range and a
     * number range with equal bounds are equal patterns and are two patterns of a ByteMachine, so the transitions
     * of address ranges are kept apart.
     */
    private static final class LeftTransitions {

        private final Map<Patterns, List<PatternTransition>>[] ofKeys;
        private final Map<Patterns, List<PatternTransition>>[] ofAddressRangesOfKeys;

        LeftTransitions(final int keyCount) {
            ofKeys = new Map[keyCount];
            ofAddressRangesOfKeys = new Map[keyCount];
        }

        void add(final PatternTransition transition, final int keyIndex) {
            final Map<Patterns, List<PatternTransition>>[] transitions = transitionsFor(transition.getPattern());
            if (transitions[keyIndex] == null) {
                transitions[keyIndex] = new HashMap<>();
            }
            transitions[keyIndex].computeIfAbsent(transition.getPattern(), k -> new ArrayList<>(1)).add(transition);
        }

        boolean hasNone(final int keyIndex) {
            return ofKeys[keyIndex] == null && ofAddressRangesOfKeys[keyIndex] == null;
        }

        List<PatternTransition> remove(final int keyIndex, final Patterns pattern) {
            final Map<Patterns, List<PatternTransition>> transitions = transitionsFor(pattern)[keyIndex];
            final List<PatternTransition> ofPattern = transitions == null ? null : transitions.remove(pattern);
            return ofPattern == null ? Collections.emptyList() : ofPattern;
        }

        List<List<PatternTransition>> rest(final int keyIndex) {
            final List<List<PatternTransition>> rest = new ArrayList<>();
            if (ofKeys[keyIndex] != null) {
                rest.addAll(ofKeys[keyIndex].values());
            }
            if (ofAddressRangesOfKeys[keyIndex] != null) {
                rest.addAll(ofAddressRangesOfKeys[keyIndex].values());
            }
            return rest;
        }

        private Map<Patterns, List<PatternTransition>>[] transitionsFor(final Patterns pattern) {
            return isAddressRange(pattern) ? ofAddressRangesOfKeys : ofKeys;
        }
    }

    private static boolean isAddressRange(final Patterns pattern) {
        return pattern instanceof Range && ((Range) pattern).isCIDR;
    }
}
