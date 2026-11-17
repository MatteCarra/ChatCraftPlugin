package app.chatcraft.plugin;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.Clock;

/**
 * {@code /chatcraft staff [host[:port]]} (permission {@code chatcraft.staff}) prints the
 * enrolment link and the next step; {@code /chatcraft staff remove <name>} (permission
 * {@code chatcraft.admin}) removes a staff member's devices by their last known name.
 * The address comes from the argument, else from the config {@code address}; with neither
 * the command refuses with a clear message.
 */
public class StaffCommand implements CommandExecutor {

    private final Plugin plugin;
    private final PluginConfig config;
    private final StaffService service;
    private final Clock clock;

    public StaffCommand(Plugin plugin, PluginConfig config, StaffService service, Clock clock) {
        this.plugin = plugin;
        this.config = config;
        this.service = service;
        this.clock = clock;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String perm = CommandAuth.required(args);
        if (!sender.hasPermission(perm)) {
            sender.sendMessage(ChatColor.RED + "You need the '" + perm + "' permission.");
            return true;
        }
        if (args.length == 0 || !args[0].equalsIgnoreCase("staff")) {
            sender.sendMessage(ChatColor.YELLOW + "Usage: /" + label + " staff [host[:port]] | /" + label + " staff remove <name>");
            return true;
        }
        if (args.length >= 2 && args[1].equalsIgnoreCase("remove")) {
            if (args.length < 3) {
                sender.sendMessage(ChatColor.YELLOW + "Usage: /" + label + " staff remove <name>");
                return true;
            }
            service.registry().removeByName(args[2]);
            sender.sendMessage(ChatColor.GREEN + "Removed the staff devices of '" + args[2] + "' (if any were enrolled).");
            return true;
        }
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.RED + "Run /" + label + " staff in-game: the enrolment is bound to your player UUID.");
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
                        + " or run /" + label + " staff host[:port].");
                return true;
            }
        }
        final Player player = (Player) sender;
        final String link = service.startEnrolment(player.getUniqueId(), address.host, address.port);
        sender.sendMessage(ChatColor.GREEN + "Open this link on the phone you want to enrol as a staff device:");
        sender.sendMessage(ChatColor.GREEN + link);
        sender.sendMessage(ChatColor.GRAY + "The link is single-use and valid for 15 minutes.");
        return true;
    }
}
