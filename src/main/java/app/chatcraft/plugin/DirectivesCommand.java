package app.chatcraft.plugin;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

import java.io.IOException;
import java.util.Locale;

/**
 * {@code /chatcraft directives} and {@code /chatcraft directives join-announcement <on|off>}: shows or toggles
 * server directives saved in {@code directives.yml}. The router has already checked {@link CommandAuth#ADMIN}.
 */
class DirectivesCommand implements CommandExecutor {

    private final DirectivesState state;
    private final DirectivesFile file;
    private final Runnable onChanged;

    DirectivesCommand(DirectivesState state, DirectivesFile file, Runnable onChanged) {
        this.state = state;
        this.file = file;
        this.onChanged = onChanged;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length < 2) {
            show(sender, label);
            return true;
        }
        if (args.length != 3 || !"join-announcement".equalsIgnoreCase(args[1])) {
            usage(sender, label);
            return true;
        }
        String value = args[2].toLowerCase(Locale.ROOT);
        final boolean enabled;
        if ("on".equals(value)) {
            enabled = true;
        } else if ("off".equals(value)) {
            enabled = false;
        } else {
            usage(sender, label);
            return true;
        }
        if ("config".equals(state.joinAnnouncementSource())) {
            Msg.warn(sender, "directives.join-announcement is set in config.yml, which overrides /" + label
                    + " directives. Nothing was changed.");
            Msg.detail(sender, "Edit or remove 'directives.join-announcement' in plugins/ChatCraft/config.yml to change it.");
            return true;
        }
        try {
            file.saveJoinAnnouncement(enabled);
        } catch (IOException e) {
            Msg.error(sender, "Could not save directives (" + e.getClass().getSimpleName()
                    + "). Check the plugin folder permissions.");
            return true;
        }
        Msg.ok(sender, "Join announcement set to " + (enabled ? "on" : "off") + ".");
        onChanged.run();
        return true;
    }

    private void show(CommandSender sender, String label) {
        String source = state.joinAnnouncementSource();
        Msg.info(sender, "Join announcement: " + state.statusText());
        if ("config".equals(source)) {
            Msg.detail(sender, "Set in plugins/ChatCraft/config.yml. Edit or remove 'directives.join-announcement' there to change it.");
        } else {
            Msg.detail(sender, "Run /" + label + " directives join-announcement <on|off> to change it.");
        }
    }

    private static void usage(CommandSender sender, String label) {
        Msg.error(sender, "Usage: /" + label + " directives [join-announcement <on|off>]");
    }
}
