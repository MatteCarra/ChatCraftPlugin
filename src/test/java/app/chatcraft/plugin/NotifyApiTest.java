package app.chatcraft.plugin;

import app.chatcraft.plugin.api.NotificationOpenedEvent;
import app.chatcraft.plugin.api.NotifyOptions;
import org.junit.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NotifyApiTest {

    private final List<String> calls = new ArrayList<String>();
    private final UUID alice = new UUID(0, 1);

    private final NotifyService service = new NotifyService(null, null, null, null, null, null, null, null, null,
            null) {
        @Override
        public CompletableFuture<SendOutcome> sendTopic(String topicId, String text) {
            calls.add("topic " + topicId + " " + text);
            return null;
        }

        @Override
        public CompletableFuture<SendOutcome> sendPlayer(UUID uuid, String text, boolean always) {
            calls.add("player " + uuid.equals(alice) + " " + text + " " + always);
            return null;
        }

        @Override
        public SendOutcome schedulePlayer(UUID uuid, String text, long due, String key) {
            calls.add("schedule " + text + " " + due + " " + key);
            return null;
        }
    };

    private final NotifyApi api = new NotifyApi(service, Logger.getLogger("NotifyApiTest"));

    @Test
    public void apiCallsReachTheService() {
        api.notifyTopic("events", "a");
        api.notifyPlayer(alice, "b");
        api.notifyPlayer(alice, "c", NotifyOptions.always());
        api.notifyPlayerAt(alice, "d", Instant.ofEpochSecond(100));
        api.notifyPlayerAt(alice, "e", Instant.ofEpochSecond(200), "vote");
        assertEquals(Arrays.asList("topic events a", "player true b false", "player true c true",
                "schedule d 100 null", "schedule e 200 vote"), calls);
    }

    @Test
    public void optionsAndEventGetters() {
        assertFalse(NotifyOptions.defaults().isAlways());
        assertTrue(NotifyOptions.always().isAlways());
        NotificationOpenedEvent event = new NotificationOpenedEvent(null, "m", "player", null);
        assertEquals("m", event.getMid());
        assertEquals("player", event.getKind());
        assertNull(event.getTopicId());
        assertNotNull(NotificationOpenedEvent.getHandlerList());
    }
}
