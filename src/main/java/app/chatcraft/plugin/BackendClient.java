package app.chatcraft.plugin;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Client for the ChatCraft backend owner endpoints (/owner/v1/...) and the plugin routes of server notifications
 * (/notify/v1/..., docs/shared/notifications/CONTRACT.md section 4).
 * Sends only the fields of the contracts — no player data: players and topics are named by their keyed refs, and
 * notification text only travels encrypted (the exception is the appeal text the owner writes).
 *
 * <p>Every call blocks and throws {@link HttpException} on a non-2xx answer, {@link IOException} otherwise.</p>
 */
public interface BackendClient {

    /** POST /owner/v1/verify with {host, port, operatorUuid}. */
    RegisterResult register(String host, int port, UUID op) throws IOException;

    /** POST /owner/v1/verify/:token/seen with {operatorUuid}. */
    SeenResult seen(String token, UUID op) throws IOException;

    /** POST /owner/v1/heartbeat with Authorization: Bearer id:key. */
    HeartbeatResult heartbeat(int id, String key, HeartbeatBody body) throws IOException;

    /**
     * POST /notify/v1/personal-link: a single-use link token for a player or for a restricted topic.
     * Exactly one of the refs is non-null. The token is a secret: never log it.
     */
    PersonalLinkResult personalLink(int id, String key, String playerRef, String topicRef) throws IOException;

    /** POST /notify/v1/send; {@code kind} is "topic" or "player". A refusal is a result, not an exception. */
    SendResult send(int id, String key, String kind, String ref, String idempotencyKey, JsonObject envelope)
            throws IOException;

    /** POST /notify/v1/rotate: the backend forgets every subscription and ref of this server. */
    void rotate(int id, String key) throws IOException;

    /** POST /notify/v1/appeal with the owner's statement (1 to 1000 code points). */
    void appeal(int id, String key, String text) throws IOException;

    class PersonalLinkResult {
        public String token;
        public long expiresAt;
    }

    class SendResult {
        public boolean accepted;
        public String reason;
    }

    /** The heartbeat's {@code notifications} request block (contract 4.9). */
    class NotifyBlock {
        public List<TopicDecl> topics = new ArrayList<TopicDecl>();
        public boolean personal;
    }

    class TopicDecl {
        public String ref;
        public int maxPerDay;
        public boolean restricted;
    }

    /** The heartbeat's {@code notifications} answer (contract 4.9): state and counts only. */
    class NotifyStatus {
        /** "active", "paused" or "off". */
        public String state;
        public String reason;
        public Long until;
        public Long halfCapsUntil;
        public int serverCap;
        public int serverSentToday;
        public List<TopicStatus> topics = new ArrayList<TopicStatus>();
        public int personalSubscribers;
        public int personalSentToday;
    }

    class TopicStatus {
        public String ref;
        public int subscribers;
        public int sentToday;
        public int cap;
    }

    class RegisterResult {
        public String token;
        public long expiresAt;
        public String link;
    }

    class SeenResult {
        public int affiliationId;
        public String key;
    }

    class HeartbeatResult {
        public boolean listed;
        public boolean disabled;
        /** The newest released plugin version the backend knows, or null when the answer has none. */
        public String latestPlugin;
        /** Null when the answer has none. */
        public NotifyStatus notifications;
    }

    /** Body of POST /owner/v1/heartbeat — exactly the allowed fields, nothing else. */
    class HeartbeatBody {
        public String name;
        public List<String> languages = new ArrayList<String>();
        public boolean listing;
        public boolean premium;
        public String gameVersion;
        public String pluginVersion;
        public List<String> voteLinks = new ArrayList<String>();
        /** Null leaves the key out of the body. */
        public NotifyBlock notifications;
        /** Null or empty leaves the key out of the body. */
        public Map<String, String> directives;

