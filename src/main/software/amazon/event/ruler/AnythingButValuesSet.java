package software.amazon.event.ruler;

import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Represents a denylist-like rule: any value matches if *no* member of the anything-but set matches it.
 * It supports lists whose members must be all strings.
 * This can be used for anything-but-equals-ignore-case, anything-but-prefix, anything-but-suffix,
 * and anything-but-wildcard.
 */
public class AnythingButValuesSet extends Patterns {

    private final Set<String> values;

    AnythingButValuesSet(final MatchType matchType, final Set<String> values) {
        super(matchType);
        this.values = Collections.unmodifiableSet(values);
    }

    public Set<String> getValues() {
        return values;
    }

    /**
     * The clone holds a Set of its own, so that it does not change with the Set that this pattern was built from.
     */
    @Override
    public Object clone() {
        // SpotBugs asks for this call (CN_IDIOM_NO_SUPER_CALL). The fields are final, so the constructor makes the
        // clone.
        super.clone();
        return new AnythingButValuesSet(type(), new HashSet<>(values));
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        if (!super.equals(o)) {
            return false;
        }

        AnythingButValuesSet that = (AnythingButValuesSet) o;

        return (Objects.equals(values, that.values));
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + (values != null ? values.hashCode() : 0);
        return result;
    }

    @Override
    public String toString() {
        return "ABVS:"+ values + ", (" + super.toString() + ")";
    }
}
