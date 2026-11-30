package app.chatcraft.plugin;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NotifyScheduleTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final Logger logger = Logger.getLogger("NotifyScheduleTest");
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    private File file() {
        return new File(tmp.getRoot(), "notify-schedule.yml");
    }

    private NotifySchedule schedule() {
        return new NotifySchedule(file(), logger);
    }

    private static List<String> texts(NotifySchedule schedule) {
        List<String> out = new ArrayList<String>();
        for (NotifySchedule.Entry e : schedule.entries()) {
            out.add(e.text);
        }
        return out;
    }

    @Test
    public void scheduledReplacedBySameKey() {
        NotifySchedule s = schedule();
        s.add(alice, "vote", "old", 100);
        s.add(bob, "vote", "bobs", 100);
        s.add(alice, "vote", "new", 200);
        assertEquals(java.util.Arrays.asList("bobs", "new"), texts(s));
        assertEquals(200, s.entries().get(1).due);
    }

    @Test
    public void nullKeyNeverReplaces() {
        NotifySchedule s = schedule();
        s.add(alice, null, "one", 100);
        s.add(alice, null, "one", 100);
        s.add(alice, "k", "keyed", 100);
        assertEquals(3, s.entries().size());
    }

    @Test
    public void fivePerPlayer() {
        NotifySchedule s = schedule();
        s.add(bob, null, "bobs", 1);
        // Due order is the reverse of insertion order: the oldest added is dropped, not the soonest due.
        for (int i = 1; i <= 6; i++) {
            assertTrue(s.add(alice, null, "n" + i, 100 - i));
        }
        assertEquals(java.util.Arrays.asList("bobs", "n2", "n3", "n4", "n5", "n6"), texts(s));
    }

    @Test
    public void totalCapKeepsTheSoonestDue() {
        NotifySchedule s = schedule();
        for (int i = 0; i < NotifySchedule.MAX_TOTAL; i++) {
            s.add(new UUID(1, i), null, "t", 1000 + i);
        }
        assertFalse("later than everything kept", s.add(alice, null, "latest", 1_000_000));
        assertEquals(10_000, s.entries().size());
        assertTrue(s.add(bob, null, "soon", 5));
        assertEquals(10_000, s.entries().size());
        long maxDue = 0;
        for (NotifySchedule.Entry e : s.entries()) {
            maxDue = Math.max(maxDue, e.due);
        }
        assertEquals(1000 + 9998, maxDue);
    }

    @Test
    public void pollDueGivesTheSoonestDueEntryOnce() {
        NotifySchedule s = schedule();
        s.add(alice, null, "later", 50);
        s.add(alice, null, "sooner", 10);
        s.add(alice, null, "future", 500);
        assertEquals("sooner", s.pollDue(100).text);
        assertEquals("later", s.pollDue(100).text);
        assertNull(s.pollDue(100));
        assertEquals(1, s.entries().size());
    }

    @Test
    public void scheduleSurvivesReload() throws Exception {
        NotifySchedule s = schedule();
        String awkward = "it's \"quoted\": # - {x} é 🎉   end \\n";
        s.add(alice, "vote: #1", awkward, 1796083200L);
        s.add(bob, null, "==: org.bukkit", 7);
        s.flush();
        List<NotifySchedule.Entry> entries = schedule().entries();
        assertEquals(2, entries.size());
        assertEquals(alice, entries.get(0).player);
        assertEquals("vote: #1", entries.get(0).key);
        assertEquals(awkward, entries.get(0).text);
        assertEquals(1796083200L, entries.get(0).due);
        assertNull(entries.get(1).key);
        assertEquals("==: org.bukkit", entries.get(1).text);
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file().toPath())));
        assertEquals(1, tmp.getRoot().list().length);
    }

    @Test
    public void failedWriteIsRetriedByTheNextFlush() {
        File blocker = new File(tmp.getRoot(), "notify-schedule.yml.tmp");
        assertTrue(blocker.mkdir());
        NotifySchedule s = schedule();
        s.add(alice, null, "x", 1);
        s.flush();
        assertFalse(file().exists());
        assertTrue(blocker.delete());
        s.flush();
        assertEquals(1, schedule().entries().size());
    }
}
