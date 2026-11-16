package app.chatcraft.plugin;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class StaffJoinGuardTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private StaffRegistry registry;
    private TokenIssuer tokens;
    private StaffService service;
    private List<Runnable> scheduled;
    private List<Integer> cancelledIds;
    private Plugin plugin;

    @Before
    public void setUp() throws Exception {
        Clock clock = Clock.fixed(Instant.parse("2026-11-17T12:00:00Z"), ZoneOffset.UTC);
        registry = new StaffRegistry(new File(tmp.getRoot(), "staff.json"));
        tokens = new TokenIssuer(clock);
        service = new StaffService(registry, new StaffConfig(new YamlConfiguration(), Logger.getLogger("t")), tokens, clock, Collections::emptyList);
        scheduled = new ArrayList<Runnable>();
        cancelledIds = new ArrayList<Integer>();
        plugin = (Plugin) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> { throw new UnsupportedOperationException(method.getName()); });
    }

    private StaffJoinGuard guard(Predicate<Player> loggedInOrNoHook) {
        return new StaffJoinGuard(service, loggedInOrNoHook);
    }

    private BukkitScheduler fakeScheduler() {
        return (BukkitScheduler) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{BukkitScheduler.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("runTaskLater") && args.length == 3) {
                        Runnable r = (Runnable) args[1];
                        scheduled.add(r);
                        final int id = scheduled.size();
                        return (BukkitTask) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{BukkitTask.class},
                                (p2, m2, a2) -> {
                                    if (m2.getName().equals("getTaskId")) return id;
                                    throw new UnsupportedOperationException(m2.getName());
                                });
                    }
                    if (method.getName().equals("cancelTask")) {
                        cancelledIds.add((Integer) args[0]);
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Player fakePlayer(UUID uuid, AtomicBoolean hasStaff) {
        return (Player) Proxy.newProxyInstance(StaffJoinGuardTest.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getUniqueId")) return uuid;
                    if (method.getName().equals("hasPermission")) return hasStaff.get();
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private UUID enrollOne() {
        UUID steve = UUID.randomUUID();
        com.google.gson.JsonObject m = new com.google.gson.JsonObject();
        m.addProperty("t", "enroll");
        m.addProperty("token", tokens.issue(steve));
        m.addProperty("deviceName", "Pixel 8");
        m.addProperty("platform", "android");
        m.addProperty("pushToken", "fcm-1");
        m.add("apnsEnv", null);
        m.addProperty("pushKey", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        assertTrue(service.onEnroll(steve, "Steve", true, m).isOk());
        return steve;
    }

    private void runLastScheduled() {
        Runnable r = scheduled.remove(scheduled.size() - 1);
        r.run();
    }

    @Test
    public void deferredCheckRemovesDevicesWhenPermissionAbsent() {
        UUID steve = enrollOne();
        AtomicBoolean hasStaff = new AtomicBoolean(false);
        Player p = fakePlayer(steve, hasStaff);
        guard(p2 -> true).schedule(plugin, fakeScheduler(), uuid -> p, p, 100L);
        assertEquals(1, registry.devicesOf(steve).size()); // not removed at schedule time
        runLastScheduled();
        assertTrue("deferred check without permission removes devices", registry.devicesOf(steve).isEmpty());
    }

    @Test
    public void deferredCheckKeepsDevicesWhenPermissionPresent() {
        UUID steve = enrollOne();
        Player p = fakePlayer(steve, new AtomicBoolean(true));
        guard(p2 -> true).schedule(plugin, fakeScheduler(), uuid -> p, p, 100L);
        runLastScheduled();
        assertEquals(1, registry.devicesOf(steve).size());
    }

    @Test
    public void deferredCheckSkipsRemovalWhenPlayerQuit() {
        UUID steve = enrollOne();
        Player p = fakePlayer(steve, new AtomicBoolean(false));
        guard(p2 -> true).schedule(plugin, fakeScheduler(), uuid -> null, p, 100L);
        runLastScheduled(); // must not throw, must not remove
        assertEquals(1, registry.devicesOf(steve).size());
    }

    @Test
    public void permissionIsReadInsideTheTaskNotAtScheduleTime_falseToTrue() {
        UUID steve = enrollOne();
        AtomicBoolean hasStaff = new AtomicBoolean(false); // false at schedule time...
        Player p = fakePlayer(steve, hasStaff);
        guard(p2 -> true).schedule(plugin, fakeScheduler(), uuid -> p, p, 100L);
        hasStaff.set(true); // ...true by the time the task runs
        runLastScheduled();
        assertEquals("permission read inside the task: device kept", 1, registry.devicesOf(steve).size());
    }

    @Test
    public void permissionIsReadInsideTheTaskNotAtScheduleTime_trueToFalse() {
        UUID steve = enrollOne();
        AtomicBoolean hasStaff = new AtomicBoolean(true); // true at schedule time...
        Player p = fakePlayer(steve, hasStaff);
        guard(p2 -> true).schedule(plugin, fakeScheduler(), uuid -> p, p, 100L);
        hasStaff.set(false); // ...false by the time the task runs
        runLastScheduled();
        assertTrue("permission read inside the task: device removed", registry.devicesOf(steve).isEmpty());
    }

    @Test
    public void unauthenticatedPlayerIsNotCheckedButRetriedAfterLogin() {
        UUID steve = enrollOne();
        AtomicBoolean loggedIn = new AtomicBoolean(false);
        Player p = fakePlayer(steve, new AtomicBoolean(false));
        guard(p2 -> loggedIn.get()).schedule(plugin, fakeScheduler(), uuid -> p, p, 100L);
        runLastScheduled(); // not logged in: no removal, a retry is scheduled
        assertEquals(1, registry.devicesOf(steve).size());
        assertEquals("a retry must be scheduled", 1, scheduled.size());
        loggedIn.set(true); // player logs in; the first logged-in read is skipped (op may lag a tick)...
        runLastScheduled();
        assertEquals("first logged-in read must not run the check", 1, registry.devicesOf(steve).size());
        assertEquals("one more read must be scheduled", 1, scheduled.size());
        runLastScheduled(); // ...and the next one runs it
        assertTrue(registry.devicesOf(steve).isEmpty());
    }

    @Test
    public void checkStopsAfterMaxTriesWhileUnauthenticated() {
        UUID steve = enrollOne();
        Player p = fakePlayer(steve, new AtomicBoolean(false));
        guard(p2 -> false).schedule(plugin, fakeScheduler(), uuid -> p, p, 100L);
        for (int i = 0; i < StaffJoinGuard.MAX_TRIES; i++) {
            assertEquals("retry scheduled at try " + i, 1, scheduled.size());
            runLastScheduled();
        }
        assertTrue("no further retry after MAX_TRIES", scheduled.isEmpty());
        assertEquals("devices never removed while unauthenticated", 1, registry.devicesOf(steve).size());
    }

    @Test
    public void rejoinCancelsThePreviousPendingCheck() {
        UUID steve = enrollOne();
        AtomicBoolean hasStaff = new AtomicBoolean(false);
        Player p = fakePlayer(steve, hasStaff);
        StaffJoinGuard g = guard(p2 -> true);
        BukkitScheduler scheduler = fakeScheduler();
        g.schedule(plugin, scheduler, uuid -> p, p, 100L);
        g.schedule(plugin, scheduler, uuid -> p, p, 100L); // rejoin: first task cancelled
        assertEquals(2, scheduled.size());
        assertEquals("the first join's check must be cancelled", Collections.singletonList(1), cancelledIds);
        runLastScheduled(); // only the second join's check runs
        assertTrue(registry.devicesOf(steve).isEmpty());
    }
}
