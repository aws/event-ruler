package software.amazon.event.ruler;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.concurrent.ThreadSafe;

/**
 * Represents a state in the machine.
 *
 * The "valueTransitions" map is keyed by field name and yields a ByteMachine
 * that is used to match values.
 *
 * The "keyTransitions" map is keyed by field name and yields a NameMatcher
 * that is used to match keys for [ { exists: false } ].
 */
@ThreadSafe
class NameState {

    // the key is field name. the value is a value matcher which returns.  These have to be
    //  concurrent so they can be accessed while add/delete Rule is active in another thread,
    //  without any locks.
    private final Map<String, ByteMachine> valueTransitions = new ConcurrentHashMap<>();

    // the key is field name. the value is a name matcher which contains the next state after matching
    // an [ { exists: false } ].  These have to be concurrent so they can be accessed
    // while add/delete Rule is active in another thread, without any locks.
    private final Map<String, NameMatcher<NameState>> mustNotExistMatchers = new ConcurrentHashMap<>(1);

    // Maps a key to the next NameState accessible via either valueTransitions or mustNotExistMatchers.
    // Only used when Configuration is set for additionalNameStateReuse.
    private final Map<String, NameState> keyToNextNameState = new ConcurrentHashMap<>();

    // All terminal sub-rule IDs, keyed by pattern, that led to this NameState.
    private final Map<Patterns, Set<SubRuleContext>> patternToTerminalSubRuleIds = new ConcurrentHashMap<>();

    // All non-terminal sub-rule IDs, keyed by pattern, that led to this NameState.
    private final Map<Patterns, Set<SubRuleContext>> patternToNonTerminalSubRuleIds = new ConcurrentHashMap<>();

    ByteMachine getTransitionOn(final String token) {
        return valueTransitions.get(token);
    }

    /**
     * Get all field names that have value transitions from this state.
     * Used by ACFinder to iterate only relevant fields in moveFrom().
     */
    Set<String> getValueTransitionKeys() {
        return valueTransitions.keySet();
    }

    /**
     * Get all the terminal patterns that have led to this NameState. "Terminal" means the pattern was used by the last
     * field of a rule to lead to this NameState, and thus, the rule's matching criteria have been fully satisfied.
     *
     * NOTE: This function returns the raw key set from one of NameState's internal maps. Mutating it will corrupt the
     * state of NameState. Although standard coding practice would warrant returning a copy of the set, or wrapping it
     * to be immutable, we instead return the raw key set as a performance optimization. This avoids creating new data
     * structures and/or copying elements between them.
     *
     * @return Set of all terminal patterns.
     */
    Set<Patterns> getTerminalPatterns() {
        return patternToTerminalSubRuleIds.keySet();
    }

    /**
     * Get all the non-terminal patterns that have led to this NameState. "Terminal" means the pattern was used by the
     * last field of a rule to lead to this NameState, and thus, the rule's matching criteria have been fully satisfied.
     *
     * NOTE: This function returns the raw key set from one of NameState's internal maps. Mutating it will corrupt the
     * state of NameState. Although standard coding practice would warrant returning a copy of the set, or wrapping it
     * to be immutable, we instead return the raw key set as a performance optimization. This avoids creating new data
     * structures and/or copying elements between them.
     *
     * @return Set of all non-terminal patterns.
     */
    Set<Patterns> getNonTerminalPatterns() {
        return patternToNonTerminalSubRuleIds.keySet();
    }

    /**
     * Get all the terminal sub-rule IDs that used a given pattern to lead to this NameState. "Terminal" means the last
     * field of the sub-rule led to this NameState, and thus, the sub-rule's matching criteria have been satisfied.
     *
     * NOTE: This function returns the raw key set from one of NameState's internal maps. Mutating it will corrupt the
     * state of NameState. Although standard coding practice would warrant returning a copy of the set, or wrapping it
     * to be immutable, we instead return the raw key set as a performance optimization since this is called repeatedly
     * on the critical matching path. This avoids creating new data structures and/or copying elements between them.
     *
     * @param pattern The pattern that the rules must use to get to this NameState.
     * @return The sub-rules, could be null if none for pattern.
     */
    Set<SubRuleContext> getTerminalSubRuleIdsForPattern(Patterns pattern) {
        return patternToTerminalSubRuleIds.get(pattern);
    }

