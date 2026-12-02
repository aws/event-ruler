package software.amazon.event.ruler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;

final class PatternBox {

    private static final Patterns[] NO_PATTERNS = new Patterns[0];
    private static final int FEW_DELETED_PATTERNS = 2;

    private final String[] keys;
    private final Patterns[][] patterns;

    private PatternBox(final String[] keys, final Patterns[][] patterns) {
        this.keys = keys;
        this.patterns = patterns;
    }

    static PatternBox forAdd(final Object ruleName, final Map<String, List<Patterns>> namevals) {
        final Map<String, List<Patterns>> sorted = new TreeMap<>(namevals);
        final String[] keys = new String[sorted.size()];
        final Patterns[][] patterns = new Patterns[sorted.size()][];
        int keyIndex = 0;
        for (final Map.Entry<String, List<Patterns>> field : sorted.entrySet()) {
            final List<Patterns> fieldPatterns = field.getValue();
            if (fieldPatterns.isEmpty()) {
                throw new IllegalArgumentException("Rule '" + ruleName + "' has an empty pattern list for field '"
                        + field.getKey() + "'");
            }
            keys[keyIndex] = field.getKey();
            patterns[keyIndex] = distinctClones(fieldPatterns);
            keyIndex++;
        }
        return new PatternBox(keys, patterns);
    }

    private static Patterns[] distinctClones(final List<Patterns> fieldPatterns) {
        if (fieldPatterns.size() == 1) {
            return new Patterns[] {(Patterns) fieldPatterns.get(0).clone()};
        }
        final Set<Patterns> clones = new LinkedHashSet<>();
        for (final Patterns pattern : fieldPatterns) {
            clones.add((Patterns) pattern.clone());
        }
        return clones.toArray(NO_PATTERNS);
    }

    int keyCount() {
        return keys.length;
    }

    String key(final int keyIndex) {
        return keys[keyIndex];
    }

    int patternCount(final int keyIndex) {
        return patterns[keyIndex].length;
    }

    Patterns pattern(final int keyIndex, final int patternIndex) {
        return patterns[keyIndex][patternIndex];
    }

    boolean isTerminal(final int keyIndex) {
        return keyIndex + 1 == keys.length;
    }

    boolean contains(final PatternBox other) {
        if (!hasSameKeys(keys, other)) {
            return false;
        }
        for (int keyIndex = 0; keyIndex < keys.length; keyIndex++) {
            if (other.patterns[keyIndex].length > patterns[keyIndex].length) {
                return false;
            }
        }
        return hasEveryPatternOf(keys, patternSets(), other);
    }

    @SuppressWarnings("unchecked")
    private Set<Patterns>[] patternSets() {
        final Set<Patterns>[] patternSets = new Set[keys.length];
        for (int keyIndex = 0; keyIndex < keys.length; keyIndex++) {
            patternSets[keyIndex] = new HashSet<>(Arrays.asList(patterns[keyIndex]));
        }
        return patternSets;
    }

    private static boolean hasSameKeys(final String[] keys, final PatternBox other) {
        return Arrays.equals(keys, other.keys);
    }

    private static boolean hasEveryPatternOf(final String[] keys, final Set<Patterns>[] patternSets,
                                             final PatternBox other) {
        if (!hasSameKeys(keys, other)) {
            return false;
        }
        for (int keyIndex = 0; keyIndex < keys.length; keyIndex++) {
            for (final Patterns pattern : other.patterns[keyIndex]) {
                if (!patternSets[keyIndex].contains(pattern)) {
                    return false;
                }
            }
        }
        return true;
    }

    private PatternBox withPatterns(final int keyIndex, final Patterns[] fieldPatterns) {
        final Patterns[][] copy = patterns.clone();
        copy[keyIndex] = fieldPatterns;
        return new PatternBox(keys, copy);
    }

    @Override
    public String toString() {
        final StringBuilder text = new StringBuilder("PatternBox{");
        for (int keyIndex = 0; keyIndex < keys.length; keyIndex++) {
            text.append(keyIndex == 0 ? "" : ", ").append(keys[keyIndex]).append('=')
                    .append(Arrays.toString(patterns[keyIndex]));
        }
        return text.append('}').toString();
    }

