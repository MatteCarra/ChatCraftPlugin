package app.chatcraft.plugin;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.logging.Logger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

public class NotifySecretBootstrapTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static NotifyConfig config(boolean enabled) {
        final YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("notifications.enabled", enabled);
        return new NotifyConfig(new PluginConfig.ConfigSource() {
            @Override
            public Object get(String path) {
                return yaml.get(path);
            }
        }, Logger.getLogger("NotifySecretBootstrapTest"));
    }

    private File file() {
        return new File(tmp.getRoot(), "credentials.yml");
    }

    @Test
    public void secretCreatedWhenEnabledAndMissing() throws Exception {
        CredentialStore store = new FileCredentialStore(file());
        NotifySecretBootstrap.ensure(store, config(true));
        assertEquals(32, store.loadNotifySecret().length);
        assertFalse(java.util.Arrays.equals(new byte[32], store.loadNotifySecret()));
    }

    @Test
    public void secretNotCreatedWhenDisabled() throws Exception {
        CredentialStore store = new FileCredentialStore(file());
        NotifySecretBootstrap.ensure(store, config(false));
        assertNull(store.loadNotifySecret());
        assertFalse(file().exists());
    }

    @Test
    public void existingSecretKept() throws Exception {
        CredentialStore store = new FileCredentialStore(file());
        byte[] secret = NotifyKeys.randomBytes(32);
        store.saveNotifySecret(secret);
        NotifySecretBootstrap.ensure(store, config(true));
        assertArrayEquals(secret, store.loadNotifySecret());
    }

    /** Replacing it would silently cut off every subscriber, so the owner has to look. */
    @Test
    public void unreadableSecretIsNotReplaced() throws Exception {
        Files.write(file().toPath(), "notify-secret: not-a-secret!\n".getBytes(StandardCharsets.UTF_8));
        try {
            NotifySecretBootstrap.ensure(new FileCredentialStore(file()), config(true));
            fail("expected an IOException");
        } catch (IOException expected) {
            assertFalse(expected.getMessage().contains("not-a-secret!"));
        }
        assertEquals("notify-secret: not-a-secret!\n",
                new String(Files.readAllBytes(file().toPath()), StandardCharsets.UTF_8));
    }
}
