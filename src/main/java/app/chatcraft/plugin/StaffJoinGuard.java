package app.chatcraft.plugin;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Schedules the deferred staff-permission check after a join. The permission is read
 * inside the deferred task (a join-tick read can be transiently false: offline mode,
 * AuthMe, async permission plugins), the player is re-fetched then (they may have quit),
 * and while the player is online but not yet logged in (AuthMe) the check is retried
 * instead of run — removal then happens once they log in, via {@code hello} or the next
 * join at the latest.
 */
public class StaffJoinGuard {

    /** Delay after join before the permission is first read. */
    public static final long CHECK_DELAY_TICKS = 100L; // 5 s

    /** Max number of reads while the player is online but not logged in: 1 initial read plus 11 retries (~60 s). */
    public static final int MAX_TRIES = 12;

    private final StaffService staffService;
    private final Predicate<Player> loggedInOrNoHook;
    private final Map<UUID, BukkitTask> pending = new HashMap<UUID, BukkitTask>();

    /** Production predicate: true when there is no AuthMe hook or the player is authenticated. */
    public static Predicate<Player> authMeLoggedInOrNoHook(final LoginCheck loginCheck) {
        return new Predicate<Player>() {
            @Override
            public boolean test(Player p) {
                return !loginCheck.hasHook() || loginCheck.isLoggedIn(p);
            }
        };
    }

    public StaffJoinGuard(StaffService staffService, Predicate<Player> loggedInOrNoHook) {
        this.staffService = staffService;
        this.loggedInOrNoHook = loggedInOrNoHook;
    }

    /**
     * Schedules the deferred check for [player]. [online] resolves a UUID to the online
     * player (Bukkit::getPlayer in production) so tests can fake it. A rejoin cancels the
     * previous pending check for that player.
     */
    public void schedule(final Plugin plugin, final BukkitScheduler scheduler, final Function<UUID, Player> online, final Player player, long delayTicks) {
        final UUID uuid = player.getUniqueId();
        BukkitTask previous = pending.remove(uuid);
        if (previous != null) {
            scheduler.cancelTask(previous.getTaskId());
        }
        final int[] tries = {0};
        final boolean[] sawUnauthenticated = {false};
        Runnable[] self = new Runnable[1];
        self[0] = new Runnable() {
            @Override
            public void run() {
                Player p = online.apply(uuid);
                if (p == null) {
                    pending.remove(uuid);
                    return; // quit before the check: nothing to do
                }
                if (!loggedInOrNoHook.test(p)) {
                    sawUnauthenticated[0] = true;
                    tries[0]++;
                    if (tries[0] < MAX_TRIES) {
                        pending.put(uuid, scheduler.runTaskLater(plugin, self[0], CHECK_DELAY_TICKS));
                    } else {
                        pending.remove(uuid);
                    }
                    return; // not logged in yet: retry; never remove on an unauthenticated read
                }
                if (sawUnauthenticated[0]) {
                    // The login may have just completed: op/permissions can lag the authenticated
                    // flag by a tick. Skip this read and check once more, later.
                    sawUnauthenticated[0] = false;
                    pending.put(uuid, scheduler.runTaskLater(plugin, self[0], CHECK_DELAY_TICKS));
                    return;
                }
                pending.remove(uuid);
                staffService.onPermissionCheck(uuid, p.hasPermission(CommandAuth.STAFF), Instant.now());
            }
        };
        pending.put(uuid, scheduler.runTaskLater(plugin, self[0], delayTicks));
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