    /**
     * Get all the non-terminal sub-rule IDs that used a given pattern to lead to this NameState.
     *
     * NOTE: This function returns the raw key set from one of NameState's internal maps. Mutating it will corrupt the
     * state of NameState. Although standard coding practice would warrant returning a copy of the set, or wrapping it
     * to be immutable, we instead return the raw key set as a performance optimization since this is called repeatedly
     * on the critical matching path. This avoids creating new data structures and/or copying elements between them.
     *
     * @param pattern The pattern that the rules must use to get to this NameState.
     * @return The sub-rule IDs, could be null if none for pattern.
     */
    Set<SubRuleContext> getNonTerminalSubRuleIdsForPattern(Patterns pattern) {
        return patternToNonTerminalSubRuleIds.get(pattern);
    }

    Set<SubRuleContext> getSubRuleIdsForPattern(final Patterns pattern, final boolean isTerminal) {
        return isTerminal ? getTerminalSubRuleIdsForPattern(pattern) : getNonTerminalSubRuleIdsForPattern(pattern);
    }

    /**
     * Delete a sub-rule to indicate that it no longer transitions to this NameState using the provided pattern.
     *
     * @param subRuleId The ID of the sub-rule.
     * @param pattern The pattern used by the sub-rule to transition to this NameState.
     * @param isTerminal True indicates that the sub-rule is using pattern to match on the final event field.
     * @return True if and only if the sub-rule was found and deleted.
     */
    boolean deleteSubRule(final SubRuleContext subRuleId, final Patterns pattern, final boolean isTerminal) {
        final Map<Patterns, Set<SubRuleContext>> patternToSubRuleIds = getPatternToSubRuleIds(isTerminal);
        final Set<SubRuleContext> subRuleIdsOfPattern = patternToSubRuleIds.get(pattern);
        if (subRuleIdsOfPattern == null) {
            return false;
        }
        final boolean isDeleted = subRuleIdsOfPattern.remove(subRuleId);
        if (subRuleIdsOfPattern.isEmpty()) {
            patternToSubRuleIds.remove(pattern);
        }
        return isDeleted;
    }

    /**
     * Delete sub-rules as deleteSubRule does, without changing the set of the sub-rules that use the provided
     * pattern, so that a concurrent match never reads the set in the middle of the change: a copy of the set without
     * the sub-rules takes its place, or nothing does when the set has no other sub-rule.
     *
     * @param subRuleIds The IDs of the sub-rules.
     * @param pattern The pattern used by the sub-rules to transition to this NameState.
     * @param isTerminal True indicates that the sub-rules are using pattern to match on the final event field.
     * @return True if and only if one of the sub-rules was found and deleted.
     */
    boolean deleteSubRulesFromCopyOfSet(final Collection<SubRuleContext> subRuleIds, final Patterns pattern,
                                        final boolean isTerminal) {
        final Map<Patterns, Set<SubRuleContext>> patternToSubRuleIds = getPatternToSubRuleIds(isTerminal);
        final Set<SubRuleContext> subRuleIdsOfPattern = patternToSubRuleIds.get(pattern);
        if (subRuleIdsOfPattern == null) {
            return false;
        }
        Set<SubRuleContext> copy = null;
        for (final SubRuleContext subRuleId : subRuleIds) {
            if (subRuleIdsOfPattern.contains(subRuleId)) {
                if (copy == null) {
                    copy = new HashSet<>(subRuleIdsOfPattern);
                }
                copy.remove(subRuleId);
            }
        }
        if (copy == null) {
            return false;
        }
        if (copy.isEmpty()) {
            patternToSubRuleIds.remove(pattern);
        } else {
            patternToSubRuleIds.put(pattern, copy);
        }
        return true;
    }

