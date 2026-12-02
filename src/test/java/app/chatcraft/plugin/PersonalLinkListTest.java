package app.chatcraft.plugin;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PersonalLinkListTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final Logger logger = Logger.getLogger("PersonalLinkListTest");
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    private File file() {
        return new File(tmp.getRoot(), "notify-personal.yml");
    }

    @Test
    public void addedPlayersSurviveAReloadAfterAFlush() {
        PersonalLinkList list = new PersonalLinkList(file(), logger);
        list.add(alice);
        list.add(alice);
        assertFalse("nothing is written before flush", file().exists());
        list.flush();
        PersonalLinkList reloaded = new PersonalLinkList(file(), logger);
        assertTrue(reloaded.contains(alice));
        assertFalse(reloaded.contains(bob));
    }

    @Test
    public void fileIsOwnerOnlyAndNoTempFileStays() throws Exception {
        PersonalLinkList list = new PersonalLinkList(file(), logger);
        list.add(alice);
        list.flush();
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file().toPath())));
        assertEquals(1, tmp.getRoot().list().length);
    }

    @Test
    public void clearEmptiesTheFile() {
        PersonalLinkList list = new PersonalLinkList(file(), logger);
        list.add(alice);
        list.flush();
        list.clear();
        list.flush();
        assertFalse(new PersonalLinkList(file(), logger).contains(alice));
    }

    @Test
    public void unreadableFileIsKeptAside() throws Exception {
        Files.write(file().toPath(), "players: [unclosed".getBytes(StandardCharsets.UTF_8));
        PersonalLinkList list = new PersonalLinkList(file(), logger);
        list.add(bob);
        list.flush();
        String[] names = tmp.getRoot().list();
        assertEquals(2, names.length);
        assertTrue(new PersonalLinkList(file(), logger).contains(bob));
    }
}
