package app.chatcraft.plugin;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/**
 * Tells the owner and staff that phone notifications were paused or turned off: on a change of the heartbeat's
 * ({@code state}, {@code until}), one console line and one staff alert; for a {@code chatcraft.admin} player,
 * one line at each join while it lasts. The last notified value is kept in {@code notify-state.yml}, so that a
 * restart does not alert again.
 *
 * <p>{@link #onStatus} may be called from any thread, also concurrently; {@link #onJoin} on the main thread.</p>
 */
class NotifyNotices extends NotifyDataFile {

    private static final String ACTIVE = "active";
    private static final String PAUSED = "paused";
    private static final String OFF = "off";

    private final BooleanSupplier enabled;
    private final Consumer<String> staffAlert;
    private final Executor mainThread;
    private final LongSupplier clockSeconds;
    private final Logger logger;

    /** Guarded by {@code this}; null until a status was seen. */
    private String state;
    /** Guarded by {@code this}; the end of a pause, else null. */
    private Long until;

    /**
     * @param enabled    {@code notifications.enabled} of config.yml
     * @param staffAlert raises a console staff alert with this text; run on {@code mainThread}
     */
    NotifyNotices(File file, BooleanSupplier enabled, Consumer<String> staffAlert, Executor mainThread,
                  LongSupplier clockSeconds, Logger logger) {
        super(file, logger);
        this.enabled = enabled;
        this.staffAlert = staffAlert;
        this.mainThread = mainThread;
        this.clockSeconds = clockSeconds;
        this.logger = logger;
        YamlConfiguration saved = read();
        state = saved.getString("state");
        Object savedUntil = saved.get("until");
        until = savedUntil instanceof Number ? ((Number) savedUntil).longValue() : null;
    }

    /** The notification status of a heartbeat answer. A state this version does not know changes nothing. */
    void onStatus(BackendClient.NotifyStatus status) {
        if (status == null) {
            return;
        }
        boolean paused = PAUSED.equals(status.state);
        if (!paused && !OFF.equals(status.state) && !ACTIVE.equals(status.state)) {
            return;
        }
        if (paused && status.until == null) {
            return; // nothing to say "until" about
        }
        Long end = paused ? status.until : null;
        boolean changed;
        synchronized (this) {
            changed = !status.state.equals(state) || !Objects.equals(end, until);
            if (changed) {
                state = status.state;
                until = end;
                dirty = true;
            }
        }
        flush(); // outside the lock; also tries a failed write again
        if (!changed || ACTIVE.equals(status.state)) {
            return;
        }
        final String alert;
        if (paused) {
            logger.warning("[ChatCraft] " + NotifyMessages.pauseNotice(end));
            alert = NotifyMessages.pauseAlert(end);
        } else {
            // WORDING uses the same line for the console, joining operators and the staff alert.
            alert = "[ChatCraft] " + NotifyMessages.OFF_NOTICE;
            logger.warning(alert);
        }
        mainThread.execute(() -> staffAlert.accept(alert));
    }

    void onJoin(Player player) {
        if (!enabled.getAsBoolean() || !player.hasPermission(CommandAuth.ADMIN)) {
            return;
        }
        String line = null;
        synchronized (this) {
            if (PAUSED.equals(state) && until != null && until > clockSeconds.getAsLong()) {
                line = NotifyMessages.pauseNotice(until);
            } else if (OFF.equals(state)) {
                line = NotifyMessages.OFF_NOTICE;
            }
        }
        if (line != null) {
            Msg.warn(player, line);
        }
    }

    @Override
    void write(YamlConfiguration yaml) {
        yaml.set("state", state);
        yaml.set("until", until);
    }
}
