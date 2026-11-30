package app.chatcraft.plugin;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class FileCredentialStoreTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void saveThenLoadRoundTrips() throws Exception {
        File file = new File(tmp.getRoot(), "ChatCraft/credentials.yml");
        FileCredentialStore store = new FileCredentialStore(file);
        assertNull(store.load()); // absent before first save
        store.save(42, "key-with-\"quotes\"-and-\\-backslash");
        CredentialStore.Credentials c = store.load();
        assertEquals(42, c.affiliationId);
        assertEquals("key-with-\"quotes\"-and-\\-backslash", c.key);
    }

    @Test
    public void fileIsReadableByOwnerOnly() throws Exception {
        File file = new File(tmp.getRoot(), "credentials.yml");
        FileCredentialStore store = new FileCredentialStore(file);
        store.save(7, "secret");
        try {
            assertEquals(PosixFilePermissions.fromString("rw-------"),
                    Files.getPosixFilePermissions(file.toPath()));
        } catch (UnsupportedOperationException e) {
            // non-POSIX filesystem (e.g. Windows): permission bits do not apply
        }
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        String text = join(lines);
        assertTrue(text.contains("affiliationId: 7"));
        assertTrue(text.contains("key:"));
        // the plain key must not sit unquoted in a way YAML parsers would mangle:
        // it is written as a double-quoted scalar
        assertTrue(text.contains("\"secret\""));
    }

    @Test
    public void loadIgnoresCommentsAndUnknownKeys() throws Exception {
        File file = new File(tmp.getRoot(), "credentials.yml");
        Files.write(file.toPath(), (
                "# comment\n" +
                "affiliationId: 9\n" +
                "somethingElse: x\n" +
                "key: \"abc\"\n").getBytes(StandardCharsets.UTF_8));
        CredentialStore.Credentials c = new FileCredentialStore(file).load();
        assertEquals(9, c.affiliationId);
        assertEquals("abc", c.key);
    }

    private static byte[] secret(int seed) {
        byte[] bytes = new byte[32];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (seed + i);
        }
        return bytes;
    }

    @Test
    public void saveKeepsNotifySecret() throws Exception {
        File file = new File(tmp.getRoot(), "credentials.yml");
        FileCredentialStore store = new FileCredentialStore(file);
        store.save(7, "first");
        store.saveNotifySecret(secret(1));
        store.save(7, "second"); // re-verification
        assertArrayEquals(secret(1), new FileCredentialStore(file).loadNotifySecret());
        assertEquals("second", store.load().key);
    }

    @Test
    public void saveNotifySecretKeepsCredentials() throws Exception {
        File file = new File(tmp.getRoot(), "ChatCraft/credentials.yml");
        FileCredentialStore store = new FileCredentialStore(file);
        assertNull(store.loadNotifySecret());
        store.saveNotifySecret(secret(1)); // before verification: no credentials yet
        assertNull(store.load());
        store.save(42, "key-with-\"quotes\"");
        store.saveNotifySecret(secret(2));
        assertEquals(42, store.load().affiliationId);
        assertEquals("key-with-\"quotes\"", store.load().key);
        assertArrayEquals(secret(2), store.loadNotifySecret());
        String text = join(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
        assertTrue(text.contains("\nnotify-secret: " + NotifyKeys.b64url(secret(2)) + "\n"));
    }

    @Test
    public void notifySecretFileIsOwnerOnly() throws Exception {
        File file = new File(tmp.getRoot(), "credentials.yml");
        new FileCredentialStore(file).saveNotifySecret(secret(1));
        try {
            assertEquals(PosixFilePermissions.fromString("rw-------"),
                    Files.getPosixFilePermissions(file.toPath()));
        } catch (UnsupportedOperationException e) {
            // non-POSIX filesystem (e.g. Windows): permission bits do not apply
        }
    }

    @Test
    public void notifySecretOfWrongLengthIsRefused() throws Exception {
        FileCredentialStore store = new FileCredentialStore(new File(tmp.getRoot(), "credentials.yml"));
        try {
            store.saveNotifySecret(new byte[16]);
            fail("expected an IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertNull(store.loadNotifySecret());
        }
    }

    private static String join(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String l : lines) {
            sb.append(l).append('\n');
        }
        return sb.toString();
    }
}
