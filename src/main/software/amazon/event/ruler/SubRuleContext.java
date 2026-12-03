package software.amazon.event.ruler;

import java.util.HashMap;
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

        private final Map<Object, Map<SubRuleContext, PatternBox>> nameToSubRules = new ConcurrentHashMap<>();
        private long nextId;

        SubRuleContext generate(final Object ruleName, final PatternBox box) {
            final SubRuleContext subRuleContext = new SubRuleContext(nextId++, ruleName);
            nameToSubRules.computeIfAbsent(ruleName, k -> new HashMap<>()).put(subRuleContext, box);
            return subRuleContext;
        }

        @Nullable
        Set<SubRuleContext> liveIdsOfName(final Object ruleName) {
            final Map<SubRuleContext, PatternBox> subRules = nameToSubRules.get(ruleName);
            return subRules == null ? null : subRules.keySet();
        }

        @Nullable
        PatternBox getBox(final SubRuleContext subRule) {
            final Map<SubRuleContext, PatternBox> subRules = nameToSubRules.get(subRule.getRuleName());
            return subRules == null ? null : subRules.get(subRule);
        }

        void replaceBox(final SubRuleContext subRule, final PatternBox box) {
            nameToSubRules.get(subRule.getRuleName()).put(subRule, box);
        }

        void retire(final SubRuleContext subRule) {
            final Map<SubRuleContext, PatternBox> subRules = nameToSubRules.get(subRule.getRuleName());
            if (subRules != null) {
                subRules.remove(subRule);
            }
        }

        int getRuleCount() {
            return nameToSubRules.size();
        }
    }
}
