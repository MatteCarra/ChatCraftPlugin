package app.chatcraft.plugin;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Server notifications, plugin side (docs/shared/notifications/CONTRACT.md): encrypts and sends topic and personal
 * notifications, keeps the delayed ones, builds subscription links and rotates the notify secret.
 *
 * <p>Thread-safe. The futures run their network and file work on the {@link Scheduler}'s async threads and are
 * completed there: a caller that touches the Bukkit API in a callback must hop to the main thread. They always
 * complete normally. Secrets, keys, tokens, link URLs, refs, players and texts are never logged.</p>
 */
public class NotifyService {

    /** The part of the Bukkit async scheduler used here. */
    public interface Scheduler {
        void async(Runnable task);

        void later(long delaySeconds, Runnable task);

        /** Runs {@code task} every {@code periodSeconds}; the returned runnable cancels it. */
        Runnable every(long periodSeconds, Runnable task);
    }

    /** What became of one send or schedule call. */
    public static final class SendOutcome {
        public enum Kind {
            SENT, SCHEDULED, NOT_ON_LIST, SKIPPED_ONLINE, EMPTY, TOO_LONG, UNKNOWN_TOPIC, PERSONAL_OFF, NOT_VERIFIED,
            DISABLED, REFUSED,
            /** ChatCraft could not be reached; the send is retried for a few minutes. */
            NETWORK
        }

        public final Kind kind;
        /**
         * For {@link Kind#REFUSED}: the reason code of contract 4.6, or {@code schedule_full} (the schedule holds
         * 10,000 sooner entries), or an unexpected HTTP answer's error code / {@code http_<status>}. Else null.
         */
        public final String backendReason;

        SendOutcome(Kind kind, String backendReason) {
            this.kind = kind;
            this.backendReason = backendReason;
        }
    }

    /** A subscription link, or why there is none. Exactly one field is non-null. The URL is a secret: never log it. */
    public static final class LinkResult {
        public final String url;
        /**
         * {@code disabled} (config), {@code personal_disabled}, {@code unknown_topic}, {@code not_restricted},
         * {@code not_verified}, {@code off}, {@code paused}, {@code rate_limited}, {@code network}, or another HTTP
         * answer's error code / {@code http_<status>}.
         */
        public final String errorCode;

        private LinkResult(String url, String errorCode) {
            this.url = url;
            this.errorCode = errorCode;
        }
    }

    /** {@link PushCrypto#encrypt}; replaced in tests to act like a Java without AES-256. */
    interface Encryptor {
        JsonObject encrypt(byte[] key, byte[] aad, JsonObject payload);
    }

    static final long DUE_CHECK_SECONDS = 60;
    private static final long[] RETRY_DELAYS_SECONDS = {5, 30, 120};
    /** The backend drops a repeated idempotency key for 600 s; a retry later than this could arrive twice. */
    private static final long LAST_RETRY_SECONDS = 570;
    private static final int MAX_PADDED_BYTES = 1024;
    private static final int MAX_SERVER_NAME_LENGTH = 40;
    private static final String TOPIC = "topic";
    private static final String PLAYER = "player";

    private final BackendClient backend;
    private final CredentialStore credentials;
    private final Supplier<NotifyConfig> config;
    private final Predicate<UUID> isOnline;
    private final PersonalLinkList personalList;
    private final NotifySchedule schedule;
    private final MidLog midLog;
    private final LongSupplier clockSeconds;
    private final Scheduler scheduler;
    private final Logger logger;

    Encryptor encryptor = PushCrypto::encrypt;

    private final Object rotationLock = new Object();
    /** Counts rotations: work started before one must leave nothing behind. */
    private volatile int generation;
    private volatile boolean stopped;
    private volatile Runnable heartbeat;
    private Runnable cancelTimer;
    private final AtomicBoolean dueRunning = new AtomicBoolean();
    private final AtomicInteger pendingRetries = new AtomicInteger();
    private final AtomicBoolean unreadableReported = new AtomicBoolean();
    private final AtomicBoolean cryptoReported = new AtomicBoolean();

