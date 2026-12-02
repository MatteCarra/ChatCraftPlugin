package app.chatcraft.plugin;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * {@code /chatcraft subscribe [topic|personal]} and the automatic offers of the API, with the rules of who gets a
 * link. A restricted topic exists only for players holding its permission. The command always issues; an automatic
 * offer gives a player with a name-derived (version 3) UUID a personal or restricted link only once a login plugin
 * confirms the login, because anyone can join under that name. Link URLs and players are never logged.
 */
class SubscribeCommand implements CommandExecutor {

    private static final String PERSONAL = "personal";

    private final NotifyService service;
    private final Supplier<NotifyConfig> config;
    private final Supplier<Addresses.Address> address;
    private final Supplier<String> serverName;
    private final BooleanSupplier verified;
    private final Supplier<BackendClient.NotifyStatus> status;
    private final LoginCheck loginCheck;
    private final Executor mainThread;
    private final Logger logger;

    /** One player's macro must not use up the server's link requests: a player may ask once per this long. */
    private static final long COOLDOWN_MILLIS = 30_000L;
    /** Time source; replaced by tests. */
    LongSupplier clock = System::currentTimeMillis;
    /** When each player may next ask for a personal or restricted link; main thread only, expired entries dropped. */
    private final Map<UUID, Long> nextLinkAt = new HashMap<UUID, Long>();

    /** {@code status} is the last heartbeat's, or null; {@code mainThread} runs a task on the server thread. */
    SubscribeCommand(NotifyService service, Supplier<NotifyConfig> config, Supplier<Addresses.Address> address,
                     Supplier<String> serverName, BooleanSupplier verified,
                     Supplier<BackendClient.NotifyStatus> status, LoginCheck loginCheck, Executor mainThread,
                     Logger logger) {
        this.service = service;
        this.config = config;
        this.address = address;
        this.serverName = serverName;
        this.verified = verified;
        this.status = status;
        this.loginCheck = loginCheck;
        this.mainThread = mainThread;
        this.logger = logger;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        NotifyConfig cfg = config.get();
        if (!cfg.enabled) {
            Msg.error(sender, NotifyMessages.FEATURE_OFF);
        } else if (args.length < 2) {
            list(sender, cfg);
        } else if (args[1].equalsIgnoreCase(PERSONAL)) {
            if (!cfg.personal) {
                Msg.error(sender, NotifyMessages.FEATURE_OFF);
            } else if (!(sender instanceof Player)) {
                Msg.error(sender, "Run /chatcraft subscribe personal in-game: the link is tied to your player account.");
            } else if (isVerified(sender)) {
                singleUse((Player) sender, null, false);
            }
        } else {
            NotifyConfig.Topic topic = cfg.find(args[1].toLowerCase(Locale.ROOT));
            if (topic == null || !maySee(sender, topic)) {
                NotifyMessages.unknownTopic(sender, args[1]);
            } else if (isVerified(sender)) {
                if (!topic.restricted()) {
                    publicLink(sender, topic, false);
                } else if (sender instanceof Player) {
                    singleUse((Player) sender, topic, false);
                } else {
                    NotifyMessages.restricted(sender, topic.id);
                }
            }
        }
        return true;
    }

    /** {@code offerSubscription} of the API, from any thread. Says nothing to the player when no link can be made. */
    void offer(Player player, String topicIdOrPersonal) {
        mainThread.execute(() -> offerNow(player, topicIdOrPersonal));
    }

    private void offerNow(Player player, String what) {
        if (!player.isOnline()) {
            return;
        }
        NotifyConfig cfg = config.get();
        if (!cfg.enabled) {
            skipped("phone notifications are not enabled in config.yml");
            return;
        }
        boolean personal = what.equalsIgnoreCase(PERSONAL);
        NotifyConfig.Topic topic = personal ? null : cfg.find(what.toLowerCase(Locale.ROOT));
        if (personal && !cfg.personal) {
            skipped("personal notifications are off in config.yml");
            return;
        }
        if (!personal && topic == null) {
            skipped("unknown topic '" + what + "'");
            return;
        }
        if (topic != null && !maySee(player, topic)) {
            return;
        }
        boolean singleUse = personal || topic.restricted();
        if (singleUse && player.getUniqueId().version() == 3
                && !(loginCheck.hasHook() && loginCheck.isLoggedIn(player))) {
            skipped("no personal or restricted link for an offline-mode player until a login plugin (AuthMe)"
                    + " confirms the login");
            return;
        }
        if (!verified.getAsBoolean()) {
            skipped("this server is not verified with ChatCraft yet");
            return;
        }
        if (singleUse) {
            singleUse(player, topic, true);
        } else {
            publicLink(player, topic, true);
        }
    }

