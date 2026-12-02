package software.amazon.event.ruler;

import org.junit.Test;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class SubRuleContextTest {

    private static final String NAME = "name";
    private static final String OTHER_NAME = "other name";
    private static final PatternBox BOX = box("x");
    private static final PatternBox OTHER_BOX = box("y");

    private static PatternBox box(final String value) {
        return PatternBox.forAdd(NAME, Collections.singletonMap("a",
                Collections.singletonList(Patterns.exactMatch(value))));
    }

    @Test
    public void testPerformance() {
        long start = System.nanoTime();

        for (int i = 0; i < 10_000_000; i++) {
            SubRuleContext.Generator generator = new SubRuleContext.Generator();
            SubRuleContext c = generator.generate(NAME, BOX);
//            assertEquals(NAME, generator.getNameForGeneratedId(c.getId()));
            assertEquals(NAME, c.getRuleName());
        }
        System.out.println( (System.nanoTime() - start) / 1000_000 + "ms");
    }

    @Test
    public void testGetters() {
        SubRuleContext.Generator generator = new SubRuleContext.Generator();
        SubRuleContext context = generator.generate(NAME, BOX);
        assertEquals(NAME, context.getRuleName());
        Set<SubRuleContext> expectedIds = new HashSet<>();
        expectedIds.add(context);
        assertEquals(expectedIds, generator.liveIdsOfName(NAME));
    }

    @Test
    public void testEquals() {
        SubRuleContext.Generator generatorA = new SubRuleContext.Generator();
        SubRuleContext contextA1 = generatorA.generate(NAME, BOX);
        SubRuleContext contextA2 = generatorA.generate(NAME, BOX);

        SubRuleContext.Generator generatorB = new SubRuleContext.Generator();
        SubRuleContext contextB1 = generatorB.generate(NAME, BOX);

        assertEquals(contextA1, contextB1);
        assertNotEquals(contextA2, contextB1);
    }

    @Test
    public void testHashCode() {
        SubRuleContext.Generator generatorA = new SubRuleContext.Generator();
        SubRuleContext contextA1 = generatorA.generate(NAME, BOX);
        SubRuleContext contextA2 = generatorA.generate(NAME, BOX);

        SubRuleContext.Generator generatorB = new SubRuleContext.Generator();
        SubRuleContext contextB1 = generatorB.generate(NAME, BOX);

        assertEquals(contextA1.hashCode(), contextB1.hashCode());
        assertNotEquals(contextA2.hashCode(), contextB1.hashCode());
    }

    @Test
    public void testGetBoxAndReplaceBox() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final SubRuleContext context = generator.generate(NAME, BOX);
        assertSame(BOX, generator.getBox(context));

        generator.replaceBox(context, OTHER_BOX);

        assertSame(OTHER_BOX, generator.getBox(context));
        assertNull(generator.getBox(new SubRuleContext(Long.MAX_VALUE, NAME)));
        assertNull(generator.getBox(new SubRuleContext(Long.MAX_VALUE, OTHER_NAME)));
    }

    @Test
    public void testRetireKeepsNameCountedAfterItsLastSubRule() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final SubRuleContext first = generator.generate(NAME, BOX);
        final SubRuleContext second = generator.generate(NAME, OTHER_BOX);
        final SubRuleContext other = generator.generate(OTHER_NAME, BOX);
        assertEquals(2, generator.getRuleCount());

        generator.retire(first);
        assertEquals(2, generator.getRuleCount());
        assertEquals(Collections.singleton(second), generator.liveIdsOfName(NAME));
        assertNull(generator.getBox(first));

        generator.retire(second);
        generator.retire(other);
        assertEquals(2, generator.getRuleCount());
        assertEquals(Collections.emptySet(), generator.liveIdsOfName(NAME));
        assertEquals(Collections.emptySet(), generator.liveIdsOfName(OTHER_NAME));
    }

    @Test
    public void testRetiredIdIsNotGeneratedAgain() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final SubRuleContext first = generator.generate(NAME, BOX);
        generator.retire(first);

        final SubRuleContext second = generator.generate(NAME, BOX);

        assertNotEquals(first, second);
        assertEquals(Collections.singleton(second), generator.liveIdsOfName(NAME));
    }

    @Test
    public void testRetireOfUnknownSubRuleChangesNothing() {
        final SubRuleContext.Generator generator = new SubRuleContext.Generator();
        final SubRuleContext context = generator.generate(NAME, BOX);

        generator.retire(new SubRuleContext(Long.MAX_VALUE, OTHER_NAME));
        generator.retire(new SubRuleContext(Long.MAX_VALUE, NAME));

        assertEquals(1, generator.getRuleCount());
        assertSame(BOX, generator.getBox(context));
    }
}
