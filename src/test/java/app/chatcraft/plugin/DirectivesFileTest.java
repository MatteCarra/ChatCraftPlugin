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

public class DirectivesFileTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final List<String> warnings = new ArrayList<String>();

    private Logger logger() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                warnings.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }

    private DirectivesFile file() {
        return new DirectivesFile(new File(tmp.getRoot(), "directives.yml"), logger());
    }

    @Test
    public void missingFileReturnsNull() {
        assertNull(file().loadJoinAnnouncement());
    }

    @Test
    public void savingTrueAndFalseRoundTripsCleanly() throws Exception {
        DirectivesFile f = file();
        f.saveJoinAnnouncement(true);
        assertEquals(Boolean.TRUE, f.loadJoinAnnouncement());

        f.saveJoinAnnouncement(false);
        assertEquals(Boolean.FALSE, f.loadJoinAnnouncement());
    }

    @Test
    public void corruptFileLogsWarningAndReturnsNull() throws Exception {
        Files.write(new File(tmp.getRoot(), "directives.yml").toPath(),
                "join-announcement: [unclosed".getBytes(StandardCharsets.UTF_8));
        assertNull(file().loadJoinAnnouncement());
        assertFalse("expected a warning log for corrupt directives.yml", warnings.isEmpty());
        assertTrue(warnings.get(0), warnings.get(0).contains("directives.yml"));
    }

    @Test
    public void nonBooleanValueReturnsNull() throws Exception {
        Files.write(new File(tmp.getRoot(), "directives.yml").toPath(),
                "join-announcement: maybe\n".getBytes(StandardCharsets.UTF_8));
        assertNull(file().loadJoinAnnouncement());
    }
}
