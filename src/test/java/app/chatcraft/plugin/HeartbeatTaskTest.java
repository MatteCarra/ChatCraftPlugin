package app.chatcraft.plugin;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class HeartbeatTaskTest {

    /** BackendClient fake: records heartbeat calls, returns programmed result/error. */
    private static class FakeBackend implements BackendClient {
        @Override
        public PersonalLinkResult personalLink(int id, String key, String playerRef, String topicRef) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SendResult send(int id, String key, String kind, String ref, String idempotencyKey,
                               com.google.gson.JsonObject envelope) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void rotate(int id, String key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void appeal(int id, String key, String text) {
            throw new UnsupportedOperationException();
        }

        HeartbeatResult heartbeatResult;
        IOException heartbeatError;

        int heartbeatCalls;
        int lastId = -1;
        String lastKey;
        HeartbeatBody lastBody;

        @Override
        public RegisterResult register(String host, int port, UUID op) {
            throw new UnsupportedOperationException("not used by HeartbeatTask");
        }

        @Override
        public SeenResult seen(String token, UUID op) {
            throw new UnsupportedOperationException("not used by HeartbeatTask");
        }

        @Override
        public HeartbeatResult heartbeat(int id, String key, HeartbeatBody body) throws IOException {
            heartbeatCalls++;
            lastId = id;
            lastKey = key;
            lastBody = body;
            if (heartbeatError != null) {
                throw heartbeatError;
            }
            return heartbeatResult;
        }
    }

    /** In-memory CredentialStore fake. */
    private static class MemStore implements CredentialStore {
        Credentials saved;

        @Override
        public void save(int affiliationId, String key) {
            saved = new Credentials(affiliationId, key);
        }

        @Override
        public Credentials load() {
            return saved;
        }

        byte[] notifySecret;
        IOException notifySecretError;

        @Override
        public byte[] loadNotifySecret() throws IOException {
            if (notifySecretError != null) {
                throw notifySecretError;
            }
            return notifySecret;
        }

        @Override
        public void saveNotifySecret(byte[] secret) {
            throw new UnsupportedOperationException();
        }
    }

    /** Fixed ServerFacts for the tests. */
    private static class FakeFacts implements ServerFacts {
        String name = "Test Server";

        @Override
        public String name() {
            return name;
        }

        @Override
        public boolean premium() {
            return false;
        }

        @Override
        public String gameVersion() {
            return "1.8.8";
        }

        @Override
        public String pluginVersion() {
            return "1.0.0";
        }
    }

    /** Captures log records so tests can assert on what was (not) logged. */
    private static class LogCapture extends Handler {
        final List<LogRecord> records = new ArrayList<LogRecord>();

        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        boolean anyMessageContains(String fragment) {
            for (LogRecord r : records) {
                if (r.getMessage() != null && r.getMessage().contains(fragment)) {
                    return true;
                }
            }
            return false;
        }
    }

    private static PluginConfig config(final boolean listing, final List<String> languages,
                                       final List<String> voteLinks) {
        PluginConfig.ConfigSource source = new PluginConfig.ConfigSource() {
            @Override
            public Object get(String path) {
                if ("listing".equals(path)) {
                    return listing;
                }
                if ("languages".equals(path)) {
                    return languages;
                }
                if ("vote-links".equals(path)) {
                    return voteLinks;
                }
                return null;
            }
        };
        return new PluginConfig(source, Logger.getLogger("HeartbeatTaskTest"));
    }

    private static Set<String> keysOf(JsonObject o) {
        Set<String> keys = new HashSet<String>();
        for (Map.Entry<String, ?> e : o.entrySet()) {
            keys.add(e.getKey());
        }
        return keys;
    }

    private FakeBackend backend;
    private MemStore store;
    private LogCapture logCapture;
    private Logger logger;
    private HeartbeatTask task;

    @Before
    public void setUp() {
        backend = new FakeBackend();
        store = new MemStore();
        logCapture = new LogCapture();
        logger = Logger.getLogger("HeartbeatTaskTest." + System.nanoTime());
        logger.setUseParentHandlers(false);
        logger.addHandler(logCapture);

        BackendClient.HeartbeatResult r = new BackendClient.HeartbeatResult();
        r.listed = true;
        r.disabled = false;
        backend.heartbeatResult = r;

        store.saved = new CredentialStore.Credentials(7, "secret-key");
    }

    private String joinAnnouncementDirective = "off";

    private HeartbeatTask newTask(PluginConfig config) {
        return new HeartbeatTask(backend, store, config, new FakeFacts(), logger,
                HeartbeatTask.notifications(store, config.getNotifications(), logger),
                () -> Collections.singletonMap("join_announcement", joinAnnouncementDirective));
    }

    /** A config with one open and one restricted topic. */
    private static PluginConfig notifyConfig(final boolean enabled) {
        final List<Object> topics = new ArrayList<Object>();
        topics.add(topic("events", "Event news", 3, null));
        topics.add(topic("vip-club", "Club corner", 7, "server.vip"));
        return new PluginConfig(new PluginConfig.ConfigSource() {
            @Override
            public Object get(String path) {
                if ("notifications.enabled".equals(path)) {
                    return enabled;
                }
                if ("notifications.topics".equals(path)) {
                    return topics;
                }
                if ("notifications.personal".equals(path)) {
                    return true;
                }
                return null;
            }
        }, Logger.getLogger("HeartbeatTaskTest"));
    }

    private static Map<String, Object> topic(String id, String name, int maxPerDay, String permission) {
        Map<String, Object> t = new LinkedHashMap<String, Object>();
        t.put("id", id);
        t.put("name", name);
        t.put("description", "About " + name);
        t.put("max-per-day", maxPerDay);
        if (permission != null) {
            t.put("permission", permission);
        }
        return t;
    }

    private int noticesFor(String version) {
        int n = 0;
        for (LogRecord r : logCapture.records) {
            if (r.getMessage() != null && r.getMessage().contains("newer ChatCraft plugin") && r.getMessage().contains(version)) {
                n++;
            }
        }
        return n;
    }

    @Test
    public void aNewerPluginIsAnnouncedOncePerVersion() {
        HeartbeatTask task = newTask(config(true, Arrays.asList("en"), Arrays.asList("https://vote.example.com")));
        backend.heartbeatResult.latestPlugin = "1.3.0";
        task.run();
        task.run();
        assertEquals(1, noticesFor("1.3.0"));
        backend.heartbeatResult.latestPlugin = "1.4.0";
        task.run();
        assertEquals(1, noticesFor("1.4.0"));
        assertEquals(1, noticesFor("1.3.0"));
    }

    @Test
    public void noNoticeWhenTheRunningVersionIsCurrentOrNewer() {
        HeartbeatTask task = newTask(config(true, Arrays.asList("en"), Arrays.asList("https://vote.example.com")));
        backend.heartbeatResult.latestPlugin = "1.0.0";
        task.run();
        backend.heartbeatResult.latestPlugin = "0.9.0";
        task.run();
        backend.heartbeatResult.latestPlugin = "not-a-version";
        task.run();
        backend.heartbeatResult.latestPlugin = null;
        task.run();
        for (LogRecord r : logCapture.records) {
            assertFalse(r.getMessage(), r.getMessage() != null && r.getMessage().contains("newer ChatCraft plugin"));
        }
    }

    @Test
    public void aServerWithoutANameSendsAnEmptyNameAndStillExactlyThePinnedFields() {
        FakeFacts facts = new FakeFacts();
        facts.name = null;
        HeartbeatTask task = new HeartbeatTask(backend, store, config(true, Arrays.asList("en"),
                Arrays.asList("https://vote.example.com")), facts, logger,
                () -> null,
                () -> Collections.singletonMap("join_announcement", "off"));
        task.run();

        JsonObject sent = backend.lastBody.toJson();
        assertEquals("", sent.get("name").getAsString());
        assertEquals(new HashSet<String>(Arrays.asList(
                        "name", "languages", "listing", "premium", "gameVersion", "pluginVersion", "voteLinks",
                        "directives")),
                keysOf(sent));
        JsonObject directives = sent.getAsJsonObject("directives");
        assertEquals(Collections.singleton("join_announcement"), keysOf(directives));
        assertEquals("off", directives.get("join_announcement").getAsString());
    }

    @Test
    public void bodyWithoutNotificationsHasExactlyThePinnedFields() {
        PluginConfig config = config(true, Arrays.asList("en", "pt"),
                Arrays.asList("https://vote.example.com"));
        HeartbeatTask task = newTask(config);
        task.run();

        assertEquals(1, backend.heartbeatCalls);
        assertEquals(7, backend.lastId);
        assertEquals("secret-key", backend.lastKey);
        assertNotNull(backend.lastBody);

        JsonObject sent = backend.lastBody.toJson();
        // Exactly the allowed fields of the Contracts table - nothing else may
        // ever be sent, so player data cannot leak in later.
        assertEquals(new HashSet<String>(Arrays.asList(
                        "name", "languages", "listing", "premium", "gameVersion", "pluginVersion", "voteLinks",
                        "directives")),
                keysOf(sent));
        assertEquals("Test Server", sent.get("name").getAsString());
        assertEquals("en", sent.getAsJsonArray("languages").get(0).getAsString());
        assertEquals("pt", sent.getAsJsonArray("languages").get(1).getAsString());
        assertTrue(sent.get("listing").getAsBoolean());
        assertFalse(sent.get("premium").getAsBoolean());
        assertEquals("1.8.8", sent.get("gameVersion").getAsString());
        assertEquals("1.0.0", sent.get("pluginVersion").getAsString());
        assertEquals("https://vote.example.com", sent.getAsJsonArray("voteLinks").get(0).getAsString());
        JsonObject directives = sent.getAsJsonObject("directives");
        assertEquals(Collections.singleton("join_announcement"), keysOf(directives));
        assertEquals("off", directives.get("join_announcement").getAsString());
    }

    @Test
    public void bodySendsJoinAnnouncementOnWhenEnabled() {
        joinAnnouncementDirective = "on";
        HeartbeatTask task = newTask(config(true, Arrays.asList("en"), Collections.<String>emptyList()));
        task.run();

        JsonObject directives = backend.lastBody.toJson().getAsJsonObject("directives");
        assertEquals(Collections.singleton("join_announcement"), keysOf(directives));
        assertEquals("on", directives.get("join_announcement").getAsString());
    }

    @Test
    public void noCredentialsSendsNothing() {
        store.saved = null;
        HeartbeatTask task = newTask(config(true, Arrays.asList("en"), new ArrayList<String>()));
        task.run(); // must not throw either
        assertEquals(0, backend.heartbeatCalls);
    }

    @Test
    public void http401IsLoggedAndDoesNotThrow() {
        backend.heartbeatError = new BackendClient.HttpException(401, "POST /owner/v1/heartbeat -> 401: bad key");
        HeartbeatTask task = newTask(config(true, new ArrayList<String>(), new ArrayList<String>()));
        task.run(); // must not throw
        assertEquals(1, backend.heartbeatCalls);
        assertTrue("expected the 'key rejected' warning in the log",
                logCapture.anyMessageContains("key rejected, run /chatcraft verify again"));
        assertNotNull(task.getLastError());
        assertNull(task.getLastResult());
    }

    @Test
    public void otherHttpErrorIsLoggedAndDoesNotThrow() {
        backend.heartbeatError = new BackendClient.HttpException(500, "boom");
        HeartbeatTask task = newTask(config(true, new ArrayList<String>(), new ArrayList<String>()));
        task.run(); // must not throw
        assertEquals(1, backend.heartbeatCalls);
        assertTrue(logCapture.anyMessageContains("HTTP 500"));
        assertNull(task.getLastResult());
    }

    @Test
    public void networkErrorIsLoggedAndDoesNotThrow() {
        backend.heartbeatError = new IOException("connection refused");
        HeartbeatTask task = newTask(config(true, new ArrayList<String>(), new ArrayList<String>()));
        task.run(); // must not throw
        assertEquals(1, backend.heartbeatCalls);
        assertNotNull(task.getLastError());
        assertNull(task.getLastResult());
    }

    @Test
    public void listingFalseIsSentAsFalse() {
        PluginConfig config = config(false, new ArrayList<String>(), new ArrayList<String>());
        HeartbeatTask task = newTask(config);
        task.run();

        assertEquals(1, backend.heartbeatCalls);
        assertFalse(backend.lastBody.listing);
        JsonObject sent = backend.lastBody.toJson();
        assertTrue("'listing' must be present even when false", sent.has("listing"));
        assertFalse(sent.get("listing").getAsBoolean());
    }

    @Test
    public void successfulHeartbeatRecordsLastResult() {
        HeartbeatTask task = newTask(config(true, new ArrayList<String>(), new ArrayList<String>()));
        assertNull(task.getLastResult());
        task.run();
        assertNotNull(task.getLastResult());
        assertTrue(task.getLastResult().listed);
        assertFalse(task.getLastResult().disabled);
        assertNull(task.getLastError());
        assertTrue(task.isVerified());
    }

    @Test
    public void neverLogsTheKey() {
        backend.heartbeatError = new BackendClient.HttpException(401, "POST /owner/v1/heartbeat -> 401: bad key");
        HeartbeatTask task = newTask(config(true, new ArrayList<String>(), new ArrayList<String>()));
        task.run();
        for (LogRecord r : logCapture.records) {
            assertFalse("log must never contain the key", r.getMessage() != null && r.getMessage().contains("secret-key"));
        }
    }

    @Test
    public void bodyWithNotificationsAddsOnlyThatKey() {
        store.notifySecret = NotifyKeys.randomBytes(32);
        newTask(notifyConfig(true)).run();

        JsonObject sent = backend.lastBody.toJson();
        assertEquals(new HashSet<String>(Arrays.asList("name", "languages", "listing", "premium", "gameVersion",
                "pluginVersion", "voteLinks", "notifications", "directives")), keysOf(sent));
        JsonObject directives = sent.getAsJsonObject("directives");
        assertEquals(Collections.singleton("join_announcement"), keysOf(directives));
        assertEquals("off", directives.get("join_announcement").getAsString());
        JsonObject block = sent.getAsJsonObject("notifications");
        assertEquals(new HashSet<String>(Arrays.asList("topics", "personal")), keysOf(block));
        assertTrue(block.get("personal").getAsBoolean());
        assertEquals(2, block.getAsJsonArray("topics").size());
        String[] ids = {"events", "vip-club"};
        int[] caps = {3, 7};
        boolean[] restricted = {false, true};
        for (int i = 0; i < ids.length; i++) {
            JsonObject t = block.getAsJsonArray("topics").get(i).getAsJsonObject();
            assertEquals(new HashSet<String>(Arrays.asList("ref", "maxPerDay", "restricted")), keysOf(t));
            assertEquals(NotifyKeys.topicRef(store.notifySecret, ids[i]), t.get("ref").getAsString());
            assertEquals(caps[i], t.get("maxPerDay").getAsInt());
            assertEquals(restricted[i], t.get("restricted").getAsBoolean());
        }
        // No UUID, topic id, topic text, permission node or secret anywhere in the body.
        String body = sent.toString();
        assertFalse(body.matches(".*[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-.*"));
        for (String forbidden : new String[]{"events", "vip-club", "Event news", "Club corner", "server.vip",
                NotifyKeys.b64url(store.notifySecret)}) {
            assertFalse(forbidden, body.contains(forbidden));
        }
    }

    @Test
    public void disabledNotificationsSendNoBlock() {
        store.notifySecret = NotifyKeys.randomBytes(32);
        newTask(notifyConfig(false)).run();
        assertEquals(1, backend.heartbeatCalls);
        assertFalse(backend.lastBody.toJson().has("notifications"));
    }

    @Test
    public void missingSecretSendsNoBlock() {
        newTask(notifyConfig(true)).run();
        assertEquals(1, backend.heartbeatCalls);
        assertFalse(backend.lastBody.toJson().has("notifications"));
    }

    @Test
    public void damagedSecretSendsNoBlockButStillHeartbeats() {
        store.notifySecretError = new IOException("notify-secret in credentials.yml is damaged");
        HeartbeatTask task = newTask(notifyConfig(true));
        task.run(); // must not throw
        assertEquals(1, backend.heartbeatCalls);
        assertFalse(backend.lastBody.toJson().has("notifications"));
        assertNull(task.getLastError());
        assertTrue(logCapture.anyMessageContains("damaged"));
    }

    @Test
    public void statusIsKeptAndPassedToTheListener() {
        BackendClient.NotifyStatus status = new BackendClient.NotifyStatus();
        status.state = "active";
        backend.heartbeatResult.notifications = status;
        HeartbeatTask task = newTask(notifyConfig(true));
        final List<BackendClient.NotifyStatus> heard = new ArrayList<BackendClient.NotifyStatus>();
        task.setNotifyListener(heard::add);
        assertNull(task.lastNotifyStatus());

        task.run();
        assertSame(status, task.lastNotifyStatus());
        assertEquals(1, heard.size());
        assertSame(status, heard.get(0));

        // No block, or a failed heartbeat: nothing to report.
        backend.heartbeatResult.notifications = null;
        task.run();
        assertNull(task.lastNotifyStatus());
        backend.heartbeatError = new IOException("down");
        task.run();
        assertNull(task.lastNotifyStatus());
        assertEquals(1, heard.size());
    }

    @Test
    public void failingListenerDoesNotBreakTheHeartbeat() {
        backend.heartbeatResult.notifications = new BackendClient.NotifyStatus();
        HeartbeatTask task = newTask(notifyConfig(true));
        task.setNotifyListener(s -> {
            throw new IllegalStateException("boom");
        });
        task.run(); // must not throw
        assertNull(task.getLastError());
        assertNotNull(task.getLastResult());
    }
}
