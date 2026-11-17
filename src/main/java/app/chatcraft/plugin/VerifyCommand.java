package app.chatcraft.plugin;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.IOException;

/**
 * {@code /chatcraft verify [host[:port]]} — starts the owner verification.
 * Permission {@value #PERMISSION} (default: op). With no argument it uses the
 * {@code address} from config.yml; when that is not set it tells the operator
 * how to set it. On success it prints the verification link plus a one-line
 * explanation of the next step (open the link on the phone with ChatCraft).
 * The backend call runs async so the main thread never blocks on HTTP.
 */
public class VerifyCommand implements CommandExecutor {

    public static final String PERMISSION = "chatcraft.admin";

    private final Plugin plugin;
    private final PluginConfig config;
    private final VerificationService service;

    public VerifyCommand(Plugin plugin, PluginConfig config, VerificationService service) {
        this.plugin = plugin;
        this.config = config;
        this.service = service;
    }

    @Override
    public boolean onCommand(final CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || !args[0].equalsIgnoreCase("verify")) {
            sender.sendMessage(ChatColor.YELLOW + "Usage: /" + label + " verify [host[:port]]");
            return true;
        }
        String perm = CommandAuth.required(args);
        if (!sender.hasPermission(perm)) {
            sender.sendMessage(ChatColor.RED + "You need the '" + perm + "' permission (granted to server operators by default).");
            return true;
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.RED + "Run this command in-game as the server operator (the verification is bound to your player UUID).");
            return true;
        }
        final Addresses.Address address;
        if (args.length >= 2) {
            try {
                address = Addresses.parse(args[1]);
            } catch (IllegalArgumentException e) {
                sender.sendMessage(ChatColor.RED + "Invalid address '" + args[1] + "': " + e.getMessage());
                return true;
            }
        } else {
            address = config.getAddress();
            if (address == null) {
                sender.sendMessage(ChatColor.YELLOW + "No address configured. Set 'address: host[:port]' in plugins/ChatCraft/config.yml"
                        + " or run /" + label + " verify host[:port].");
                return true;
            }
        }
        final Player player = (Player) sender;
        sender.sendMessage(ChatColor.GRAY + "Requesting a verification link from ChatCraft...");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, new Runnable() {
            @Override
            public void run() {
                try {
                    final String link = service.start(player.getUniqueId(), address.host, address.port);
                    Bukkit.getScheduler().runTask(plugin, new Runnable() {
                        @Override
                        public void run() {
                            sender.sendMessage(ChatColor.GREEN + "Open this link on your phone with the ChatCraft app to verify this server:");
                            sender.sendMessage(ChatColor.GREEN + link);
                        }
                    });
                } catch (final IOException e) {
                    Bukkit.getScheduler().runTask(plugin, new Runnable() {
                        @Override
                        public void run() {
                            sender.sendMessage(ChatColor.RED + "Could not start verification: " + describe(e));
                        }
                    });
                }
            }
        });
        return true;
    }

    /**
     * A user-facing error description that never includes the raw exception
     * message: for the {@code /seen} route the message embeds the token in the
     * URL path, and the token must never leak into chat or logs.
     */
    private static String describe(IOException e) {
        if (e instanceof BackendClient.HttpException) {
            int status = ((BackendClient.HttpException) e).getStatus();
            if (status == 429) {
                return "ChatCraft is rate-limiting verification requests (HTTP 429) - wait a minute and try again";
            }
            return "ChatCraft answered HTTP " + status;
        }
        return "network error while contacting ChatCraft";
    }
}
