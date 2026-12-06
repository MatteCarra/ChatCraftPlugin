package app.chatcraft.plugin;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * {@link ServerFacts} backed by the running Bukkit server:
 * name from config.yml {@code name} or the one saved by {@code /chatcraft name} (never the motd),
 * premium from {@code Bukkit.getOnlineMode()} and the {@link PremiumDetector}, gameVersion from
 * {@code Bukkit.getBukkitVersion()} (prefix before {@code '-'}), pluginVersion
 * from the plugin description.
 */
public class BukkitServerFacts implements ServerFacts {

    private final Plugin plugin;
    private final PremiumDetector premium;
    private final ServerNameFile nameFile;
    private final Supplier<String> configuredName;
    private final Logger logger;
    /** The invalid config name already warned about, so the hourly heartbeat does not repeat the warning. */
    private volatile String warnedConfigName;

    BukkitServerFacts(Plugin plugin, PremiumDetector premium, ServerNameFile nameFile) {
        this(plugin, premium, nameFile, () -> plugin.getConfig().getString("name"), plugin.getLogger());
    }

    BukkitServerFacts(Plugin plugin, PremiumDetector premium, ServerNameFile nameFile,
                      Supplier<String> configuredName, Logger logger) {
        this.plugin = plugin;
        this.premium = premium;
        this.nameFile = nameFile;
        this.configuredName = configuredName;
        this.logger = logger;
    }

    @Override
    public String name() {
        String configured = configuredName.get();
        if (configured != null && !configured.trim().isEmpty()) {
            ServerNameRule.Result r = ServerNameRule.check(configured.trim());
            if (r.ok()) {
                return r.name;
            }
            if (!configured.equals(warnedConfigName)) {
                warnedConfigName = configured;
                logger.warning("[ChatCraft] the 'name' in config.yml is not valid (" + r.reason
                        + ") and is ignored. Fix it, or remove it and run /chatcraft name <text>.");
            }
        }
        return nameFile.load();
    }

    /** Where the current name comes from: {@code "config"}, {@code "command"}, or null when there is none. */
    public String nameSource() {
        String configured = configuredName.get();
        if (configured != null && ServerNameRule.check(configured.trim()).ok()) {
            return "config";
        }
        return nameFile.load() != null ? "command" : null;
    }

    @Override
    public boolean premium() {
        return premium.premium(Bukkit.getOnlineMode());
    }

    @Override
    public String gameVersion() {
        String v = Bukkit.getBukkitVersion();
        if (v == null) {
            return "unknown";
        }
        String prefix = v.split("-", 2)[0].trim();
        return prefix.isEmpty() ? v : prefix;
    }

    @Override
    public String pluginVersion() {
        String v = plugin.getDescription().getVersion();
        return v == null ? "unknown" : v;
    }
}
