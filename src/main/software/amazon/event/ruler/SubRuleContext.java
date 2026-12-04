package software.amazon.event.ruler;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

/**
 * This class stores context regarding a sub-rule.
 *
 * A sub-rule refers to name/value pairs, usually represented by Map of String to List of Patterns, that compose a rule.
 * In the case of $or, one rule will have multiple name/value pairs, and this is why we use the "sub-rule" terminology.
 */
public final class SubRuleContext {

    private final long id;
    private final Object ruleName;

    SubRuleContext(long id, Object ruleName) {
        this.id = id;
        this.ruleName = ruleName;
    }

    public Object getRuleName() {
        return ruleName;
    }

    boolean isOlderThan(final SubRuleContext other) {
        return id < other.id;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj instanceof SubRuleContext) {
            return id == ((SubRuleContext) obj).id;
        }
        return false;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(id);
    }

    /**
     * Generator for SubRuleContexts.
     */
    static final class Generator {

        private final Map<Object, Set<SubRuleContext>> nameToContext = new ConcurrentHashMap<>();
        private long nextId;

        // The patterns that each sub-rule holds, for each of its keys in sorted order. No two patterns of a key
        // are equal. The machine reads them when it adds a sub-rule of the same rule name and when it deletes
        // from the sub-rule, and changes them under its lock.
        // A match reads SubRuleContexts and never their patterns.
        private final Map<SubRuleContext, Patterns[][]> patternsOfSubRules = new HashMap<>();

        /**
         * Generates a sub-rule, and keeps the patterns that it is added with.
         *
         * @param ruleName name of the rule
         * @param sortedKeys the keys of the sub-rule, sorted
         * @param patternsOfKeys the patterns of each key
         */
        SubRuleContext generate(final Object ruleName, final List<String> sortedKeys,
                                final Map<String, List<Patterns>> patternsOfKeys) {
            final SubRuleContext subRuleContext = new SubRuleContext(nextId++, ruleName);
            setPatterns(subRuleContext, sortedKeys, patternsOfKeys);
            nameToContext.computeIfAbsent(ruleName, k -> new HashSet<>()).add(subRuleContext);
            return subRuleContext;
        }

        /**
         * Replaces the patterns of every key of a sub-rule.
         *
         * @param subRuleContext the sub-rule, which has the keys sortedKeys
         * @param sortedKeys the keys of the sub-rule, sorted
         * @param patternsOfKeys the patterns of each key
         */
        void setPatterns(final SubRuleContext subRuleContext, final List<String> sortedKeys,
                         final Map<String, List<Patterns>> patternsOfKeys) {
            final Patterns[][] patterns = new Patterns[sortedKeys.size()][];
            for (int i = 0; i < patterns.length; i++) {
                final List<Patterns> patternsOfKey = patternsOfKeys.get(sortedKeys.get(i));
                // A pattern that equals an earlier one of the key adds no combination, and is left out.
                final Collection<Patterns> distinctPatterns =
                        patternsOfKey.size() == 1 ? patternsOfKey : new LinkedHashSet<>(patternsOfKey);
                patterns[i] = distinctPatterns.toArray(new Patterns[0]);
            }
            patternsOfSubRules.put(subRuleContext, patterns);
        }

        int getKeyCount(final SubRuleContext subRule) {
            return patternsOfSubRules.get(subRule).length;
        }

        List<Patterns> getPatterns(final SubRuleContext subRule, final int keyIndex) {
            return Arrays.asList(patternsOfSubRules.get(subRule)[keyIndex]);
        }

        /**
         * Looks for a few patterns among the patterns of one key of a sub-rule, which can be many.
         *
         * @param subRule the sub-rule
         * @param keyIndex the index of the key
         * @param fewPatterns the patterns to look for
         * @param found receives the patterns of the key that equal one of fewPatterns, in the order of the key
         * @return the other patterns of the key, in the order of the key
         */
        List<Patterns> getPatternsWithout(final SubRuleContext subRule, final int keyIndex,
                                          final List<Patterns> fewPatterns, final List<Patterns> found) {
            final Patterns[] patternsOfKey = patternsOfSubRules.get(subRule)[keyIndex];
            final int[] foundIndexes = new int[fewPatterns.size()];
            int foundCount = 0;
            for (final Patterns pattern : fewPatterns) {
                // The patterns of the key are distinct, so the search ends at the first one that is equal.
                int index = 0;
                while (index < patternsOfKey.length && !patternsOfKey[index].equals(pattern)) {
                    index++;
                }
                boolean isNew = index < patternsOfKey.length;
                for (int i = 0; i < foundCount; i++) {
                    isNew &= foundIndexes[i] != index;
                }
                if (isNew) {
                    foundIndexes[foundCount++] = index;
                }
            }
            if (foundCount == 0) {
                return Arrays.asList(patternsOfKey);
            }
            Arrays.sort(foundIndexes, 0, foundCount);
            final Patterns[] others = new Patterns[patternsOfKey.length - foundCount];
            int from = 0;
            for (int i = 0; i < foundCount; i++) {
                found.add(patternsOfKey[foundIndexes[i]]);
                System.arraycopy(patternsOfKey, from, others, from - i, foundIndexes[i] - from);
                from = foundIndexes[i] + 1;
            }
            System.arraycopy(patternsOfKey, from, others, from - foundCount, patternsOfKey.length - from);
            return Arrays.asList(others);
        }

        /**
         * Replaces the patterns of one key of a sub-rule with the ones, out of them, that the sub-rule keeps.
         */
        void setPatterns(final SubRuleContext subRule, final int keyIndex, final List<Patterns> keptPatterns) {
            patternsOfSubRules.get(subRule)[keyIndex] = keptPatterns.toArray(new Patterns[0]);
        }

        @Nullable
        Set<SubRuleContext> liveIdsOfName(final Object ruleName) {
            return nameToContext.get(ruleName);
        }

        /**
         * The rule name of the sub-rule stays registered, so getRuleCount() does not change.
         */
        void retire(final SubRuleContext subRule) {
            // The IDs of a rule name are not found when the hash code of the name has changed since it was added.
            // The sub-rule then stays among them, and keeps its patterns.
            final Set<SubRuleContext> subRules = nameToContext.get(subRule.getRuleName());
            if (subRules != null && subRules.remove(subRule)) {
                patternsOfSubRules.remove(subRule);
            }
        }

        /**
         * Returns the number of distinct rule names that have been registered.
         */
        int getRuleCount() {
            return nameToContext.size();
        }

        /**
         * Returns the number of sub-rules that have been generated and not retired.
         */
        int getSubRuleCount() {
            return patternsOfSubRules.size();
        }
    }
}
