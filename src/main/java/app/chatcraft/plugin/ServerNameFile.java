package app.chatcraft.plugin;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.logging.Logger;

/**
 * {@code server-name.yml}: the name an operator chose with {@code /chatcraft name}. The file is read on every
 * {@link #load()} so a hand edit counts at the next heartbeat; a name that does not follow {@link ServerNameRule}
 * (or a file that cannot be read) counts as no name.
 */
class ServerNameFile {

    private final File file;
    private final Logger logger;

    ServerNameFile(File file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    /** The saved name when it is valid, else null. */
    String load() {
        if (!file.isFile()) {
            return null;
        }
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            Object name = yaml.get("name");
            return name instanceof String ? ServerNameRule.check((String) name).name : null;
        } catch (Exception e) {
            // Only the exception's type: a parser message quotes the file.
            logger.warning("[ChatCraft] could not read " + file.getName() + " (" + e.getClass().getSimpleName() + ")");
            return null;
        }
    }

    /** Saves a name that already passed {@link ServerNameRule}. */
    void save(String name) throws IOException {
        File parent = file.getAbsoluteFile().getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot create " + parent);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("name", name);
        PushKeyStore.writeAtomic(file.getAbsoluteFile(), yaml.saveToString().getBytes(StandardCharsets.UTF_8), logger);
    }
}
