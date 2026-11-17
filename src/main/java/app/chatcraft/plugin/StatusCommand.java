package app.chatcraft.plugin;

import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

/**
 * {@code /chatcraft status} — prints whether this server is verified, whether it
 * is currently listed, and the last heartbeat result. Owner-facing diagnostic;
 * never prints the key or any credential.
 */
public class StatusCommand implements CommandExecutor {

    private final HeartbeatTask heartbeat;

    public StatusCommand(HeartbeatTask heartbeat) {
        this.heartbeat = heartbeat;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || !args[0].equalsIgnoreCase("status")) {
            sender.sendMessage(ChatColor.YELLOW + "Usage: /" + label + " status");
            return true;
        }
        String perm = CommandAuth.required(args);
        if (!sender.hasPermission(perm)) {
            sender.sendMessage(ChatColor.RED + "You need the '" + perm + "' permission (granted to server operators by default).");
            return true;
        }
        boolean verified = heartbeat.isVerified();
        sender.sendMessage(ChatColor.GRAY + "ChatCraft status:");
        sender.sendMessage(ChatColor.GRAY + "  verified: " + (verified
                ? ChatColor.GREEN + "yes" + ChatColor.GRAY + " (credentials in plugins/ChatCraft/credentials.yml)"
                : ChatColor.RED + "no" + ChatColor.GRAY + " - run /" + label + " verify to get listed"));

        BackendClient.HeartbeatResult last = heartbeat.getLastResult();
        if (last != null) {
            sender.sendMessage(ChatColor.GRAY + "  listed: " + (last.listed ? ChatColor.GREEN + "yes" : ChatColor.RED + "no")
                    + ChatColor.GRAY + " (disabled=" + last.disabled + ")");
        } else {
            sender.sendMessage(ChatColor.GRAY + "  listed: " + ChatColor.YELLOW + "unknown" + ChatColor.GRAY + " (no successful heartbeat yet)");
        }

        if (heartbeat.getLastRunAtMillis() > 0) {
            String outcome;
            if (heartbeat.getLastError() != null) {
                outcome = ChatColor.RED + "failed (" + heartbeat.getLastError() + ")";
            } else if (last != null) {
                outcome = ChatColor.GREEN + "ok (listed=" + last.listed + ", disabled=" + last.disabled + ")";
            } else {
                outcome = ChatColor.GRAY + "no heartbeat sent (not verified)";
            }
            sender.sendMessage(ChatColor.GRAY + "  last heartbeat: " + outcome);
        } else {
            sender.sendMessage(ChatColor.GRAY + "  last heartbeat: " + ChatColor.YELLOW + "never sent");
        }
        return true;
    }
}
