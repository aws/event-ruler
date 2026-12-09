package software.amazon.event.ruler;

import java.util.Objects;

/**
 * A transition from a NameState, through a pattern, to the next NameState. The next NameState is never null.
 */
final class PatternTransition {

    private final NameState previousNameState;
    private final Patterns pattern;
    private final NameState nextNameState;

    PatternTransition(final NameState previousNameState, final Patterns pattern, final NameState nextNameState) {
        this.previousNameState = previousNameState;
        this.pattern = pattern;
        this.nextNameState = Objects.requireNonNull(nextNameState, "nextNameState");
    }

    NameState getPreviousNameState() {
        return previousNameState;
    }

    Patterns getPattern() {
        return pattern;
    }

    NameState getNextNameState() {
        return nextNameState;
    }

    @Override
    public boolean equals(final Object o) {
        if (!(o instanceof PatternTransition)) {
            return false;
        }
        final PatternTransition other = (PatternTransition) o;
        return previousNameState.equals(other.previousNameState) && pattern.equals(other.pattern)
                && nextNameState.equals(other.nextNameState);
    }

    @Override
    public int hashCode() {
        return Objects.hash(previousNameState, pattern, nextNameState);
    }
}
