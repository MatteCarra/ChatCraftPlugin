package app.chatcraft.plugin;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * Whether this server's players are premium accounts. A server behind a BungeeCord or Velocity proxy runs with
 * {@code online-mode=false} even when the proxy authenticates everyone, so the UUIDs of those who join decide:
 * a Mojang account has a version-4 UUID, an offline (name-derived) one version 3. Other versions say nothing
 * and are ignored, among them Floodgate's version-0 UUIDs of Bedrock players.
 *
 * <p>A server whose port players can reach directly, around its proxy, accepts spoofed UUIDs; closing that port
 * is the owner's job, as it is for operator permissions.</p>
 *
 * <p>Thread-safe: joins arrive on the main thread, {@link #premium} is also asked from async threads.</p>
 */
class PremiumDetector {

    private static final int RECENT = 10;
    private static final int OFFLINE_VERSION = 3;
    private static final int MOJANG_VERSION = 4;

    private final NotifyStateFile saved;
    private final Executor writer;
    /** Guarded by {@code this}; the last distinct players who joined since start, the latest last. */
    private final Map<UUID, Boolean> recent = new LinkedHashMap<UUID, Boolean>();

    /** @param writer runs the file write, off the thread of the join */
    PremiumDetector(NotifyStateFile saved, Executor writer) {
        this.saved = saved;
        this.writer = writer;
    }

    void onJoin(UUID player) {
        int version = player.version();
        if (version != MOJANG_VERSION && version != OFFLINE_VERSION) {
            return;
        }
        synchronized (this) {
            recent.remove(player); // a rejoin moves the player to the end
            recent.put(player, version == MOJANG_VERSION);
            if (recent.size() > RECENT) {
                Iterator<UUID> oldest = recent.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
            Boolean result = !recent.containsValue(false);
            if (result.equals(saved.premium())) {
                return;
            }
            saved.setPremium(result);
        }
        writer.execute(saved::flush);
    }

    /**
     * True when the server is in online mode, or when the recent joins are all Mojang accounts. Until someone
     * joins after a start, the result saved before it stands.
     */
    synchronized boolean premium(boolean bukkitOnlineMode) {
        return bukkitOnlineMode || Boolean.TRUE.equals(saved.premium());
    }
}
