package app.chatcraft.plugin;

import app.chatcraft.plugin.api.NotificationOpenedEvent;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * The "opened" echo of server notifications (docs/shared/notifications/CONTRACT.md section 9): an app that joined
 * because its user tapped a notification sends {@code {"t":"opened","mid":...}} on {@code chatcraft:notify}
 * ({@code CC|Notify} below 1.13), and a {@link NotificationOpenedEvent} is fired. There is never an answer.
 *
 * <p>Any client can send anything here, so everything that does not name a notification this server sent is
 * ignored silently, as is a personal notification's id from anyone but its recipient and more than
 * {@value #MAX_PER_MINUTE} messages per player per minute. Bukkit calls it on the main thread.</p>
 */
public class NotifyChannelListener implements PluginMessageListener {

    public static final String MODERN_CHANNEL = "chatcraft:notify";
    public static final String LEGACY_CHANNEL = "CC|Notify";

    private static final int MAX_BYTES = 32_000;
    static final int MAX_PER_MINUTE = 3;
    private static final long WINDOW_SECONDS = 60;
    private static final Pattern MID = Pattern.compile("[A-Za-z0-9_-]{22}");

    private final String channel;
    private final Function<String, MidLog.Entry> sent;
    private final Consumer<NotificationOpenedEvent> events;
    private final LongSupplier clockSeconds;
    private final Logger logger;
    /** When each player's messages of the last minute arrived. Kept across a rejoin. */
    private final Map<UUID, ArrayDeque<Long>> recent = new HashMap<UUID, ArrayDeque<Long>>();

    /**
     * @param sent   the notification of a mid, or null ({@link NotifyService#openedMid})
     * @param events where the event is fired (the plugin manager)
     */
    public NotifyChannelListener(String channel, Function<String, MidLog.Entry> sent,
                                 Consumer<NotificationOpenedEvent> events, LongSupplier clockSeconds, Logger logger) {
        this.channel = channel;
        this.sent = sent;
        this.events = events;
        this.clockSeconds = clockSeconds;
        this.logger = logger;
    }

    /** The same version boundary as the staff channel. */
    public static String channelNameFor(String bukkitVersion) {
        return VerifyChannelListener.isModernChannel(bukkitVersion) ? MODERN_CHANNEL : LEGACY_CHANNEL;
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!this.channel.equals(channel)) {
            return;
        }
        try {
            UUID uuid = player.getUniqueId();
            if (!allow(uuid) || message == null || message.length > MAX_BYTES) {
                return;
            }
            String mid = openedMid(message);
            MidLog.Entry entry = mid == null ? null : sent.apply(mid);
            if (entry == null || ("player".equals(entry.kind) && !uuid.equals(entry.uuid))) {
                return;
            }
            events.accept(new NotificationOpenedEvent(player, mid, entry.kind, entry.topicId));
        } catch (RuntimeException e) {
            // Only the type: a message could quote what the client sent.
            logger.warning("[ChatCraft] could not handle an opened notification: " + e.getClass().getSimpleName());
        }
    }

    /** The mid of a well-formed "opened" message, else null. */
    private static String openedMid(byte[] message) {
        try {
            JsonElement json = new JsonParser().parse(new String(message, StandardCharsets.UTF_8));
            if (!json.isJsonObject()) {
                return null;
            }
            JsonObject object = json.getAsJsonObject();
            if (!"opened".equals(string(object, "t"))) {
                return null;
            }
            String mid = string(object, "mid");
            return mid != null && MID.matcher(mid).matches() ? mid : null;
        } catch (RuntimeException | StackOverflowError malformed) { // deep nesting overflows some Gson versions
            return null;
        }
    }

    private static String string(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    private boolean allow(UUID uuid) {
        long now = clockSeconds.getAsLong();
        // Forget what is older than a minute, so the map only holds the players who sent something in it.
        for (Iterator<ArrayDeque<Long>> it = recent.values().iterator(); it.hasNext(); ) {
            ArrayDeque<Long> times = it.next();
            while (!times.isEmpty() && now - times.peekFirst() >= WINDOW_SECONDS) {
                times.pollFirst();
            }
            if (times.isEmpty()) {
                it.remove();
            }
        }
        ArrayDeque<Long> times = recent.get(uuid);
        if (times == null) {
            times = new ArrayDeque<Long>();
            recent.put(uuid, times);
        }
        if (times.size() >= MAX_PER_MINUTE) {
            return false;
        }
        times.addLast(now);
        return true;
    }
}
