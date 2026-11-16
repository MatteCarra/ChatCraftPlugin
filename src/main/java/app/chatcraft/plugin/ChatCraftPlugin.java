package app.chatcraft.plugin;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.time.Clock;

/**
 * ChatCraft owner-program plugin. Stage 1: loads the config, prepares the
 * backend client, and wires the verification command plus the app-to-plugin
 * verify channel (P2); the heartbeat task and /chatcraft status are wired
 * here (P3).
 */
public class ChatCraftPlugin extends JavaPlugin {

    private PluginConfig pluginConfig;
    private BackendClient backendClient;
    private VerificationService verificationService;
    private HeartbeatTask heartbeatTask;
    private String verifyChannel;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        pluginConfig = new PluginConfig(new BukkitConfigSource(getConfig()), getLogger());
        backendClient = new BackendClient.Https();
        CredentialStore credentials = new FileCredentialStore(
                new File(getDataFolder(), "credentials.yml"), getLogger());
        verificationService = new VerificationService(backendClient, Clock.systemUTC(), credentials);

        // P3: heartbeat - async once shortly after enable, then hourly; also
        // right after a successful verification (see the listener below).
        heartbeatTask = new HeartbeatTask(backendClient, credentials, pluginConfig,
                new BukkitServerFacts(this), getLogger());
        heartbeatTask.start(this);

        final VerifyCommand verifyCommand = new VerifyCommand(this, pluginConfig, verificationService);
        final StatusCommand statusCommand = new StatusCommand(heartbeatTask);
        if (getCommand("chatcraft") != null) {
            getCommand("chatcraft").setExecutor(new CommandExecutor() {
                @Override
                public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
                    if (args.length > 0 && args[0].equalsIgnoreCase("status")) {
                        return statusCommand.onCommand(sender, command, label, args);
                    }
                    return verifyCommand.onCommand(sender, command, label, args);
                }
            });
        } else {
            getLogger().severe("command 'chatcraft' missing from plugin.yml - /chatcraft verify and /chatcraft status will not work");
        }

        verifyChannel = VerifyChannelListener.channelNameFor(Bukkit.getBukkitVersion());
        getServer().getMessenger().registerIncomingPluginChannel(
                this, verifyChannel, new VerifyChannelListener(verificationService, getLogger(), verifyChannel,
                        new Runnable() {
                            @Override
                            public void run() {
                                // Heartbeat right after a successful verification, async.
                                Bukkit.getScheduler().runTaskAsynchronously(ChatCraftPlugin.this, heartbeatTask);
                            }
                        }));

        getLogger().info("ChatCraft enabled (listing=" + pluginConfig.isListing()
                + ", languages=" + pluginConfig.getLanguages()
                + ", verify channel '" + verifyChannel + "')");
    }

    @Override
    public void onDisable() {
        if (verifyChannel != null) {
            getServer().getMessenger().unregisterIncomingPluginChannel(this, verifyChannel);
        }
    }

    public PluginConfig getPluginConfig() {
        return pluginConfig;
    }

    public BackendClient getBackendClient() {
        return backendClient;
    }

    public VerificationService getVerificationService() {
        return verificationService;
    }

    public HeartbeatTask getHeartbeatTask() {
        return heartbeatTask;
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
