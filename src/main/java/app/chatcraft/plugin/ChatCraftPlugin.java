package app.chatcraft.plugin;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * ChatCraft owner-program plugin. Stage 1 scaffold: loads the config and
 * prepares the backend client; verification and heartbeat are wired in P2/P3.
 */
public class ChatCraftPlugin extends JavaPlugin {

    private PluginConfig pluginConfig;
    private BackendClient backendClient;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        pluginConfig = new PluginConfig(new BukkitConfigSource(getConfig()), getLogger());
        backendClient = new BackendClient.Https();
        getLogger().info("ChatCraft enabled (listing=" + pluginConfig.isListing()
                + ", languages=" + pluginConfig.getLanguages() + ")");
    }

    public PluginConfig getPluginConfig() {
        return pluginConfig;
    }

    public BackendClient getBackendClient() {
        return backendClient;
    }

    /** Adapts Bukkit's FileConfiguration to {@link PluginConfig.ConfigSource}. */
    private static class BukkitConfigSource implements PluginConfig.ConfigSource {
        private final FileConfiguration config;

        BukkitConfigSource(FileConfiguration config) {
            this.config = config;
        }

        @Override
        public Object get(String path) {
            return config.get(path);
        }
    }
}
