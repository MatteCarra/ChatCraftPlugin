package app.chatcraft.plugin;

import app.chatcraft.plugin.api.NotificationOpenedEvent;
import org.bukkit.entity.Player;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class NotifyChannelListenerTest {

    private static final String CHANNEL = "chatcraft:notify";
    private static final String TOPIC_MID = "topicMidAAAAAAAAAAAAAA";
    private static final String PLAYER_MID = "playerMidAAAAAAAAAA-_9";

    private long now = 1_796_083_200L;
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final MidLog midLog = new MidLog(() -> now);
    private final List<NotificationOpenedEvent> events = new ArrayList<NotificationOpenedEvent>();
    private final List<String> playerCalls = new ArrayList<String>();
    private final NotifyChannelListener listener = new NotifyChannelListener(CHANNEL, midLog::get, events::add,
            () -> now, Logger.getAnonymousLogger());

    public NotifyChannelListenerTest() {
        midLog.put(TOPIC_MID, "topic", "events", null, now);
        midLog.put(PLAYER_MID, "player", null, alice, now);
    }

    /** A player that records every method called on it. */
    private Player player(final UUID uuid) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (self, method, args) -> {
                    playerCalls.add(method.getName());
                    return method.getName().equals("getUniqueId") ? uuid : null;
                });
    }

    private static String opened(String mid) {
        return "{\"t\":\"opened\",\"mid\":\"" + mid + "\"}";
    }

    private void receive(Player from, String payload) {
        listener.onPluginMessageReceived(CHANNEL, from, payload.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void channelNameFollowsTheServerVersion() {
        assertEquals("chatcraft:notify", NotifyChannelListener.channelNameFor("1.13-R0.1-SNAPSHOT"));
        assertEquals("chatcraft:notify", NotifyChannelListener.channelNameFor("1.21.4-R0.1-SNAPSHOT"));
        assertEquals("CC|Notify", NotifyChannelListener.channelNameFor("1.12.2-R0.1-SNAPSHOT"));
        assertEquals("CC|Notify", NotifyChannelListener.channelNameFor("1.8.8-R0.1-SNAPSHOT"));
    }

    @Test
    public void openedKnownMidFiresEvent() {
        Player from = player(bob);
        receive(from, opened(TOPIC_MID));
        assertEquals(1, events.size());
        NotificationOpenedEvent event = events.get(0);
        assertSame(from, event.getPlayer());
        assertEquals(TOPIC_MID, event.getMid());
        assertEquals("topic", event.getKind());
        assertEquals("events", event.getTopicId());
    }

    @Test
    public void personalMidFromItsRecipientFiresEvent() {
        receive(player(alice), opened(PLAYER_MID));
        assertEquals(1, events.size());
        assertEquals("player", events.get(0).getKind());
        assertNull(events.get(0).getTopicId());
    }

    @Test
    public void personalMidFromOtherPlayerIgnored() {
        receive(player(bob), opened(PLAYER_MID));
        assertTrue(events.isEmpty());
    }

    @Test
    public void unknownMidIgnored() {
        receive(player(alice), opened("neverSentAAAAAAAAAAAAA"));
        assertTrue(events.isEmpty());
    }

    @Test
    public void expiredMidIgnored() {
        now += MidLog.KEEP_SECONDS + 1;
        receive(player(alice), opened(TOPIC_MID));
        assertTrue(events.isEmpty());
    }

    @Test
    public void badJsonIgnored() {
        String[] payloads = {
                "", "nonsense", "{", "[]", "null", "\"opened\"", "12", "{}",
                "{\"t\":\"opened\"}",
                "{\"mid\":\"" + TOPIC_MID + "\"}",
                "{\"t\":\"closed\",\"mid\":\"" + TOPIC_MID + "\"}",
                "{\"t\":[\"opened\"],\"mid\":\"" + TOPIC_MID + "\"}",
                "{\"t\":null,\"mid\":\"" + TOPIC_MID + "\"}",
                "{\"t\":\"opened\",\"mid\":null}",
                "{\"t\":\"opened\",\"mid\":5}",
                "{\"t\":\"opened\",\"mid\":{}}",
                "{\"t\":\"opened\",\"mid\":[\"" + TOPIC_MID + "\"]}",
        };
        for (String payload : payloads) {
            receive(player(UUID.randomUUID()), payload);
        }
        listener.onPluginMessageReceived(CHANNEL, player(alice), null);
        listener.onPluginMessageReceived(CHANNEL, player(bob), new byte[]{(byte) 0xff, (byte) 0xfe, 0});
        assertTrue(events.isEmpty());
    }

    @Test
    public void deeplyNestedJsonIgnored() {
        receive(player(alice), new String(new char[32_000]).replace('\0', '['));
        assertTrue(events.isEmpty());
    }

    @Test
    public void midOfTheWrongShapeIsNotLookedUp() {
        final List<String> asked = new ArrayList<String>();
        NotifyChannelListener spy = new NotifyChannelListener(CHANNEL, mid -> {
            asked.add(mid);
            return null;
        }, events::add, () -> now, Logger.getAnonymousLogger());
        for (String mid : new String[]{"short", TOPIC_MID + "A", "has spaceAAAAAAAAAAAAA"}) {
            spy.onPluginMessageReceived(CHANNEL, player(alice), opened(mid).getBytes(StandardCharsets.UTF_8));
        }
        assertTrue(asked.isEmpty());
    }

    @Test
    public void oversizedMessageIgnored() {
        String head = "{\"t\":\"opened\",\"mid\":\"" + TOPIC_MID + "\",\"x\":\"";
        String tail = "\"}";
        String fill = new String(new char[32_000 - head.length() - tail.length()]).replace('\0', 'x');
        receive(player(alice), head + fill + "x" + tail);
        assertTrue(events.isEmpty());
        receive(player(bob), head + fill + tail); // exactly 32,000 bytes; unknown fields are ignored
        assertEquals(1, events.size());
    }

    @Test
    public void otherChannelIgnored() {
        listener.onPluginMessageReceived("chatcraft:staff", player(alice),
                opened(TOPIC_MID).getBytes(StandardCharsets.UTF_8));
        assertTrue(events.isEmpty());
    }

    @Test
    public void moreThanThreePerMinuteIgnored() {
        for (int i = 0; i < 5; i++) {
            receive(player(alice), opened(TOPIC_MID));
        }
        assertEquals(3, events.size());
        receive(player(bob), opened(TOPIC_MID)); // the limit is per player
        assertEquals(4, events.size());
        now += 59;
        receive(player(alice), opened(TOPIC_MID));
        assertEquals(4, events.size());
        now += 1;
        receive(player(alice), opened(TOPIC_MID));
        assertEquals(5, events.size());
    }

    @Test
    public void junkMessagesCountTowardsTheLimit() {
        for (int i = 0; i < 3; i++) {
            receive(player(alice), "junk");
        }
        receive(player(alice), opened(TOPIC_MID));
        assertTrue(events.isEmpty());
    }

    @Test
    public void noAnswerIsSent() {
        receive(player(alice), opened(TOPIC_MID));
        receive(player(alice), opened("neverSentAAAAAAAAAAAAA"));
        receive(player(alice), "junk");
        for (String call : playerCalls) {
            assertEquals("getUniqueId", call);
        }
    }

    @Test
    public void aFailingEventHandlerDoesNotEscapeTheListener() {
        NotifyChannelListener failing = new NotifyChannelListener(CHANNEL, midLog::get, event -> {
            throw new IllegalStateException("boom");
        }, () -> now, Logger.getAnonymousLogger());
        failing.onPluginMessageReceived(CHANNEL, player(alice), opened(TOPIC_MID).getBytes(StandardCharsets.UTF_8));
    }
}
