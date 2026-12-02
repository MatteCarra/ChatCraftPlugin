package app.chatcraft.plugin;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

import static org.junit.Assert.*;

public class PushCryptoTest {

    private static String randomKeyB64() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    private static JsonObject payload(String body) {
        JsonObject p = new JsonObject();
        p.addProperty("body", body);
        return p;
    }

    private static int cipherLen(JsonObject envelope) {
        return Base64.getDecoder().decode(envelope.get("c").getAsString()).length;
    }

    @Test
    public void roundTrip() {
        String key = randomKeyB64();
        JsonObject env = PushCrypto.encrypt(key, "dev1", payload("hello"));
        assertEquals(PushCrypto.VERSION, env.get("v").getAsInt());
        JsonObject dec = PushCrypto.decrypt(key, "dev1", env);
        assertEquals("hello", dec.get("body").getAsString());
    }

    @Test
    public void shortPayloadCiphertextIsOneBucketPlusTag() {
        String key = randomKeyB64();
        // {"body":"hi"} is 12 bytes: 2-byte length + 12 = 14 -> one 256-byte bucket, + 16 tag
        assertEquals(256 + 16, cipherLen(PushCrypto.encrypt(key, "dev1", payload("hi"))));
    }

    @Test
    public void payloadOverOneBucketCrossesToTwoBuckets() {
        String key = randomKeyB64();
        String big = new String(new char[300]).replace('\0', 'x'); // 300 bytes
        // 2 + 300 = 302 -> two 256-byte buckets = 512, + 16 tag
        assertEquals(512 + 16, cipherLen(PushCrypto.encrypt(key, "dev1", payload(big))));
    }

    @Test
    public void tamperedCiphertextFails() {
        String key = randomKeyB64();
        JsonObject env = PushCrypto.encrypt(key, "dev1", payload("hi"));
        byte[] c = Base64.getDecoder().decode(env.get("c").getAsString());
        c[0] ^= 1;
        env.addProperty("c", Base64.getEncoder().encodeToString(c));
        try {
            PushCrypto.decrypt(key, "dev1", env);
            fail("tampered ciphertext must not decrypt");
        } catch (Exception expected) {
        }
    }

    @Test
    public void wrongDeviceIdFails() {
        String key = randomKeyB64();
        JsonObject env = PushCrypto.encrypt(key, "dev1", payload("hi"));
        try {
            PushCrypto.decrypt(key, "dev2", env);
            fail("wrong device id must fail (AAD)");
        } catch (Exception expected) {
        }
    }

    @Test
    public void wrongKeyFails() {
        JsonObject env = PushCrypto.encrypt(randomKeyB64(), "dev1", payload("hi"));
        try {
            PushCrypto.decrypt(randomKeyB64(), "dev1", env);
            fail("wrong key must fail");
        } catch (Exception expected) {
        }
    }

    @Test
    public void nonceDiffersEachCall() {
        String key = randomKeyB64();
        JsonObject a = PushCrypto.encrypt(key, "dev1", payload("hi"));
        JsonObject b = PushCrypto.encrypt(key, "dev1", payload("hi"));
        assertNotEquals(a.get("n").getAsString(), b.get("n").getAsString());
    }

    // Server notifications: byte keys and a caller-built AAD, pinned by the shared vectors.

    private final JsonObject vectors = NotifyVectors.load();

    private JsonObject vectorEnvelope(String kind) {
        return vectors.getAsJsonObject("envelopes").getAsJsonObject(kind);
    }

    private static byte[] keyOf(JsonObject vector) {
        return Base64.getDecoder().decode(vector.get("keyB64").getAsString());
    }

    private byte[] aadOf(JsonObject vector) {
        return NotifyKeys.aad(vectors.getAsJsonObject("inputs").get("affiliationId").getAsInt(),
                vector.get("kind").getAsString(), vector.get("ref").getAsString());
    }

