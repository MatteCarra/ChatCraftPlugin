package app.chatcraft.plugin;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * {@code notify-personal.yml}: the players this server issued a personal-link token to. Personal notifications are
 * sent only to them. Thread-safe; changes are written by {@link #flush()}.
 */
public class PersonalLinkList extends NotifyDataFile {

    private final Set<UUID> players = new LinkedHashSet<UUID>();

    public PersonalLinkList(File file, Logger logger) {
        super(file, logger);
        for (String value : read().getStringList("players")) {
            try {
                players.add(UUID.fromString(value));
            } catch (IllegalArgumentException ignored) {
                // a hand-edited line
            }
        }
    }

    public synchronized void add(UUID player) {
        if (players.add(player)) {
            dirty = true;
        }
    }

    public synchronized boolean contains(UUID player) {
        return players.contains(player);
    }

    /** A copy of the list. */
    public synchronized List<UUID> entries() {
        return new ArrayList<UUID>(players);
    }

    public synchronized void clear() {
        players.clear();
        dirty = true;
    }

    @Override
    void write(YamlConfiguration yaml) {
        List<String> values = new ArrayList<String>(players.size());
        for (UUID player : players) {
            values.add(player.toString());
        }
        yaml.set("players", values);
    }
}