        public JsonObject toJson() {
            JsonObject o = new JsonObject();
            o.addProperty("name", name);
            JsonArray langs = new JsonArray();
            for (String l : languages) {
                langs.add(new JsonPrimitive(l));
            }
            o.add("languages", langs);
            o.addProperty("listing", listing);
            o.addProperty("premium", premium);
            o.addProperty("gameVersion", gameVersion);
            o.addProperty("pluginVersion", pluginVersion);
            JsonArray links = new JsonArray();
            for (String v : voteLinks) {
                links.add(new JsonPrimitive(v));
            }
            o.add("voteLinks", links);
            if (notifications != null) {
                JsonArray topics = new JsonArray();
                for (TopicDecl t : notifications.topics) {
                    JsonObject topic = new JsonObject();
                    topic.addProperty("ref", t.ref);
                    topic.addProperty("maxPerDay", t.maxPerDay);
                    topic.addProperty("restricted", t.restricted);
                    topics.add(topic);
                }
                JsonObject block = new JsonObject();
                block.add("topics", topics);
                block.addProperty("personal", notifications.personal);
                o.add("notifications", block);
            }
            if (directives != null && !directives.isEmpty()) {
                JsonObject dir = new JsonObject();
                for (Map.Entry<String, String> entry : directives.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        dir.addProperty(entry.getKey(), entry.getValue());
                    }
                }
                if (dir.entrySet().size() > 0) {
                    o.add("directives", dir);
                }
            }
            return o;
        }
    }

    /** A non-2xx response from the backend. */
    class HttpException extends IOException {
        private final int status;
        private final String error;

        public HttpException(int status, String message) {
            this(status, message, null);
        }

        public HttpException(int status, String message, String error) {
            super(message);
            this.status = status;
            this.error = error;
        }

        /** The answer's {@code error} code, or null when it has none. */
        public String getError() {
            return error;
        }

        public int getStatus() {
            return status;
        }
    }

    /**
     * HTTPS implementation over HttpURLConnection, JSON via the Gson that
     * Spigot ships (com.google.gson, bundled in the 1.8.8 server jar).
     * Base URL defaults to https://api.chatcraft.app and can be overridden
     * with the system property {@value #BASE_URL_PROPERTY} (used by tests).
     */
    class Https implements BackendClient {
        public static final String BASE_URL_PROPERTY = "chatcraft.api.base";
        public static final String DEFAULT_BASE_URL = "https://api.chatcraft.app";

        private static final int CONNECT_TIMEOUT_MS = 10000;
        private static final int READ_TIMEOUT_MS = 10000;

        private final String baseUrl;

        public Https() {
            this(System.getProperty(BASE_URL_PROPERTY, DEFAULT_BASE_URL));
        }

        public Https(String baseUrl) {
            if (baseUrl == null || baseUrl.isEmpty()) {
                throw new IllegalArgumentException("baseUrl is empty");
            }
            this.baseUrl = baseUrl.endsWith("/")
                    ? baseUrl.substring(0, baseUrl.length() - 1)
                    : baseUrl;
        }

        @Override
        public RegisterResult register(String host, int port, UUID op) throws IOException {
            JsonObject body = new JsonObject();
            body.addProperty("host", host);
            body.addProperty("port", port);
            body.addProperty("operatorUuid", op.toString());
            JsonObject res = postJson("/owner/v1/verify", body, null);
            RegisterResult r = new RegisterResult();
            r.token = res.get("token").getAsString();
            r.expiresAt = res.get("expiresAt").getAsLong();
            r.link = res.get("link").getAsString();
            return r;
        }

        @Override
        public SeenResult seen(String token, UUID op) throws IOException {
            JsonObject body = new JsonObject();
            body.addProperty("operatorUuid", op.toString());
            JsonObject res = postJson("/owner/v1/verify/" + urlEncode(token) + "/seen", body, null);
            SeenResult r = new SeenResult();
            r.affiliationId = res.get("affiliationId").getAsInt();
            r.key = res.get("key").getAsString();
            return r;
        }

        @Override
        public HeartbeatResult heartbeat(int id, String key, HeartbeatBody body) throws IOException {
            JsonObject res = postJson("/owner/v1/heartbeat", body.toJson(), bearer(id, key));
            HeartbeatResult r = new HeartbeatResult();
            r.listed = res.get("listed").getAsBoolean();
            r.disabled = res.get("disabled").getAsBoolean();
            com.google.gson.JsonElement latest = res.get("latestPlugin");
            r.latestPlugin = latest != null && latest.isJsonPrimitive() && latest.getAsJsonPrimitive().isString()
                    ? latest.getAsString() : null;
            r.notifications = notifyStatus(res.get("notifications"));
            return r;
        }

        @Override
        public PersonalLinkResult personalLink(int id, String key, String playerRef, String topicRef)
                throws IOException {
            if ((playerRef == null) == (topicRef == null)) {
                throw new IllegalArgumentException("exactly one of playerRef and topicRef is required");
            }
            JsonObject body = new JsonObject();
            if (playerRef != null) {
                body.addProperty("playerRef", playerRef);
            } else {
                body.addProperty("topicRef", topicRef);
            }
            String path = "/notify/v1/personal-link";
            JsonObject res = postJson(path, body, bearer(id, key));
            try {
                PersonalLinkResult r = new PersonalLinkResult();
                r.token = res.get("token").getAsString();
                r.expiresAt = res.get("expiresAt").getAsLong();
                return r;
            } catch (RuntimeException e) {
                throw unreadable(path);
            }
        }

        @Override
        public SendResult send(int id, String key, String kind, String ref, String idempotencyKey,
                               JsonObject envelope) throws IOException {
            JsonObject body = new JsonObject();
            body.addProperty("kind", kind);
            body.addProperty("ref", ref);
            body.addProperty("idempotencyKey", idempotencyKey);
            body.add("envelope", envelope);
            String path = "/notify/v1/send";
            JsonObject res = postJson(path, body, bearer(id, key));
            try {
                SendResult r = new SendResult();
                r.accepted = res.get("accepted").getAsBoolean();
                JsonElement reason = res.get("reason");
                r.reason = reason == null || reason.isJsonNull() ? null : reason.getAsString();
                return r;
            } catch (RuntimeException e) {
                throw unreadable(path);
            }
        }

        @Override
        public void rotate(int id, String key) throws IOException {
            postJson("/notify/v1/rotate", new JsonObject(), bearer(id, key));
        }

        @Override
        public void appeal(int id, String key, String text) throws IOException {
            JsonObject body = new JsonObject();
            body.addProperty("text", text);
            postJson("/notify/v1/appeal", body, bearer(id, key));
        }

        private static String bearer(int id, String key) {
            return "Bearer " + id + ":" + key;
        }

        /** The status block, or null when it is absent or unreadable: the rest of the answer still counts. */
        private static NotifyStatus notifyStatus(JsonElement block) {
            if (block == null || !block.isJsonObject()) {
                return null;
            }
            try {
                return new Gson().fromJson(block, NotifyStatus.class);
            } catch (RuntimeException e) {
                return null;
            }
        }

        /** Without the body or the parser's message, which may quote a link token. */
        private static IOException unreadable(String path) {
            return new IOException("POST " + path + " -> unreadable answer");
        }

        /** The {@code error} code of an error answer, or null. */
        private static String errorCode(String text) {
            try {
                return new JsonParser().parse(text).getAsJsonObject().get("error").getAsString();
            } catch (RuntimeException e) {
                return null;
            }
        }

        private JsonObject postJson(String path, JsonObject body, String authorization) throws IOException {
            HttpURLConnection conn = (HttpURLConnection) new URL(baseUrl + path).openConnection();
            try {
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                if (authorization != null) {
                    conn.setRequestProperty("Authorization", authorization);
                }
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(payload.length);
                OutputStream os = conn.getOutputStream();
                try {
                    os.write(payload);
                } finally {
                    os.close();
                }
                int status = conn.getResponseCode();
                InputStream in = (status >= 200 && status < 300) ? conn.getInputStream() : conn.getErrorStream();
                String text = in == null ? "" : readAll(in);
                if (status < 200 || status >= 300) {
                    throw new HttpException(status, "POST " + path + " -> " + status + ": " + abbreviate(text),
                            errorCode(text));
                }
                try {
                    return new JsonParser().parse(text).getAsJsonObject();
                } catch (RuntimeException e) {
                    throw unreadable(path);
                }
            } finally {
                conn.disconnect();
            }
        }

        private static String urlEncode(String s) throws IOException {
            // URLEncoder is form encoding; base64url tokens only contain
            // alphanumerics, '-', '_' and '.', which it leaves untouched.
            return URLEncoder.encode(s, "UTF-8");
        }

        private static String readAll(InputStream in) throws IOException {
            StringBuilder sb = new StringBuilder();
            Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
            char[] buf = new char[4096];
            int n;
            while ((n = reader.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
            return sb.toString();
        }

        private static String abbreviate(String s) {
            return s.length() <= 200 ? s : s.substring(0, 200) + "...";
        }
    }
}
