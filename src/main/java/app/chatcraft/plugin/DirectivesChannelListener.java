package app.chatcraft.plugin;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.nio.charset.StandardCharsets;
import java.util.Collection;

/**
 * In-protocol directives channel ({@code chatcraft:directives} on Minecraft 1.13+,
 * {@code CC|Directives} below). Pushes the server's current directives JSON payload to
 * ChatCraft clients when they register the channel, when they send {@code {"t":"hello","v":1}},
 * and whenever an admin toggles a directive via {@code /chatcraft directives}.
 *
 * <p>Works without server verification and never inspects or intercepts player chat.</p>
 */
public class DirectivesChannelListener implements PluginMessageListener, Listener {

    public static final String MODERN_CHANNEL = "chatcraft:directives";
    public static final String LEGACY_CHANNEL = "CC|Directives";

    private static final int MAX_BYTES = 1024;

    private final Plugin plugin;
    private final DirectivesState state;
    private final String channel;

    DirectivesChannelListener(Plugin plugin, DirectivesState state, String channel) {
        this.plugin = plugin;
        this.state = state;
        this.channel = channel;
    }

    /** Namespaced channel from Minecraft 1.13 up, legacy below (same boundary as the verify channel). */
    public static String channelNameFor(String bukkitVersion) {
        return VerifyChannelListener.isModernChannel(bukkitVersion) ? MODERN_CHANNEL : LEGACY_CHANNEL;
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!this.channel.equals(channel) || player == null) {
            return;
        }
        if (!isHelloPayload(message)) {
            return;
        }
        send(player, payloadBytes());
    }

    @EventHandler
    public void onRegisterChannel(PlayerRegisterChannelEvent event) {
        if (channel.equals(event.getChannel())) {
            send(event.getPlayer(), payloadBytes());
        }
    }

    /** Sends the current directives payload to every online player listening on the directives channel. */
    public void broadcast(Collection<? extends Player> players) {
        byte[] payload = payloadBytes();
        for (Player player : players) {
            if (player != null && player.getListeningPluginChannels().contains(channel)) {
                send(player, payload);
            }
        }
    }

    /** True when {@code message} is a UTF-8 JSON object with {@code "t":"hello"} and {@code "v":1} within {@value #MAX_BYTES} bytes. */
    static boolean isHelloPayload(byte[] message) {
        if (message == null || message.length == 0 || message.length > MAX_BYTES) {
            return false;
        }
        try {
            JsonElement element = new JsonParser().parse(new String(message, StandardCharsets.UTF_8));
            if (element == null || !element.isJsonObject()) {
                return false;
            }
            JsonObject obj = element.getAsJsonObject();
            JsonElement t = obj.get("t");
            if (t == null || !t.isJsonPrimitive() || !t.getAsJsonPrimitive().isString()
                    || !"hello".equals(t.getAsString())) {
                return false;
            }
            JsonElement v = obj.get("v");
            if (v == null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber()) {
                return false;
            }
            return v.getAsJsonPrimitive().getAsDouble() == 1.0;
        } catch (RuntimeException | StackOverflowError malformed) {
            return false;
        }
    }

    private byte[] payloadBytes() {
        return state.wirePayloadJson().getBytes(StandardCharsets.UTF_8);
    }

    private void send(Player player, byte[] payload) {
        player.sendPluginMessage(plugin, channel, payload);
    }
}
