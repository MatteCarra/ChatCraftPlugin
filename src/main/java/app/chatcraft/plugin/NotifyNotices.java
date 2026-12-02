package app.chatcraft.plugin;

import org.bukkit.entity.Player;

import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/**
 * Tells the owner and staff that phone notifications were paused or turned off: on a change of the heartbeat's
 * ({@code state}, {@code until}), one console line and one staff alert; for a {@code chatcraft.admin} player,
 * one line at each join while it lasts. The last notified value is kept in {@link NotifyStateFile}, so that a
 * restart does not alert again.
 *
 * <p>{@link #onStatus} may be called from any thread, also concurrently; {@link #onJoin} on the main thread.</p>
 */
class NotifyNotices {

    private static final String ACTIVE = "active";
    private static final String PAUSED = "paused";
    private static final String OFF = "off";

    /** Its notice keys are read and changed only while holding {@code this}. */
    private final NotifyStateFile saved;
    private final BooleanSupplier enabled;
    private final Consumer<String> staffAlert;
    private final Executor mainThread;
    private final LongSupplier clockSeconds;
    private final Logger logger;

    /**
     * @param enabled    {@code notifications.enabled} of config.yml
     * @param staffAlert raises a console staff alert with this text; run on {@code mainThread}
     */
    NotifyNotices(NotifyStateFile saved, BooleanSupplier enabled, Consumer<String> staffAlert, Executor mainThread,
                  LongSupplier clockSeconds, Logger logger) {
        this.saved = saved;
        this.enabled = enabled;
        this.staffAlert = staffAlert;
        this.mainThread = mainThread;
        this.clockSeconds = clockSeconds;
        this.logger = logger;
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
            changed = !status.state.equals(saved.state()) || !Objects.equals(end, saved.until());
            if (changed) {
                saved.setNotice(status.state, end);
            }
        }
        saved.flush(); // outside the lock; also tries a failed write again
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
            String state = saved.state();
            Long until = saved.until();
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
}
