package app.chatcraft.plugin;

import com.google.gson.JsonObject;

import java.util.Collections;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Resolves the effective server directives sent to ChatCraft clients and heartbeats.
 * Precedence for {@code join-announcement}: {@code config.yml} if explicitly set, else {@code directives.yml},
 * else {@code false} (off).
 */
class DirectivesState {

    static final String CONFIG_KEY_JOIN_ANNOUNCEMENT = "directives.join-announcement";

    private final Supplier<Boolean> configValue;
    private final DirectivesFile file;

    DirectivesState(Supplier<Boolean> configValue, DirectivesFile file) {
        this.configValue = configValue;
        this.file = file;
    }

    /**
     * Reads {@code directives.join-announcement} from {@link PluginConfig.ConfigSource} without Bukkit's
     * {@code getBoolean} default-false trap: returns {@code null} when absent or non-boolean.
     */
    static Boolean readJoinAnnouncement(PluginConfig.ConfigSource source) {
        Object raw = source.get(CONFIG_KEY_JOIN_ANNOUNCEMENT);
        return raw instanceof Boolean ? (Boolean) raw : null;
    }

    boolean joinAnnouncementEnabled() {
        Boolean fromConfig = configValue.get();
        if (fromConfig != null) {
            return fromConfig.booleanValue();
        }
        Boolean fromFile = file.loadJoinAnnouncement();
        return fromFile != null && fromFile.booleanValue();
    }

    /** {@code "config"}, {@code "command"}, or {@code "default"}. */
    String joinAnnouncementSource() {
        if (configValue.get() != null) {
            return "config";
        }
        return file.loadJoinAnnouncement() != null ? "command" : "default";
    }

    /** Plugin-channel JSON payload: {@code {"v":1,"directives":{"join_announcement":"off"|"on"}}}. */
    String wirePayloadJson() {
        JsonObject directives = new JsonObject();
        directives.addProperty("join_announcement", joinAnnouncementEnabled() ? "on" : "off");
        JsonObject root = new JsonObject();
        root.addProperty("v", 1);
        root.add("directives", directives);
        return root.toString();
    }

    /** Heartbeat directives map: {@code {"join_announcement": "on"|"off"}}. */
    Map<String, String> heartbeatDirectives() {
        return Collections.singletonMap("join_announcement", joinAnnouncementEnabled() ? "on" : "off");
    }

    /** Formatted summary for {@code /chatcraft status} and {@code /chatcraft directives}. */
    String statusText() {
        return (joinAnnouncementEnabled() ? "on" : "off") + " (" + joinAnnouncementSource() + ")";
    }
}
