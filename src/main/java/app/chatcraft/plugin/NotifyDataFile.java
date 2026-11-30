package app.chatcraft.plugin;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.logging.Logger;

/**
 * A small YAML data file of server notifications. Changes stay in memory until {@link #flush()}, which writes
 * atomically and owner-only (like staff.json), so callers on the main thread never wait for the disk.
 * Subclasses guard their data with {@code this} and set {@link #dirty} on every change. The contents are never
 * logged and never leave the server.
 */
abstract class NotifyDataFile {

    private final File file;
    private final Logger logger;
    private final Object writeLock = new Object();
    /** Guarded by {@code this}. */
    boolean dirty;

    NotifyDataFile(File file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    /** Puts the current data into {@code yaml}; called while holding {@code this}. */
    abstract void write(YamlConfiguration yaml);

    /** The file's contents; empty when there is no file. An unreadable file is renamed aside, never overwritten. */
    final YamlConfiguration read() {
        YamlConfiguration yaml = new YamlConfiguration();
        if (!file.exists()) {
            return yaml;
        }
        try {
            yaml.loadFromString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            return yaml;
        } catch (Exception e) {
            // Only the exception's type: a parser message quotes the file.
            logger.warning("[ChatCraft] could not read " + file.getName() + " (" + e.getClass().getSimpleName()
                    + "), starting empty");
            File aside = new File(file.getAbsoluteFile().getParentFile(),
                    file.getName() + ".corrupt-" + System.currentTimeMillis());
            if (!file.renameTo(aside)) {
                logger.warning("[ChatCraft] could not keep a copy of the unreadable " + file.getName());
            }
            return new YamlConfiguration();
        }
    }

    /** Writes the file when something changed. A failed write is logged and tried again by the next flush. */
    public void flush() {
        synchronized (writeLock) {
            YamlConfiguration yaml = new YamlConfiguration();
            synchronized (this) {
                if (!dirty) {
                    return;
                }
                write(yaml);
                dirty = false;
            }
            try {
                File parent = file.getAbsoluteFile().getParentFile();
                if (!parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("cannot create " + parent);
                }
                PushKeyStore.writeAtomic(file.getAbsoluteFile(),
                        yaml.saveToString().getBytes(StandardCharsets.UTF_8), logger);
            } catch (IOException e) {
                synchronized (this) {
                    dirty = true;
                }
                logger.warning("[ChatCraft] could not write " + file.getName() + " ("
                        + e.getClass().getSimpleName() + ")");
            }
        }
    }
}
