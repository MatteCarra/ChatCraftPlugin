package app.chatcraft.plugin;

import app.chatcraft.plugin.NotifyService.LinkResult;
import app.chatcraft.plugin.NotifyService.SendOutcome;
import app.chatcraft.plugin.NotifyService.SendOutcome.Kind;
import com.google.gson.JsonObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.security.InvalidKeyException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NotifyServiceTest {

    private static final int AFFILIATION = 42;
    private static final String KEY = "bearer-key-value";
    private static final String TOKEN = "tokenAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
    private static final long NOW = 1_796_083_200L;

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final byte[] secret = NotifyKeys.randomBytes(32);
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final Set<UUID> online = new HashSet<UUID>();
    private final List<String> logs = new ArrayList<String>();
    private long now = NOW;

    private FakeBackend backend;
    private FakeCredentials credentials;
    private FakeScheduler scheduler;
    private NotifyConfig config;
    private PersonalLinkList list;
    private NotifySchedule schedule;
    private MidLog midLog;
    private Logger logger;
    private NotifyService service;

    static class Sent {
        String kind;
        String ref;
        String idempotencyKey;
        JsonObject envelope;
    }

    static class FakeBackend implements BackendClient {
        final List<Sent> sends = new ArrayList<Sent>();
        /** Everything that would travel in a request body. */
        final List<String> bodies = new ArrayList<String>();
        /** One per send call, first in first out; an exception is thrown, a SendResult returned, none = accepted. */
        final ArrayDeque<Object> sendAnswers = new ArrayDeque<Object>();
        IOException linkError;
        IOException rotateError;
        Runnable duringSend;
        int rotations;

        @Override
        public SendResult send(int id, String key, String kind, String ref, String idempotencyKey,
                               JsonObject envelope) throws IOException {
            assertEquals(AFFILIATION, id);
            assertEquals(KEY, key);
            Sent sent = new Sent();
            sent.kind = kind;
            sent.ref = ref;
            sent.idempotencyKey = idempotencyKey;
            sent.envelope = envelope;
            sends.add(sent);
            bodies.add(kind + " " + ref + " " + idempotencyKey + " " + envelope);
            if (duringSend != null) {
                duringSend.run();
            }
            Object answer = sendAnswers.poll();
            if (answer instanceof IOException) {
                throw (IOException) answer;
            }
            if (answer instanceof RuntimeException) {
                throw (RuntimeException) answer;
            }
            if (answer != null) {
                return (SendResult) answer;
            }
            SendResult ok = new SendResult();
            ok.accepted = true;
            return ok;
        }

        @Override
        public PersonalLinkResult personalLink(int id, String key, String playerRef, String topicRef)
                throws IOException {
            bodies.add("link " + playerRef + " " + topicRef);
            if (linkError != null) {
                throw linkError;
            }
            PersonalLinkResult r = new PersonalLinkResult();
            r.token = TOKEN;
            r.expiresAt = NOW + 900;
            return r;
        }

        @Override
        public void rotate(int id, String key) throws IOException {
            bodies.add("rotate {}");
            if (rotateError != null) {
                throw rotateError;
            }
            rotations++;
        }

        @Override
        public void appeal(int id, String key, String text) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RegisterResult register(String host, int port, UUID op) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SeenResult seen(String token, UUID op) {
            throw new UnsupportedOperationException();
        }

        @Override
        public HeartbeatResult heartbeat(int id, String key, HeartbeatBody body) {
            throw new UnsupportedOperationException();
        }
    }

    static class FakeCredentials implements CredentialStore {
        Credentials credentials;
        byte[] secret;
        boolean damaged;

        @Override
        public void save(int affiliationId, String key) {
            credentials = new Credentials(affiliationId, key);
        }

        @Override
        public Credentials load() {
            return credentials;
        }

        @Override
        public byte[] loadNotifySecret() throws IOException {
            if (damaged) {
                throw new IOException("notify-secret in credentials.yml is damaged");
            }
            return secret;
        }

        @Override
        public void saveNotifySecret(byte[] value) {
            secret = value;
            damaged = false;
        }
    }

    /** Runs async work at once unless {@code holdAsync}; delayed and repeating work only when the test says. */
    static class FakeScheduler implements NotifyService.Scheduler {
        boolean holdAsync;
        final ArrayDeque<Runnable> held = new ArrayDeque<Runnable>();
        final ArrayDeque<Runnable> delayed = new ArrayDeque<Runnable>();
        final List<Long> delays = new ArrayList<Long>();
        Long period;
        Runnable repeating;
        boolean cancelled;

        @Override
        public void async(Runnable task) {
            if (holdAsync) {
                held.add(task);
            } else {
                task.run();
            }
        }

        @Override
        public void later(long delaySeconds, Runnable task) {
            delays.add(delaySeconds);
            delayed.add(task);
        }

        @Override
        public Runnable every(long periodSeconds, Runnable task) {
            period = periodSeconds;
            repeating = task;
            return () -> cancelled = true;
        }
    }

    private static Map<String, Object> topic(String id, String name, String description, String permission) {
        Map<String, Object> t = new LinkedHashMap<String, Object>();
        t.put("id", id);
        t.put("name", name);
        t.put("description", description);
        t.put("max-per-day", 3);
        t.put("permission", permission);
        return t;
    }

    private static NotifyConfig config(boolean enabled, boolean personal, boolean skipIfOnline) {
        final Map<String, Object> values = new HashMap<String, Object>();
        values.put("notifications.enabled", enabled);
        values.put("notifications.personal", personal);
        values.put("notifications.skip-if-online", skipIfOnline);
        values.put("notifications.topics", Arrays.asList(
                topic("events", "Big Events + more*", "When a server event starts", ""),
                topic("plain", "Plain", "", ""),
                topic("staff", "Staff", "Secret news", "my.perm")));
        return new NotifyConfig(values::get, Logger.getLogger("config"));
    }

    private File listFile() {
        return new File(tmp.getRoot(), "notify-personal.yml");
    }

    private File scheduleFile() {
        return new File(tmp.getRoot(), "notify-schedule.yml");
    }

    @Before
    public void setUp() {
        logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                logs.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        backend = new FakeBackend();
        credentials = new FakeCredentials();
        credentials.save(AFFILIATION, KEY);
        credentials.secret = secret;
        scheduler = new FakeScheduler();
        config = config(true, true, true);
        list = new PersonalLinkList(listFile(), logger);
        schedule = new NotifySchedule(scheduleFile(), logger);
        midLog = new MidLog(() -> now);
        service = new NotifyService(backend, credentials, () -> config, online::contains, list, schedule, midLog,
                () -> now, scheduler, logger);
    }

    private SendOutcome topicSend(String topicId, String text) {
        return service.sendTopic(topicId, text).getNow(null);
    }

    private SendOutcome playerSend(UUID uuid, String text, boolean always) {
        return service.sendPlayer(uuid, text, always).getNow(null);
    }

    private LinkResult link(UUID uuid) {
        return service.personalLink(uuid, "play.example.com", 25565, "My Server").getNow(null);
    }

    private JsonObject decrypt(Sent sent, byte[] key) {
        return PushCrypto.decrypt(key, NotifyKeys.aad(AFFILIATION, sent.kind, sent.ref), sent.envelope);
    }

    private static IOException http(int status, String error) {
        return new BackendClient.HttpException(status, "body that must not be logged SECRETBODY", error);
    }

    private static BackendClient.SendResult refused(String reason) {
        BackendClient.SendResult r = new BackendClient.SendResult();
        r.reason = reason;
        return r;
    }

    // ---- sending ----

    @Test
    public void topicSendEncryptsWithTopicKeyAndAad() {
        assertEquals(Kind.SENT, topicSend("events", " Event starts\nin 10 minutes ").kind);
        Sent sent = backend.sends.get(0);
        assertEquals("topic", sent.kind);
        assertEquals(NotifyKeys.topicRef(secret, "events"), sent.ref);
        assertEquals(22, sent.idempotencyKey.length());
        JsonObject plain = decrypt(sent, NotifyKeys.topicKey(secret, "events"));
        assertEquals(3, plain.entrySet().size());
        assertEquals("Event starts in 10 minutes", plain.get("text").getAsString());
        assertEquals(NOW, plain.get("ts").getAsLong());
        String mid = plain.get("mid").getAsString();
        assertEquals(22, mid.length());
        assertNotEquals(sent.idempotencyKey, mid);
        MidLog.Entry entry = service.openedMid(mid);
        assertEquals("topic", entry.kind);
        assertEquals("events", entry.topicId);
        assertNull(entry.uuid);
        assertEquals(NOW, entry.sentAt);
    }

    @Test
    public void everySendHasAFreshMidAndIdempotencyKey() {
        topicSend("events", "a");
        topicSend("events", "a");
        byte[] key = NotifyKeys.topicKey(secret, "events");
        assertNotEquals(decrypt(backend.sends.get(0), key).get("mid"), decrypt(backend.sends.get(1), key).get("mid"));
        assertNotEquals(backend.sends.get(0).idempotencyKey, backend.sends.get(1).idempotencyKey);
    }

    @Test
    public void playerSendUsesPlayerKeyAndRef() {
        list.add(alice);
        assertEquals(Kind.SENT, playerSend(alice, "Vote again", false).kind);
        Sent sent = backend.sends.get(0);
        assertEquals("player", sent.kind);
        assertEquals(NotifyKeys.playerRef(secret, alice), sent.ref);
        JsonObject plain = decrypt(sent, NotifyKeys.playerKey(secret, alice));
        assertEquals("Vote again", plain.get("text").getAsString());
        MidLog.Entry entry = service.openedMid(plain.get("mid").getAsString());
        assertEquals("player", entry.kind);
        assertNull(entry.topicId);
        assertEquals(alice, entry.uuid);
    }

    @Test
    public void checksBeforeSendingAnything() {
        list.add(alice);
        assertEquals(Kind.UNKNOWN_TOPIC, topicSend("nope", "x").kind);
        assertEquals(Kind.EMPTY, topicSend("events", " \n ").kind);
        assertEquals(Kind.EMPTY, playerSend(alice, "", false).kind);
        config = config(true, false, true);
        assertEquals(Kind.PERSONAL_OFF, playerSend(alice, "x", false).kind);
        assertEquals(Kind.PERSONAL_OFF, service.schedulePlayer(alice, "x", NOW, null).kind);
        config = config(false, true, true);
        assertEquals(Kind.DISABLED, topicSend("events", "x").kind);
        assertEquals(Kind.DISABLED, playerSend(alice, "x", false).kind);
        assertEquals(Kind.DISABLED, service.schedulePlayer(alice, "x", NOW, null).kind);
        assertTrue(backend.sends.isEmpty());
    }

    @Test
    public void notVerifiedWithoutCredentialsOrSecret() {
        list.add(alice);
        credentials.credentials = null;
        assertEquals(Kind.NOT_VERIFIED, topicSend("events", "x").kind);
        assertEquals(Kind.NOT_VERIFIED, service.schedulePlayer(alice, "x", NOW, null).kind);
        assertEquals("not_verified", link(alice).errorCode);
        credentials.save(AFFILIATION, KEY);
        credentials.secret = null;
        assertEquals(Kind.NOT_VERIFIED, playerSend(alice, "x", false).kind);
        assertNull(service.publicTopicLink("events", null, 25565));
        assertTrue(backend.bodies.isEmpty());
    }

    @Test
    public void damagedSecretIsReportedOnce() {
        credentials.damaged = true;
        assertEquals(Kind.NOT_VERIFIED, topicSend("events", "x").kind);
        assertEquals(Kind.NOT_VERIFIED, topicSend("events", "x").kind);
        assertEquals(1, logs.size());
        assertTrue(logs.get(0).contains("damaged"));
    }

    @Test
    public void playerNotOnListIsDroppedAndNothingSent() {
        assertEquals(Kind.NOT_ON_LIST, playerSend(alice, "hello", false).kind);
        assertEquals(Kind.NOT_ON_LIST, playerSend(alice, "hello", true).kind);
        assertEquals(Kind.NOT_ON_LIST, service.schedulePlayer(alice, "hello", NOW + 60, null).kind);
        assertTrue(backend.bodies.isEmpty());
        assertTrue(schedule.entries().isEmpty());
    }

    @Test
    public void skipIfOnline() {
        list.add(alice);
        online.add(alice);
        assertEquals(Kind.SKIPPED_ONLINE, playerSend(alice, "x", false).kind);
        assertTrue(backend.sends.isEmpty());
        config = config(true, true, false);
        assertEquals(Kind.SENT, playerSend(alice, "x", false).kind);
    }

    @Test
    public void alwaysOverridesSkip() {
        list.add(alice);
        online.add(alice);
        assertEquals(Kind.SENT, playerSend(alice, "x", true).kind);
        assertEquals(1, backend.sends.size());
    }

    @Test
    public void tooLargeRefused() {
        list.add(alice);
        // 200 code points, each six bytes once JSON-escaped: past the 1024-byte padded limit.
        String huge = new String(new char[200]).replace('\0', ' ');
        assertEquals(Kind.TOO_LONG, topicSend("events", huge).kind);
        assertEquals(Kind.TOO_LONG, playerSend(alice, huge, false).kind);
        assertEquals(Kind.TOO_LONG, service.schedulePlayer(alice, huge, NOW, null).kind);
        assertTrue(backend.sends.isEmpty());
        assertTrue(schedule.entries().isEmpty());
        // The longest ordinary text still fits.
        assertEquals(Kind.SENT, topicSend("events", new String(new char[200]).replace("\0", "🎉")).kind);
    }

    @Test
    public void refusalCarriesTheBackendReasonAndIsNotLoggedAsOpened() {
        backend.sendAnswers.add(refused("topic_cap"));
        SendOutcome outcome = topicSend("events", "x");
        assertEquals(Kind.REFUSED, outcome.kind);
        assertEquals("topic_cap", outcome.backendReason);
        assertTrue(scheduler.delays.isEmpty());
        String mid = decrypt(backend.sends.get(0), NotifyKeys.topicKey(secret, "events")).get("mid").getAsString();
        assertNull(service.openedMid(mid));
    }

    // ---- retries ----

    @Test
    public void retryScheduleStaysInsideIdempotencyWindow() {
        backend.sendAnswers.add(new IOException("down"));
        backend.sendAnswers.add(http(500, null));
        backend.sendAnswers.add(http(503, null));
        backend.sendAnswers.add(new IOException("down"));
        assertEquals("the caller hears about the first failure", Kind.NETWORK, topicSend("events", "secret text").kind);
        while (!scheduler.delayed.isEmpty()) {
            scheduler.delayed.poll().run();
        }
        assertEquals(Arrays.asList(5L, 30L, 120L), scheduler.delays);
        assertEquals(4, backend.sends.size());
        for (Sent sent : backend.sends) {
            assertEquals(backend.sends.get(0).idempotencyKey, sent.idempotencyKey);
            assertEquals(backend.sends.get(0).envelope, sent.envelope);
        }
        long sum = 0;
        for (long delay : scheduler.delays) {
            sum += delay;
        }
        assertTrue(sum < 600);
        assertTrue(logs.toString().contains("dropped"));
        assertFalse(logs.toString().contains("secret text"));
        assertFalse(logs.toString().contains("SECRETBODY"));
        assertFalse(logs.toString().contains(backend.sends.get(0).ref));
    }

    @Test
    public void acceptedRetryIsRecordedAndStopsRetrying() {
        backend.sendAnswers.add(new IOException("down"));
        topicSend("events", "x");
        scheduler.delayed.poll().run();
        assertTrue(scheduler.delayed.isEmpty());
        String mid = decrypt(backend.sends.get(1), NotifyKeys.topicKey(secret, "events")).get("mid").getAsString();
        assertNotNull(service.openedMid(mid));
    }

    @Test
    public void retryThatRunsAfterTheWindowIsDropped() {
        backend.sendAnswers.add(new IOException("down"));
        topicSend("events", "x");
        now += 600; // a lagging server ran the task far too late: it could be delivered twice
        scheduler.delayed.poll().run();
        assertEquals(1, backend.sends.size());
        assertTrue(logs.toString().contains("dropped"));
    }

    @Test
    public void noRetryOn4xx() {
        backend.sendAnswers.add(http(400, "invalid"));
        backend.sendAnswers.add(http(401, "bad_credentials"));
        backend.sendAnswers.add(http(404, "disabled"));
        backend.sendAnswers.add(http(429, null));
        SendOutcome invalid = topicSend("events", "x");
        assertEquals(Kind.REFUSED, invalid.kind);
        assertEquals("invalid", invalid.backendReason);
        assertEquals(Kind.NOT_VERIFIED, topicSend("events", "x").kind);
        assertEquals("off", topicSend("events", "x").backendReason);
        assertEquals("http_429", topicSend("events", "x").backendReason);
        assertTrue(scheduler.delays.isEmpty());
        assertTrue(logs.toString().contains("400"));
        assertFalse(logs.toString().contains("SECRETBODY"));
    }

    @Test
    public void unexpectedFailureStillCompletesTheFuture() {
        backend.sendAnswers.add(new IllegalStateException("boom SECRETBODY"));
        assertEquals(Kind.NETWORK, topicSend("events", "x").kind);
        assertTrue(scheduler.delays.isEmpty());
        assertFalse(logs.toString().contains("SECRETBODY"));
    }

    @Test
    public void missingAes256IsReportedOnce() {
        service.encryptor = (key, aad, payload) -> {
            throw new IllegalStateException("AES-GCM not available", new InvalidKeyException("Illegal key size"));
        };
        assertEquals(Kind.DISABLED, topicSend("events", "x").kind);
        assertEquals(Kind.DISABLED, topicSend("events", "x").kind);
        assertEquals(1, logs.size());
        assertTrue(logs.get(0).contains("8u161"));
        assertTrue(backend.sends.isEmpty());
    }

    // ---- schedule ----

    @Test
    public void dueEntryIsSentOnceWhenDue() {
        list.add(alice);
        assertEquals(Kind.SCHEDULED, service.schedulePlayer(alice, " Vote\nagain ", NOW + 100, "vote").kind);
        service.runDue();
        assertTrue(backend.sends.isEmpty());
        now = NOW + 100;
        service.runDue();
        service.runDue();
        assertEquals(1, backend.sends.size());
        JsonObject plain = decrypt(backend.sends.get(0), NotifyKeys.playerKey(secret, alice));
        assertEquals("Vote again", plain.get("text").getAsString());
        assertEquals("ts is the send time", NOW + 100, plain.get("ts").getAsLong());
        assertTrue(new NotifySchedule(scheduleFile(), logger).entries().isEmpty());
    }

    @Test
    public void dueEntryForOnlinePlayerIsSkipped() {
        list.add(alice);
        service.schedulePlayer(alice, "x", NOW, null);
        online.add(alice);
        service.runDue();
        assertTrue(backend.sends.isEmpty());
        assertTrue(schedule.entries().isEmpty());
    }

    @Test
    public void dueEntryForPlayerNoLongerOnListIsDropped() {
        list.add(alice);
        service.schedulePlayer(alice, "x", NOW, null);
        list.clear();
        service.runDue();
        assertTrue(backend.sends.isEmpty());
        assertTrue(schedule.entries().isEmpty());
    }

    @Test
    public void dueEntriesAreKeptWhileTheSecretIsUnreadable() {
        list.add(alice);
        service.schedulePlayer(alice, "x", NOW, null);
        credentials.damaged = true;
        service.runDue();
        assertEquals(1, schedule.entries().size());
        assertTrue(backend.sends.isEmpty());
    }

    @Test
    public void refusedScheduledSendIsLoggedWithoutThePlayer() {
        list.add(alice);
        service.schedulePlayer(alice, "private words", NOW, null);
        backend.sendAnswers.add(refused("player_cap"));
        service.runDue();
        assertTrue(logs.toString().contains("player_cap"));
        assertFalse(logs.toString().contains(alice.toString()));
        assertFalse(logs.toString().contains("private words"));
    }

    @Test
    public void scheduleThatCannotBeKeptIsNotReportedAsScheduled() {
        for (int i = 0; i < NotifySchedule.MAX_TOTAL; i++) {
            schedule.add(new UUID(1, i), null, "t", NOW);
        }
        list.add(alice);
        SendOutcome outcome = service.schedulePlayer(alice, "x", NOW + 1000, null);
        assertEquals(Kind.REFUSED, outcome.kind);
        assertEquals("schedule_full", outcome.backendReason);
    }

    @Test
    public void startSchedulesTheDueCheckEveryMinute() {
        list.add(alice);
        service.schedulePlayer(alice, "x", NOW, null);
        service.start();
        assertEquals(Long.valueOf(60), scheduler.period);
        scheduler.repeating.run();
        assertEquals(1, backend.sends.size());
    }

    @Test
    public void disableFlushesScheduleAndCancelsTimer() {
        service.start();
        scheduler.holdAsync = true; // the server stops before any async task runs
        list.add(alice);
        assertEquals(Kind.SCHEDULED, service.schedulePlayer(alice, "x", NOW + 60, null).kind);
        assertFalse(scheduleFile().exists());
        service.shutdown();
        assertTrue(scheduler.cancelled);
        assertEquals(1, new NotifySchedule(scheduleFile(), logger).entries().size());
        assertTrue(new PersonalLinkList(listFile(), logger).contains(alice));
        // Nothing is sent after shutdown, and a late schedule call from another plugin is still written.
        now = NOW + 60;
        scheduler.repeating.run();
        assertEquals(Kind.DISABLED, topicSend("events", "x").kind);
        assertTrue(backend.sends.isEmpty());
        service.schedulePlayer(alice, "y", NOW + 90, null);
        assertEquals(2, new NotifySchedule(scheduleFile(), logger).entries().size());
    }

    @Test
    public void pendingRetriesAreDroppedOnShutdown() {
        backend.sendAnswers.add(new IOException("down"));
        topicSend("events", "x");
        service.shutdown();
        assertTrue(logs.toString().contains("dropped"));
        scheduler.delayed.poll().run();
        assertEquals(1, backend.sends.size());
    }

    // ---- echo log ----

    @Test
    public void midLogExpiresAfter24h() {
        midLog.put("m", "topic", "events", null, NOW);
        now = NOW + 86400;
        assertNotNull(service.openedMid("m"));
        now = NOW + 86401;
        assertNull(service.openedMid("m"));
        assertNull(service.openedMid("unknown"));
        assertNull(service.openedMid(null));
    }

    // ---- links ----

    @Test
    public void publicLinkUrlFormat() {
        String url = service.publicTopicLink("events", "play.example.com", 25570);
        assertEquals("https://api.chatcraft.app/n/t/42/" + NotifyKeys.topicRef(secret, "events")
                + "?h=play.example.com&p=25570#k=" + NotifyKeys.b64url(NotifyKeys.topicKey(secret, "events"))
                + "&n=Big%20Events%20%2B%20more%2A&d=When%20a%20server%20event%20starts&m=3", url);
        assertNull(service.publicTopicLink("nope", null, 25565));
        assertNull("restricted topics have no public link", service.publicTopicLink("staff", null, 25565));
    }

    @Test
    public void emptyDescriptionOmitsD() {
        assertEquals("https://api.chatcraft.app/n/t/42/" + NotifyKeys.topicRef(secret, "plain")
                        + "#k=" + NotifyKeys.b64url(NotifyKeys.topicKey(secret, "plain")) + "&n=Plain&m=3",
                service.publicTopicLink("plain", null, 25570));
    }

    @Test
    public void personalLinkAddsUuidToList() {
        assertNotNull(link(alice).url);
        assertTrue(list.contains(alice));
        assertTrue(new PersonalLinkList(listFile(), logger).contains(alice));
        assertEquals("link " + NotifyKeys.playerRef(secret, alice) + " null", backend.bodies.get(0));
    }

    @Test
    public void personalLinkUrlFormat() {
        String k = NotifyKeys.b64url(NotifyKeys.playerKey(secret, alice));
        assertEquals("https://api.chatcraft.app/n/p/" + TOKEN + "?h=play.example.com#k=" + k + "&n=My%20Server",
                link(alice).url);
        assertEquals("https://api.chatcraft.app/n/p/" + TOKEN + "?h=play.example.com&p=1234#k=" + k
                        + "&n=A%2BB%20%26%20C",
                service.personalLink(alice, "play.example.com", 1234, "A+B\n& C").getNow(null).url);
        // A server name over 40 code points would invalidate the link: it is cut. An empty one is left out.
        String longName = new String(new char[60]).replace('\0', 'a');
        assertEquals("https://api.chatcraft.app/n/p/" + TOKEN + "#k=" + k + "&n=" + longName.substring(0, 40),
                service.personalLink(alice, null, 25565, longName).getNow(null).url);
        assertEquals("https://api.chatcraft.app/n/p/" + TOKEN + "#k=" + k,
                service.personalLink(alice, null, 25565, "  ").getNow(null).url);
    }

    @Test
    public void restrictedLinkUsesTopicKey() {
        LinkResult result = service.restrictedLink("staff", null, 25565).getNow(null);
        assertNull(result.errorCode);
        assertEquals("https://api.chatcraft.app/n/p/" + TOKEN + "#k="
                + NotifyKeys.b64url(NotifyKeys.topicKey(secret, "staff")) + "&n=Staff&d=Secret%20news&m=3", result.url);
        assertEquals("link null " + NotifyKeys.topicRef(secret, "staff"), backend.bodies.get(0));
        assertTrue(new PersonalLinkList(listFile(), logger).entries().isEmpty());
        assertEquals("unknown_topic", service.restrictedLink("nope", null, 25565).getNow(null).errorCode);
        assertEquals("not_restricted", service.restrictedLink("events", null, 25565).getNow(null).errorCode);
    }

    @Test
    public void linkErrorsHaveACodeAndNoUrl() {
        config = config(false, true, true);
        assertEquals("disabled", link(alice).errorCode);
        config = config(true, false, true);
        assertEquals("personal_disabled", link(alice).errorCode);
        config = config(true, true, true);
        Object[][] cases = {
                {http(409, "paused"), "paused"},
                {http(403, "off"), "off"},
                {http(404, "disabled"), "off"},
                {http(429, "rate_limited"), "rate_limited"},
                {http(401, "bad_credentials"), "not_verified"},
                {http(500, null), "network"},
                {http(418, null), "http_418"},
                {new IOException("down"), "network"}};
        for (Object[] c : cases) {
            backend.linkError = (IOException) c[0];
            LinkResult result = link(alice);
            assertEquals(c[1], result.errorCode);
            assertNull(result.url);
        }
        assertFalse(list.contains(alice));
        assertFalse(logs.toString().contains("SECRETBODY"));
    }

    // ---- rotate ----

    @Test
    public void rotateClearsListScheduleAndHeartbeats() throws Exception {
        List<String> order = new ArrayList<String>();
        service.setHeartbeat(() -> order.add("heartbeat after " + backend.rotations + " rotation, list="
                + list.entries().size() + " schedule=" + schedule.entries().size()));
        link(alice);
        service.schedulePlayer(alice, "x", NOW + 60, null);
        topicSend("events", "x");
        String mid = decrypt(backend.sends.get(0), NotifyKeys.topicKey(secret, "events")).get("mid").getAsString();

        service.rotate();

        assertEquals(Arrays.asList("heartbeat after 1 rotation, list=0 schedule=0"), order);
        assertEquals(32, credentials.secret.length);
        assertFalse(Arrays.equals(secret, credentials.secret));
        assertTrue(new PersonalLinkList(listFile(), logger).entries().isEmpty());
        assertTrue(new NotifySchedule(scheduleFile(), logger).entries().isEmpty());
        assertNull(service.openedMid(mid));
    }

    @Test
    public void failedRotateChangesNothing() {
        list.add(alice);
        backend.rotateError = new IOException("down");
        try {
            service.rotate();
            org.junit.Assert.fail();
        } catch (IOException expected) {
            assertArrayEquals(secret, credentials.secret);
            assertTrue(list.contains(alice));
        }
    }

    @Test
    public void retryFromBeforeARotationIsDropped() throws Exception {
        backend.sendAnswers.add(new IOException("down"));
        topicSend("events", "x");
        service.rotate();
        scheduler.delayed.poll().run();
        assertEquals(1, backend.sends.size());
    }

    @Test
    public void sendAcceptedDuringARotationIsNotRemembered() {
        backend.duringSend = () -> {
            try {
                service.rotate();
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        };
        topicSend("events", "x");
        String mid = decrypt(backend.sends.get(0), NotifyKeys.topicKey(secret, "events")).get("mid").getAsString();
        assertNull(service.openedMid(mid));
    }

    // ---- privacy ----

    @Test
    public void listAndScheduleNeverSent() throws Exception {
        link(alice);
        link(bob);
        service.schedulePlayer(alice, "scheduled words", NOW + 60, "keyword");
        service.schedulePlayer(bob, "other words", NOW, null);
        service.runDue();
        topicSend("events", "topic words");
        now = NOW + 60;
        service.runDue();
        service.restrictedLink("staff", null, 25565);
        service.rotate();
        assertEquals(7, backend.bodies.size());
        for (String body : backend.bodies) {
            for (String secretValue : new String[] {alice.toString(), bob.toString(),
                    alice.toString().replace("-", ""), "scheduled words", "other words", "topic words", "keyword"}) {
                assertFalse(body, body.contains(secretValue));
            }
        }
    }
}