    /** {@code isOnline} is called from async threads too. */
    public NotifyService(BackendClient backend, CredentialStore credentials, Supplier<NotifyConfig> config,
                         Predicate<UUID> isOnline, PersonalLinkList personalList, NotifySchedule schedule,
                         MidLog midLog, LongSupplier clockSeconds, Scheduler scheduler, Logger logger) {
        this.backend = backend;
        this.credentials = credentials;
        this.config = config;
        this.isOnline = isOnline;
        this.personalList = personalList;
        this.schedule = schedule;
        this.midLog = midLog;
        this.clockSeconds = clockSeconds;
        this.scheduler = scheduler;
        this.logger = logger;
    }

    /** What {@link #rotate()} runs to declare the new refs at once. */
    public void setHeartbeat(Runnable heartbeat) {
        this.heartbeat = heartbeat;
    }

    /** Starts the check for due scheduled notifications. */
    public void start() {
        cancelTimer = scheduler.every(DUE_CHECK_SECONDS, this::runDue);
    }

    /** For plugin disable: stops the timer, gives up on pending retries and writes the data files. */
    public void shutdown() {
        stopped = true;
        if (cancelTimer != null) {
            cancelTimer.run();
        }
        int retries = pendingRetries.get();
        if (retries > 0) {
            logger.warning("[ChatCraft] " + retries + " notification(s) waiting for a retry were dropped");
        }
        flush();
    }

    /** Writes the personal list and the schedule if they changed. Blocks on file IO. */
    public void flush() {
        personalList.flush();
        schedule.flush();
    }

    // ---- sending ----

    public CompletableFuture<SendOutcome> sendTopic(String topicId, String text) {
        return async(result -> topicNow(topicId, text, result), outcome(SendOutcome.Kind.DISABLED),
                outcome(SendOutcome.Kind.NETWORK));
    }

    /** {@code always} pushes even when the player is online and {@code skip-if-online} is set. */
    public CompletableFuture<SendOutcome> sendPlayer(UUID uuid, String text, boolean always) {
        return async(result -> playerNow(uuid, text, always, result), outcome(SendOutcome.Kind.DISABLED),
                outcome(SendOutcome.Kind.NETWORK));
    }

    /**
     * Keeps a personal notification until {@code dueEpochSec}. Answers at once; the file is written in the
     * background. Whether the player is online is judged when it is sent.
     */
    public SendOutcome schedulePlayer(UUID uuid, String text, long dueEpochSec, String key) {
        NotifyConfig cfg = config.get();
        String clean = NotifyText.clean(text);
        SendOutcome.Kind refusal = checkPersonal(cfg, clean);
        if (refusal != null) {
            return outcome(refusal);
        }
        if (readyOrNull() == null) {
            return outcome(SendOutcome.Kind.NOT_VERIFIED);
        }
        if (!personalList.contains(uuid)) {
            return outcome(SendOutcome.Kind.NOT_ON_LIST);
        }
        if (tooLong(plaintext(NotifyKeys.randomId22(), Math.max(dueEpochSec, clockSeconds.getAsLong()), clean))) {
            return outcome(SendOutcome.Kind.TOO_LONG);
        }
        boolean kept = schedule.add(uuid, key, clean, dueEpochSec);
        persistLater();
        if (!kept) {
            logger.warning("[ChatCraft] the notification schedule is full, a scheduled notification was dropped");
            return new SendOutcome(SendOutcome.Kind.REFUSED, "schedule_full");
        }
        return outcome(SendOutcome.Kind.SCHEDULED);
    }

    /** Sends every scheduled notification that is due. Blocks on network and file IO: call it off the main thread. */
    public void runDue() {
        if (stopped || !dueRunning.compareAndSet(false, true)) {
            return;
        }
        try {
            while (!stopped) {
                try {
                    ready();
                } catch (IOException e) {
                    reportUnreadable(e);
                    return; // keep the entries until credentials.yml can be read again
                }
                NotifySchedule.Entry entry = schedule.pollDue(clockSeconds.getAsLong());
                if (entry == null) {
                    return;
                }
                schedule.flush(); // before sending, so that a crash cannot send it twice
                CompletableFuture<SendOutcome> result = new CompletableFuture<SendOutcome>();
                result.thenAccept(this::logScheduledFailure);
                try {
                    playerNow(entry.player, entry.text, false, result);
                } catch (RuntimeException e) {
                    logger.warning("[ChatCraft] a scheduled personal notification failed: "
                            + e.getClass().getSimpleName());
                }
            }
        } finally {
            dueRunning.set(false);
        }
    }

