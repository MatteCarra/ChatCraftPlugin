package app.chatcraft.plugin;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class NotifyNoticesTest {

    private static final long NOW = 1_796_083_200L;
    private static final long UNTIL = NOW + 72 * 3600;
    private static final String APPEAL = " Use /chatcraft appeal <text> if you think this is wrong.";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private long now = NOW;
    private boolean enabled = true;
    private final List<String> logs = new ArrayList<String>();
    private final List<String> alerts = new ArrayList<String>();
    private final List<Runnable> mainQueue = new ArrayList<Runnable>();

    private static String pauseNotice(long until) {
        return "Phone notifications are paused until " + NotifyMessages.time(until)
                + ": too many players reported them. They resume on their own with half the daily limits for 30 days."
                + APPEAL;
    }

    private static String pauseAlert(long until) {
        return "Phone notifications paused until " + NotifyMessages.time(until)
                + ": too many reports. They resume with half limits for 30 days. /chatcraft appeal <text> to contest.";
    }

    private static final String OFF = "Phone notifications are off for this server after a second pause."
            + " Use /chatcraft appeal <text> to ask for a review.";

    private File file() {
        return new File(tmp.getRoot(), "notify-state.yml");
    }

    /** A new instance on the same file is a restarted server. */
    private NotifyNotices notices() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                synchronized (logs) {
                    logs.add(record.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return new NotifyNotices(new NotifyStateFile(file(), logger), () -> enabled, alerts::add, mainQueue::add,
                () -> now, logger);
    }

    private void runMain() {
        for (Runnable task : mainQueue) {
            task.run();
        }
        mainQueue.clear();
    }

    private static BackendClient.NotifyStatus status(String state, Long until) {
        BackendClient.NotifyStatus s = new BackendClient.NotifyStatus();
        s.state = state;
        s.until = until;
        return s;
    }

    private CommandFixture.Chat join(NotifyNotices notices, String... permissions) {
        CommandFixture.Chat chat = CommandFixture.player(UUID.randomUUID(), "Alex", permissions);
        notices.onJoin(chat.player());
        return chat;
    }

    @Test
    public void pauseNoticeOncePerChange() {
        NotifyNotices notices = notices();
        notices.onStatus(status("paused", UNTIL));
        notices.onStatus(status("paused", UNTIL));
        runMain();
        assertEquals(1, logs.size());
        assertEquals("[ChatCraft] " + pauseNotice(UNTIL), logs.get(0));
        assertEquals(1, alerts.size());
        assertEquals(pauseAlert(UNTIL), alerts.get(0));

        notices.onStatus(status("paused", UNTIL + 3600)); // the same state with another end is a change
        runMain();
        assertEquals(2, logs.size());
        assertEquals(pauseAlert(UNTIL + 3600), alerts.get(1));
    }

    @Test
    public void staffAlertIsRaisedOnTheMainThread() {
        notices().onStatus(status("paused", UNTIL));
        assertTrue(alerts.isEmpty());
        runMain();
        assertEquals(1, alerts.size());
    }

    @Test
    public void restartWithSamePauseDoesNotRealert() {
        notices().onStatus(status("paused", UNTIL));
        runMain();
        assertTrue(file().isFile());
        logs.clear();
        alerts.clear();

        notices().onStatus(status("paused", UNTIL));
        runMain();
        assertTrue(logs.isEmpty());
        assertTrue(alerts.isEmpty());
    }

    @Test
    public void offNotice() {
        NotifyNotices notices = notices();
        notices.onStatus(status("off", null));
        notices.onStatus(status("off", null));
        runMain();
        assertEquals(1, logs.size());
        assertEquals("[ChatCraft] " + OFF, logs.get(0));
        assertEquals(1, alerts.size());
        assertEquals("[ChatCraft] " + OFF, alerts.get(0));
        notices().onStatus(status("off", null));
        runMain();
        assertEquals(1, alerts.size());
    }

    @Test
    public void staffAlertTextUnder200() {
        NotifyNotices notices = notices();
        notices.onStatus(status("paused", UNTIL));
        notices.onStatus(status("off", null));
        runMain();
        assertEquals(2, alerts.size());
        for (String alert : alerts) {
            assertTrue(alert.length() + " characters", alert.length() < 200);
        }
    }

    @Test
    public void activeIsSilentAndLetsTheSameStateAlertAgain() {
        NotifyNotices notices = notices();
        notices.onStatus(status("active", null));
        runMain();
        assertTrue(logs.isEmpty());
        assertTrue(alerts.isEmpty());

        notices.onStatus(status("off", null));
        notices.onStatus(status("active", null));
        notices().onStatus(status("off", null));
        runMain();
        assertEquals(2, alerts.size());
    }

    @Test
    public void unusableStatusChangesNothing() {
        NotifyNotices notices = notices();
        notices.onStatus(status("paused", UNTIL));
        notices.onStatus(null);
        notices.onStatus(status(null, null));
        notices.onStatus(status("something_new", null));
        notices.onStatus(status("paused", null));
        notices.onStatus(status("paused", UNTIL));
        runMain();
        assertEquals(1, alerts.size());
        assertEquals(1, logs.size());
    }

    @Test
    public void concurrentHeartbeatsAlertOnce() throws Exception {
        final NotifyNotices notices = notices();
        final CountDownLatch go = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<Thread>();
        for (int i = 0; i < 8; i++) {
            Thread thread = new Thread(() -> {
                try {
                    go.await();
                } catch (InterruptedException e) {
                    return;
                }
                notices.onStatus(status("paused", UNTIL));
            });
            thread.start();
            threads.add(thread);
        }
        go.countDown();
        for (Thread thread : threads) {
            thread.join();
        }
        runMain();
        assertEquals(1, alerts.size());
        assertEquals(1, logs.size());
    }

    @Test
    public void joiningAdminGetsTheNoticeOncePerJoinWhilePausedOrOff() {
        NotifyNotices notices = notices();
        assertTrue(join(notices, CommandAuth.ADMIN).lines.isEmpty());

        notices.onStatus(status("paused", UNTIL));
        CommandFixture.Chat admin = join(notices, CommandAuth.ADMIN);
        assertEquals(1, admin.lines.size());
        assertEquals("[ChatCraft] " + pauseNotice(UNTIL), admin.lines.get(0));
        assertEquals(1, join(notices, CommandAuth.ADMIN).lines.size());

        notices.onStatus(status("off", null));
        assertEquals("[ChatCraft] " + OFF, join(notices, CommandAuth.ADMIN).all());

        notices.onStatus(status("active", null));
        assertTrue(join(notices, CommandAuth.ADMIN).lines.isEmpty());
    }

    @Test
    public void joiningPlayerWithoutAdminGetsNothing() {
        NotifyNotices notices = notices();
        notices.onStatus(status("off", null));
        assertTrue(join(notices, CommandAuth.SUBSCRIBE, CommandAuth.NOTIFY).lines.isEmpty());
    }

    @Test
    public void joinAfterRestartUsesTheSavedState() {
        notices().onStatus(status("paused", UNTIL));
        assertEquals("[ChatCraft] " + pauseNotice(UNTIL), join(notices(), CommandAuth.ADMIN).all());
    }

    @Test
    public void noJoinNoticeAfterThePauseEndedOrWithNotificationsDisabled() {
        NotifyNotices notices = notices();
        notices.onStatus(status("paused", UNTIL));
        enabled = false;
        assertTrue(join(notices, CommandAuth.ADMIN).lines.isEmpty());
        enabled = true;
        now = UNTIL;
        assertTrue(join(notices, CommandAuth.ADMIN).lines.isEmpty());
    }

    @Test
    public void unreadableStateFileStartsEmpty() throws IOException {
        Files.write(file().toPath(), "state: [unclosed".getBytes(StandardCharsets.UTF_8));
        notices().onStatus(status("off", null));
        runMain();
        assertEquals(1, alerts.size());
    }
}
