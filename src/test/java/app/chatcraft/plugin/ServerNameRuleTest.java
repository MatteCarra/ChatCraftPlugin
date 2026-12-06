package app.chatcraft.plugin;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The vectors of docs/plugin/plans/2026-12-06-explicit-server-name.md; the backend's ServerNamesTest holds the same table. */
public class ServerNameRuleTest {

    private static String rep(char c, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(c);
        return b.toString();
    }

    private static void valid(String input) {
        ServerNameRule.Result r = ServerNameRule.check(input);
        assertTrue("should be valid: [" + input + "] " + r.reason, r.ok());
        assertEquals(input, r.name);
        assertNull(r.reason);
    }

    private static ServerNameRule.Result invalid(String input) {
        ServerNameRule.Result r = ServerNameRule.check(input);
        assertFalse("should be invalid: [" + input + "]", r.ok());
        assertNull(r.name);
        assertNotNull(r.reason);
        assertFalse(r.reason.isEmpty());
        return r;
    }

    @Test
    public void acceptsValidNames() {
        valid("ChatCraft Demo");
        valid("Тестовый сервер");
        valid("我们");
        valid("हिन्दी सर्वर");
        valid("My Server | EU (1.21)");
        valid("Tom & Jerry");
        valid(rep('a', 32));
    }

    @Test
    public void normalisesToNfc() {
        assertEquals("Café Bar", ServerNameRule.check("Café Bar").name);
    }

    @Test
    public void rejectsInvalidNames() {
        invalid(rep('a', 33));
        invalid("A");
        invalid("我");
        invalid("12345");
        invalid("!!");
        invalid(" Lead");
        invalid("Trail ");
        invalid("Two  spaces");
        invalid("§6Gold");
        invalid("&6&lGold");
        invalid("&x&f&f&0&0&0&0Gold");
        invalid("R&D");
        invalid("Line1\nLine2");
        invalid("Line\\nTwo");
        invalid("Tab\tName");
        invalid("Fun 🎮 Server");
        invalid("");
        invalid("   ");
        invalid(null);
    }

    @Test
    public void reasonsNameTheProblem() {
        assertTrue(invalid("§6Gold").reason.contains("colour codes"));
        assertTrue(invalid("&6Gold").reason.contains("colour codes"));
        assertTrue(invalid("A").reason.contains("2 to 32"));
        assertTrue(invalid(rep('a', 33)).reason.contains("2 to 32"));
        assertTrue(invalid("Fun 🎮 Server").reason.contains("emoji"));
        assertTrue(invalid("Line1\nLine2").reason.contains("several lines"));
        assertTrue(invalid("Line\\nTwo").reason.contains("several lines"));
        assertTrue(invalid("Two  spaces").reason.contains("spaces"));
        assertTrue(invalid("12345").reason.contains("letter"));
        assertTrue(invalid("Bad#Name").reason.contains("allowed punctuation"));
    }
}