    /** The notification with this mid sent in the last 24 hours, or null. */
    public MidLog.Entry openedMid(String mid) {
        return midLog.get(mid);
    }

    private void logScheduledFailure(SendOutcome outcome) {
        switch (outcome.kind) {
            case SENT:
            case NOT_ON_LIST:
            case SKIPPED_ONLINE:
            case NETWORK: // the retries log their own end
                return;
            default:
                logger.info("[ChatCraft] a scheduled personal notification was not sent: "
                        + (outcome.backendReason != null ? outcome.backendReason : outcome.kind.name()));
        }
    }

    private void topicNow(String topicId, String text, CompletableFuture<SendOutcome> result) {
        NotifyConfig cfg = config.get();
        if (!cfg.enabled) {
            result.complete(outcome(SendOutcome.Kind.DISABLED));
            return;
        }
        if (cfg.find(topicId) == null) {
            result.complete(outcome(SendOutcome.Kind.UNKNOWN_TOPIC));
            return;
        }
        String clean = NotifyText.clean(text);
        if (clean.isEmpty()) {
            result.complete(outcome(SendOutcome.Kind.EMPTY));
            return;
        }
        int startedIn = generation;
        Ready ready = readyOrNull();
        if (ready == null) {
            result.complete(outcome(SendOutcome.Kind.NOT_VERIFIED));
            return;
        }
        deliver(new Delivery(startedIn, ready.credentials, TOPIC, NotifyKeys.topicRef(ready.secret, topicId),
                topicId, null, result), NotifyKeys.topicKey(ready.secret, topicId), clean);
    }

    private void playerNow(UUID uuid, String text, boolean always, CompletableFuture<SendOutcome> result) {
        NotifyConfig cfg = config.get();
        String clean = NotifyText.clean(text);
        SendOutcome.Kind refusal = checkPersonal(cfg, clean);
        int startedIn = generation;
        Ready ready = null;
        if (refusal == null) {
            ready = readyOrNull();
            if (ready == null) {
                refusal = SendOutcome.Kind.NOT_VERIFIED;
            } else if (!personalList.contains(uuid)) {
                refusal = SendOutcome.Kind.NOT_ON_LIST;
            } else if (!always && cfg.skipIfOnline && isOnline.test(uuid)) {
                refusal = SendOutcome.Kind.SKIPPED_ONLINE;
            }
        }
        if (refusal != null) {
            result.complete(outcome(refusal));
            return;
        }
        deliver(new Delivery(startedIn, ready.credentials, PLAYER, NotifyKeys.playerRef(ready.secret, uuid),
                null, uuid, result), NotifyKeys.playerKey(ready.secret, uuid), clean);
    }

    private static SendOutcome.Kind checkPersonal(NotifyConfig cfg, String clean) {
        if (!cfg.enabled) {
            return SendOutcome.Kind.DISABLED;
        }
        if (!cfg.personal) {
            return SendOutcome.Kind.PERSONAL_OFF;
        }
        return clean.isEmpty() ? SendOutcome.Kind.EMPTY : null;
    }

    /** One logical send: the same envelope and idempotency key for every attempt. */
    private static final class Delivery {
        final int generation;
        final CredentialStore.Credentials credentials;
        final String kind;
        final String ref;
        final String topicId;
        final UUID uuid;
        final CompletableFuture<SendOutcome> result;
        final String idempotencyKey = NotifyKeys.randomId22();
        final String mid = NotifyKeys.randomId22();
        JsonObject envelope;
        long ts;

        Delivery(int generation, CredentialStore.Credentials credentials, String kind, String ref, String topicId,
                 UUID uuid, CompletableFuture<SendOutcome> result) {
            this.generation = generation;
            this.credentials = credentials;
            this.kind = kind;
            this.ref = ref;
            this.topicId = topicId;
            this.uuid = uuid;
            this.result = result;
        }
    }

