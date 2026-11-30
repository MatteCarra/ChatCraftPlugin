package app.chatcraft.plugin.api;

import org.bukkit.entity.Player;

import java.time.Instant;
import java.util.UUID;

/**
 * Phone notifications for other plugins, registered with Bukkit's services manager:
 *
 * <pre>
 * ChatCraftNotifications chatCraft = Bukkit.getServicesManager().load(ChatCraftNotifications.class);
 * </pre>
 *
 * <p>Every call is fire-and-forget: it returns at once, may be made from any thread and reports nothing about
 * subscribers. A notification that cannot be sent (notifications off, unknown topic, a player who never asked
 * for personal notifications, empty text, a limit reached) is dropped. Text is plain, at most 200 characters
 * (longer text is cut).</p>
 */
public interface ChatCraftNotifications {

    /** Notifies the subscribers of a topic of config.yml. */
    void notifyTopic(String topicId, String text);

    /** Notifies one player's phones; same as {@link NotifyOptions#defaults()}. */
    void notifyPlayer(UUID player, String text);

    /** Notifies one player's phones. */
    void notifyPlayer(UUID player, String text, NotifyOptions options);

    /**
     * Notifies one player's phones at {@code when}. The plugin keeps it across restarts, at most 5 per player
     * (the oldest is dropped).
     */
    void notifyPlayerAt(UUID player, String text, Instant when);

    /** As above; replaces a still waiting notification of this player with the same {@code key}. */
    void notifyPlayerAt(UUID player, String text, Instant when, String key);

    /**
     * Offers the player in chat to subscribe on their phone, to a topic id or to {@code "personal"}. Nothing is shown
     * when there is nothing to offer: a restricted topic the player may not see, or, for a player with an
     * offline-mode UUID, a personal or restricted link before a login plugin (AuthMe) confirms the login.
     */
    void offerSubscription(Player player, String topicIdOrPersonal);
}
