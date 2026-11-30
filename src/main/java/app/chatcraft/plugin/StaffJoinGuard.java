package app.chatcraft.plugin;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Function;

/**
 * Schedules the deferred staff-permission check after a join. The permission is read
 * inside the deferred task (a join-tick read can be transiently false: offline mode,
 * AuthMe, async permission plugins), the player is re-fetched then (they may have quit),
 * and when AuthMe is present but the player is not yet authenticated the check is
 * skipped entirely — removal then happens via {@code hello} or the next join.
 */
public class StaffJoinGuard {

    /** Delay after join before the permission is read. */
    public static final long CHECK_DELAY_TICKS = 100L; // 5 s

    private final StaffService staffService;

    public StaffJoinGuard(StaffService staffService) {
        this.staffService = staffService;
    }

    /**
     * Schedules the deferred check for [player]. [online] resolves a UUID to the online
     * player (Bukkit::getPlayer in production) so tests can fake it.
     */
    public void schedule(Plugin plugin, BukkitScheduler scheduler, Function<UUID, Player> online, Player player, long delayTicks) {
        final UUID uuid = player.getUniqueId();
        scheduler.runTaskLater(plugin, new Runnable() {
            @Override
            public void run() {
                Player p = online.apply(uuid);
                if (p == null) {
                    return; // quit before the check: nothing to do
                }
                if (LoginCheck.hasHook() && !LoginCheck.isLoggedIn(p)) {
                    return; // may still /login; removal happens via hello or the next join
                }
                staffService.onPermissionCheck(uuid, p.hasPermission(CommandAuth.STAFF), Instant.now());
            }
        }, delayTicks);
    }

    /** Production wiring. */
    public void schedule(Plugin plugin, Player player) {
        schedule(plugin, Bukkit.getScheduler(), new Function<UUID, Player>() {
            @Override
            public Player apply(UUID uuid) {
                return Bukkit.getPlayer(uuid);
            }
        }, player, CHECK_DELAY_TICKS);
    }
}