    private void deliver(Delivery d, byte[] key, String clean) {
        d.ts = clockSeconds.getAsLong();
        JsonObject plain = plaintext(d.mid, d.ts, clean);
        if (tooLong(plain)) {
            d.result.complete(outcome(SendOutcome.Kind.TOO_LONG));
            return;
        }
        try {
            d.envelope = encryptor.encrypt(key, NotifyKeys.aad(d.credentials.affiliationId, d.kind, d.ref), plain);
        } catch (IllegalStateException e) {
            // Java before 8u161 limits AES to 128 bits unless the unlimited policy files are installed.
            if (cryptoReported.compareAndSet(false, true)) {
                logger.severe("[ChatCraft] phone notifications cannot be sent: this Java cannot encrypt with AES-256."
                        + " Update Java (8u161 or newer) and restart the server.");
            }
            d.result.complete(outcome(SendOutcome.Kind.DISABLED));
            return;
        }
        attempt(d, 0);
    }

    private void attempt(Delivery d, int retries) {
        try {
            BackendClient.SendResult answer = backend.send(d.credentials.affiliationId, d.credentials.key, d.kind,
                    d.ref, d.idempotencyKey, d.envelope);
            if (answer.accepted) {
                synchronized (rotationLock) {
                    if (d.generation == generation) {
                        midLog.put(d.mid, d.kind, d.topicId, d.uuid, d.ts);
                    }
                }
                d.result.complete(outcome(SendOutcome.Kind.SENT));
            } else {
                String reason = answer.reason == null ? "unknown" : answer.reason;
                if (retries > 0) {
                    logger.info("[ChatCraft] a retried " + d.kind + " notification was not sent: " + reason);
                }
                d.result.complete(new SendOutcome(SendOutcome.Kind.REFUSED, reason));
            }
        } catch (BackendClient.HttpException e) {
            // Never getMessage(): it quotes the answer's body.
            if (e.getStatus() >= 500) {
                retry(d, retries, "HTTP " + e.getStatus());
                return;
            }
            logger.warning("[ChatCraft] a " + d.kind + " notification was not sent: " + describe(e));
            d.result.complete(e.getStatus() == 401
                    ? outcome(SendOutcome.Kind.NOT_VERIFIED)
                    : new SendOutcome(SendOutcome.Kind.REFUSED, errorCode(e)));
        } catch (IOException e) {
            retry(d, retries, "network error");
        } catch (RuntimeException e) {
            logger.warning("[ChatCraft] a " + d.kind + " notification was not sent: " + e.getClass().getSimpleName());
            d.result.complete(outcome(SendOutcome.Kind.NETWORK));
        }
    }

    private void retry(final Delivery d, final int retries, String why) {
        // The caller hears about the first failure at once; the retries go on without it.
        d.result.complete(outcome(SendOutcome.Kind.NETWORK));
        if (retries >= RETRY_DELAYS_SECONDS.length || stopped) {
            drop(d, why);
            return;
        }
        pendingRetries.incrementAndGet();
        try {
            scheduler.later(RETRY_DELAYS_SECONDS[retries], () -> {
                pendingRetries.decrementAndGet();
                if (stopped || d.generation != generation) {
                    return; // shutdown() reported these; after a rotation the old refs mean nothing
                }
                // The delay counts server ticks, which a lagging server stretches.
                if (clockSeconds.getAsLong() - d.ts >= LAST_RETRY_SECONDS) {
                    drop(d, "too late to retry");
                    return;
                }
                attempt(d, retries + 1);
            });
        } catch (RuntimeException e) {
            pendingRetries.decrementAndGet();
            drop(d, why);
        }
    }

    private void drop(Delivery d, String why) {
        logger.warning("[ChatCraft] a " + d.kind + " notification was dropped, ChatCraft unreachable (" + why + ")");
    }

    private static JsonObject plaintext(String mid, long ts, String text) {
        JsonObject plain = new JsonObject();
        plain.addProperty("mid", mid);
        plain.addProperty("ts", ts);
        plain.addProperty("text", text);
        return plain;
    }

