package app.chatcraft.plugin;

import com.google.gson.JsonObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.junit.Assert.*;

public class NotifyKeysTest {

    private final JsonObject vectors = NotifyVectors.load();
    private final JsonObject inputs = vectors.getAsJsonObject("inputs");

    private static String str(JsonObject o, String name) {
        return o.get(name).getAsString();
    }

    private static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }

    @Test
    public void derivedValuesMatchVectors() {
        byte[] secret = NotifyKeys.fromB64url(str(inputs, "notifySecretB64url"));
        UUID uuid = UUID.fromString(str(inputs, "uuid"));
        String topicId = str(inputs, "topicId");
        JsonObject derived = vectors.getAsJsonObject("derived");

        assertEquals(32, secret.length);
        assertEquals(str(derived, "playerRef"), NotifyKeys.playerRef(secret, uuid));
        assertEquals(str(derived, "topicRef"), NotifyKeys.topicRef(secret, topicId));
        byte[] topicKey = NotifyKeys.topicKey(secret, topicId);
        assertEquals(32, topicKey.length);
        assertEquals(str(derived, "topicKeyB64url"), NotifyKeys.b64url(topicKey));
        assertEquals(str(derived, "topicKeyB64"), b64(topicKey));
        byte[] playerKey = NotifyKeys.playerKey(secret, uuid);
        assertEquals(32, playerKey.length);
        assertEquals(str(derived, "playerKeyB64url"), NotifyKeys.b64url(playerKey));
        assertEquals(str(derived, "playerKeyB64"), b64(playerKey));
    }

    @Test
    public void aadMatchesVectorHex() {
        int affiliationId = inputs.get("affiliationId").getAsInt();
        JsonObject aad = vectors.getAsJsonObject("aad");
        for (String kind : new String[]{"topic", "player"}) {
            String ref = str(vectors.getAsJsonObject("derived"), kind + "Ref");
            byte[] actual = NotifyKeys.aad(affiliationId, kind, ref);
            assertEquals(str(aad, kind + "Hex"), hex(actual));
            assertEquals(str(aad, kind), new String(actual, StandardCharsets.UTF_8));
        }
    }

    @Test
    public void b64urlRoundTripsTheVectorSecretWithoutPadding() {
        String encoded = str(inputs, "notifySecretB64url");
        assertEquals(encoded, NotifyKeys.b64url(NotifyKeys.fromB64url(encoded)));
        assertEquals("-_8", NotifyKeys.b64url(new byte[]{(byte) 0xfb, (byte) 0xff}));
    }

    @Test
    public void randomIdsAre16BytesAs22Characters() {
        String id = NotifyKeys.randomId22();
        assertTrue(id, id.matches("[A-Za-z0-9_-]{22}"));
        assertEquals(16, NotifyKeys.fromB64url(id).length);
        assertNotEquals(id, NotifyKeys.randomId22());
    }

    @Test
    public void randomBytesHaveTheAskedLength() {
        byte[] a = NotifyKeys.randomBytes(32);
        assertEquals(32, a.length);
        assertNotEquals(hex(a), hex(NotifyKeys.randomBytes(32)));
    }
}
