package app.chatcraft.plugin;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * The {@code /chatcraft} entry point: help (also the answer to a bare {@code /chatcraft} and to an
 * unknown sub-command), the single permission check for every sub-command (see {@link CommandAuth}),
 * dispatch, and tab completion limited to what the sender may run.
 */
final class ChatCraftCommand implements CommandExecutor, TabCompleter {

    static final String DOCS_URL = "https://api.chatcraft.app/owners";

    private final String version;
    private final BooleanSupplier reportsEnabled;
    private final BooleanSupplier verified;
    private final Supplier<List<String>> staffNames;
    private final CommandExecutor verify;
    private final CommandExecutor status;
    private final CommandExecutor staff;
    private final CommandExecutor alert;
    private final Supplier<NotifyConfig> notifications;
    private final SubscribeCommand subscribe;
    private final CommandExecutor notify;
    private final CommandExecutor appeal;
    private final CommandExecutor name;
    private final CommandExecutor directives;

    ChatCraftCommand(String version, BooleanSupplier reportsEnabled, BooleanSupplier verified, Supplier<List<String>> staffNames,
                     CommandExecutor verify, CommandExecutor status, CommandExecutor staff, CommandExecutor alert,
                     Supplier<NotifyConfig> notifications, SubscribeCommand subscribe, CommandExecutor notify,
                     CommandExecutor appeal, CommandExecutor name, CommandExecutor directives) {
        this.version = version;
        this.reportsEnabled = reportsEnabled;
        this.verified = verified;
        this.staffNames = staffNames;
        this.verify = verify;
        this.status = status;
        this.staff = staff;
        this.alert = alert;
        this.notifications = notifications;
        this.subscribe = subscribe;
        this.notify = notify;
        this.appeal = appeal;
        this.name = name;
        this.directives = directives;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("help") || args[0].equals("?")) {
            help(sender);
            return true;
        }
        CommandExecutor target = target(args[0]);
        if (target == null) {
            Msg.error(sender, "Unknown command '" + args[0] + "'. Type /" + label + " help to see what you can do.");
            return true;
        }
        String perm = CommandAuth.required(args);
        if (!sender.hasPermission(perm)) {
            Msg.error(sender, "You don't have permission to use /" + label + " " + args[0].toLowerCase(Locale.ROOT)
                    + " (needs " + perm + ").");
            return true;
        }
        return target.onCommand(sender, command, label, args);
    }

    private CommandExecutor target(String sub) {
        switch (sub.toLowerCase(Locale.ROOT)) {
            case "verify": return verify;
            case "status": return status;
            case "staff": return staff;
            case "alert": return alert;
            case "subscribe": return subscribe;
            case "notify": return notify;
            case "appeal": return appeal;
            case "name": return name;
            case "directives": return directives;
            default: return null;
        }
    }

    private void help(CommandSender sender) {
        List<HelpPage.Entry> shown = HelpPage.visible(HelpPage.entries(reportsEnabled.getAsBoolean(),
                notifications.get().enabled), sender::hasPermission);
        Msg.header(sender, "ChatCraft " + version);
        if (shown.isEmpty()) {
            Msg.info(sender, "There is nothing here for you. Ask a server operator if you think that is wrong.");
            return;
        }
        for (HelpPage.Entry e : shown) {
            Msg.command(sender, e.usage, e.suggest, e.description);
        }
        if (sender.hasPermission(CommandAuth.ADMIN) && !verified.getAsBoolean()) {
            Msg.warn(sender, "This server is not verified yet. Run /chatcraft verify to get it listed in the app.");
        }
        Msg.detail(sender, "Click a command to type it. More about the owner program:");
        Msg.link(sender, DOCS_URL);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = new ArrayList<>();
        if (args.length == 1) {
            options.add("help");
            for (String sub : new String[]{"verify", "status", "staff", "alert", "subscribe", "notify", "appeal", "name", "directives"}) {
                if (sub.equals("subscribe") && !notifications.get().enabled) continue;
                if (sender.hasPermission(CommandAuth.required(new String[]{sub}))) options.add(sub);
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("directives") && sender.hasPermission(CommandAuth.ADMIN)) {
            options.add("join-announcement");
        } else if (args.length == 3 && args[0].equalsIgnoreCase("directives")
                && args[1].equalsIgnoreCase("join-announcement") && sender.hasPermission(CommandAuth.ADMIN)) {
            options.add("on");
            options.add("off");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("staff") && sender.hasPermission(CommandAuth.ADMIN)) {
            options.add("list");
            options.add("remove");
        } else if (args.length == 3 && args[0].equalsIgnoreCase("staff") && args[1].equalsIgnoreCase("remove")
                && sender.hasPermission(CommandAuth.ADMIN)) {
            options.addAll(staffNames.get());
        } else if (args.length == 2 && args[0].equalsIgnoreCase("subscribe")
                && sender.hasPermission(CommandAuth.SUBSCRIBE)) {
            options.addAll(subscribe.completions(sender));
        } else if (args.length >= 2 && args[0].equalsIgnoreCase("notify")) {
            notifyOptions(sender, args, options);
        }
        return startingWith(options, args.length == 0 ? "" : args[args.length - 1]);
    }

    private void notifyOptions(CommandSender sender, String[] args, List<String> options) {
        boolean notifier = sender.hasPermission(CommandAuth.NOTIFY);
        if (args.length == 2) {
            if (notifier) {
                for (NotifyConfig.Topic topic : notifications.get().topics) options.add(topic.id);
                options.add("player");
                options.add("link");
            }
            if (sender.hasPermission(CommandAuth.ADMIN)) options.add("rotate");
        } else if (args.length == 3 && args[1].equalsIgnoreCase("link") && notifier) {
            for (NotifyConfig.Topic topic : notifications.get().topics) {
                if (!topic.restricted()) options.add(topic.id);
            }
        }
    }

    static List<String> startingWith(List<String> options, String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String o : options) {
            if (o.toLowerCase(Locale.ROOT).startsWith(p) && !out.contains(o)) out.add(o);
        }
        return out;
    }
}