    void removeTransition(String name) {
        valueTransitions.remove(name);
    }

    void removeKeyTransition(String name) {
        mustNotExistMatchers.remove(name);
    }

    void removeNextNameState(String key) {
        keyToNextNameState.remove(key);
    }

    boolean isEmpty() {
        return  valueTransitions.isEmpty() &&
                mustNotExistMatchers.isEmpty() &&
                patternToTerminalSubRuleIds.isEmpty() &&
                patternToNonTerminalSubRuleIds.isEmpty();
    }

    /**
     * Add a sub-rule to indicate that it transitions to this NameState using the provided pattern.
     *
     * @param subRuleId The ID of the sub-rule.
     * @param pattern The pattern used by the sub-rule to transition to this NameState.
     * @param isTerminal True indicates that the sub-rule is using pattern to match on the final event field.
     */
    void addSubRule(final SubRuleContext subRuleId, final Patterns pattern, final boolean isTerminal) {
        getPatternToSubRuleIds(isTerminal).computeIfAbsent(pattern, k -> new HashSet<>()).add(subRuleId);
    }

    /**
     * Add sub-rules as addSubRule does, without changing the set of the sub-rules that use the provided pattern: a
     * copy of the set with the sub-rules takes its place, so that a concurrent match never reads the set in the
     * middle of the change.
     *
     * @param subRuleIds The IDs of the sub-rules.
     * @param pattern The pattern used by the sub-rules to transition to this NameState.
     * @param isTerminal True indicates that the sub-rules are using pattern to match on the final event field.
     */
    void addSubRulesToCopyOfSet(final Collection<SubRuleContext> subRuleIds, final Patterns pattern,
                                final boolean isTerminal) {
        final Map<Patterns, Set<SubRuleContext>> patternToSubRuleIds = getPatternToSubRuleIds(isTerminal);
        final Set<SubRuleContext> subRuleIdsOfPattern = patternToSubRuleIds.get(pattern);
        if (subRuleIdsOfPattern == null || !subRuleIdsOfPattern.containsAll(subRuleIds)) {
            final Set<SubRuleContext> copy =
                    subRuleIdsOfPattern == null ? new HashSet<>() : new HashSet<>(subRuleIdsOfPattern);
            copy.addAll(subRuleIds);
            patternToSubRuleIds.put(pattern, copy);
        }
    }

    private Map<Patterns, Set<SubRuleContext>> getPatternToSubRuleIds(final boolean isTerminal) {
        return isTerminal ? patternToTerminalSubRuleIds : patternToNonTerminalSubRuleIds;
    }

    void addTransition(final String key, final ByteMachine to) {
        valueTransitions.put(key, to);
    }

    void addKeyTransition(final String key, final NameMatcher<NameState> to) {
        mustNotExistMatchers.put(key, to);
    }

    void addNextNameState(final String key, final NameState nextNameState) {
        keyToNextNameState.put(key, nextNameState);
    }

    NameMatcher<NameState> getKeyTransitionOn(final String token) {
        return mustNotExistMatchers.get(token);
    }

    boolean hasKeyTransitions() {
        return !mustNotExistMatchers.isEmpty();
    }

    Set<NameState> getNameTransitions(final String[] event) {

        Set<NameState> nextNameStates = new HashSet<>();

        if (mustNotExistMatchers.isEmpty()) {
            return nextNameStates;
        }

        Set<NameMatcher<NameState>> absentValues = new HashSet<>(mustNotExistMatchers.values());

        for (int i = 0; i < event.length; i += 2) {

            NameMatcher<NameState> matcher = mustNotExistMatchers.get(event[i]);
            if (matcher != null) {
                absentValues.remove(matcher);
                if (absentValues.isEmpty()) {
                    break;
                }
            }
        }

        for (NameMatcher<NameState> nameMatcher: absentValues) {
            nextNameStates.add(nameMatcher.getNextState());
        }

        return nextNameStates;
    }

