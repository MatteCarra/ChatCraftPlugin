package app.chatcraft.plugin;

import app.chatcraft.plugin.CommandFixture.Chat;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.HoverEvent;
import org.bukkit.entity.Player;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SubscribeCommandTest {

    private static final String JUST_FOR_YOU = "Just for you: works once, for 15 minutes.";
    private static final String HOVER = "Opens a ChatCraft page. On a PC it shows a QR code for your phone.";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private CommandFixture f;
    private SubscribeCommand command;
    private BackendClient.NotifyStatus status;
    private Class<?> authMe;

    /** Version 4 (online mode) and version 3 (offline mode) players. */
    private final UUID premium = UUID.randomUUID();
    private final UUID offline = UUID.nameUUIDFromBytes("OfflinePlayer:Steve".getBytes());

    public static class FakeAuthMe {
        static boolean authenticated;

        public static FakeAuthMe getInstance() {
            return new FakeAuthMe();
        }

        public boolean isAuthenticated(Player player) {
            return authenticated;
        }
    }

    @Before
    public void setUp() throws IOException {
        FakeAuthMe.authenticated = false;
        f = new CommandFixture(tmp.getRoot());
        command = new SubscribeCommand(f.service, () -> f.config,
                () -> new Addresses.Address("play.example.com", 25565), () -> "My Server", f::verified,
                () -> status, new LoginCheck(name -> authMe), f.direct, f.logger);
        command.clock = () -> now;
    }

    private long now = 1_000_000L;

    private Chat run(Chat chat, String... args) {
        String[] all = new String[args.length + 1];
        all[0] = "subscribe";
        System.arraycopy(args, 0, all, 1, args.length);
        assertTrue(command.onCommand(chat.sender, null, "chatcraft", all));
        return chat;
    }

    private Chat steve(String... permissions) {
        return CommandFixture.player(premium, "Steve", permissions);
    }

    private static String openUrl(Chat chat) {
        assertEquals(chat.all(), 1, chat.clickable().size());
        BaseComponent link = chat.clickable().get(0);
        assertEquals(ClickEvent.Action.OPEN_URL, link.getClickEvent().getAction());
        assertEquals("[Open link]", link.toPlainText());
        assertEquals(HoverEvent.Action.SHOW_TEXT, link.getHoverEvent().getAction());
        assertEquals(HOVER, org.bukkit.ChatColor.stripColor(link.getHoverEvent().getValue()[0].toPlainText()));
        return link.getClickEvent().getValue();
    }

    // ---- the list ----

    @Test
    public void subscribeListsListedTopicsThePlayerMaySee() {
        Chat chat = run(steve());
        assertEquals(Arrays.asList(
                "[ChatCraft] Notifications you can get on your phone:",
                "• Events: When a server event starts [Get]",
                "• Plain [Get]",
                "• Personal: vote reminders and messages for you [Get]"), chat.lines);

        assertEquals(Arrays.asList(
                "[ChatCraft] Notifications you can get on your phone:",
                "• Events: When a server event starts [Get]",
                "• Plain [Get]",
                "• VIP: VIP news [Get]",
                "• Personal: vote reminders and messages for you [Get]"), run(steve("my.perm")).lines);

        f.config = CommandFixture.config(true, false);
        assertFalse(run(steve()).all().contains("Personal"));
    }

    @Test
    public void getRunsCommandNotLink() {
        Chat chat = run(steve("my.perm"));
        List<String> commands = new java.util.ArrayList<String>();
        for (BaseComponent c : chat.clickable()) {
            assertEquals(ClickEvent.Action.RUN_COMMAND, c.getClickEvent().getAction());
            assertEquals("[Get]", c.toPlainText());
            commands.add(c.getClickEvent().getValue());
        }
        assertEquals(Arrays.asList("/chatcraft subscribe events", "/chatcraft subscribe plain",
                "/chatcraft subscribe vip", "/chatcraft subscribe personal"), commands);
        assertTrue("nothing is minted until clicked", f.backend.bodies.isEmpty());
        assertTrue(f.list.entries().isEmpty());
    }

    @Test
    public void nothingToOffer() {
        java.util.Map<String, Object> values = new java.util.HashMap<String, Object>();
        values.put("notifications.enabled", true);
        f.config = new NotifyConfig(values::get, f.logger);
        assertEquals(Collections.singletonList("[ChatCraft] This server has no phone notifications yet."),
                run(steve()).lines);
    }

    // ---- links ----

    @Test
    public void subscribePersonalPrintsSingleUseLink() {
        Chat chat = run(steve(), "personal");
        assertEquals(Arrays.asList(
                "[ChatCraft] Get your personal notifications on your phone → [Open link]", JUST_FOR_YOU),
                trimmed(chat.lines));
        assertTrue(openUrl(chat).startsWith("https://api.chatcraft.app/n/p/tokenAAAA"));
        assertTrue(openUrl(chat).contains("&n=My%20Server"));
        assertEquals(Collections.singletonList(premium), f.list.entries());
        assertFalse(f.logs.toString().contains("token"));
    }

    private static List<String> trimmed(List<String> lines) {
        List<String> out = new java.util.ArrayList<String>();
        for (String l : lines) out.add(l.trim());
        return out;
    }

    @Test
    public void commandIssuesToOfflineUuidWithoutHook() {
        Chat chat = run(CommandFixture.player(offline, "Steve"), "personal");
        openUrl(chat);
        assertEquals(Collections.singletonList(offline), f.list.entries());
    }

    @Test
    public void publicAndHiddenTopicLinks() {
        Chat chat = run(steve(), "events");
        assertEquals(Collections.singletonList("[ChatCraft] Get Events alerts on your phone → [Open link]"),
                chat.lines);
        assertEquals(f.service.publicTopicLink("events", "play.example.com", 25565), openUrl(chat));
        assertEquals(f.service.publicTopicLink("hidden", "play.example.com", 25565),
                openUrl(run(steve(), "hidden")));
    }

    @Test
    public void restrictedTopicLinkIsSingleUse() {
        Chat chat = run(steve("my.perm"), "vip");
        assertEquals(Arrays.asList("[ChatCraft] Get VIP alerts on your phone → [Open link]", JUST_FOR_YOU),
                trimmed(chat.lines));
        assertTrue(openUrl(chat).startsWith("https://api.chatcraft.app/n/p/"));
        assertTrue(f.list.entries().isEmpty());
    }

    @Test
    public void consoleGetsThePlainUrl() {
        Chat console = run(CommandFixture.console(), "events");
        assertEquals(Collections.singletonList("[ChatCraft] Get Events alerts on your phone → "
                + f.service.publicTopicLink("events", "play.example.com", 25565)), console.lines);
        assertEquals(Collections.singletonList(
                "[ChatCraft] 'vip' is restricted: players get single-use links with /chatcraft subscribe vip."),
                run(CommandFixture.console(), "vip").lines);
        assertTrue(run(CommandFixture.console(), "personal").all().contains("in-game"));
        assertTrue(f.backend.bodies.isEmpty());
    }

    // ---- refusals ----

    @Test
    public void subscribeUnknownTopic() {
        assertEquals(Collections.singletonList(
                "[ChatCraft] Unknown topic 'nope'. Type /chatcraft subscribe to see the list."),
                run(steve(), "nope").lines);
    }

    @Test
    public void subscribeRestrictedWithoutPermissionIsUnknown() {
        assertEquals(Collections.singletonList(
                "[ChatCraft] Unknown topic 'vip'. Type /chatcraft subscribe to see the list."),
                run(steve(), "vip").lines);
        assertTrue(f.backend.bodies.isEmpty());
    }

    @Test
    public void featureOffMessage() {
        f.config = CommandFixture.config(false, true);
        String off = "[ChatCraft] Phone notifications are not enabled on this server.";
        assertEquals(Collections.singletonList(off), run(steve()).lines);
        assertEquals(Collections.singletonList(off), run(steve(), "events").lines);
        assertEquals(Collections.singletonList(off), run(steve(), "personal").lines);
        f.config = CommandFixture.config(true, false);
        assertEquals(Collections.singletonList(off), run(steve(), "personal").lines);
    }

    @Test
    public void notVerifiedMessage() {
        f.credentials.credentials = null;
        String line = "[ChatCraft] This server is not verified with ChatCraft yet (/chatcraft verify).";
        assertEquals(Collections.singletonList(line), run(steve()).lines);
        assertEquals(Collections.singletonList(line), run(steve(), "events").lines);
        assertEquals(Collections.singletonList(line), run(steve(), "personal").lines);
    }

    @Test
    public void pausedAndOffFromTheLastHeartbeat() {
        status = new BackendClient.NotifyStatus();
        status.state = "paused";
        assertEquals(Collections.singletonList("[ChatCraft] Phone notifications are paused on this server right now."),
                run(steve(), "events").lines);
        status.state = "off";
        assertEquals(Collections.singletonList("[ChatCraft] Phone notifications are not enabled on this server."),
                run(steve(), "events").lines);
    }

    @Test
    public void linkRequestFailures() {
        f.backend.linkError = new BackendClient.HttpException(409, "x", "paused");
        assertEquals(Collections.singletonList("[ChatCraft] Phone notifications are paused on this server right now."),
                run(steve(), "personal").lines);
        now += 31_000;
        f.backend.linkError = new BackendClient.HttpException(429, "x", "rate_limited");
        String failed = "[ChatCraft] Couldn't get a link right now. Try again in a minute.";
        assertEquals(Collections.singletonList(failed), run(steve(), "personal").lines);
        now += 31_000;
        f.backend.linkError = new IOException("down");
        assertEquals(Collections.singletonList(failed), run(steve("my.perm"), "vip").lines);
    }

    private int linkCalls() {
        int n = 0;
        for (String body : f.backend.bodies) {
            n += body.startsWith("link ") ? 1 : 0;
        }
        return n;
    }

    @Test
    public void linkRequestsHaveAThirtySecondCooldownPerPlayer() {
        String failed = "[ChatCraft] Couldn't get a link right now. Try again in a minute.";
        assertEquals(1, run(steve(), "personal").clickable().size());
        int calls = linkCalls();
        now += 29_000;
        assertEquals(Collections.singletonList(failed), run(steve(), "personal").lines);
        assertEquals(Collections.singletonList(failed), run(steve("my.perm"), "vip").lines);
        assertEquals(calls, linkCalls());
        assertEquals(1, run(CommandFixture.player(UUID.randomUUID(), "Alex"), "personal").clickable().size());
        now += 2_000;
        assertEquals(1, run(steve(), "personal").clickable().size());
    }

    // ---- automatic offers (API) ----

    @Test
    public void offerOnOfflineUuidWithoutHookOffersPublicOnly() {
        Chat chat = CommandFixture.player(offline, "Steve", "my.perm");
        command.offer(chat.player(), "events");
        openUrl(chat);

        Chat refused = CommandFixture.player(offline, "Steve", "my.perm");
        command.offer(refused.player(), "personal");
        assertTrue(refused.lines.isEmpty());
        assertEquals(1, f.logs.size());
        command.offer(refused.player(), "vip");
        assertTrue(refused.lines.isEmpty());
        assertEquals(2, f.logs.size());
        assertFalse(f.logs.toString().contains("Steve"));
        assertTrue(f.backend.bodies.isEmpty());
        assertTrue(f.list.entries().isEmpty());
    }

    @Test
    public void offerOnOfflineUuidNeedsTheHookToSayLoggedIn() {
        authMe = FakeAuthMe.class;
        Chat chat = CommandFixture.player(offline, "Steve");
        command.offer(chat.player(), "personal");
        assertTrue(chat.lines.isEmpty());
        assertEquals(1, f.logs.size());

        FakeAuthMe.authenticated = true;
        command.offer(chat.player(), "personal");
        openUrl(chat);
        assertEquals(Collections.singletonList(offline), f.list.entries());
    }

    @Test
    public void offerOnOnlineUuidNeedsNoHook() {
        Chat chat = steve();
        command.offer(chat.player(), "personal");
        openUrl(chat);
    }

    @Test
    public void offerStaysQuietWhenItCannotBeMade() {
        Chat chat = steve();
        command.offer(chat.player(), "vip");
        command.offer(chat.player(), "nope");
        f.config = CommandFixture.config(false, true);
        command.offer(chat.player(), "events");
        f.config = CommandFixture.config(true, true);
        f.backend.linkError = new IOException("down");
        command.offer(chat.player(), "personal");
        f.credentials.credentials = null;
        command.offer(chat.player(), "events");
        assertTrue(chat.lines.isEmpty());
    }

    @Test
    public void nothingIsSentToAPlayerWhoLeft() {
        f.scheduler.holdAsync = true;
        Chat chat = steve();
        command.offer(chat.player(), "personal");
        chat.online = false;
        f.scheduler.held.poll().run();
        assertTrue(chat.lines.isEmpty());
    }

    @Test
    public void offerHopsToTheMainThread() {
        final java.util.ArrayDeque<Runnable> main = new java.util.ArrayDeque<Runnable>();
        SubscribeCommand held = new SubscribeCommand(f.service, () -> f.config, () -> null, () -> "S", f::verified,
                () -> status, new LoginCheck(name -> authMe), main::add, f.logger);
        Chat chat = steve();
        held.offer(chat.player(), "events");
        assertTrue(chat.lines.isEmpty());
        main.poll().run();
        openUrl(chat);
    }

    @Test
    public void loginCheckWithoutAuthMe() {
        LoginCheck check = new LoginCheck(name -> null);
        assertFalse(check.hasHook());
        assertFalse(check.isLoggedIn(steve().player()));
    }

    @Test
    public void loginCheckAsksTheAuthMeApi() {
        final String[] asked = new String[1];
        LoginCheck check = new LoginCheck(name -> {
            asked[0] = name;
            return FakeAuthMe.class;
        });
        assertTrue(check.hasHook());
        assertEquals("fr.xephi.authme.api.v3.AuthMeApi", asked[0]);
        assertFalse(check.isLoggedIn(steve().player()));
        FakeAuthMe.authenticated = true;
        assertTrue(check.isLoggedIn(steve().player()));
        assertFalse(new LoginCheck(name -> String.class).isLoggedIn(steve().player()));
    }
}
