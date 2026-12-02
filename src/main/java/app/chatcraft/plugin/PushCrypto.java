package app.chatcraft.plugin;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Push payload encryption: AES-256-GCM with a 32-byte key, random 96-bit nonce,
 * plaintext = 2-byte length + JSON padded to 256-byte buckets. Providers only ever see
 * the {@code {v, n, c}} envelope. Only the key and the AAD differ per use:
 * <ul>
 * <li>Staff alerts: the device's {@code pushKey}, AAD = {@code deviceId || v}
 * (the {@code deviceId} methods), byte-compatible with the app's
 * {@code mattecarra.chatcraft.remote.PushCrypto} (spec section 10). Interop is pinned by
 * push-interop.json, decrypted by the app-side PluginPushInteropTest.</li>
 * <li>Server notifications: a topic or player key and {@link NotifyKeys#aad}, pinned by
 * notify-vectors.json.</li>
 * </ul>
 */
public final class PushCrypto {

    public static final int VERSION = 1;
    private static final int BUCKET = 256;
    private static final int NONCE_BYTES = 12;
    private static final int MAX_PLAINTEXT = 2048;
    private static final SecureRandom random = new SecureRandom();

    private PushCrypto() {
    }

    private static byte[] aad(String deviceId) {
        return (deviceId + VERSION).getBytes(StandardCharsets.UTF_8);
    }

    /** Staff alert: returns the {@code {v, n, c}} envelope to send through the push provider. */
    public static JsonObject encrypt(String keyB64, String deviceId, JsonObject payload) {
        return encrypt(Base64.getDecoder().decode(keyB64), aad(deviceId), payload);
    }

    /** Returns the {@code {v, n, c}} envelope of {@code payload}, under a fresh random nonce. */
    public static JsonObject encrypt(byte[] key, byte[] aad, JsonObject payload) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        return encrypt(key, aad, payload, nonce);
    }

    /** For the test vectors only: a nonce must never be used twice with the same key. */
    static JsonObject encrypt(byte[] key, byte[] aad, JsonObject payload, byte[] nonce) {
        byte[] json = payload.toString().getBytes(StandardCharsets.UTF_8);
        if (json.length > MAX_PLAINTEXT) {
            throw new IllegalArgumentException("push payload too large");
        }
        byte[] padded = ByteBuffer.allocate(paddedLength(json.length))
                .putShort((short) json.length).put(json).array();
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad);
            JsonObject out = new JsonObject();
            out.addProperty("v", VERSION);
            out.addProperty("n", Base64.getEncoder().encodeToString(nonce));
            out.addProperty("c", Base64.getEncoder().encodeToString(cipher.doFinal(padded)));
            return out;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM not available", e);
        }
    }

    /** Size of the padded plaintext for a JSON of {@code jsonBytes} bytes (without the 16-byte tag). */
    public static int paddedLength(int jsonBytes) {
        return ((2 + jsonBytes + BUCKET - 1) / BUCKET) * BUCKET;
    }

    /** Staff alert: throws if the envelope was tampered with, was made for another device, or has an unknown version. */
    public static JsonObject decrypt(String keyB64, String deviceId, JsonObject envelope) {
        return decrypt(Base64.getDecoder().decode(keyB64), aad(deviceId), envelope);
    }

    /** Throws if the envelope was tampered with, the key or AAD differ, or the version is unknown. */
    public static JsonObject decrypt(byte[] key, byte[] aad, JsonObject envelope) {
        if (envelope.get("v").getAsInt() != VERSION) {
            throw new IllegalArgumentException("unknown push version");
        }
        byte[] nonce = Base64.getDecoder().decode(envelope.get("n").getAsString());
        if (nonce.length != NONCE_BYTES) {
            throw new IllegalArgumentException("bad nonce");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad);
            byte[] padded = cipher.doFinal(Base64.getDecoder().decode(envelope.get("c").getAsString()));
            int len = ByteBuffer.wrap(padded).getShort() & 0xffff;
            if (len > padded.length - 2) {
                throw new IllegalArgumentException("bad length");
            }
            return new JsonParser().parse(new String(padded, 2, len, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("decryption failed", e);
        }
    }
}
