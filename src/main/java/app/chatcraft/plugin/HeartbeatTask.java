package app.chatcraft.plugin;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Sends the hourly heartbeat to {@code POST /owner/v1/heartbeat} with the
 * bearer credentials from the {@link CredentialStore}. The body contains
 * exactly the fields of the Contracts table ({@link BackendClient.HeartbeatBody}),
 * plus the notification topic declarations when notifications are on
 * — no player data is ever sent.
 *
 * <p>{@link #run()} performs one heartbeat and never throws: without stored
 * credentials it does nothing; a 401 is logged as "key rejected, run
 * /chatcraft verify again"; other HTTP/network errors are logged as warnings.
 * The key is never logged.</p>
 *
 * <p>{@link #start(Plugin)} schedules it async once shortly after enable and
 * then every {@value #PERIOD_MINUTES} minutes; the plugin also calls
 * {@link #run()} (async) right after a successful verification.</p>
 */
public class HeartbeatTask implements Runnable {

    /** Heartbeat period: 60 minutes, in server ticks (20 ticks = 1 s). */
    public static final long PERIOD_TICKS = 60L * 60L * 20L;
    /** First heartbeat one second after enable, so the server is listed promptly. */
    public static final long INITIAL_DELAY_TICKS = 20L;
    public static final int PERIOD_MINUTES = 60;
    static final String RELEASES_URL = "https://github.com/MatteCarra/ChatCraftPlugin/releases/latest";

    private final BackendClient backend;
    private final CredentialStore credentials;
    private final PluginConfig config;
    private final ServerFacts facts;
    private final Logger logger;
    private final Supplier<BackendClient.NotifyBlock> notifications;
    private final Supplier<Map<String, String>> directives;
    private volatile Consumer<BackendClient.NotifyStatus> notifyListener;

    private volatile BackendClient.HeartbeatResult lastResult;
    private volatile String lastError;
    private volatile long lastRunAtMillis = -1L;
    /** The newest version already announced, so the hourly heartbeat does not repeat the notice. */
    private volatile String announcedPlugin;

    /** {@code notifications} gives the block to declare, or null for none; see {@link #notifications}. */
    public HeartbeatTask(BackendClient backend, CredentialStore credentials, PluginConfig config, ServerFacts facts,
                         Logger logger, Supplier<BackendClient.NotifyBlock> notifications) {
        this(backend, credentials, config, facts, logger, notifications, () -> null);
    }

    /**
     * {@code notifications} gives the block to declare, or null for none; {@code directives} gives the
     * directives map to declare (e.g. {@code join_announcement}), or null/empty for none.
     */
    public HeartbeatTask(BackendClient backend, CredentialStore credentials, PluginConfig config, ServerFacts facts,
                         Logger logger, Supplier<BackendClient.NotifyBlock> notifications,
                         Supplier<Map<String, String>> directives) {
        if (backend == null || credentials == null || config == null || facts == null || logger == null
                || notifications == null || directives == null) {
            throw new IllegalArgumentException(
                    "backend, credentials, config, facts, logger, notifications and directives are required");
        }
        this.backend = backend;
        this.credentials = credentials;
        this.config = config;
        this.facts = facts;
        this.logger = logger;
        this.notifications = notifications;
        this.directives = directives;
    }

    /**
     * The {@code notifications} block of the configured topics (contract 4.9): refs, caps and flags only. Null,
     * which leaves it out of the heartbeat, when notifications are disabled or there is no usable notify secret.
     */
    static Supplier<BackendClient.NotifyBlock> notifications(final CredentialStore credentials,
                                                             final NotifyConfig config, final Logger logger) {
        return () -> {
            if (!config.enabled) {
                return null;
            }
            byte[] secret;
            try {
                secret = credentials.loadNotifySecret();
            } catch (IOException e) {
                logger.warning("[ChatCraft] notifications left out of the heartbeat, check credentials.yml: "
                        + e.getMessage());
                return null;
            }
            if (secret == null) {
                return null;
            }
            BackendClient.NotifyBlock block = new BackendClient.NotifyBlock();
            block.personal = config.personal;
            for (NotifyConfig.Topic topic : config.topics) {
                BackendClient.TopicDecl decl = new BackendClient.TopicDecl();
                decl.ref = NotifyKeys.topicRef(secret, topic.id);
                decl.maxPerDay = topic.maxPerDay;
                decl.restricted = topic.restricted();
                block.topics.add(decl);
            }
            return block;
        };
    }

    /** Called on the heartbeat's thread after each heartbeat whose answer carried a notification status. */
    public void setNotifyListener(Consumer<BackendClient.NotifyStatus> listener) {
        this.notifyListener = listener;
    }

    /** Schedules {@link #run()} async: once after {@link #INITIAL_DELAY_TICKS}, then every {@link #PERIOD_TICKS}. */
    public void start(Plugin plugin) {
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this, INITIAL_DELAY_TICKS, PERIOD_TICKS);
    }

    /** Runs one heartbeat right now on the calling thread; schedule async via {@link #start(Plugin)} or the Bukkit scheduler. */
    @Override
    public synchronized void run() {
        CredentialStore.Credentials creds;
        try {
            creds = credentials.load();
        } catch (IOException e) {
            logger.warning("[ChatCraft] could not read credentials.yml (" + e.getMessage() + ") - heartbeat skipped");
            return;
        }
        lastRunAtMillis = System.currentTimeMillis();
        if (creds == null) {
            // Not verified yet: send nothing at all (no credentials, no request).
            logger.info("[ChatCraft] not verified yet - no heartbeat sent (run /chatcraft verify)");
            return;
        }
        BackendClient.HeartbeatBody body = new BackendClient.HeartbeatBody();
        body.name = facts.nameOr(""); // no name: an empty one, and the server is not listed
        body.languages = config.getLanguages();
        body.listing = config.isListing();
        body.premium = facts.premium();
        body.gameVersion = facts.gameVersion();
        body.pluginVersion = facts.pluginVersion();
        body.voteLinks = config.getVoteLinks();
        body.notifications = notifications.get();
        body.directives = directives.get();
        try {
            BackendClient.HeartbeatResult r = backend.heartbeat(creds.affiliationId, creds.key, body);
            lastResult = r;
            lastError = null;
            logger.info("[ChatCraft] heartbeat sent - listed=" + r.listed + ", disabled=" + r.disabled);
            announceUpdate(r.latestPlugin);
            tellListener(r.notifications);
        } catch (BackendClient.HttpException e) {
            // Never log e.getMessage() here in a way that could echo the key: the
            // key travels in the Authorization header, not the URL, but we only
            // log the status code to be safe.
            lastResult = null;
            lastError = "HTTP " + e.getStatus();
            if (e.getStatus() == 401) {
                logger.warning("[ChatCraft] key rejected, run /chatcraft verify again");
            } else {
                logger.warning("[ChatCraft] heartbeat failed with HTTP " + e.getStatus());
            }
        } catch (IOException e) {
            lastResult = null;
            lastError = "network error";
            logger.warning("[ChatCraft] heartbeat failed: network error while contacting ChatCraft");
        }
    }

    private void announceUpdate(String latest) {
        if (latest == null || latest.equals(announcedPlugin) || !Versions.isNewer(latest, facts.pluginVersion())) {
            return;
        }
        announcedPlugin = latest;
        logger.info("[ChatCraft] A newer ChatCraft plugin is available: " + latest + " (this server runs "
                + facts.pluginVersion() + "). " + RELEASES_URL);
    }

    /** Version of this plugin. */
    public String pluginVersion() {
        return facts.pluginVersion();
    }

    /** The newest version the last heartbeat reported when it is newer than this plugin, else null. */
    public String updateAvailable() {
        BackendClient.HeartbeatResult result = lastResult;
        String latest = result == null ? null : result.latestPlugin;
        return Versions.isNewer(latest, facts.pluginVersion()) ? latest : null;
    }

    private void tellListener(BackendClient.NotifyStatus status) {
        Consumer<BackendClient.NotifyStatus> listener = notifyListener;
        if (listener == null || status == null) {
            return;
        }
        try {
            listener.accept(status);
        } catch (RuntimeException e) {
            logger.warning("[ChatCraft] could not handle the notification status: " + e);
        }
    }

    /** The notification status of the last heartbeat, or null when it failed, carried none or never ran. */
    public BackendClient.NotifyStatus lastNotifyStatus() {
        BackendClient.HeartbeatResult result = lastResult;
        return result == null ? null : result.notifications;
    }

    /** True when credentials are stored, i.e. this server completed verification. */
    public boolean isVerified() {
        try {
            return credentials.load() != null;
        } catch (IOException e) {
            logger.warning("[ChatCraft] could not read credentials.yml (" + e.getMessage() + ")");
            return false;
        }
    }

    /** Result of the last successful heartbeat, or null when none succeeded yet. */
    public BackendClient.HeartbeatResult getLastResult() {
        return lastResult;
    }

    /** "HTTP &lt;status&gt;" or "network error" when the last heartbeat failed, null when it succeeded or never ran. */
    public String getLastError() {
        return lastError;
    }

    /** Epoch millis of the last heartbeat attempt, or -1 when none ran yet. */
    public long getLastRunAtMillis() {
        return lastRunAtMillis;
    }
}
