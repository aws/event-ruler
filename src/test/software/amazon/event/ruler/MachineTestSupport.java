package software.amazon.event.ruler;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

final class MachineTestSupport {

    @FunctionalInterface
    interface EventMatcher {
        List<String> match(Machine machine, String event) throws Exception;
    }

    private MachineTestSupport() { }

    static void assertOnlyExactIpRuleMatches(Machine machine, String nonMatchingRule, EventMatcher matcher)
            throws Exception {
        String exactRule = "{\"ip\": [\"10.0.1.200\"]}";
        machine.addRule("rule1", nonMatchingRule);
        machine.addRule("rule2", exactRule);

        String event = "{" +
                "\"ip\": \"10.0.1.200\"" +
        "}";

        List<String> matches = matcher.match(machine, event);
        assertEquals(1, matches.size());
        assertTrue(matches.contains("rule2"));
    }
}