    private void skipped(String why) {
        logger.info("[ChatCraft] subscription not offered: " + why);
    }

    /** What tab completion suggests. */
    List<String> completions(CommandSender sender) {
        NotifyConfig cfg = config.get();
        List<String> out = new ArrayList<String>();
        if (!cfg.enabled) {
            return out;
        }
        for (NotifyConfig.Topic topic : cfg.topics) {
            if (topic.listed && maySee(sender, topic)) {
                out.add(topic.id);
            }
        }
        if (cfg.personal) {
            out.add(PERSONAL);
        }
        return out;
    }

    private static boolean maySee(CommandSender sender, NotifyConfig.Topic topic) {
        return !topic.restricted() || sender.hasPermission(topic.permission);
    }

    private boolean isVerified(CommandSender sender) {
        if (verified.getAsBoolean()) {
            return true;
        }
        Msg.error(sender, NotifyMessages.NOT_VERIFIED);
        return false;
    }

    private void list(CommandSender sender, NotifyConfig cfg) {
        if (!isVerified(sender)) {
            return;
        }
        List<NotifyConfig.Topic> shown = new ArrayList<NotifyConfig.Topic>();
        for (NotifyConfig.Topic topic : cfg.topics) {
            if (topic.listed && maySee(sender, topic)) {
                shown.add(topic);
            }
        }
        if (shown.isEmpty() && !cfg.personal) {
            Msg.info(sender, NotifyMessages.NOTHING);
            return;
        }
        Msg.info(sender, NotifyMessages.LIST_HEADING);
        for (NotifyConfig.Topic topic : shown) {
            NotifyMessages.topicRow(sender, topic);
        }
        if (cfg.personal) {
            NotifyMessages.personalRow(sender);
        }
    }

    /** A public link is built here, so the pause the backend reported is checked here too. */
    private void publicLink(CommandSender to, NotifyConfig.Topic topic, boolean quiet) {
        BackendClient.NotifyStatus last = status.get();
        String state = last == null ? null : last.state;
        if ("paused".equals(state) || "off".equals(state)) {
            if (!quiet) {
                NotifyMessages.linkError(to, state, topic.id);
            }
            return;
        }
        Addresses.Address at = address.get();
        String url = service.publicTopicLink(topic.id, host(at), port(at));
        if (url != null) {
            NotifyMessages.offer(to, topic.name, false, url);
        } else if (!quiet) {
            Msg.error(to, NotifyMessages.NOT_VERIFIED);
        }
    }

    /** A personal link ({@code topic} null) or one to a restricted topic. */
    private void singleUse(Player player, NotifyConfig.Topic topic, boolean quiet) {
        if (!quiet && coolingDown(player.getUniqueId())) {
            Msg.error(player, NotifyMessages.LINK_FAILED);
            return;
        }
        Addresses.Address at = address.get();
        UUID uuid = player.getUniqueId();
        CompletableFuture<NotifyService.LinkResult> link = topic == null
                ? service.personalLink(uuid, host(at), port(at), serverName.get())
                : service.restrictedLink(topic.id, host(at), port(at));
        link.thenAccept(result -> mainThread.execute(() -> {
            if (!player.isOnline()) {
                return;
            }
            if (result.url != null) {
                NotifyMessages.offer(player, topic == null ? null : topic.name, true, result.url);
            } else if (!quiet) {
                NotifyMessages.linkError(player, result.errorCode, topic == null ? PERSONAL : topic.id);
            }
        }));
    }

    /** True while the player is inside the cooldown; otherwise starts it. */
    private boolean coolingDown(UUID uuid) {
        long now = clock.getAsLong();
        for (Iterator<Long> it = nextLinkAt.values().iterator(); it.hasNext(); ) {
            if (it.next() <= now) {
                it.remove();
            }
        }
        if (nextLinkAt.containsKey(uuid)) {
            return true;
        }
        nextLinkAt.put(uuid, now + COOLDOWN_MILLIS);
        return false;
    }

    private static String host(Addresses.Address at) {
        return at == null ? null : at.host;
    }

    private static int port(Addresses.Address at) {
        return at == null ? Addresses.DEFAULT_PORT : at.port;
    }
}
