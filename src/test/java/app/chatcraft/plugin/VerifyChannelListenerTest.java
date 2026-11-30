package app.chatcraft.plugin;

import org.bukkit.entity.Player;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class VerifyChannelListenerTest {

    @Test
    public void channelIsLegacyBelow113() {
        assertEquals(VerifyChannelListener.LEGACY_CHANNEL, VerifyChannelListener.channelNameFor("1.8.8-R0.1-SNAPSHOT"));
        assertEquals(VerifyChannelListener.LEGACY_CHANNEL, VerifyChannelListener.channelNameFor("1.8-R0.1-SNAPSHOT"));
        assertEquals(VerifyChannelListener.LEGACY_CHANNEL, VerifyChannelListener.channelNameFor("1.12.2-R0.1-SNAPSHOT"));
    }

    @Test
    public void channelIsNamespacedFrom113Up() {
        assertEquals(VerifyChannelListener.MODERN_CHANNEL, VerifyChannelListener.channelNameFor("1.13-R0.1-SNAPSHOT"));
        assertEquals(VerifyChannelListener.MODERN_CHANNEL, VerifyChannelListener.channelNameFor("1.13.2-R0.1-SNAPSHOT"));
        assertEquals(VerifyChannelListener.MODERN_CHANNEL, VerifyChannelListener.channelNameFor("1.20.6-R0.1-SNAPSHOT"));
        assertEquals(VerifyChannelListener.MODERN_CHANNEL, VerifyChannelListener.channelNameFor("1.21.11-R0.1-SNAPSHOT"));
    }

    @Test
    public void unparseableVersionFallsBackToModern() {
        assertEquals(VerifyChannelListener.MODERN_CHANNEL, VerifyChannelListener.channelNameFor("garbage"));
        assertEquals(VerifyChannelListener.MODERN_CHANNEL, VerifyChannelListener.channelNameFor(null));
    }

    @Test
    public void nonOpPlayerMessageStillCompletesVerification() throws Exception {
        final UUID operator = UUID.randomUUID();
        final String token = "tok-abc123";
        BackendClient backend = new BackendClient() {
            @Override public RegisterResult register(String host, int port, UUID op) {
                RegisterResult r = new RegisterResult();
                r.token = token;
                r.expiresAt = Instant.now().getEpochSecond() + 900;
                r.link = "https://chatcraft.app/v/" + token;
                return r;
            }
            @Override public SeenResult seen(String t, UUID op) {
                SeenResult r = new SeenResult();
                r.affiliationId = 7;
                r.key = "secret-key";
                return r;
            }
            @Override public HeartbeatResult heartbeat(int id, String key, HeartbeatBody body) {
                throw new UnsupportedOperationException();
            }
            @Override public PersonalLinkResult personalLink(int id, String key, String playerRef, String topicRef) {
                throw new UnsupportedOperationException();
            }
            @Override public SendResult send(int id, String key, String kind, String ref, String idempotencyKey, com.google.gson.JsonObject envelope) {
                throw new UnsupportedOperationException();
            }
            @Override public void rotate(int id, String key) {
                throw new UnsupportedOperationException();
            }
            @Override public void appeal(int id, String key, String text) {
                throw new UnsupportedOperationException();
            }
        };
        final CredentialStore store = new CredentialStore() {
            Credentials saved;
            @Override public void save(int affiliationId, String key) { saved = new Credentials(affiliationId, key); }
            @Override public Credentials load() { return saved; }
            @Override public byte[] loadNotifySecret() { return null; }
            @Override public void saveNotifySecret(byte[] secret) { }
        };
        VerificationService service = new VerificationService(backend, Clock.fixed(Instant.now(), ZoneOffset.UTC), store);
        service.start(operator, "play.example.com", 25565);
        VerifyChannelListener listener = new VerifyChannelListener(service, Logger.getAnonymousLogger(),
                VerifyChannelListener.MODERN_CHANNEL);
        Player player = (Player) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getUniqueId")) return operator;
                    if (method.getName().equals("isOp")) return false;
                    throw new UnsupportedOperationException(method.getName());
                });
        listener.onPluginMessageReceived(VerifyChannelListener.MODERN_CHANNEL, player,
                token.getBytes(StandardCharsets.UTF_8));
        assertNotNull(store.load());
        assertEquals("secret-key", store.load().key);
    }
}
