package app.chatcraft.plugin;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * {@code notify-schedule.yml}: delayed personal notifications waiting for their due time, in the order they were
 * added. At most {@value #MAX_PER_PLAYER} per player (the oldest is dropped) and {@value #MAX_TOTAL} in all (the
 * soonest due are kept). Thread-safe; changes are written by {@link #flush()}.
 */
public class NotifySchedule extends NotifyDataFile {

    public static final int MAX_PER_PLAYER = 5;
    public static final int MAX_TOTAL = 10000;

    public static final class Entry {
        public final UUID player;
        /** A newer entry with the same player and key replaces this one; null never replaces. */
        public final String key;
        public final String text;
        /** Unix seconds. */
        public final long due;

        Entry(UUID player, String key, String text, long due) {
            this.player = player;
            this.key = key;
            this.text = text;
            this.due = due;
        }
    }

    private final List<Entry> entries = new ArrayList<Entry>();

    public NotifySchedule(File file, Logger logger) {
        super(file, logger);
        for (Map<?, ?> raw : read().getMapList("entries")) {
            Object player = raw.get("player");
            String key = string(raw.get("key"));
            String text = string(raw.get("text"));
            Object due = raw.get("due");
            if (!(player instanceof String) || text == null || !(due instanceof Number)) {
                continue;
            }
            try {
                entries.add(new Entry(UUID.fromString((String) player), key, text, ((Number) due).longValue()));
            } catch (IllegalArgumentException ignored) {
                // a hand-edited line
            }
        }
    }

    /** SnakeYaml writes a string with emoji or other "unprintable" characters as !!binary (its UTF-8 bytes). */
    private static String string(Object value) {
        if (value instanceof byte[]) {
            return new String((byte[]) value, StandardCharsets.UTF_8);
        }
        return value instanceof String ? (String) value : null;
    }

    /** Adds an entry; false when the schedule is full of sooner ones, so this one was not kept. */
    public synchronized boolean add(UUID player, String key, String text, long due) {
        if (key != null) {
            for (int i = entries.size() - 1; i >= 0; i--) {
                Entry e = entries.get(i);
                if (e.player.equals(player) && key.equals(e.key)) {
                    entries.remove(i);
                }
            }
        }
        Entry added = new Entry(player, key, text, due);
        entries.add(added);
        dirty = true;

        int mine = 0;
        int oldest = -1;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).player.equals(player)) {
                mine++;
                if (oldest < 0) {
                    oldest = i;
                }
            }
        }
        if (mine > MAX_PER_PLAYER) {
            entries.remove(oldest);
        }
        if (entries.size() > MAX_TOTAL) {
            int latest = 0;
            for (int i = 1; i < entries.size(); i++) {
                if (entries.get(i).due >= entries.get(latest).due) {
                    latest = i;
                }
            }
            return entries.remove(latest) != added;
        }
        return true;
    }

    /** Removes and returns the entry due soonest, or null when none is due at {@code now}. */
    public synchronized Entry pollDue(long now) {
        int soonest = -1;
        for (int i = 0; i < entries.size(); i++) {
            long due = entries.get(i).due;
            if (due <= now && (soonest < 0 || due < entries.get(soonest).due)) {
                soonest = i;
            }
        }
        if (soonest < 0) {
            return null;
        }
        dirty = true;
        return entries.remove(soonest);
    }

    /** A copy of the schedule, oldest added first. */
    public synchronized List<Entry> entries() {
        return new ArrayList<Entry>(entries);
    }

    public synchronized void clear() {
        entries.clear();
        dirty = true;
    }

    @Override
    void write(YamlConfiguration yaml) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>(entries.size());
        for (Entry e : entries) {
            Map<String, Object> raw = new LinkedHashMap<String, Object>();
            raw.put("player", e.player.toString());
            if (e.key != null) {
                raw.put("key", e.key);
            }
            raw.put("text", e.text);
            raw.put("due", e.due);
            out.add(raw);
        }
        yaml.set("entries", out);
    }
}
