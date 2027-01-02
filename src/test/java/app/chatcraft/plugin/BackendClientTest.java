package app.chatcraft.plugin;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class BackendClientTest {

    private HttpServer server;
    private BackendClient.Https client;

    private final AtomicReference<String> lastMethod = new AtomicReference<String>();
    private final AtomicReference<String> lastPath = new AtomicReference<String>();
    private final AtomicReference<String> lastBody = new AtomicReference<String>();
    private final AtomicReference<String> lastAuthorization = new AtomicReference<String>();
    private final AtomicReference<String> lastAccept = new AtomicReference<String>();
    private volatile int responseStatus;
    private volatile String responseBody;

    @Before
    public void setUp() throws Exception {
        responseStatus = 200;
        responseBody = "{}";
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            lastMethod.set(exchange.getRequestMethod());
            lastPath.set(exchange.getRequestURI().getPath());
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastAccept.set(exchange.getRequestHeaders().getFirst("Accept"));
            lastBody.set(readAll(exchange.getRequestBody()));
            byte[] resp = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(responseStatus, resp.length);
            OutputStream os = exchange.getResponseBody();
            os.write(resp);
            os.close();
            exchange.close();
        });
        server.start();
        client = new BackendClient.Https("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @After
    public void tearDown() {
        server.stop(0);
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static Set<String> keysOf(JsonObject o) {
        Set<String> keys = new HashSet<String>();
        for (Map.Entry<String, ?> e : o.entrySet()) {
            keys.add(e.getKey());
        }
        return keys;
    }

    @Test
    public void registerSendsHostPortAndOperatorUuid() throws Exception {
        responseBody = "{\"token\":\"tok123\",\"expiresAt\":1700000000,\"link\":\"https://api.chatcraft.app/v/tok123\"}";
        UUID op = UUID.randomUUID();
        BackendClient.RegisterResult r = client.register("play.example.com", 25565, op);
        assertEquals("POST", lastMethod.get());
        assertEquals("/owner/v1/verify", lastPath.get());
        assertTrue(lastAccept.get().contains("application/json"));
        JsonObject body = new JsonParser().parse(lastBody.get()).getAsJsonObject();
        assertEquals("play.example.com", body.get("host").getAsString());
        assertEquals(25565, body.get("port").getAsInt());
        assertEquals(op.toString(), body.get("operatorUuid").getAsString());
        assertEquals("tok123", r.token);
        assertEquals(1700000000L, r.expiresAt);
        assertEquals("https://api.chatcraft.app/v/tok123", r.link);
    }

    @Test
    public void seenPostsOperatorUuidToTokenSeen() throws Exception {
        responseBody = "{\"affiliationId\":7,\"key\":\"secretkey\"}";
        UUID op = UUID.randomUUID();
        BackendClient.SeenResult r = client.seen("tok123", op);
        assertEquals("POST", lastMethod.get());
        assertEquals("/owner/v1/verify/tok123/seen", lastPath.get());
        JsonObject body = new JsonParser().parse(lastBody.get()).getAsJsonObject();
        assertEquals(op.toString(), body.get("operatorUuid").getAsString());
        assertEquals(7, r.affiliationId);
        assertEquals("secretkey", r.key);
    }

    @Test
    public void heartbeatSendsAuthorizationHeaderAndContractBody() throws Exception {
        responseBody = "{\"listed\":true,\"disabled\":false}";
        BackendClient.HeartbeatBody body = new BackendClient.HeartbeatBody();
        body.name = "Test Server";
        body.languages = Arrays.asList("en", "pt");
        body.listing = true;
        body.premium = false;
        body.gameVersion = "1.8.8";
        body.pluginVersion = "1.0.0";
        body.voteLinks = Arrays.asList("https://vote.example.com");
        BackendClient.HeartbeatResult r = client.heartbeat(7, "secretkey", body);
        assertEquals("POST", lastMethod.get());
        assertEquals("/owner/v1/heartbeat", lastPath.get());
        assertEquals("Bearer 7:secretkey", lastAuthorization.get());
        assertTrue(lastAccept.get().contains("application/json"));
        JsonObject sent = new JsonParser().parse(lastBody.get()).getAsJsonObject();
        // Exactly the allowed fields of the Contracts table — nothing else may ever be sent.
        assertEquals(new HashSet<String>(Arrays.asList(
                        "name", "languages", "listing", "premium", "gameVersion", "pluginVersion", "voteLinks")),
                keysOf(sent));
        assertEquals("Test Server", sent.get("name").getAsString());
        assertEquals("en", sent.getAsJsonArray("languages").get(0).getAsString());
        assertEquals("pt", sent.getAsJsonArray("languages").get(1).getAsString());
        assertTrue(sent.get("listing").getAsBoolean());
        assertFalse(sent.get("premium").getAsBoolean());
        assertEquals("1.8.8", sent.get("gameVersion").getAsString());
        assertEquals("1.0.0", sent.get("pluginVersion").getAsString());
        assertEquals("https://vote.example.com", sent.getAsJsonArray("voteLinks").get(0).getAsString());
        assertTrue(r.listed);
        assertFalse(r.disabled);
    }

    @Test
    public void heartbeatIncludesDirectivesBlockWhenPresent() throws Exception {
        responseBody = "{\"listed\":true,\"disabled\":false}";
        BackendClient.HeartbeatBody body = new BackendClient.HeartbeatBody();
        body.name = "Test Server";
        body.languages = Arrays.asList("en");
        body.listing = true;
        body.premium = false;
        body.gameVersion = "1.8.8";
        body.pluginVersion = "1.2.0";
        body.voteLinks = Collections.emptyList();
        body.directives = Collections.singletonMap("join_announcement", "off");

        client.heartbeat(7, "secretkey", body);
        JsonObject sent = new JsonParser().parse(lastBody.get()).getAsJsonObject();
        assertEquals(new HashSet<String>(Arrays.asList(
                        "name", "languages", "listing", "premium", "gameVersion", "pluginVersion", "voteLinks",
                        "directives")),
                keysOf(sent));
        JsonObject directives = sent.getAsJsonObject("directives");
        assertEquals(Collections.singleton("join_announcement"), keysOf(directives));
        assertEquals("off", directives.get("join_announcement").getAsString());

        body.directives = Collections.singletonMap("join_announcement", "on");
        client.heartbeat(7, "secretkey", body);
        sent = new JsonParser().parse(lastBody.get()).getAsJsonObject();
        assertEquals("on", sent.getAsJsonObject("directives").get("join_announcement").getAsString());

        body.directives = Collections.emptyMap();
        client.heartbeat(7, "secretkey", body);
        sent = new JsonParser().parse(lastBody.get()).getAsJsonObject();
        assertFalse(sent.has("directives"));
    }

    @Test
    public void non2xxResponseThrowsHttpExceptionWithStatus() throws Exception {
        responseStatus = 401;
        responseBody = "{\"error\":\"bad key\"}";
        BackendClient.HeartbeatBody body = new BackendClient.HeartbeatBody();
        try {
            client.heartbeat(7, "wrong", body);
            fail("expected HttpException");
        } catch (BackendClient.HttpException e) {
            assertEquals(401, e.getStatus());
        }
    }

    @Test
    public void baseUrlIsOverridableBySystemProperty() throws Exception {
        String old = System.getProperty(BackendClient.Https.BASE_URL_PROPERTY);
        System.setProperty(BackendClient.Https.BASE_URL_PROPERTY,
                "http://127.0.0.1:" + server.getAddress().getPort());
        try {
            responseBody = "{\"token\":\"t\",\"expiresAt\":1,\"link\":\"l\"}";
            BackendClient.Https fromProperty = new BackendClient.Https();
            BackendClient.RegisterResult r = fromProperty.register("a.b", 25565, UUID.randomUUID());
            assertEquals("t", r.token);
            assertEquals("/owner/v1/verify", lastPath.get());
        } finally {
            if (old == null) {
                System.clearProperty(BackendClient.Https.BASE_URL_PROPERTY);
            } else {
                System.setProperty(BackendClient.Https.BASE_URL_PROPERTY, old);
            }
        }
    }

    private static final String REF = NotifyKeys.b64url(new byte[32]);

    private JsonObject sentBody() {
        return new JsonParser().parse(lastBody.get()).getAsJsonObject();
    }

    private void assertBearerPost(String path) {
        assertEquals("POST", lastMethod.get());
        assertEquals(path, lastPath.get());
        assertEquals("Bearer 7:secretkey", lastAuthorization.get());
    }

    @Test
    public void personalLinkPostsBearerAndRef() throws Exception {
        responseBody = "{\"token\":\"tok\",\"expiresAt\":1700000900,\"future\":1}";
        BackendClient.PersonalLinkResult r = client.personalLink(7, "secretkey", REF, null);
        assertBearerPost("/notify/v1/personal-link");
        assertEquals(new HashSet<String>(Arrays.asList("playerRef")), keysOf(sentBody()));
        assertEquals(REF, sentBody().get("playerRef").getAsString());
        assertEquals("tok", r.token);
        assertEquals(1700000900L, r.expiresAt);

        client.personalLink(7, "secretkey", null, REF);
        assertEquals(new HashSet<String>(Arrays.asList("topicRef")), keysOf(sentBody()));
        assertEquals(REF, sentBody().get("topicRef").getAsString());
    }

    @Test
    public void personalLinkNeedsExactlyOneRef() throws Exception {
        for (String[] refs : new String[][]{{null, null}, {REF, REF}}) {
            try {
                client.personalLink(7, "secretkey", refs[0], refs[1]);
                fail("expected IllegalArgumentException");
            } catch (IllegalArgumentException expected) {
                // nothing may be sent
            }
        }
        assertNull(lastPath.get());
    }

    @Test
    public void sendPostsContractBody() throws Exception {
        responseBody = "{\"accepted\":true}";
        JsonObject envelope = new JsonObject();
        envelope.addProperty("v", 1);
        envelope.addProperty("n", "bm9uY2U=");
        envelope.addProperty("c", "Y2lwaGVy");
        BackendClient.SendResult r = client.send(7, "secretkey", "topic", REF, "idem", envelope);
        assertBearerPost("/notify/v1/send");
        assertEquals(new HashSet<String>(Arrays.asList("kind", "ref", "idempotencyKey", "envelope")),
                keysOf(sentBody()));
        assertEquals("topic", sentBody().get("kind").getAsString());
        assertEquals(REF, sentBody().get("ref").getAsString());
        assertEquals("idem", sentBody().get("idempotencyKey").getAsString());
        assertEquals(envelope, sentBody().getAsJsonObject("envelope"));
        assertTrue(r.accepted);
        assertNull(r.reason);

        responseBody = "{\"accepted\":false,\"reason\":\"topic_cap\"}";
        r = client.send(7, "secretkey", "player", REF, "idem2", envelope);
        assertFalse(r.accepted);
        assertEquals("topic_cap", r.reason);
    }

    @Test
    public void rotateAndAppealPostContractBodies() throws Exception {
        client.rotate(7, "secretkey");
        assertBearerPost("/notify/v1/rotate");
        assertEquals(0, keysOf(sentBody()).size());

        client.appeal(7, "secretkey", "line one\nline two");
        assertBearerPost("/notify/v1/appeal");
        assertEquals(new HashSet<String>(Arrays.asList("text")), keysOf(sentBody()));
        assertEquals("line one\nline two", sentBody().get("text").getAsString());
    }

    @Test
    public void httpErrorCarriesErrorCode() throws Exception {
        responseStatus = 409;
        responseBody = "{\"error\":\"paused\"}";
        try {
            client.personalLink(7, "secretkey", REF, null);
            fail("expected HttpException");
        } catch (BackendClient.HttpException e) {
            assertEquals(409, e.getStatus());
            assertEquals("paused", e.getError());
        }
        // The heartbeat's 401 is plain text; proxies answer HTML.
        for (String body : new String[]{"Invalid affiliation credentials", "<html></html>", "",
                "{\"error\":{}}", "[1]"}) {
            responseBody = body;
            try {
                client.rotate(7, "secretkey");
                fail("expected HttpException");
            } catch (BackendClient.HttpException e) {
                assertEquals(409, e.getStatus());
                assertNull(body, e.getError());
            }
        }
    }

    @Test
    public void unreadableSuccessAnswerIsAnIOExceptionWithoutTheBody() throws Exception {
        for (String body : new String[]{"<html>hidden</html>", "{\"token\":{\"hidden\":1}}", "{}"}) {
            responseBody = body;
            try {
                client.personalLink(7, "secretkey", REF, null);
                fail("expected IOException for " + body);
            } catch (java.io.IOException e) {
                assertFalse(e.getMessage().contains("hidden"));
                assertNull(e.getCause());
            }
        }
    }

    @Test
    public void everyCallSendsAcceptJson() throws Exception {
        responseBody = "{\"token\":\"t\",\"expiresAt\":1,\"link\":\"l\",\"affiliationId\":7,\"key\":\"k\","
                + "\"listed\":true,\"disabled\":false,\"accepted\":true}";
        Call[] calls = {
                () -> client.register("a.b", 25565, UUID.randomUUID()),
                () -> client.seen("t", UUID.randomUUID()),
                () -> client.heartbeat(7, "secretkey", new BackendClient.HeartbeatBody()),
                () -> client.personalLink(7, "secretkey", REF, null),
                () -> client.send(7, "secretkey", "topic", REF, "idem", new JsonObject()),
                () -> client.rotate(7, "secretkey"),
                () -> client.appeal(7, "secretkey", "text")
        };
        for (Call call : calls) {
            lastAccept.set(null);
            call.run();
            assertEquals("application/json", lastAccept.get());
        }
    }

    private interface Call {
        void run() throws Exception;
    }

    @Test
    public void heartbeatParsesTheLatestPluginVersion() throws Exception {
        responseBody = "{\"listed\":true,\"disabled\":false,\"latestPlugin\":\"1.3.0\"}";
        assertEquals("1.3.0", client.heartbeat(7, "secretkey", new BackendClient.HeartbeatBody()).latestPlugin);
    }

    @Test
    public void heartbeatWithoutLatestPluginParsesToNull() throws Exception {
        responseBody = "{\"listed\":true,\"disabled\":false}";
        assertNull(client.heartbeat(7, "secretkey", new BackendClient.HeartbeatBody()).latestPlugin);
    }

    @Test
    public void heartbeatParsesNotificationsBlock() throws Exception {
        responseBody = "{\"listed\":true,\"disabled\":false,\"notifications\":{"
                + "\"state\":\"paused\",\"reason\":\"reports\",\"until\":1800000000,\"halfCapsUntil\":null,"
                + "\"serverCap\":6,\"serverSentToday\":1,"
                + "\"topics\":[{\"ref\":\"" + REF + "\",\"subscribers\":412,\"sentToday\":2,\"cap\":3,\"future\":1}],"
                + "\"personalSubscribers\":87,\"personalSentToday\":12,\"future\":\"x\"}}";
        BackendClient.NotifyStatus n =
                client.heartbeat(7, "secretkey", new BackendClient.HeartbeatBody()).notifications;
        assertEquals("paused", n.state);
        assertEquals("reports", n.reason);
        assertEquals(Long.valueOf(1800000000L), n.until);
        assertNull(n.halfCapsUntil);
        assertEquals(6, n.serverCap);
        assertEquals(1, n.serverSentToday);
        assertEquals(1, n.topics.size());
        assertEquals(REF, n.topics.get(0).ref);
        assertEquals(412, n.topics.get(0).subscribers);
        assertEquals(2, n.topics.get(0).sentToday);
        assertEquals(3, n.topics.get(0).cap);
        assertEquals(87, n.personalSubscribers);
        assertEquals(12, n.personalSentToday);
    }

    @Test
    public void heartbeatWithoutBlockIsNull() throws Exception {
        for (String block : new String[]{"", ",\"notifications\":null", ",\"notifications\":\"soon\"",
                ",\"notifications\":{\"serverCap\":\"many\"}"}) {
            responseBody = "{\"listed\":true,\"disabled\":false" + block + "}";
            BackendClient.HeartbeatResult r =
                    client.heartbeat(7, "secretkey", new BackendClient.HeartbeatBody());
            assertTrue(r.listed);
            assertNull(block, r.notifications);
        }
    }
}