    private static byte[] fromHex(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    @Test
    public void encryptWithFixedNonceMatchesVectorEnvelope() {
        for (String kind : new String[]{"topic", "player"}) {
            JsonObject vector = vectorEnvelope(kind);
            String plaintext = vector.get("plaintextJson").getAsString();
            JsonObject payload = new JsonParser().parse(plaintext).getAsJsonObject();
            assertEquals(plaintext, payload.toString());

            JsonObject actual = PushCrypto.encrypt(keyOf(vector), aadOf(vector), payload,
                    fromHex(vector.get("nonceHex").getAsString()));

            JsonObject expected = vector.getAsJsonObject("envelope");
            assertEquals(expected.get("v").getAsInt(), actual.get("v").getAsInt());
            assertEquals(expected.get("n").getAsString(), actual.get("n").getAsString());
            assertEquals(expected.get("c").getAsString(), actual.get("c").getAsString());
        }
    }

    @Test
    public void decryptVectorEnvelopes() {
        for (String kind : new String[]{"topic", "player"}) {
            JsonObject vector = vectorEnvelope(kind);
            JsonObject actual = PushCrypto.decrypt(keyOf(vector), aadOf(vector), vector.getAsJsonObject("envelope"));
            assertEquals(vector.get("plaintextJson").getAsString(), actual.toString());
        }
    }

    @Test
    public void mustFailCases() {
        JsonArray cases = vectors.getAsJsonObject("envelopes").getAsJsonArray("mustFail");
        assertTrue(cases.size() > 0);
        for (JsonElement element : cases) {
            JsonObject failing = element.getAsJsonObject();
            String why = failing.get("why").getAsString();
            JsonObject vector = vectorEnvelope(failing.get("use").getAsString());
            JsonObject envelope = new JsonParser().parse(vector.get("envelope").toString()).getAsJsonObject();
            byte[] aad = aadOf(vector);
            int changes = 0;
            if (failing.has("aad")) {
                aad = vectors.getAsJsonObject("aad").get(failing.get("aad").getAsString())
                        .getAsString().getBytes(StandardCharsets.UTF_8);
                changes++;
            }
            if (failing.has("aadOverride")) {
                aad = failing.get("aadOverride").getAsString().getBytes(StandardCharsets.UTF_8);
                changes++;
            }
            if (failing.has("flipFirstByteOfC")) {
                byte[] c = Base64.getDecoder().decode(envelope.get("c").getAsString());
                c[0] ^= 1;
                envelope.addProperty("c", Base64.getEncoder().encodeToString(c));
                changes++;
            }
            if (failing.has("v")) {
                envelope.addProperty("v", failing.get("v").getAsInt());
                changes++;
            }
            // A case this test does not know how to build must not pass by accident.
            assertEquals(why, 1, changes);
            try {
                PushCrypto.decrypt(keyOf(vector), aad, envelope);
                fail("must fail: " + why);
            } catch (IllegalArgumentException expected) {
            }
        }
    }

    @Test
    public void randomNonceEncryptRoundTripsWithBytes() {
        JsonObject vector = vectorEnvelope("topic");
        JsonObject a = PushCrypto.encrypt(keyOf(vector), aadOf(vector), payload("hi"));
        JsonObject b = PushCrypto.encrypt(keyOf(vector), aadOf(vector), payload("hi"));
        assertNotEquals(a.get("n").getAsString(), b.get("n").getAsString());
        assertEquals("hi", PushCrypto.decrypt(keyOf(vector), aadOf(vector), a).get("body").getAsString());
    }

    @Test
    public void paddedLengthIsTheNextBucketIncludingTheLengthPrefix() {
        assertEquals(256, PushCrypto.paddedLength(0));
        assertEquals(256, PushCrypto.paddedLength(254));
        assertEquals(512, PushCrypto.paddedLength(255));
        assertEquals(1024, PushCrypto.paddedLength(1022));
        assertEquals(1280, PushCrypto.paddedLength(1023));
    }

    /** Writes the interop fixture the app-side test (remote/PluginPushInteropTest) decrypts with the real PushCrypto. */
    @Test
    public void writesInteropFixture() throws Exception {
        String key = randomKeyB64();
        String deviceId = "interop-device-1";
        JsonObject payload = new JsonObject();
        payload.addProperty("title", "Test server");
        payload.addProperty("body", "Player Steve was reported");
        payload.addProperty("kind", "staffAlert");
        payload.addProperty("aid", "0123456789abcdef");
        payload.addProperty("host", "play.example.com");
        payload.addProperty("port", 25565);
        payload.addProperty("ts", 1700000000L);
        JsonObject envelope = PushCrypto.encrypt(key, deviceId, payload);
        JsonObject fixture = new JsonObject();
        fixture.addProperty("key", key);
        fixture.addProperty("deviceId", deviceId);
        fixture.add("envelope", envelope);
        fixture.add("payload", payload);
        File out = new File("src/test/resources/push-interop.json");
        out.getParentFile().mkdirs();
        FileWriter w = new FileWriter(out);
        try {
            w.write(fixture.toString());
        } finally {
            w.close();
        }
        assertTrue(out.length() > 0);
        // and it round-trips
        assertEquals("staffAlert", PushCrypto.decrypt(key, deviceId, envelope).get("kind").getAsString());
    }
}
