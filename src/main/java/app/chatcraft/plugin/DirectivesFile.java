package app.chatcraft.plugin;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.logging.Logger;

/**
 * {@code directives.yml}: server directives toggled with {@code /chatcraft directives}. Stored separately from
 * {@code config.yml} so saving never strips comments from {@code config.yml}. Read on every load so a hand edit
 * takes effect immediately.
 */
class DirectivesFile {

    private static final String KEY_JOIN_ANNOUNCEMENT = "join-announcement";

    private final File file;
    private final Logger logger;

    DirectivesFile(File file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    /** The saved {@code join-announcement} boolean, or {@code null} when absent, invalid, or unreadable. */
    Boolean loadJoinAnnouncement() {
        if (!file.isFile()) {
            return null;
        }
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            Object raw = yaml.get(KEY_JOIN_ANNOUNCEMENT);
            return raw instanceof Boolean ? (Boolean) raw : null;
        } catch (Exception e) {
            // Only the exception's type: a parser message quotes the file.
            logger.warning("[ChatCraft] could not read " + file.getName() + " (" + e.getClass().getSimpleName() + ")");
            return null;
        }
    }

    /** Atomically saves {@code join-announcement} as UTF-8 YAML. */
    void saveJoinAnnouncement(boolean enabled) throws IOException {
        File parent = file.getAbsoluteFile().getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot create " + parent);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set(KEY_JOIN_ANNOUNCEMENT, enabled);
        PushKeyStore.writeAtomic(file.getAbsoluteFile(), yaml.saveToString().getBytes(StandardCharsets.UTF_8), logger);
    }
}