    static final class Lookup {

        private final String[] keys;
        private final Set<Patterns>[] patterns;

        private Lookup(final String[] keys, final Set<Patterns>[] patterns) {
            this.keys = keys;
            this.patterns = patterns;
        }

        @SuppressWarnings("unchecked")
        static Optional<Lookup> forDelete(final Map<String, List<Patterns>> namevals) {
            final Map<String, List<Patterns>> sorted = new TreeMap<>(namevals);
            final String[] keys = new String[sorted.size()];
            final Set<Patterns>[] patterns = new Set[sorted.size()];
            int keyIndex = 0;
            for (final Map.Entry<String, List<Patterns>> field : sorted.entrySet()) {
                if (field.getValue().isEmpty()) {
                    return Optional.empty();
                }
                keys[keyIndex] = field.getKey();
                patterns[keyIndex] = new HashSet<>(field.getValue());
                keyIndex++;
            }
            return Optional.of(new Lookup(keys, patterns));
        }

        int keyCount() {
            return keys.length;
        }

        String key(final int keyIndex) {
            return keys[keyIndex];
        }

        Set<Patterns> patterns(final int keyIndex) {
            return patterns[keyIndex];
        }

        boolean namesCombinationOf(final PatternBox held) {
            if (!hasSameKeys(keys, held)) {
                return false;
            }
            for (int keyIndex = 0; keyIndex < keys.length; keyIndex++) {
                if (!containsAny(patterns[keyIndex], held.patterns[keyIndex])) {
                    return false;
                }
            }
            return true;
        }

        private static boolean containsAny(final Set<Patterns> deleted, final Patterns[] heldPatterns) {
            for (final Patterns pattern : heldPatterns) {
                if (deleted.contains(pattern)) {
                    return true;
                }
            }
            return false;
        }

        boolean namesEveryCombinationOf(final PatternBox held) {
            return hasEveryPatternOf(keys, patterns, held);
        }

        Optional<Split> splitWhenNamingPartOf(final PatternBox held) {
            if (!namesCombinationOf(held)) {
                return Optional.empty();
            }
            final int keyCount = keys.length;
            final Patterns[][] lost = new Patterns[keyCount][];
            final Patterns[][] kept = new Patterns[keyCount][];
            for (int keyIndex = 0; keyIndex < keyCount; keyIndex++) {
                partition(held.patterns[keyIndex], patterns[keyIndex], lost, kept, keyIndex);
            }
            final OptionalInt pivotField = firstFieldWithLargestKeptShare(held, kept);
            if (!pivotField.isPresent()) {
                return Optional.empty();
            }
            final int pivot = pivotField.getAsInt();
            final PatternBox lostAtPivot = held.withPatterns(pivot, lost[pivot]);
            final PatternBox keptBox = held.withPatterns(pivot, kept[pivot]);
            final List<PatternBox> rest = new ArrayList<>();
            PatternBox prefix = lostAtPivot;
            for (int keyIndex = 0; keyIndex < keyCount; keyIndex++) {
                if (keyIndex != pivot && kept[keyIndex].length > 0) {
                    rest.add(prefix.withPatterns(keyIndex, kept[keyIndex]));
                    prefix = prefix.withPatterns(keyIndex, lost[keyIndex]);
                }
            }
            return Optional.of(new Split(pivot, lostAtPivot, keptBox, rest));
        }

        private static void partition(final Patterns[] heldPatterns, final Set<Patterns> deleted,
                                      final Patterns[][] lost, final Patterns[][] kept, final int keyIndex) {
            if (namesFewPatterns(deleted)) {
                partitionByFindingDeleted(heldPatterns, deleted, lost, kept, keyIndex);
            } else {
                partitionByScanningHeld(heldPatterns, deleted, lost, kept, keyIndex);
            }
        }

        private static boolean namesFewPatterns(final Set<Patterns> deleted) {
            return deleted.size() <= FEW_DELETED_PATTERNS;
        }

