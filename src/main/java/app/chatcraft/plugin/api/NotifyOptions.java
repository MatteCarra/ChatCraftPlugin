package app.chatcraft.plugin.api;

/** How a personal notification is sent. */
public final class NotifyOptions {

    private static final NotifyOptions DEFAULTS = new NotifyOptions(false);
    private static final NotifyOptions ALWAYS = new NotifyOptions(true);

    private final boolean always;

    private NotifyOptions(boolean always) {
        this.always = always;
    }

    /** Not pushed while the player is online on this server (config {@code skip-if-online}). */
    public static NotifyOptions defaults() {
        return DEFAULTS;
    }

    /** Pushed even when the player is online. */
    public static NotifyOptions always() {
        return ALWAYS;
    }

    public boolean isAlways() {
        return always;
    }
}