    private static boolean tooLong(JsonObject plain) {
        return PushCrypto.paddedLength(plain.toString().getBytes(StandardCharsets.UTF_8).length) > MAX_PADDED_BYTES;
    }

    // ---- links ----

    /**
     * The reusable link of a public or hidden topic, or null when notifications are off, the topic is unknown or
     * restricted, or the server is not verified. {@code host} null leaves the address out. Reads credentials.yml.
     */
    public String publicTopicLink(String topicId, String host, int port) {
        NotifyConfig cfg = config.get();
        NotifyConfig.Topic topic = cfg.enabled ? cfg.find(topicId) : null;
        if (topic == null || topic.restricted()) {
            return null;
        }
        Ready ready = readyOrNull();
        if (ready == null) {
            return null;
        }
        return BackendClient.Https.DEFAULT_BASE_URL + "/n/t/" + ready.credentials.affiliationId + "/"
                + NotifyKeys.topicRef(ready.secret, topicId) + query(host, port)
                + topicFragment(ready.secret, topic);
    }

    /** A single-use personal link for this player, who is added to the personal list. */
    public CompletableFuture<LinkResult> personalLink(UUID uuid, String host, int port, String serverName) {
        return async(result -> {
            NotifyConfig cfg = config.get();
            if (!cfg.enabled || !cfg.personal) {
                result.complete(noLink(cfg.enabled ? "personal_disabled" : "disabled"));
                return;
            }
            int startedIn = generation;
            Ready ready = readyOrNull();
            if (ready == null) {
                result.complete(noLink("not_verified"));
                return;
            }
            String name = NotifyText.clean(serverName, MAX_SERVER_NAME_LENGTH);
            String fragment = "#k=" + NotifyKeys.b64url(NotifyKeys.playerKey(ready.secret, uuid))
                    + (name.isEmpty() ? "" : "&n=" + encode(name));
            LinkResult link = tokenLink(ready, NotifyKeys.playerRef(ready.secret, uuid), null,
                    query(host, port) + fragment);
            if (link.url != null) {
                synchronized (rotationLock) {
                    if (startedIn != generation) {
                        link = noLink("network"); // rotated meanwhile: ask again
                    } else {
                        personalList.add(uuid);
                    }
                }
                personalList.flush();
            }
            result.complete(link);
        }, noLink("disabled"), noLink("network"));
    }

    /** A single-use link to a restricted topic. The caller checks the player's permission first. */
    public CompletableFuture<LinkResult> restrictedLink(String topicId, String host, int port) {
        return async(result -> {
            NotifyConfig cfg = config.get();
            NotifyConfig.Topic topic = cfg.find(topicId);
            if (!cfg.enabled || topic == null || !topic.restricted()) {
                result.complete(noLink(!cfg.enabled ? "disabled"
                        : topic == null ? "unknown_topic" : "not_restricted"));
                return;
            }
            Ready ready = readyOrNull();
            if (ready == null) {
                result.complete(noLink("not_verified"));
                return;
            }
            result.complete(tokenLink(ready, null, NotifyKeys.topicRef(ready.secret, topicId),
                    query(host, port) + topicFragment(ready.secret, topic)));
        }, noLink("disabled"), noLink("network"));
    }

    private LinkResult tokenLink(Ready ready, String playerRef, String topicRef, String afterToken) {
        try {
            BackendClient.PersonalLinkResult answer = backend.personalLink(ready.credentials.affiliationId,
                    ready.credentials.key, playerRef, topicRef);
            return new LinkResult(BackendClient.Https.DEFAULT_BASE_URL + "/n/p/" + answer.token + afterToken, null);
        } catch (BackendClient.HttpException e) {
            logger.warning("[ChatCraft] could not get a notification link: " + describe(e));
            if (e.getStatus() == 401) {
                return noLink("not_verified");
            }
            return noLink(e.getStatus() >= 500 ? "network" : errorCode(e));
        } catch (IOException e) {
            logger.warning("[ChatCraft] could not get a notification link: network error");
            return noLink("network");
        }
    }

    private static LinkResult noLink(String errorCode) {
        return new LinkResult(null, errorCode);
    }

