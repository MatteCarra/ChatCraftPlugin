package app.chatcraft.plugin;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class NotifyTextTest {

    private static String repeat(String s, int times) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < times; i++) {
            sb.append(s);
        }
        return sb.toString();
    }

    @Test
    public void cleanStripsControlAndCuts200() {
        assertEquals("a b c d", NotifyText.clean("  a\nb\tc\u0085d \r\n"));
        assertEquals(repeat("x", 200), NotifyText.clean(repeat("x", 250)));
        // Code points, not chars: an emoji is never cut in half.
        assertEquals(repeat("🎉", 200), NotifyText.clean(repeat("🎉", 201)));
        // Trimmed again after the cut.
        assertEquals(repeat("x", 199), NotifyText.clean(repeat("x", 199) + " y"));
    }

    @Test
    public void emptyStaysEmpty() {
        assertEquals("", NotifyText.clean(""));
        assertEquals("", NotifyText.clean(" \n\u0007\u009F "));
        assertEquals("", NotifyText.clean(null));
    }
}
