package app.chatcraft.plugin;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerChatEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.plugin.Plugin;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DirectivesChannelListenerTest {

    private static final String CHANNEL = DirectivesChannelListener.MODERN_CHANNEL;

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static class SentMessage {
        final Plugin plugin;
        final String channel;
        final byte[] payload;

        SentMessage(Plugin plugin, String channel, byte[] payload) {
            this.plugin = plugin;
            this.channel = channel;
            this.payload = payload;
        }

        String text() {
            return new String(payload, StandardCharsets.UTF_8);
        }
    }

    private final Plugin dummyPlugin = (Plugin) Proxy.newProxyInstance(
            Plugin.class.getClassLoader(),
            new Class<?>[]{Plugin.class},
            (self, method, args) -> null);

    private Player fakePlayer(final Set<String> listeningChannels, final List<SentMessage> sent) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (self, method, args) -> {
                    String name = method.getName();
                    if ("sendPluginMessage".equals(name)) {
                        sent.add(new SentMessage((Plugin) args[0], (String) args[1], (byte[]) args[2]));
                        return null;
                    }
                    if ("getListeningPluginChannels".equals(name)) {
                        return listeningChannels;
                    }
                    return null;
                });
    }

    private DirectivesState stateWith(final Boolean configValue) throws Exception {
        DirectivesFile file = new DirectivesFile(new File(tmp.getRoot(), "directives.yml"), Logger.getAnonymousLogger());
        return new DirectivesState(() -> configValue, file);
    }

    @Test
    public void channelNameForSelectsModernOn1_13PlusAndLegacyOn1_8To1_12() {
        assertEquals("CC|Directives", DirectivesChannelListener.channelNameFor("1.8.8-R0.1-SNAPSHOT"));
        assertEquals("CC|Directives", DirectivesChannelListener.channelNameFor("1.12.2-R0.1-SNAPSHOT"));
        assertEquals("chatcraft:directives", DirectivesChannelListener.channelNameFor("1.13-R0.1-SNAPSHOT"));
        assertEquals("chatcraft:directives", DirectivesChannelListener.channelNameFor("1.21.4-R0.1-SNAPSHOT"));
    }

    @Test
    public void helloPayloadRespondsWithCurrentDirectivesJson() throws Exception {
        DirectivesState state = stateWith(null);
        DirectivesChannelListener listener = new DirectivesChannelListener(dummyPlugin, state, CHANNEL);
        List<SentMessage> sent = new ArrayList<SentMessage>();
        Player player = fakePlayer(Collections.singleton(CHANNEL), sent);

        listener.onPluginMessageReceived(CHANNEL, player,
                "{\"t\":\"hello\",\"v\":1}".getBytes(StandardCharsets.UTF_8));
        assertEquals(1, sent.size());
        assertEquals(CHANNEL, sent.get(0).channel);
        assertEquals("{\"v\":1,\"directives\":{\"join_announcement\":\"off\"}}", sent.get(0).text());

        // When enabled, responds with "on"
        DirectivesState onState = stateWith(Boolean.TRUE);
        DirectivesChannelListener onListener = new DirectivesChannelListener(dummyPlugin, onState, CHANNEL);
        sent.clear();
        onListener.onPluginMessageReceived(CHANNEL, player,
                "{\"t\":\"hello\",\"v\":1}".getBytes(StandardCharsets.UTF_8));
        assertEquals(1, sent.size());
        assertEquals("{\"v\":1,\"directives\":{\"join_announcement\":\"on\"}}", sent.get(0).text());

        // Malformed JSON, unknown t, wrong v, wrong channel, null/empty, oversized (> 1024 bytes) send nothing
        sent.clear();
        String[] badPayloads = {
                "", "nonsense", "{", "[]", "null", "{}",
                "{\"t\":\"hello\"}",
                "{\"t\":\"hello\",\"v\":2}",
                "{\"t\":\"hello\",\"v\":1.5}",
                "{\"t\":\"hello\",\"v\":\"1\"}",
                "{\"t\":\"bye\",\"v\":1}",
                "{\"t\":1,\"v\":1}",
                new String(new char[1024]).replace('\0', '[')
        };
        for (String bad : badPayloads) {
            listener.onPluginMessageReceived(CHANNEL, player, bad.getBytes(StandardCharsets.UTF_8));
        }
        listener.onPluginMessageReceived(CHANNEL, player, null);
        listener.onPluginMessageReceived("chatcraft:staff", player,
                "{\"t\":\"hello\",\"v\":1}".getBytes(StandardCharsets.UTF_8));

        // Oversized (> 1024 bytes)
        String head = "{\"t\":\"hello\",\"v\":1,\"pad\":\"";
        String tail = "\"}";
        String fill = new String(new char[1025 - head.length() - tail.length()]).replace('\0', 'a');
        byte[] oversized = (head + fill + tail).getBytes(StandardCharsets.UTF_8);
        assertEquals(1025, oversized.length);
        assertFalse(DirectivesChannelListener.isHelloPayload(oversized));
        listener.onPluginMessageReceived(CHANNEL, player, oversized);
        assertTrue(sent.isEmpty());

        // Exactly 1024 bytes is accepted
        String exactFill = new String(new char[1024 - head.length() - tail.length()]).replace('\0', 'a');
        byte[] exact = (head + exactFill + tail).getBytes(StandardCharsets.UTF_8);
        assertEquals(1024, exact.length);
        assertTrue(DirectivesChannelListener.isHelloPayload(exact));
    }

    @Test
    public void registerChannelEventSendsDirectivesImmediately() throws Exception {
        DirectivesState state = stateWith(null);
        DirectivesChannelListener listener = new DirectivesChannelListener(dummyPlugin, state, CHANNEL);
        List<SentMessage> sent = new ArrayList<SentMessage>();
        Player player = fakePlayer(Collections.singleton(CHANNEL), sent);

        listener.onRegisterChannel(new PlayerRegisterChannelEvent(player, "chatcraft:staff"));
        assertTrue(sent.isEmpty());

        listener.onRegisterChannel(new PlayerRegisterChannelEvent(player, CHANNEL));
        assertEquals(1, sent.size());
        assertEquals(CHANNEL, sent.get(0).channel);
        assertEquals("{\"v\":1,\"directives\":{\"join_announcement\":\"off\"}}", sent.get(0).text());
    }

    @Test
    public void broadcastOnlySendsToListeningPlayers() throws Exception {
        DirectivesState state = stateWith(Boolean.TRUE);
        DirectivesChannelListener listener = new DirectivesChannelListener(dummyPlugin, state, CHANNEL);

        List<SentMessage> sentListening = new ArrayList<SentMessage>();
        List<SentMessage> sentOther = new ArrayList<SentMessage>();
        List<SentMessage> sentNone = new ArrayList<SentMessage>();

        Player listening = fakePlayer(new HashSet<String>(Arrays.asList(CHANNEL, "chatcraft:staff")), sentListening);
        Player other = fakePlayer(Collections.singleton("chatcraft:staff"), sentOther);
        Player none = fakePlayer(Collections.<String>emptySet(), sentNone);

        listener.broadcast(Arrays.asList(listening, other, none));

        assertEquals(1, sentListening.size());
        assertEquals(CHANNEL, sentListening.get(0).channel);
        assertEquals("{\"v\":1,\"directives\":{\"join_announcement\":\"on\"}}", sentListening.get(0).text());
        assertTrue(sentOther.isEmpty());
        assertTrue(sentNone.isEmpty());
    }

    @SuppressWarnings("deprecation")
    @Test
    public void noChatEventListenersExistInPlugin() {
        for (Method m : DirectivesChannelListener.class.getDeclaredMethods()) {
            if (m.isAnnotationPresent(EventHandler.class)) {
                for (Class<?> param : m.getParameterTypes()) {
                    assertFalse("DirectivesChannelListener must never listen to AsyncPlayerChatEvent",
                            AsyncPlayerChatEvent.class.isAssignableFrom(param));
                    assertFalse("DirectivesChannelListener must never listen to PlayerChatEvent",
                            PlayerChatEvent.class.isAssignableFrom(param));
                }
            }
        }
    }
}
