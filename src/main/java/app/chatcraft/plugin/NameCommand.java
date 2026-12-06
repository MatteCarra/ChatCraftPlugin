package app.chatcraft.plugin;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

import java.io.IOException;
import java.util.function.Supplier;

/**
 * {@code /chatcraft name [text]}: shows or sets the name this server is listed under. The router has already
 * checked the permission. A valid name is saved in {@code server-name.yml} and sent to ChatCraft at once; a
 * {@code name} in config.yml wins, so then nothing is saved.
 */
class NameCommand implements CommandExecutor {

    private final Supplier<String> currentName;
    private final Supplier<String> source;
    private final ServerNameFile file;
    private final Runnable sendHeartbeat;

    /**
     * @param currentName the name in use, or null
     * @param source      {@code "config"}, {@code "command"} or null, as {@link BukkitServerFacts#nameSource()}
     * @param sendHeartbeat starts a heartbeat without waiting for the next hourly one (must not block the caller)
     */
    NameCommand(Supplier<String> currentName, Supplier<String> source, ServerNameFile file, Runnable sendHeartbeat) {
        this.currentName = currentName;
        this.source = source;
        this.file = file;
        this.sendHeartbeat = sendHeartbeat;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length < 2) {
            show(sender, label);
            return true;
        }
        StringBuilder text = new StringBuilder(args[1]);
        for (int i = 2; i < args.length; i++) {
            text.append(' ').append(args[i]);
        }
        ServerNameRule.Result result = ServerNameRule.check(text.toString());
        if (!result.ok()) {
            Msg.error(sender, "That name is not valid: " + result.reason + ".");
            return true;
        }
        if ("config".equals(source.get())) {
            Msg.warn(sender, "The name in config.yml (" + currentName.get() + ") overrides this one, so nothing was changed.");
            Msg.detail(sender, "Edit or remove 'name' in plugins/ChatCraft/config.yml, then run /" + label + " name again.");
            return true;
        }
        try {
            file.save(result.name);
        } catch (IOException e) {
            Msg.error(sender, "Could not save the name (" + e.getClass().getSimpleName() + "). Check the plugin folder permissions.");
            return true;
        }
        Msg.ok(sender, "Server name set to " + result.name + ". Sending it to ChatCraft now.");
        sendHeartbeat.run();
        return true;
    }

    private void show(CommandSender sender, String label) {
        String name = currentName.get();
        if (name == null) {
            Msg.warn(sender, "No name set yet, so this server is not listed in the ChatCraft app.");
            Msg.detail(sender, "Run /" + label + " name <text> to set one (2 to 32 characters: letters, digits, spaces and . - _ ' & ! : + ( ) | ,).");
        } else {
            boolean fromConfig = "config".equals(source.get());
            Msg.info(sender, "This server is listed as " + name + (fromConfig ? " (set in config.yml)." : " (set with /" + label + " name)."));
            Msg.detail(sender, fromConfig ? "Edit 'name' in config.yml to change it." : "Run /" + label + " name <text> to change it.");
        }
    }
}
