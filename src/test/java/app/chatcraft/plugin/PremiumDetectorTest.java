package app.chatcraft.plugin;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PremiumDetectorTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final List<Runnable> writes = new ArrayList<Runnable>();

    private File file() {
        return new File(tmp.getRoot(), "notify-state.yml");
    }

    private NotifyStateFile stateFile() {
        return new NotifyStateFile(file(), Logger.getAnonymousLogger());
    }

    /** A new instance on the same file is a restarted server. */
    private PremiumDetector detector() {
        return new PremiumDetector(stateFile(), Runnable::run);
    }

    /** A Mojang account, also as a proxy forwards it. */
    private static UUID v4() {
        return UUID.randomUUID();
    }

    /** An offline-mode UUID, derived from the name. */
    private static UUID v3() {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8));
    }

    /** A Bedrock player as Floodgate names them. */
    private static UUID v0() {
        return new UUID(0L, 2_535_400_000_000_000L);
    }

    @Test
    public void onlineModeIsPremium() {
        PremiumDetector detector = detector();
        assertTrue(detector.premium(true));
        detector.onJoin(v3());
        assertTrue(detector.premium(true));
    }

    @Test
    public void noJoinsUsesOnlineMode() {
        assertTrue(detector().premium(true));
        assertFalse(detector().premium(false));
    }

    @Test
    public void allV4IsPremium() {
        PremiumDetector detector = detector();
        detector.onJoin(v4());
        detector.onJoin(v4());
        assertTrue(detector.premium(false));
    }

    @Test
    public void anyV3IsNotPremium() {
        PremiumDetector detector = detector();
        detector.onJoin(v4());
        detector.onJoin(v3());
        detector.onJoin(v4());
        assertFalse(detector.premium(false));
    }

    @Test
    public void onlyLastTenCount() {
        PremiumDetector detector = detector();
        detector.onJoin(v3());
        for (int i = 0; i < 9; i++) {
            detector.onJoin(v4());
        }
        assertFalse(detector.premium(false));
        detector.onJoin(v4());
        assertTrue(detector.premium(false));
    }

    @Test
    public void rejoinsDoNotFillTheTen() {
        PremiumDetector detector = detector();
        detector.onJoin(v3());
        UUID regular = v4();
        for (int i = 0; i < 20; i++) {
            detector.onJoin(regular);
        }
        assertFalse(detector.premium(false));
    }

    @Test
    public void rejoinMakesThePlayerRecentAgain() {
        PremiumDetector detector = detector();
        UUID cracked = v3();
        detector.onJoin(cracked);
        for (int i = 0; i < 9; i++) {
            detector.onJoin(v4());
        }
        detector.onJoin(cracked);
        detector.onJoin(v4());
        assertFalse(detector.premium(false));
    }

    @Test
    public void bedrockV0Ignored() {
        PremiumDetector detector = detector();
        detector.onJoin(v0());
        assertFalse(detector.premium(false));
        detector.onJoin(v4());
        detector.onJoin(v0());
        assertTrue(detector.premium(false));
        for (int i = 0; i < 20; i++) {
            detector.onJoin(new UUID(0L, i)); // they take no place among the ten
        }
        assertTrue(detector.premium(false));
    }

    @Test
    public void restartKeepsLastValue() {
        detector().onJoin(v4());
        assertTrue(detector().premium(false));

        detector().onJoin(v3());
        assertFalse(detector().premium(false));
    }

    @Test
    public void bedrockJoinAfterRestartKeepsLastValue() {
        detector().onJoin(v4());
        PremiumDetector restarted = detector();
        restarted.onJoin(v0());
        assertTrue(restarted.premium(false));
    }

    @Test
    public void joinsAfterRestartReplaceTheSavedValue() {
        detector().onJoin(v4());
        PremiumDetector restarted = detector();
        restarted.onJoin(v3());
        assertFalse(restarted.premium(false));
    }

    @Test
    public void savedOnTheExecutorAndOnlyOnAChange() {
        PremiumDetector detector = new PremiumDetector(stateFile(), writes::add);
        detector.onJoin(v4());
        assertFalse("written on the joining thread", file().exists());
        assertEquals(1, writes.size());
        detector.onJoin(v4());
        assertEquals(1, writes.size());
        writes.get(0).run();
        assertTrue(file().isFile());
    }

    @Test
    public void sharesTheFileWithThePauseNotices() throws Exception {
        NotifyStateFile state = stateFile();
        NotifyNotices notices = new NotifyNotices(state, () -> true, text -> { }, Runnable::run, () -> 0L,
                quietLogger());
        PremiumDetector detector = new PremiumDetector(state, Runnable::run);

        detector.onJoin(v4());
        notices.onStatus(status("paused", 1000L));
        assertSaved("paused", true);

        detector.onJoin(v3());
        assertSaved("paused", false);

        notices.onStatus(status("off", null));
        assertSaved("off", false);
    }

    @Test
    public void concurrentWritersKeepBothKeys() throws Exception {
        for (int round = 0; round < 50; round++) {
            file().delete();
            NotifyStateFile state = stateFile();
            final NotifyNotices notices = new NotifyNotices(state, () -> true, text -> { }, Runnable::run, () -> 0L,
                    quietLogger());
            final PremiumDetector detector = new PremiumDetector(state, Runnable::run);
            Thread heartbeat = new Thread(() -> notices.onStatus(status("off", null)));
            Thread join = new Thread(() -> detector.onJoin(v4()));
            heartbeat.start();
            join.start();
            heartbeat.join();
            join.join();
            assertSaved("off", true);
        }
    }

    private void assertSaved(String state, boolean premium) throws Exception {
        YamlConfiguration saved = new YamlConfiguration();
        saved.load(file());
        assertEquals(state, saved.getString("state"));
        assertEquals(premium, saved.get("premium"));
    }

    private static Logger quietLogger() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        return logger;
    }

    private static BackendClient.NotifyStatus status(String state, Long until) {
        BackendClient.NotifyStatus s = new BackendClient.NotifyStatus();
        s.state = state;
        s.until = until;
        return s;
    }
}