        private static void partitionByFindingDeleted(final Patterns[] heldPatterns, final Set<Patterns> deleted,
                                                      final Patterns[][] lost, final Patterns[][] kept,
                                                      final int keyIndex) {
            final int[] lostIndexes = new int[deleted.size()];
            int lostCount = 0;
            for (final Patterns pattern : deleted) {
                for (int heldIndex = 0; heldIndex < heldPatterns.length; heldIndex++) {
                    if (heldPatterns[heldIndex].equals(pattern)) {
                        lostIndexes[lostCount++] = heldIndex;
                        break;
                    }
                }
            }
            Arrays.sort(lostIndexes, 0, lostCount);
            final Patterns[] lostPatterns = new Patterns[lostCount];
            final Patterns[] keptPatterns = new Patterns[heldPatterns.length - lostCount];
            int from = 0;
            for (int i = 0; i < lostCount; i++) {
                final int lostIndex = lostIndexes[i];
                lostPatterns[i] = heldPatterns[lostIndex];
                System.arraycopy(heldPatterns, from, keptPatterns, from - i, lostIndex - from);
                from = lostIndex + 1;
            }
            System.arraycopy(heldPatterns, from, keptPatterns, from - lostCount, heldPatterns.length - from);
            lost[keyIndex] = lostPatterns;
            kept[keyIndex] = keptPatterns;
        }

        private static void partitionByScanningHeld(final Patterns[] heldPatterns, final Set<Patterns> deleted,
                                                    final Patterns[][] lost, final Patterns[][] kept,
                                                    final int keyIndex) {
            final Patterns[] keptFirstLostLast = new Patterns[heldPatterns.length];
            int keptCount = 0;
            int lostStart = heldPatterns.length;
            for (final Patterns pattern : heldPatterns) {
                if (deleted.contains(pattern)) {
                    keptFirstLostLast[--lostStart] = pattern;
                } else {
                    keptFirstLostLast[keptCount++] = pattern;
                }
            }
            if (keptCount == 0) {
                lost[keyIndex] = heldPatterns;
                kept[keyIndex] = NO_PATTERNS;
                return;
            }
            final Patterns[] lostInHeldOrder = new Patterns[heldPatterns.length - lostStart];
            for (int i = 0; i < lostInHeldOrder.length; i++) {
                lostInHeldOrder[i] = keptFirstLostLast[heldPatterns.length - 1 - i];
            }
            lost[keyIndex] = lostInHeldOrder;
            kept[keyIndex] = Arrays.copyOf(keptFirstLostLast, keptCount);
        }

        private static OptionalInt firstFieldWithLargestKeptShare(final PatternBox held, final Patterns[][] kept) {
            OptionalInt pivot = OptionalInt.empty();
            for (int keyIndex = 0; keyIndex < kept.length; keyIndex++) {
                if (kept[keyIndex].length > 0
                        && (!pivot.isPresent() || keepsStrictlyLargerShare(held, kept, keyIndex, pivot.getAsInt()))) {
                    pivot = OptionalInt.of(keyIndex);
                }
            }
            return pivot;
        }

        private static boolean keepsStrictlyLargerShare(final PatternBox held, final Patterns[][] kept, final int field,
                                                        final int other) {
            return (long) kept[field].length * held.patterns[other].length
                    > (long) kept[other].length * held.patterns[field].length;
        }
    }

    static final class Split {

        private final int pivot;
        private final PatternBox heldWithLostPatternsAtPivot;
        private final PatternBox kept;
        private final List<PatternBox> rest;

        private Split(final int pivot, final PatternBox heldWithLostPatternsAtPivot, final PatternBox kept,
                      final List<PatternBox> rest) {
            this.pivot = pivot;
            this.heldWithLostPatternsAtPivot = heldWithLostPatternsAtPivot;
            this.kept = kept;
            this.rest = rest;
        }

        int pivot() {
            return pivot;
        }

        PatternBox heldWithLostPatternsAtPivot() {
            return heldWithLostPatternsAtPivot;
        }

        PatternBox kept() {
            return kept;
        }

        List<PatternBox> rest() {
            return rest;
        }
    }
}
