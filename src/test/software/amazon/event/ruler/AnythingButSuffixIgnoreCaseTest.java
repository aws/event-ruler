package software.amazon.event.ruler;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class AnythingButSuffixIgnoreCaseTest {
    private static final String RULE = "{\"file\":[{\"anything-but\":{\"suffix\":{\"equals-ignore-case\":\".png\"}}}]}";

    @Test
    public void ruleCompilerAcceptsSuffixExclusion() throws Exception {
        assertEquals(Collections.singletonList(Patterns.anythingButSuffixEqualsIgnoreCase(".png\"")),
                RuleCompiler.compile(RULE).get("file"));
    }

    @Test
    public void jsonRuleCompilerAcceptsSuffixExclusion() throws Exception {
        assertEquals(Collections.singletonList(RuleCompiler.compile(RULE)), JsonRuleCompiler.compile(RULE));
    }

    @Test
    public void matchesOnlyWhenTheSuffixIsAbsent() throws Exception {
        for (String name : new String[] {"a.png", "a.PNG", ".PnG", "a.PnG"}) {
            String event = "{\"file\":\"" + name + "\"}";
            assertFalse(name, Ruler.matchesRule(event, RULE));
            assertFalse(name, Ruler.matches(event, RULE));
        }
        for (String name : new String[] {"a.jpg", "a.png.bak", "png", ""}) {
            String event = "{\"file\":\"" + name + "\"}";
            assertTrue(name, Ruler.matchesRule(event, RULE));
            assertTrue(name, Ruler.matches(event, RULE));
        }
    }

    @Test
    public void matchesAlongsideOtherFields() throws Exception {
        String rule = "{\"file\":[{\"anything-but\":{\"suffix\":{\"equals-ignore-case\":\".Été\"}}}],\"active\":[true]}";
        assertFalse(Ruler.matchesRule("{\"file\":\"a.éTÉ\",\"active\":true}", rule));
        assertTrue(Ruler.matchesRule("{\"file\":\"a.txt\",\"active\":true}", rule));
        assertFalse(Ruler.matchesRule("{\"file\":\"a.txt\",\"active\":false}", rule));
        assertFalse(Ruler.matchesRule("{\"active\":true}", rule));
    }

    @Test
    public void deletingAnExclusionKeepsTheCaseSensitiveRule() throws Exception {
        Machine machine = new Machine();
        String sensitive = "{\"file\":[{\"anything-but\":{\"suffix\":\".png\"}}]}";
        machine.addRule("sensitive", sensitive);
        machine.addRule("insensitive", RULE);
        assertTrue(machine.rulesForJSONEvent("{\"file\":\"a.png\"}").isEmpty());
        assertEquals(Collections.singletonList("sensitive"), machine.rulesForJSONEvent("{\"file\":\"a.PNG\"}"));
        assertEquals(2, machine.rulesForJSONEvent("{\"file\":\"a.jpg\"}").size());
        machine.deleteRule("insensitive", RULE);
        assertEquals(Collections.singletonList("sensitive"), machine.rulesForJSONEvent("{\"file\":\"a.jpg\"}"));
        machine.deleteRule("sensitive", sensitive);
        assertTrue(machine.isEmpty());
    }

    @Test
    public void rejectsInvalidNestedExpressions() {
        for (String expression : new String[] {"{}", "{\"equals-ignore-case\":\"\"}", "{\"equals-ignore-case\":42}",
                "{\"equals-ignore-case\":[\".png\"]}", "{\"prefix\":\".png\"}",
                "{\"equals-ignore-case\":\".png\",\"extra\":1}", "{\"equals-ignore-case\":\".png\"},\"extra\":1"}) {
            String rule = "{\"file\":[{\"anything-but\":{\"suffix\":" + expression + "}}]}";
            assertNotNull(rule, RuleCompiler.check(rule));
            assertNotNull(rule, JsonRuleCompiler.check(rule));
        }
    }
}
