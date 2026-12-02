package app.chatcraft.plugin;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

/**
 * Server-notification refs, keys and AAD, all derived from the server's 32-byte notify
 * secret. The apps and the backend rely on these exact bytes (pinned by the shared
 * notify-vectors.json), so the labels and the AAD layout must never change.
 * <p>
 * The secret and the derived keys are secrets: never log them.
 */
public final class NotifyKeys {

    private static final SecureRandom random = new SecureRandom();

    private NotifyKeys() {
    }

    /** Public identifier of a player, as b64url. */
    public static String playerRef(byte[] secret, UUID uuid) {
        return b64url(hmac(secret, "player-ref:" + uuid));
    }

    /** Public identifier of a topic, as b64url. */
    public static String topicRef(byte[] secret, String topicId) {
        return b64url(hmac(secret, "topic-ref:" + topicId));
    }

    /** The topic's 32-byte AES key. */
    public static byte[] topicKey(byte[] secret, String topicId) {
        return hmac(secret, "topic-key:" + topicId);
    }

    /** The player's 32-byte AES key. */
    public static byte[] playerKey(byte[] secret, UUID uuid) {
        return hmac(secret, "player-key:" + uuid);
    }

    /** The additional authenticated data of an envelope; {@code kind} is "topic" or "player". */
    public static byte[] aad(int affiliationId, String kind, String ref) {
        return ("cc-notify\n" + PushCrypto.VERSION + "\n" + affiliationId + "\n" + kind + "\n" + ref)
                .getBytes(StandardCharsets.UTF_8);
    }

    /** Base64url without padding. */
    public static String b64url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Throws {@link IllegalArgumentException} when the text is not base64url. */
    public static byte[] fromB64url(String text) {
        return Base64.getUrlDecoder().decode(text);
    }

    /** A new id (mid, idempotency key): 16 random bytes as 22 base64url characters. */
    public static String randomId22() {
        return b64url(randomBytes(16));
    }

    public static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        random.nextBytes(bytes);
        return bytes;
    }

    private static byte[] hmac(byte[] secret, String input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 not available", e);
        }
    }
}
