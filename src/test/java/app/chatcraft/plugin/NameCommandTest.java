package app.chatcraft.plugin;

import app.chatcraft.plugin.CommandFixture.Chat;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NameCommandTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private ServerNameFile file;
    private String name;
    private String source;
    private int heartbeats;
    private NameCommand command;

    @Before
    public void setUp() {
        file = new ServerNameFile(new File(tmp.getRoot(), "server-name.yml"), Logger.getAnonymousLogger());
        name = null;
        source = null;
        heartbeats = 0;
        command = new NameCommand(() -> name, () -> source, file, () -> heartbeats++);
    }

    private String run(String... args) {
        Chat chat = CommandFixture.console();
        command.onCommand(chat.sender, null, "chatcraft", args);
        return String.join("\n", chat.lines);
    }

    @Test
    public void withoutArgumentsAndWithoutANameItExplainsWhatToDo() {
        String out = run("name");
        assertTrue(out, out.contains("No name set"));
        assertTrue(out, out.contains("/chatcraft name <text>"));
        assertTrue(out, out.contains("not listed"));
    }

    @Test
    public void withoutArgumentsItShowsTheNameAndWhereItComesFrom() {
        name = "My Server";
        source = "command";
        String out = run("name");
        assertTrue(out, out.contains("My Server"));
        assertTrue(out, out.contains("/chatcraft name"));
        source = "config";
        assertTrue(run("name").contains("config.yml"));
    }

    @Test
    public void aValidNameIsSavedAndSentRightAway() {
        String out = run("name", "My", "Server");
        assertTrue(out, out.contains("Server name set to My Server"));
        assertEquals("My Server", file.load());
        assertEquals(1, heartbeats);
    }

    @Test
    public void anInvalidNameSavesNothingAndSaysWhy() {
        String out = run("name", "&6Gold");
        assertTrue(out, out.contains("colour codes"));
        assertNull(file.load());
        assertEquals(0, heartbeats);
    }

    @Test
    public void doubleSpacesAreRejectedNotCollapsed() {
        String out = run("name", "My", "", "Server");
        assertTrue(out, out.contains("spaces"));
        assertNull(file.load());
    }

    @Test
    public void aNameInConfigYmlOverridesTheCommand() {
        name = "Config Name";
        source = "config";
        String out = run("name", "Other", "Name");
        assertTrue(out, out.contains("config.yml"));
        assertNull(file.load());
        assertEquals(0, heartbeats);
    }
}