    private static String query(String host, int port) {
        if (host == null || host.isEmpty()) {
            return "";
        }
        return "?h=" + encode(host) + (port == Addresses.DEFAULT_PORT ? "" : "&p=" + port);
    }

    private static String topicFragment(byte[] secret, NotifyConfig.Topic topic) {
        return "#k=" + NotifyKeys.b64url(NotifyKeys.topicKey(secret, topic.id))
                + "&n=" + encode(topic.name)
                + (topic.description.isEmpty() ? "" : "&d=" + encode(topic.description))
                + "&m=" + topic.maxPerDay;
    }

    /** Percent-encoding of a link value (contract 3): a space is %20, never +. */
    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20").replace("*", "%2A");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- rotate ----

    /**
     * Replaces the notify secret: the backend forgets every subscription, then the personal list, the schedule and
     * the sent-message log are emptied and a heartbeat declares the new refs. Blocks: call it off the main thread.
     * Throws, changing nothing, when the server is not verified or the backend call fails; throws too when the new
     * secret cannot be saved (run it again). Never log the exception's message: it can quote the answer's body.
     */
    public void rotate() throws IOException {
        CredentialStore.Credentials creds = credentials.load();
        if (creds == null) {
            throw new IOException("not verified");
        }
        backend.rotate(creds.affiliationId, creds.key);
        synchronized (rotationLock) {
            generation++;
            credentials.saveNotifySecret(NotifyKeys.randomBytes(CredentialStore.NOTIFY_SECRET_LENGTH));
            personalList.clear();
            schedule.clear();
            midLog.clear();
        }
        flush();
        Runnable beat = heartbeat;
        if (beat != null) {
            beat.run();
        }
    }

    // ---- shared ----

    private static final class Ready {
        final CredentialStore.Credentials credentials;
        final byte[] secret;

        Ready(CredentialStore.Credentials credentials, byte[] secret) {
            this.credentials = credentials;
            this.secret = secret;
        }
    }

    /** Null when the server is not verified or has no notify secret yet. */
    private Ready ready() throws IOException {
        CredentialStore.Credentials creds = credentials.load();
        byte[] secret = creds == null ? null : credentials.loadNotifySecret();
        unreadableReported.set(false);
        return secret == null ? null : new Ready(creds, secret);
    }

    private Ready readyOrNull() {
        try {
            return ready();
        } catch (IOException e) {
            reportUnreadable(e);
            return null;
        }
    }

    private void reportUnreadable(IOException e) {
        if (unreadableReported.compareAndSet(false, true)) {
            // A CredentialStore message names the file and never a value.
            logger.warning("[ChatCraft] notifications unavailable, check credentials.yml: " + e.getMessage());
        }
    }

    private <T> CompletableFuture<T> async(Consumer<CompletableFuture<T>> work, T whenStopped, T whenFailed) {
        final CompletableFuture<T> result = new CompletableFuture<T>();
        if (stopped) {
            result.complete(whenStopped);
            return result;
        }
        try {
            scheduler.async(() -> {
                try {
                    work.accept(result);
                } catch (RuntimeException e) {
                    logger.warning("[ChatCraft] notification work failed: " + e.getClass().getSimpleName());
                    result.complete(whenFailed);
                }
            });
        } catch (RuntimeException e) {
            result.complete(whenStopped); // the server refuses new tasks while it disables the plugin
        }
        return result;
    }

    private void persistLater() {
        if (!stopped) {
            try {
                scheduler.async(this::flush);
                return;
            } catch (RuntimeException ignored) {
                // disabling: write now
            }
        }
        flush();
    }

    private static SendOutcome outcome(SendOutcome.Kind kind) {
        return new SendOutcome(kind, null);
    }

    /** The reason code for a 4xx answer; the backend's "disabled" reads as "off" to the owner. */
    private static String errorCode(BackendClient.HttpException e) {
        String error = e.getError();
        if (error == null) {
            return "http_" + e.getStatus();
        }
        return "disabled".equals(error) ? "off" : error;
    }

    private static String describe(BackendClient.HttpException e) {
        return "HTTP " + e.getStatus() + (e.getError() == null ? "" : " " + e.getError());
    }
}
