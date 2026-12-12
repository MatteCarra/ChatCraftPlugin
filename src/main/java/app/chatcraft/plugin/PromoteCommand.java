package app.chatcraft.plugin;

import com.google.gson.JsonObject;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Base64;
import java.util.logging.Logger;

/**
 * {@code /chatcraft promote [host[:port]]}: prints the link to check and promote
 * this server on chatcraft.app. Sends nothing over the network; when the server is
 * verified in {@code credentials.yml}, attaches a signed {@code pv} token keyed
 * by {@code SHA-256(key)} (matching {@code affiliated_servers.key_hash} on the
 * backend) so the promote page can mark the server plugin-verified without exposing
 * the bearer key.
 */
final class PromoteCommand implements CommandExecutor {

    static final String BASE_URL = "https://chatcraft.app/owners/promote/";
    static final long TTL_SECONDS = 7L * 24L * 60L * 60L;
    static final String DOMAIN_PREFIX = "cc-promote-v1\n";

    private final PluginConfig config;
    private final CredentialStore credentials;
    private final Clock clock;
    private final Logger logger;

    PromoteCommand(PluginConfig config, CredentialStore credentials, Clock clock, Logger logger) {
        this.config = config;
        this.credentials = credentials;
        this.clock = clock;
        this.logger = logger;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        final Addresses.Address address;
        if (args.length >= 2) {
            try {
                address = Addresses.parse(args[1]);
            } catch (IllegalArgumentException e) {
                Msg.error(sender, "'" + args[1] + "' is not a valid address (" + e.getMessage() + "). Use host or host:port.");
                return true;
            }
        } else {
            address = config.getAddress();
            if (address == null) {
                Msg.warn(sender, "This server's address is not set. Add 'address: host[:port]' to plugins/ChatCraft/config.yml,");
                Msg.detail(sender, "or run /" + label + " promote host[:port].");
                return true;
            }
        }

        CredentialStore.Credentials creds = loadCredentials();
        String pv = sign(creds, address, clock);
        String url = link(address, pv);

        Msg.ok(sender, "Open this link to check and promote this server in ChatCraft:");
        Msg.link(sender, url);
        if (pv != null) {
            Msg.detail(sender, "Your address is prefilled and marked plugin-verified. Nothing is sent until you open it.");
        } else {
            Msg.detail(sender, "This server is not verified yet; run /" + label + " verify first to mark it plugin-verified.");
        }
        return true;
    }

    private CredentialStore.Credentials loadCredentials() {
        try {
            return credentials.load();
        } catch (IOException e) {
            logger.warning("[ChatCraft] could not read credentials.yml (" + e.getMessage() + ") - omitting pv token");
            return null;
        }
    }

    static String link(Addresses.Address address, String pv) {
        StringBuilder url = new StringBuilder(BASE_URL);
        url.append("?host=").append(urlEncode(address.host));
        url.append("&port=").append(address.port);
        url.append("&v=1");
        if (pv != null && !pv.isEmpty()) {
            url.append("&pv=").append(pv);
        }
        return url.toString();
    }

    /**
     * Derives {@code base64url(payload) + "." + base64url(HMAC-SHA256(keyHashHex, "cc-promote-v1\n" + payloadB64))},
     * or {@code null} when the server has no usable credentials.
     */
    static String sign(CredentialStore.Credentials creds, Addresses.Address address, Clock clock) {
        if (creds == null || creds.affiliationId <= 0 || creds.key == null || creds.key.isEmpty()) {
            return null;
        }
        JsonObject payload = new JsonObject();
        payload.addProperty("v", 1);
        payload.addProperty("id", creds.affiliationId);
        payload.addProperty("host", address.host);
        payload.addProperty("port", address.port);
        payload.addProperty("exp", clock.instant().getEpochSecond() + TTL_SECONDS);

        String payloadB64 = b64url(payload.toString().getBytes(StandardCharsets.UTF_8));
        byte[] hmacKey = sha256Hex(creds.key).getBytes(StandardCharsets.UTF_8);
        byte[] sig = hmacSha256(hmacKey, (DOMAIN_PREFIX + payloadB64).getBytes(StandardCharsets.UTF_8));
        return payloadB64 + "." + b64url(sig);
    }

    static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16))
                        .append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static byte[] hmacSha256(byte[] key, byte[] input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 not available", e);
        }
    }

    private static String b64url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
