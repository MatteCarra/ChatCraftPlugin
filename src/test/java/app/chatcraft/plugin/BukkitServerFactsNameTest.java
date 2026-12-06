package app.chatcraft.plugin;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Where the server's name comes from: config.yml, then /chatcraft name, never the motd. */
public class BukkitServerFactsNameTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final List<String> warnings = new ArrayList<String>();
    private String configured;

    private BukkitServerFacts facts(ServerNameFile file) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord r) { warnings.add(r.getMessage()); }
            @Override public void flush() { }
            @Override public void close() { }
        });
        return new BukkitServerFacts(null, null, file, () -> configured, logger);
    }

    private ServerNameFile file() {
        return new ServerNameFile(new File(tmp.getRoot(), "server-name.yml"), Logger.getAnonymousLogger());
    }

    @Test
    public void aValidConfigNameIsUsed() {
        configured = "  Config Name ";
        BukkitServerFacts f = facts(file());
        assertEquals("Config Name", f.name());
        assertEquals("config", f.nameSource());
    }

    @Test
    public void theSavedNameIsUsedWhenConfigIsBlank() throws Exception {
        ServerNameFile file = file();
        file.save("Saved Name");
        configured = "   ";
        BukkitServerFacts f = facts(file);
        assertEquals("Saved Name", f.name());
        assertEquals("command", f.nameSource());
    }

    @Test
    public void configWinsOverTheSavedName() throws Exception {
        ServerNameFile file = file();
        file.save("Saved Name");
        configured = "Config Name";
        BukkitServerFacts f = facts(file);
        assertEquals("Config Name", f.name());
        assertEquals("config", f.nameSource());
    }

    @Test
    public void anInvalidConfigNameIsWarnedOnceWithTheReasonAndTreatedAsUnset() throws Exception {
        ServerNameFile file = file();
        file.save("Saved Name");
        configured = "&6Gold";
        BukkitServerFacts f = facts(file);
        assertEquals("Saved Name", f.name());
        assertEquals("command", f.nameSource());
        f.name();
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).contains("colour codes"));
    }

    @Test
    public void withoutAnyNameThereIsNone() {
        configured = null;
        BukkitServerFacts f = facts(file());
        assertNull(f.name());
        assertNull(f.nameSource());
        assertEquals("fallback", f.nameOr("fallback"));
    }

    @Test
    public void theMotdOfServerPropertiesIsNotUsed() throws Exception {
        File props = new File("server.properties");
        assertFalse("this test needs a working folder without server.properties", props.exists());
        Files.write(props.toPath(), "motd=Hello World\n".getBytes(StandardCharsets.UTF_8));
        try {
            configured = null;
            assertNull(facts(file()).name());
        } finally {
            props.delete();
        }
    }
}
