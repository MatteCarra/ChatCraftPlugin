package app.chatcraft.plugin;

import app.chatcraft.plugin.CommandFixture.Chat;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.md_5.bungee.api.chat.ClickEvent;
import org.junit.Before;
import org.junit.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PromoteCommandTest {

    private static final Instant NOW = Instant.ofEpochSecond(1_796_083_200L);
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static final class StubCredentials implements CredentialStore {
        Credentials creds;
        IOException loadError;

        @Override
        public void save(int affiliationId, String key) {
            creds = new Credentials(affiliationId, key);
        }

        @Override
        public Credentials load() throws IOException {
            if (loadError != null) throw loadError;
            return creds;
        }

        @Override
        public byte[] loadNotifySecret() {
            return null;
        }

        @Override
        public void saveNotifySecret(byte[] secret) {
            throw new UnsupportedOperationException();
        }
    }

    private Map<String, Object> rawConfig;
    private StubCredentials credentials;
    private List<String> logs;
    private Logger logger;

    @Before
    public void setUp() {
        rawConfig = new HashMap<String, Object>();
        rawConfig.put("address", "Play.Example.NET:25570");
        credentials = new StubCredentials();
        credentials.save(42, "bearer-secret-key-value");
        logs = new ArrayList<String>();
        logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                logs.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
    }

    private PromoteCommand command() {
        PluginConfig cfg = new PluginConfig(rawConfig::get, logger);
        return new PromoteCommand(cfg, credentials, CLOCK, logger);
    }

    @Test
    public void verifiedServerUsesConfigAddressAndAttachesValidSignedPv() throws Exception {
        Chat chat = CommandFixture.console();
        command().onCommand(chat.sender, null, "chatcraft", new String[]{"promote"});

        String url = findUrl(chat.lines);
        assertNotNull(chat.all(), url);
        assertTrue(url, url.startsWith("https://chatcraft.app/owners/promote/?host=play.example.net&port=25570&v=1&pv="));
        assertTrue(chat.all(), chat.all().contains("plugin-verified"));

        String pv = url.substring(url.indexOf("&pv=") + 4);
        assertTrue(pv, pv.matches("^[A-Za-z0-9._~-]{1,600}$"));

        String[] parts = pv.split("\\.");
        assertEquals(2, parts.length);
        String payloadJson = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
        JsonObject payload = new JsonParser().parse(payloadJson).getAsJsonObject();
        assertEquals(1, payload.get("v").getAsInt());
        assertEquals(42, payload.get("id").getAsInt());
        assertEquals("play.example.net", payload.get("host").getAsString());
        assertEquals(25570, payload.get("port").getAsInt());
        assertEquals(NOW.getEpochSecond() + PromoteCommand.TTL_SECONDS, payload.get("exp").getAsLong());

        // Backend verifier recomputes HMAC-SHA256(key_hash_hex_utf8, "cc-promote-v1\n" + payloadB64)
        String keyHashHex = sha256Hex("bearer-secret-key-value");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(keyHashHex.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] expectedSig = mac.doFinal(("cc-promote-v1\n" + parts[0]).getBytes(StandardCharsets.UTF_8));
        String expectedB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(expectedSig);
        assertEquals(expectedB64, parts[1]);
        // The bearer secret itself never appears in output or logs
        assertFalse(chat.all().contains("bearer-secret-key-value"));
        assertFalse(chat.all().contains(keyHashHex));
    }

    @Test
    public void explicitAddressOverridesConfigAndNormalizes() {
        Chat chat = CommandFixture.player(UUID.randomUUID(), "Admin", CommandAuth.ADMIN);
        command().onCommand(chat.sender, null, "chatcraft", new String[]{"promote", "MC.Other.Org."});

        String url = findUrl(chat.lines);
        assertNotNull(url);
        assertTrue(url, url.startsWith("https://chatcraft.app/owners/promote/?host=mc.other.org&port=25565&v=1&pv="));
        assertFalse(chat.clickable().isEmpty());
        for (net.md_5.bungee.api.chat.BaseComponent c : chat.clickable()) {
            assertEquals(ClickEvent.Action.OPEN_URL, c.getClickEvent().getAction());
            assertEquals(url, c.getClickEvent().getValue());
        }
    }

    @Test
    public void unverifiedServerOmitsPvAndSuggestsVerify() {
        credentials.creds = null;
        Chat chat = CommandFixture.console();
        command().onCommand(chat.sender, null, "chatcraft", new String[]{"promote"});

        String url = findUrl(chat.lines);
        assertEquals("https://chatcraft.app/owners/promote/?host=play.example.net&port=25570&v=1", url);
        assertTrue(chat.all(), chat.all().contains("/chatcraft verify"));
    }

    @Test
    public void unreadableCredentialsLogsWithoutKeyAndOmitsPv() {
        credentials.loadError = new IOException("permission denied");
        Chat chat = CommandFixture.console();
        command().onCommand(chat.sender, null, "chatcraft", new String[]{"promote"});

        String url = findUrl(chat.lines);
        assertEquals("https://chatcraft.app/owners/promote/?host=play.example.net&port=25570&v=1", url);
        assertFalse(logs.isEmpty());
        assertFalse(logs.get(0).contains("bearer-secret-key-value"));
    }

    @Test
    public void missingAddressExplainsHowToSupplyOne() {
        rawConfig.remove("address");
        Chat chat = CommandFixture.console();
        command().onCommand(chat.sender, null, "chatcraft", new String[]{"promote"});

        assertNull(findUrl(chat.lines));
        assertTrue(chat.all(), chat.all().contains("/chatcraft promote host[:port]"));
    }

    @Test
    public void invalidAddressReportsErrorAndPrintsNoUrl() {
        Chat chat = CommandFixture.console();
        command().onCommand(chat.sender, null, "chatcraft", new String[]{"promote", "bad.host:99999"});

        assertNull(findUrl(chat.lines));
        assertTrue(chat.all(), chat.all().contains("not a valid address"));
    }

    private static String findUrl(List<String> lines) {
        for (String line : lines) {
            String t = line.trim();
            if (t.startsWith("https://")) return t;
        }
        return null;
    }

    private static String sha256Hex(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(64);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16))
                    .append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
