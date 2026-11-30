package app.chatcraft.plugin;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * The accepted notifications of the last 24 hours, by their {@code mid}, so that an app's "opened" echo can be
 * matched (docs/shared/notifications/CONTRACT.md section 9). In memory only; thread-safe.
 */
public class MidLog {

    public static final long KEEP_SECONDS = 24L * 3600;

    public static final class Entry {
        /** "topic" or "player". */
        public final String kind;
        /** The topic's config id, null for a player notification. */
        public final String topicId;
        /** The recipient of a player notification, null for a topic one. */
        public final UUID uuid;
        /** The {@code ts} of the message, Unix seconds. */
        public final long sentAt;

        Entry(String kind, String topicId, UUID uuid, long sentAt) {
            this.kind = kind;
            this.topicId = topicId;
            this.uuid = uuid;
            this.sentAt = sentAt;
        }
    }

    private final LongSupplier clockSeconds;
    private final Map<String, Entry> entries = new LinkedHashMap<String, Entry>();

    public MidLog(LongSupplier clockSeconds) {
        this.clockSeconds = clockSeconds;
    }

    public synchronized void put(String mid, String kind, String topicId, UUID uuid, long sentAt) {
        // Insertion order is close to age order: purging from the head keeps the map small.
        for (Iterator<Entry> it = entries.values().iterator(); it.hasNext() && expired(it.next()); ) {
            it.remove();
        }
        entries.put(mid, new Entry(kind, topicId, uuid, sentAt));
    }

    /** The notification with this mid, or null when it is unknown or older than 24 hours. */
    public synchronized Entry get(String mid) {
        Entry entry = entries.get(mid);
        return entry == null || expired(entry) ? null : entry;
    }

    public synchronized void clear() {
        entries.clear();
    }

    private boolean expired(Entry entry) {
        return clockSeconds.getAsLong() - entry.sentAt > KEEP_SECONDS;
    }
}
