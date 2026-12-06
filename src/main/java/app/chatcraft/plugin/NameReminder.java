package app.chatcraft.plugin;

import org.bukkit.command.CommandSender;

import java.util.Collection;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Tells the operator that a server which wants to be listed has no valid name yet, and how to fix it. It speaks
 * only while {@code listing} is on, so {@code listing: false} silences it.
 */
class NameReminder {

    private final BooleanSupplier listing;
    private final Supplier<String> name;
    private final Supplier<String> source;

    NameReminder(BooleanSupplier listing, Supplier<String> name, Supplier<String> source) {
        this.listing = listing;
        this.name = name;
        this.source = source;
    }

    /** True while the server wants to be listed but has no valid name. */
    boolean needed() {
        return listing.getAsBoolean() && name.get() == null;
    }

    /** One warning to each recipient when {@link #needed()}, else nothing. */
    void remind(Collection<? extends CommandSender> to) {
        if (!needed()) {
            return;
        }
        for (CommandSender recipient : to) {
            Msg.warn(recipient, "This server has no name, so it is not listed in the ChatCraft app. "
                    + "Run /chatcraft name <text> to set one, or set listing: false in config.yml to stop this reminder.");
        }
    }

    /** The value of the {@code Name} row of {@code /chatcraft status}. */
    String statusText() {
        String current = name.get();
        if (current != null) {
            return current + ("config".equals(source.get()) ? " (config.yml)" : " (/chatcraft name)");
        }
        return listing.getAsBoolean() ? "not set - the server is not listed, run /chatcraft name <text>"
                : "not set (listing is off)";
    }
}
