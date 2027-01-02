package app.chatcraft.plugin;

import app.chatcraft.plugin.api.ChatCraftNotifications;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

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
    private StaffService staffService;
    private String staffChannel;
    private java.util.concurrent.ExecutorService pushExecutor;
    private NotifyService notifyService;
    private NotifyApi notifyApi;
    private String notifyChannel;
    private String directivesChannel;
    /** The only instance: it owns notify-state.yml. */
    private NotifyStateFile notifyState;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        pluginConfig = new PluginConfig(new BukkitConfigSource(getConfig()), getLogger());
        backendClient = new BackendClient.Https();
        CredentialStore credentials = new FileCredentialStore(
                new File(getDataFolder(), "credentials.yml"), getLogger());
        verificationService = new VerificationService(backendClient, Clock.systemUTC(), credentials);

        // Before the heartbeat starts: it declares notifications only once the secret exists.
        try {
            NotifySecretBootstrap.ensure(credentials, pluginConfig.getNotifications());
        } catch (java.io.IOException e) {
            getLogger().warning("[ChatCraft] could not prepare the notify secret, check credentials.yml: "
                    + e.getMessage());
        }

        notifyState = new NotifyStateFile(new File(getDataFolder(), "notify-state.yml"), getLogger());
        final ServerNameFile serverNameFile = new ServerNameFile(new File(getDataFolder(), "server-name.yml"), getLogger());
        final BukkitServerFacts serverFacts = new BukkitServerFacts(this, startPremiumDetector(), serverNameFile);
        final DirectivesFile directivesFile = new DirectivesFile(new File(getDataFolder(), "directives.yml"), getLogger());
        final DirectivesState directivesState = new DirectivesState(
                () -> DirectivesState.readJoinAnnouncement(new BukkitConfigSource(getConfig())), directivesFile);

        // P3: heartbeat - async once shortly after enable, then hourly; also
        // right after a successful verification (see the listener below).
        heartbeatTask = new HeartbeatTask(backendClient, credentials, pluginConfig,
                serverFacts, getLogger(),
                HeartbeatTask.notifications(credentials, pluginConfig.getNotifications(), getLogger()),
                directivesState::heartbeatDirectives);
        heartbeatTask.start(this);
        startNotifications(credentials);

        // Stage 2: staff toolkit - registry, enrolment service, staff channel, /chatcraft staff
        StaffConfig staffConfig = new StaffConfig(getConfig(), getLogger());
        StaffRegistry staffRegistry = new StaffRegistry(new File(getDataFolder(), "staff.json"));
        staffRegistry.pruneStale(Instant.now());
        TokenIssuer tokenIssuer = new TokenIssuer(Clock.systemUTC());
        staffService = new StaffService(staffRegistry, staffConfig, tokenIssuer, Clock.systemUTC(),
                () -> java.util.Collections.emptyList()); // AlertService (P6) replaces this supplier
        final StaffCommand staffCommand = new StaffCommand(this, pluginConfig, staffService, Clock.systemUTC());

        // Stage 2 alerts: push client (signed relay route) + alert service, wired into the staff service
        PushKeyStore pushKeys = new PushKeyStore(new File(getDataFolder(), "push-key.der"), getLogger());
        PushClient pushClient = new PushClient(new PushClient.Http(), pushKeys, Clock.systemUTC(), getLogger(),
                System.getProperty(PushClient.BASE_URL_PROPERTY, PushClient.DEFAULT_BASE_URL));
        Addresses.Address pushAddress = pluginConfig.getAddress() != null ? pluginConfig.getAddress()
                : new Addresses.Address(Bukkit.getIp() == null || Bukkit.getIp().isEmpty() ? "localhost" : Bukkit.getIp(), Bukkit.getPort());
        final String staffChannelName = StaffChannelListener.channelNameFor(Bukkit.getBukkitVersion());
        pushExecutor = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread th = new Thread(r, "ChatCraft-push");
            th.setDaemon(true);
            return th;
        });
        AlertService alertService = new AlertService(staffRegistry, pushClient,
                (player, msg) -> {
                    Player pl = Bukkit.getPlayer(player);
                    if (pl != null) {
                        pl.sendPluginMessage(ChatCraftPlugin.this, staffChannelName,
                                msg.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                },
                serverFacts, pushAddress, staffConfig, Clock.systemUTC(),
                new AlertService.PermissionCheck() {
                    @Override public boolean isOnlineWithPermission(UUID player) {
                        Player pl = Bukkit.getPlayer(player);
                        return pl != null && pl.hasPermission(CommandAuth.STAFF);
                    }
                    @Override public boolean isOnline(UUID player) {
                        return Bukkit.getPlayer(player) != null;
                    }
                },
                name -> {
                    Player pl = Bukkit.getPlayerExact(name);
                    return pl != null ? pl.getName() : null;
                },
                pushExecutor);
        staffService.setRecentAlerts(alertService::recent);
        final AlertCommand alertCommand = new AlertCommand(alertService);
        startNotifyNotices(alertService);
        if (getCommand("report") != null) {
            getCommand("report").setExecutor(new ReportCommand(alertService));
        }

        final VerifyCommand verifyCommand = new VerifyCommand(this, pluginConfig, verificationService);
        final Executor async = task -> Bukkit.getScheduler().runTaskAsynchronously(this, task);
        final Executor mainThread = this::runOnMainThread;
        final NameReminder nameReminder = new NameReminder(pluginConfig::isListing, serverFacts::name,
                serverFacts::nameSource);
        final StatusCommand statusCommand = new StatusCommand(heartbeatTask, pluginConfig::getNotifications,
                credentials, async, mainThread, nameReminder, directivesState);

        // Server notifications: commands, and the offers other plugins make through the API.
        final SubscribeCommand subscribeCommand = new SubscribeCommand(notifyService,
                pluginConfig::getNotifications, pluginConfig::getAddress,
                () -> serverFacts.nameOr(pluginConfig.getAddress() == null ? "this server" : pluginConfig.getAddress().host),
                heartbeatTask::isVerified, heartbeatTask::lastNotifyStatus, new LoginCheck(), mainThread,
                getLogger());
        notifyApi.setOfferHandler(subscribeCommand::offer);
        final NotifyCommand notifyCommand = new NotifyCommand(notifyService, pluginConfig::getNotifications,
                pluginConfig::getAddress, heartbeatTask::isVerified, ChatCraftPlugin::findPlayer, async, mainThread,
                () -> System.currentTimeMillis() / 1000, getLogger());
        final AppealCommand appealCommand = new AppealCommand(backendClient, credentials, async, mainThread,
                getLogger());
        final NameCommand nameCommand = new NameCommand(serverFacts::name,
                serverFacts::nameSource, serverNameFile,
                () -> Bukkit.getScheduler().runTaskAsynchronously(this, heartbeatTask));
        directivesChannel = DirectivesChannelListener.channelNameFor(Bukkit.getBukkitVersion());
        final DirectivesChannelListener directivesListener = new DirectivesChannelListener(
                this, directivesState, directivesChannel);
        final DirectivesCommand directivesCommand = new DirectivesCommand(directivesState, directivesFile, () -> {
            directivesListener.broadcast(Bukkit.getOnlinePlayers());
            Bukkit.getScheduler().runTaskAsynchronously(this, heartbeatTask);
        });
        if (getCommand("chatcraft") != null) {
            ChatCraftCommand router = new ChatCraftCommand(getDescription().getVersion(),
                    staffConfig::reportsEnabled, heartbeatTask::isVerified,
                    () -> {
                        java.util.List<String> names = new java.util.ArrayList<>();
                        for (StaffRegistry.Device d : staffRegistry.all()) {
                            if (d.name != null && !names.contains(d.name)) names.add(d.name);
                        }
                        return names;
                    },
                    verifyCommand, statusCommand, staffCommand, alertCommand,
                    pluginConfig::getNotifications, subscribeCommand, notifyCommand, appealCommand, nameCommand,
                    directivesCommand);
            getCommand("chatcraft").setExecutor(router);
            getCommand("chatcraft").setTabCompleter(router);
        } else {
            getLogger().severe("command 'chatcraft' missing from plugin.yml - /chatcraft will not work");
        }

        verifyChannel = VerifyChannelListener.channelNameFor(Bukkit.getBukkitVersion());
        getServer().getMessenger().registerIncomingPluginChannel(
                this, verifyChannel, new VerifyChannelListener(verificationService, getLogger(), verifyChannel,
                        new Runnable() {
                            @Override
                            public void run() {
                                // Heartbeat right after a successful verification, async.
                                Bukkit.getScheduler().runTaskAsynchronously(ChatCraftPlugin.this, heartbeatTask);
                                java.util.List<org.bukkit.command.CommandSender> admins = new java.util.ArrayList<>();
                                admins.add(Bukkit.getConsoleSender());
                                for (Player p : Bukkit.getOnlinePlayers()) {
                                    if (p.hasPermission(CommandAuth.ADMIN)) admins.add(p);
                                }
                                nameReminder.remind(admins);
                            }
                        }));

        staffChannel = StaffChannelListener.channelNameFor(Bukkit.getBukkitVersion());
        StaffChannelListener staffListener = new StaffChannelListener(this, staffService, getLogger(), staffChannel);
        getServer().getMessenger().registerIncomingPluginChannel(this, staffChannel, staffListener);
        getServer().getMessenger().registerOutgoingPluginChannel(this, staffChannel);

        // Server directives: registered unconditionally (works without verification).
        getServer().getMessenger().registerIncomingPluginChannel(this, directivesChannel, directivesListener);
        getServer().getMessenger().registerOutgoingPluginChannel(this, directivesChannel);
        Bukkit.getPluginManager().registerEvents(directivesListener, this);

        // A join refreshes lastSeen immediately; the permission-based device removal runs
        // deferred (StaffJoinGuard) — a join-tick permission read can be transiently false.
        final StaffJoinGuard joinGuard = new StaffJoinGuard(staffService, StaffJoinGuard.authMeLoggedInOrNoHook(new LoginCheck()));

        // The "opened" echo of a tapped notification: incoming only, there is no answer.
        notifyChannel = NotifyChannelListener.channelNameFor(Bukkit.getBukkitVersion());
        getServer().getMessenger().registerIncomingPluginChannel(this, notifyChannel,
                new NotifyChannelListener(notifyChannel, notifyService::openedMid,
                        event -> Bukkit.getPluginManager().callEvent(event),
                        () -> System.currentTimeMillis() / 1000, getLogger()));
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onJoin(PlayerJoinEvent e) {
                Player p = e.getPlayer();
                staffService.onJoin(p.getUniqueId(), Instant.now());
                joinGuard.schedule(ChatCraftPlugin.this, p);
            }
        }, this);

        if (nameReminder.needed()) {
            nameReminder.remind(java.util.Collections.singletonList(Bukkit.getConsoleSender()));
        }

        getLogger().info("ChatCraft enabled (listing=" + pluginConfig.isListing()
                + ", languages=" + pluginConfig.getLanguages()
                + ", verify channel '" + verifyChannel + "')");
    }

    /**
     * Watches the UUIDs of those who join, for the premium flag. Registered whatever config.yml says: the flag
     * is a fact about the server, in every heartbeat, with or without notifications.
     */
    private PremiumDetector startPremiumDetector() {
        final PremiumDetector premium = new PremiumDetector(notifyState,
                task -> Bukkit.getScheduler().runTaskAsynchronously(this, task));
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onJoin(PlayerJoinEvent e) {
                premium.onJoin(e.getPlayer().getUniqueId());
            }
        }, this);
        for (Player player : Bukkit.getOnlinePlayers()) { // already there after a /reload
            premium.onJoin(player.getUniqueId());
        }
        return premium;
    }

    /** Server notifications: send pipeline, scheduled sends and the API other plugins use. */
    private void startNotifications(CredentialStore credentials) {
        // NotifyService asks who is online from async threads, where Bukkit's player list is not safe to read.
        final Set<UUID> online = Collections.newSetFromMap(new ConcurrentHashMap<UUID, Boolean>());
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onJoin(PlayerJoinEvent e) {
                online.add(e.getPlayer().getUniqueId());
            }

            @EventHandler
            public void onQuit(PlayerQuitEvent e) {
                online.remove(e.getPlayer().getUniqueId());
            }
        }, this);
        for (Player player : Bukkit.getOnlinePlayers()) { // already there after a /reload
            online.add(player.getUniqueId());
        }

        java.util.function.LongSupplier clock = () -> System.currentTimeMillis() / 1000;
        notifyService = new NotifyService(backendClient, credentials, pluginConfig::getNotifications,
                online::contains,
                new PersonalLinkList(new File(getDataFolder(), "notify-personal.yml"), getLogger()),
                new NotifySchedule(new File(getDataFolder(), "notify-schedule.yml"), getLogger()),
                new MidLog(clock), clock, new BukkitNotifyScheduler(), getLogger());
        notifyService.setHeartbeat(heartbeatTask);
        notifyService.start();
        notifyApi = new NotifyApi(notifyService, getLogger());
        Bukkit.getServicesManager().register(ChatCraftNotifications.class, notifyApi, this, ServicePriority.Normal);
    }

    /** Pause and off notices of server notifications: console, staff alert, and operators as they join. */
    private void startNotifyNotices(AlertService alerts) {
        final NotifyNotices notices = new NotifyNotices(notifyState,
                () -> pluginConfig.getNotifications().enabled,
                text -> alerts.raise(alerts.create("console", Bukkit.getConsoleSender().getName(), text, "")),
                this::runOnMainThread, () -> System.currentTimeMillis() / 1000, getLogger());
        // The first heartbeat runs only after onEnable has returned.
        heartbeatTask.setNotifyListener(notices::onStatus);
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onJoin(PlayerJoinEvent e) {
                notices.onJoin(e.getPlayer());
            }
        }, this);
    }

    private void runOnMainThread(Runnable task) {
        if (Bukkit.isPrimaryThread()) {
            task.run();
        } else if (isEnabled()) { // a disabled plugin may not schedule: the answer is dropped
            Bukkit.getScheduler().runTask(this, task);
        }
    }

    /** The player of that name who is online or has played here, else null. */
    @SuppressWarnings("deprecation") // by name is what a command gets
    private static NotifyCommand.Target findPlayer(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return new NotifyCommand.Target(online.getUniqueId(), online.getName());
        }
        OfflinePlayer offline = Bukkit.getOfflinePlayer(name);
        if (!offline.hasPlayedBefore()) {
            return null;
        }
        return new NotifyCommand.Target(offline.getUniqueId(), offline.getName() != null ? offline.getName() : name);
    }

    /** {@link NotifyService.Scheduler} over Bukkit's async scheduler (20 ticks = 1 s). */
    private class BukkitNotifyScheduler implements NotifyService.Scheduler {
        @Override
        public void async(Runnable task) {
            Bukkit.getScheduler().runTaskAsynchronously(ChatCraftPlugin.this, task);
        }

        @Override
        public void later(long delaySeconds, Runnable task) {
            Bukkit.getScheduler().runTaskLaterAsynchronously(ChatCraftPlugin.this, task, delaySeconds * 20L);
        }

        @Override
        public Runnable every(long periodSeconds, Runnable task) {
            final BukkitTask timer = Bukkit.getScheduler().runTaskTimerAsynchronously(
                    ChatCraftPlugin.this, task, periodSeconds * 20L, periodSeconds * 20L);
            return timer::cancel;
        }
    }

    @Override
    public void onDisable() {
        if (notifyService != null) notifyService.shutdown();
        if (notifyState != null) notifyState.flush(); // a scheduled write may not have run yet
        if (pushExecutor != null) pushExecutor.shutdown();
        if (verifyChannel != null) {
            getServer().getMessenger().unregisterIncomingPluginChannel(this, verifyChannel);
        }
        if (notifyChannel != null) {
            getServer().getMessenger().unregisterIncomingPluginChannel(this, notifyChannel);
        }
        if (staffChannel != null) {
            getServer().getMessenger().unregisterIncomingPluginChannel(this, staffChannel);
            getServer().getMessenger().unregisterOutgoingPluginChannel(this, staffChannel);
        }
        if (directivesChannel != null) {
            getServer().getMessenger().unregisterIncomingPluginChannel(this, directivesChannel);
            getServer().getMessenger().unregisterOutgoingPluginChannel(this, directivesChannel);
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

    public StaffService getStaffService() {
        return staffService;
    }

    public NotifyService getNotifyService() {
        return notifyService;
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