    Set<NameState> getNameTransitions(final Event event, final ArrayMembership membership) {

        final Set<NameState> nextNameStates = new HashSet<>();

        if (mustNotExistMatchers.isEmpty()) {
            return nextNameStates;
        }

        Set<NameMatcher<NameState>> absentValues = new HashSet<>(mustNotExistMatchers.values());

        for (Field field :  event.fields) {
            NameMatcher<NameState> matcher = mustNotExistMatchers.get(field.name);
            if (matcher != null) {
                // we should only consider the field who doesn't violate array consistency.
                // normally, we should first check array consistency of field, then check mustNotExistMatchers, but
                // for performance optimization, we first check mustNotExistMatchers because the hashmap.get is cheaper
                // than AC check.
                if (ArrayMembership.checkArrayConsistency(membership, field.arrayMembership) != null) {
                    absentValues.remove(matcher);
                    if (absentValues.isEmpty()) {
                        break;
                    }
                }
            }
        }

        for (NameMatcher<NameState> nameMatcher: absentValues) {
            nextNameStates.add(nameMatcher.getNextState());
        }

        return nextNameStates;
    }

    public NameState getNextNameState(String key) {
        return keyToNextNameState.get(key);
    }

    public int evaluateComplexity(MachineComplexityEvaluator evaluator) {
        int maxComplexity = evaluator.getMaxComplexity();
        int complexity = 0;
        for (ByteMachine byteMachine : valueTransitions.values()) {
            complexity = Math.max(complexity, byteMachine.evaluateComplexity(evaluator));
            if (complexity >= maxComplexity) {
                return maxComplexity;
            }
        }
        // An absent-key pattern ({"exists": false}) leads to its next NameState through a NameMatcher instead of a
        // ByteMachine. The machines behind that NameState are traversed by matching just like any other, so they
        // by default count toward complexity just like any other. An evaluator told to ignore them evaluates the
        // machine the way releases before 2.1.0 did, which never followed these edges.
        if (evaluator.isComplexityBehindAbsentKeysIgnored()) {
            return complexity;
        }
        for (NameMatcher<NameState> nameMatcher : mustNotExistMatchers.values()) {
            NameState nextNameState = nameMatcher.getNextState();
            if (nextNameState != null) {
                complexity = Math.max(complexity, nextNameState.evaluateComplexity(evaluator));
                if (complexity >= maxComplexity) {
                    return maxComplexity;
                }
            }
        }
        return complexity;
    }

    public void gatherObjects(Set<Object> objectSet, int maxObjectCount) {
        if (!objectSet.contains(this) && objectSet.size() < maxObjectCount) { // stops looping
            objectSet.add(this);
            for (ByteMachine byteMachine : valueTransitions.values()) {
                byteMachine.gatherObjects(objectSet, maxObjectCount);
            }
            for (Map.Entry<String, NameMatcher<NameState>> mustNotExistEntry : mustNotExistMatchers.entrySet()) {
                mustNotExistEntry.getValue().getNextState().gatherObjects(objectSet, maxObjectCount);
            }
            for (Map.Entry<Patterns, Set<SubRuleContext>> entry : patternToTerminalSubRuleIds.entrySet()) {
                objectSet.add(entry.getKey());
                objectSet.addAll(entry.getValue());
            }
            for (Map.Entry<Patterns, Set<SubRuleContext>> entry : patternToNonTerminalSubRuleIds.entrySet()) {
                objectSet.add(entry.getKey());
                objectSet.addAll(entry.getValue());
            }
        }
    }

    @Override
    public String toString() {
        return "NameState{" +
                "valueTransitions=" + valueTransitions +
                ", mustNotExistMatchers=" + mustNotExistMatchers +
                ", keyToNextNameState=" + keyToNextNameState +
                ", patternToTerminalSubRuleIds=" + patternToTerminalSubRuleIds +
                ", patternToNonTerminalSubRuleIds=" + patternToNonTerminalSubRuleIds +
                '}';
    }
}
