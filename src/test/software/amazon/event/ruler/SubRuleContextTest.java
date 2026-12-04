package software.amazon.event.ruler;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class SubRuleContextTest {

    private static final String NAME = "name";
    private static final String OTHER_NAME = "other name";
    private static final List<String> KEYS = Collections.singletonList("a");
    private static final Map<String, List<Patterns>> PATTERNS = patterns("x");
    private static final Map<String, List<Patterns>> OTHER_PATTERNS = patterns("y");

    private static Map<String, List<Patterns>> patterns(final String... values) {
        final List<Patterns> patterns = new ArrayList<>();
        for (final String value : values) {
            patterns.add(Patterns.exactMatch(value));
        }
        return Collections.singletonMap("a", patterns);
    }

    @Test
    public void testPerformance() {
        long start = System.nanoTime();

        for (int i = 0; i < 10_000_000; i++) {
            SubRuleContext.Generator generator = new SubRuleContext.Generator();
            SubRuleContext c = generator.generate(NAME, KEYS, PATTERNS);
//            assertEquals(NAME, generator.getNameForGeneratedId(c.getId()));
            assertEquals(NAME, c.getRuleName());
        }
        System.out.println( (System.nanoTime() - start) / 1000_000 + "ms");
    }

    @Test
    public void testGetters() {
        SubRuleContext.Generator generator = new SubRuleContext.Generator();
        SubRuleContext context = generator.generate(NAME, KEYS, PATTERNS);
        assertEquals(NAME, context.getRuleName());
        Set<SubRuleContext> expectedIds = new HashSet<>();
        expectedIds.add(context);
        assertEquals(expectedIds, generator.liveIdsOfName(NAME));
    }

    @Test
    public void testEquals() {
        SubRuleContext.Generator generatorA = new SubRuleContext.Generator();
        SubRuleContext contextA1 = generatorA.generate(NAME, KEYS, PATTERNS);
        SubRuleContext contextA2 = generatorA.generate(NAME, KEYS, PATTERNS);

        SubRuleContext.Generator generatorB = new SubRuleContext.Generator();
        SubRuleContext contextB1 = generatorB.generate(NAME, KEYS, PATTERNS);

        assertEquals(contextA1, contextB1);
        assertNotEquals(contextA2, contextB1);
    }

    @Test
    public void testHashCode() {
        SubRuleContext.Generator generatorA = new SubRuleContext.Generator();
        SubRuleContext contextA1 = generatorA.generate(NAME, KEYS, PATTERNS);
        SubRuleContext contextA2 = generatorA.generate(NAME, KEYS, PATTERNS);

        SubRuleContext.Generator generatorB = new SubRuleContext.Generator();
        SubRuleContext contextB1 = generatorB.generate(NAME, KEYS, PATTERNS);

        assertEquals(contextA1.hashCode(), contextB1.hashCode());
        assertNotEquals(contextA2.hashCode(), contextB1.hashCode());
    }

    @Test
    public void testPatternsAreKeptForEachKeyInTheOrderOfTheKeys() {
        final Map<String, List<Patterns>> patterns = new HashMap<>();
        patterns.put("b", Arrays.asList(Patterns.exactMatch("1"), Patterns.exactMatch("2")));
        patterns.put("a", Collections.singletonList(Patterns.prefixMatch("x")));
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final SubRuleContext context = generator.generate(NAME, Arrays.asList("a", "b"), patterns);

        assertEquals(2, generator.getKeyCount(context));
        assertEquals(Collections.singletonList(Patterns.prefixMatch("x")), generator.getPatterns(context, 0));
        assertEquals(Arrays.asList(Patterns.exactMatch("1"), Patterns.exactMatch("2")),
                generator.getPatterns(context, 1));
    }

    @Test
    public void testPatternThatEqualsEarlierOneOfItsKeyIsLeftOut() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final SubRuleContext context = generator.generate(NAME, KEYS, patterns("x", "y", "x", "z", "y"));

        assertEquals(patterns("x", "y", "z").get("a"), generator.getPatterns(context, 0));
    }

    @Test
    public void testSetPatternsReplacesThePatternsOfOneKey() {
        final Map<String, List<Patterns>> patterns = new HashMap<>(patterns("x", "y", "z"));
        patterns.put("b", Collections.singletonList(Patterns.exactMatch("1")));
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final SubRuleContext context = generator.generate(NAME, Arrays.asList("a", "b"), patterns);

        generator.setPatterns(context, 0, patterns("y", "z").get("a"));

        assertEquals(patterns("y", "z").get("a"), generator.getPatterns(context, 0));
        assertEquals(Collections.singletonList(Patterns.exactMatch("1")), generator.getPatterns(context, 1));
    }

    @Test
    public void testGeneratorSetPatternsReplacesThePatternsOfEveryKey() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final SubRuleContext context = generator.generate(NAME, KEYS, PATTERNS);

        generator.setPatterns(context, KEYS, patterns("y", "x", "y"));

        assertEquals(patterns("y", "x").get("a"), generator.getPatterns(context, 0));
        assertEquals(Collections.singleton(context), generator.liveIdsOfName(NAME));
    }

    @Test
    public void testGetPatternsWithoutSplitsThePatternsOfOneKey() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final SubRuleContext context = generator.generate(NAME, KEYS, patterns("v", "w", "x", "y", "z"));

        assertSplit(generator, context, patterns("x"), patterns("x"), patterns("v", "w", "y", "z"));
        assertSplit(generator, context, patterns("z", "v"), patterns("v", "z"), patterns("w", "x", "y"));
        assertSplit(generator, context, patterns("w", "w"), patterns("w"), patterns("v", "x", "y", "z"));
        assertSplit(generator, context, patterns("q", "y"), patterns("y"), patterns("v", "w", "x", "z"));
        assertSplit(generator, context, patterns("q"), patterns(), patterns("v", "w", "x", "y", "z"));
        assertSplit(generator, context, patterns(), patterns(), patterns("v", "w", "x", "y", "z"));
        assertSplit(generator, context, patterns("z", "y", "x", "w", "v"), patterns("v", "w", "x", "y", "z"),
                patterns());
        assertEquals(patterns("v", "w", "x", "y", "z").get("a"), generator.getPatterns(context, 0));
    }

    private static void assertSplit(final SubRuleContext.Generator generator, final SubRuleContext context,
                                    final Map<String, List<Patterns>> lookedFor,
                                    final Map<String, List<Patterns>> expectedFound,
                                    final Map<String, List<Patterns>> expectedOthers) {
        final List<Patterns> found = new ArrayList<>();
        final List<Patterns> others = generator.getPatternsWithout(context, 0, lookedFor.get("a"), found);
        assertEquals(lookedFor.toString(), expectedFound.get("a"), found);
        assertEquals(lookedFor.toString(), expectedOthers.get("a"), others);
    }

    @Test
    public void testPatternsOfSubRuleAreTheObjectsThatItIsGeneratedWith() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        // Equal patterns of two sub-rules: two exact ones, and an address range beside a numeric range with its
        // bounds, which are equal and are not one pattern.
        final Range addresses = CIDR.cidr("192.0.2.0/24");
        final Patterns numbers =
                Range.between(addresses.bottom, addresses.openBottom, addresses.top, addresses.openTop);
        final Patterns exact = Patterns.exactMatch("x");
        final Patterns equalExact = Patterns.exactMatch("x");
        assertEquals(numbers, addresses);

        final SubRuleContext first = generator.generate(NAME, KEYS,
                Collections.singletonMap("a", Arrays.asList(numbers, exact)));
        final SubRuleContext second = generator.generate(OTHER_NAME, Collections.singletonList("b"),
                Collections.singletonMap("b", Arrays.asList(equalExact, addresses)));

        assertSame(numbers, generator.getPatterns(first, 0).get(0));
        assertSame(exact, generator.getPatterns(first, 0).get(1));
        assertSame(equalExact, generator.getPatterns(second, 0).get(0));
        assertSame(addresses, generator.getPatterns(second, 0).get(1));
    }

    @Test
    public void testIsOlderThanFollowsTheOrderOfGeneration() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final SubRuleContext first = generator.generate(NAME, KEYS, PATTERNS);
        final SubRuleContext second = generator.generate(OTHER_NAME, KEYS, PATTERNS);

        assertTrue(first.isOlderThan(second));
        assertFalse(second.isOlderThan(first));
        assertFalse(first.isOlderThan(first));
    }

    @Test
    public void testRetireKeepsNameCountedAfterItsLastSubRule() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final SubRuleContext first = generator.generate(NAME, KEYS, PATTERNS);
        final SubRuleContext second = generator.generate(NAME, KEYS, OTHER_PATTERNS);
        final SubRuleContext other = generator.generate(OTHER_NAME, KEYS, PATTERNS);
        assertEquals(2, generator.getRuleCount());
        assertEquals(3, generator.getSubRuleCount());

        generator.retire(first);
        assertEquals(2, generator.getRuleCount());
        assertEquals(2, generator.getSubRuleCount());
        assertEquals(Collections.singleton(second), generator.liveIdsOfName(NAME));

        generator.retire(second);
        generator.retire(other);
        assertEquals(2, generator.getRuleCount());
        assertEquals(0, generator.getSubRuleCount());
        assertEquals(Collections.emptySet(), generator.liveIdsOfName(NAME));
        assertEquals(Collections.emptySet(), generator.liveIdsOfName(OTHER_NAME));
    }

    @Test
    public void testRetiredIdIsNotGeneratedAgain() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final SubRuleContext first = generator.generate(NAME, KEYS, PATTERNS);
        generator.retire(first);

        final SubRuleContext second = generator.generate(NAME, KEYS, PATTERNS);

        assertNotEquals(first, second);
        assertEquals(Collections.singleton(second), generator.liveIdsOfName(NAME));
    }

    @Test
    public void testRetireOfSubRuleWhoseNameIsNoLongerFoundKeepsItsPatterns() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final List<String> name = new ArrayList<>(Collections.singletonList("r"));
        final List<String> equalName = new ArrayList<>(Collections.singletonList("r"));
        generator.generate(name, KEYS, PATTERNS);
        final SubRuleContext context = generator.generate(equalName, KEYS, OTHER_PATTERNS);
        // The hash code of the rule name object of the second sub-rule changes after its add.
        equalName.add("changed");

        generator.retire(context);

        assertEquals(2, generator.liveIdsOfName(name).size());
        assertEquals(OTHER_PATTERNS.get("a"), generator.getPatterns(context, 0));
    }

    @Test
    public void testRetireOfSubRuleWhoseNameLeadsToIdsOfAnotherNameKeepsItsPatterns() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final List<String> name = new ArrayList<>(Collections.singletonList("r"));
        final List<String> equalName = new ArrayList<>(Collections.singletonList("r"));
        final SubRuleContext first = generator.generate(name, KEYS, OTHER_PATTERNS);
        final SubRuleContext context = generator.generate(equalName, KEYS, PATTERNS);
        final SubRuleContext other = generator.generate(new ArrayList<>(Arrays.asList("r", "changed")), KEYS,
                OTHER_PATTERNS);
        // The rule name object of the second sub-rule changes after its add, and now equals the other rule name.
        equalName.add("changed");

        generator.retire(context);

        assertEquals(Collections.singleton(other), generator.liveIdsOfName(equalName));
        assertEquals(new HashSet<>(Arrays.asList(first, context)), generator.liveIdsOfName(name));
        assertEquals(3, generator.getSubRuleCount());
        assertEquals(PATTERNS.get("a"), generator.getPatterns(context, 0));
    }

    @Test
    public void testRetireOfUnknownSubRuleChangesNothing() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final SubRuleContext context = generator.generate(NAME, KEYS, PATTERNS);

        generator.retire(new SubRuleContext(Long.MAX_VALUE, OTHER_NAME));
        generator.retire(new SubRuleContext(Long.MAX_VALUE, NAME));

        assertEquals(1, generator.getRuleCount());
        assertEquals(Collections.singleton(context), generator.liveIdsOfName(NAME));
    }
}
