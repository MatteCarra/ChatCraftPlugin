package app.chatcraft.plugin.api;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * A player joined by tapping one of this server's notifications. Fired on the main thread. It proves nothing (any
 * client can send it for a topic notification): never reward it.
 */
public class NotificationOpenedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final String mid;
    private final String kind;
    private final String topicId;

    public NotificationOpenedEvent(Player player, String mid, String kind, String topicId) {
        this.player = player;
        this.mid = mid;
        this.kind = kind;
        this.topicId = topicId;
    }

    public Player getPlayer() {
        return player;
    }

    /** The id of the notification that was tapped. */
    public String getMid() {
        return mid;
    }

    /** {@code "topic"} or {@code "player"}. */
    public String getKind() {
        return kind;
    }

    /** The topic's config id; null for {@code "player"}. */
    public String getTopicId() {
        return topicId;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
