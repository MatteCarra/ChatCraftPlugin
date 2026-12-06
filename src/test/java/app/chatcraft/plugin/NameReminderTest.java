package app.chatcraft.plugin;

import app.chatcraft.plugin.CommandFixture.Chat;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NameReminderTest {

    private static NameReminder reminder(boolean listing, String name, String source) {
        return new NameReminder(() -> listing, () -> name, () -> source);
    }

    @Test
    public void itIsNeededOnlyWhileListedWithoutAName() {
        assertTrue(reminder(true, null, null).needed());
        assertFalse(reminder(false, null, null).needed());
        assertFalse(reminder(true, "My Server", "command").needed());
        assertFalse(reminder(false, "My Server", "config").needed());
    }

    @Test
    public void itTellsEveryRecipientOnceHowToFixIt() {
        Chat one = CommandFixture.console();
        Chat two = CommandFixture.console();
        reminder(true, null, null).remind(Arrays.asList(one.sender, two.sender));
        for (Chat chat : Arrays.asList(one, two)) {
            assertEquals(chat.lines.toString(), 1, chat.lines.size());
            String line = chat.lines.get(0);
            assertTrue(line, line.contains("no name"));
            assertTrue(line, line.contains("/chatcraft name <text>"));
            assertTrue(line, line.contains("listing: false"));
        }
    }

    @Test
    public void itSaysNothingWhenNotNeeded() {
        Chat chat = CommandFixture.console();
        reminder(false, null, null).remind(Arrays.asList(chat.sender));
        reminder(true, "My Server", "config").remind(Arrays.asList(chat.sender));
        assertTrue(chat.lines.toString(), chat.lines.isEmpty());
    }

    @Test
    public void theStatusRowShowsTheNameOrWhatIsMissing() {
        assertEquals("My Server (config.yml)", reminder(true, "My Server", "config").statusText());
        assertEquals("My Server (/chatcraft name)", reminder(true, "My Server", "command").statusText());
        String missing = reminder(true, null, null).statusText();
        assertTrue(missing, missing.startsWith("not set"));
        assertTrue(missing, missing.contains("not listed"));
        assertTrue(missing, missing.contains("/chatcraft name"));
        assertEquals("not set (listing is off)", reminder(false, null, null).statusText());
    }
}
