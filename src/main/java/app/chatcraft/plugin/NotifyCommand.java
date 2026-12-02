package app.chatcraft.plugin;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code /chatcraft notify}: send to a topic or a player (now or {@code --in} a duration), print a topic's public
 * link, or rotate the notify secret. Permissions are checked by {@link ChatCraftCommand}.
 */
class NotifyCommand implements CommandExecutor {

    /** A player who has been on this server. */
    static final class Target {
        final UUID uuid;
        final String name;

        Target(UUID uuid, String name) {
            this.uuid = uuid;
            this.name = name;
        }
    }

    interface PlayerLookup {
        /** Null when nobody of that name has joined. */
        Target find(String name);
    }

    private static final String USAGE_TOPIC = "Usage: /chatcraft notify <topic> <text>";
    private static final String USAGE_PLAYER = "Usage: /chatcraft notify player <name> [--in <duration>] <text>";
    private static final String USAGE_LINK = "Usage: /chatcraft notify link <topic>";

    private static final Pattern DURATION = Pattern.compile("^(?:(\\d{1,6})d)?(?:(\\d{1,6})h)?(?:(\\d{1,6})m)?$");
    private static final long MAX_DELAY_SECONDS = 30L * 86400;

    private final NotifyService service;
    private final Supplier<NotifyConfig> config;
    private final Supplier<Addresses.Address> address;
    private final BooleanSupplier verified;
    private final PlayerLookup players;
    private final Executor async;
    private final Executor mainThread;
    private final LongSupplier clockSeconds;
    private final Logger logger;

    NotifyCommand(NotifyService service, Supplier<NotifyConfig> config, Supplier<Addresses.Address> address,
                  BooleanSupplier verified, PlayerLookup players, Executor async, Executor mainThread,
                  LongSupplier clockSeconds, Logger logger) {
        this.service = service;
        this.config = config;
        this.address = address;
        this.verified = verified;
        this.players = players;
        this.async = async;
        this.mainThread = mainThread;
        this.clockSeconds = clockSeconds;
        this.logger = logger;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String first = args.length < 2 ? "" : args[1].toLowerCase(Locale.ROOT);
        switch (first) {
            case "":
                Msg.warn(sender, USAGE_TOPIC);
                Msg.warn(sender, USAGE_PLAYER);
                Msg.warn(sender, USAGE_LINK);
                break;
            case "player":
                player(sender, args);
                break;
            case "link":
                link(sender, args);
                break;
            case "rotate":
                rotate(sender, args);
                break;
            default:
                topic(sender, first, args);
        }
        return true;
    }

    private void topic(CommandSender sender, String id, String[] args) {
        if (args.length < 3) {
            Msg.warn(sender, USAGE_TOPIC);
            return;
        }
        NotifyConfig.Topic topic = config.get().find(id);
        String name = topic == null ? id : topic.name;
        service.sendTopic(id, join(args, 2)).thenAccept(outcome ->
                mainThread.execute(() -> NotifyMessages.outcome(sender, outcome, name, null, null)));
    }

    private void player(CommandSender sender, String[] args) {
        if (args.length < 4) {
            Msg.warn(sender, USAGE_PLAYER);
            return;
        }
        Target target = players.find(args[2]);
        if (target == null) {
            NotifyMessages.neverJoined(sender, args[2]);
            return;
        }
        if (!args[3].equalsIgnoreCase("--in")) {
            service.sendPlayer(target.uuid, join(args, 3), false).thenAccept(outcome ->
                    mainThread.execute(() -> NotifyMessages.outcome(sender, outcome, null, target.name, null)));
            return;
        }
        if (args.length < 6) {
            Msg.warn(sender, USAGE_PLAYER);
            return;
        }
        long delay = parseDuration(args[4]);
        if (delay < 0) {
            Msg.warn(sender, NotifyMessages.BAD_DELAY);
            return;
        }
        long due = clockSeconds.getAsLong() + delay;
        NotifyMessages.outcome(sender, service.schedulePlayer(target.uuid, join(args, 5), due, null), null,
                target.name, NotifyMessages.time(due));
    }

    /** Seconds of a duration such as {@code 24h}, {@code 1d2h} or {@code 90m}, at most 30 days; -1 otherwise. */
    static long parseDuration(String value) {
        Matcher m = DURATION.matcher(value);
        if (value.isEmpty() || !m.matches()) {
            return -1;
        }
        long seconds = part(m.group(1)) * 86400 + part(m.group(2)) * 3600 + part(m.group(3)) * 60;
        return seconds > MAX_DELAY_SECONDS ? -1 : seconds;
    }

    private static long part(String digits) {
        return digits == null ? 0 : Long.parseLong(digits);
    }

    private void link(CommandSender sender, String[] args) {
        if (args.length < 3) {
            Msg.warn(sender, USAGE_LINK);
            return;
        }
        NotifyConfig cfg = config.get();
        NotifyConfig.Topic topic = cfg.find(args[2].toLowerCase(Locale.ROOT));
        if (!cfg.enabled) {
            Msg.error(sender, NotifyMessages.FEATURE_OFF);
        } else if (topic == null) {
            NotifyMessages.unknownTopic(sender, args[2]);
        } else if (topic.restricted()) {
            NotifyMessages.restricted(sender, topic.id);
        } else {
            Addresses.Address at = address.get();
            String url = verified.getAsBoolean() ? service.publicTopicLink(topic.id,
                    at == null ? null : at.host, at == null ? Addresses.DEFAULT_PORT : at.port) : null;
            if (url == null) {
                Msg.error(sender, NotifyMessages.NOT_VERIFIED);
            } else {
                Msg.link(sender, url);
            }
        }
    }

    private void rotate(CommandSender sender, String[] args) {
        if (args.length != 3 || !args[2].equalsIgnoreCase("confirm")) {
            Msg.warn(sender, NotifyMessages.ROTATE_WARNING);
            return;
        }
        if (!verified.getAsBoolean()) {
            Msg.error(sender, NotifyMessages.NOT_VERIFIED);
            return;
        }
        async.execute(() -> {
            String failure = null;
            try {
                service.rotate();
            } catch (BackendClient.HttpException e) {
                // Never getMessage(): it quotes the answer's body.
                failure = failureCode(e);
                logger.warning("[ChatCraft] could not rotate the notify secret: HTTP " + e.getStatus());
            } catch (IOException | RuntimeException e) {
                failure = "error";
                logger.warning("[ChatCraft] could not rotate the notify secret: " + e.getClass().getSimpleName()
                        + " - run /chatcraft notify rotate confirm again");
            }
            String reason = failure;
            mainThread.execute(() -> {
                if (reason == null) {
                    Msg.ok(sender, NotifyMessages.ROTATE_DONE);
                } else if (reason.equals("bad_credentials")) {
                    Msg.error(sender, NotifyMessages.NOT_VERIFIED);
                } else {
                    NotifyMessages.notSent(sender, NotifyMessages.reason(reason, null, null));
                }
            });
        });
    }

    /** The reason code of an error answer to an owner action; 401 is {@code bad_credentials}. */
    static String failureCode(BackendClient.HttpException e) {
        if (e.getStatus() == 401) {
            return "bad_credentials";
        }
        if (e.getError() == null) {
            return "http_" + e.getStatus();
        }
        return "disabled".equals(e.getError()) ? "off" : e.getError();
    }

    static String join(String[] args, int from) {
        return String.join(" ", Arrays.asList(args).subList(from, args.length));
    }
}
