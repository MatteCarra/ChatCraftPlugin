package app.chatcraft.plugin;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.logging.Logger;

/**
 * {@code notify-state.yml}: what the server remembers across restarts, the last notified pause or off state
 * ({@code state}, {@code until}; {@link NotifyNotices}) and the last premium result ({@code premium};
 * {@link PremiumDetector}). Every write replaces the whole file, so the plugin holds exactly one instance and
 * all keys go through it. Thread-safe; changes are written by {@link #flush()}.
 */
class NotifyStateFile extends NotifyDataFile {

    private String state;
    private Long until;
    private Boolean premium;

    NotifyStateFile(File file, Logger logger) {
        super(file, logger);
        YamlConfiguration saved = read();
        state = saved.getString("state");
        Object savedUntil = saved.get("until");
        until = savedUntil instanceof Number ? ((Number) savedUntil).longValue() : null;
        Object savedPremium = saved.get("premium");
        premium = savedPremium instanceof Boolean ? (Boolean) savedPremium : null;
    }

    /** The last notification state seen; null until one was. */
    synchronized String state() {
        return state;
    }

    /** The end of a pause, else null. */
    synchronized Long until() {
        return until;
    }

    synchronized void setNotice(String state, Long until) {
        this.state = state;
        this.until = until;
        dirty = true;
    }

    /** The last premium result of the joins; null until there was one. */
    synchronized Boolean premium() {
        return premium;
    }

    synchronized void setPremium(boolean premium) {
        this.premium = premium;
        dirty = true;
    }

    @Override
    void write(YamlConfiguration yaml) {
        yaml.set("state", state);
        yaml.set("until", until);
        yaml.set("premium", premium);
    }
}
