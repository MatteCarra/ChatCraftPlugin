package app.chatcraft.plugin;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class StaffJoinGuardTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private StaffRegistry registry;
    private TokenIssuer tokens;
    private StaffService service;
    private StaffJoinGuard guard;
    private Runnable scheduled;
    private Plugin plugin;

    @Before
    public void setUp() throws Exception {
        Clock clock = Clock.fixed(Instant.parse("2026-11-17T12:00:00Z"), ZoneOffset.UTC);
        registry = new StaffRegistry(new File(tmp.getRoot(), "staff.json"));
        tokens = new TokenIssuer(clock);
        service = new StaffService(registry, new StaffConfig(new YamlConfiguration(), Logger.getLogger("t")), tokens, clock, Collections::emptyList);
        guard = new StaffJoinGuard(service);
        plugin = (Plugin) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> { throw new UnsupportedOperationException(method.getName()); });
    }

    private BukkitScheduler fakeScheduler() {
        return (BukkitScheduler) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{BukkitScheduler.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("runTaskLater") && args.length == 3) {
                        scheduled = (Runnable) args[1];
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Player fakePlayer(UUID uuid, boolean hasStaff) {
        return (Player) Proxy.newProxyInstance(StaffJoinGuardTest.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getUniqueId")) return uuid;
                    if (method.getName().equals("hasPermission")) return hasStaff;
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

    @Test
    public void deferredCheckRemovesDevicesWhenPermissionAbsent() {
        UUID steve = enrollOne();
        Player p = fakePlayer(steve, false);
        Function<UUID, Player> online = uuid -> p;
        guard.schedule(plugin, fakeScheduler(), online, p, 100L);
        assertEquals(1, registry.devicesOf(steve).size()); // not removed at schedule time
        scheduled.run();
        assertTrue("deferred check without permission removes devices", registry.devicesOf(steve).isEmpty());
    }

    @Test
    public void deferredCheckKeepsDevicesWhenPermissionPresent() {
        UUID steve = enrollOne();
        Player p = fakePlayer(steve, true);
        guard.schedule(plugin, fakeScheduler(), uuid -> p, p, 100L);
        scheduled.run();
        assertEquals(1, registry.devicesOf(steve).size());
    }

    @Test
    public void deferredCheckSkipsRemovalWhenPlayerQuit() {
        UUID steve = enrollOne();
        Player p = fakePlayer(steve, false);
        guard.schedule(plugin, fakeScheduler(), uuid -> null, p, 100L);
        scheduled.run(); // must not throw, must not remove
        assertEquals(1, registry.devicesOf(steve).size());
    }
}
