package app.chatcraft.plugin;

import app.chatcraft.plugin.api.ChatCraftNotifications;
import app.chatcraft.plugin.api.NotifyOptions;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.logging.Logger;

/** The Bukkit service behind {@link ChatCraftNotifications}, over {@link NotifyService}. */
class NotifyApi implements ChatCraftNotifications {

    private final NotifyService service;
    private final Logger logger;
    private volatile BiConsumer<Player, String> offerHandler;

    NotifyApi(NotifyService service, Logger logger) {
        this.service = service;
        this.logger = logger;
    }

    /** The command layer owns the link issuing rules and the chat messages of an offer. */
    void setOfferHandler(BiConsumer<Player, String> offerHandler) {
        this.offerHandler = offerHandler;
    }

    @Override
    public void notifyTopic(String topicId, String text) {
        service.sendTopic(topicId, text);
    }

    @Override
    public void notifyPlayer(UUID player, String text) {
        notifyPlayer(player, text, NotifyOptions.defaults());
    }

    @Override
    public void notifyPlayer(UUID player, String text, NotifyOptions options) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(options, "options");
        service.sendPlayer(player, text, options.isAlways());
    }

    @Override
    public void notifyPlayerAt(UUID player, String text, Instant when) {
        notifyPlayerAt(player, text, when, null);
    }

    @Override
    public void notifyPlayerAt(UUID player, String text, Instant when, String key) {
        Objects.requireNonNull(player, "player");
        service.schedulePlayer(player, text, when.getEpochSecond(), key);
    }

    @Override
    public void offerSubscription(Player player, String topicIdOrPersonal) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(topicIdOrPersonal, "topicIdOrPersonal");
        BiConsumer<Player, String> handler = offerHandler;
        if (handler == null) {
            logger.warning("[ChatCraft] offerSubscription is not available");
            return;
        }
        handler.accept(player, topicIdOrPersonal);
    }
}
