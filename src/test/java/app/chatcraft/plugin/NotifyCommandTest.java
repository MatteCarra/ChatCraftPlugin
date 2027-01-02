package app.chatcraft.plugin;

import app.chatcraft.plugin.CommandFixture.Chat;
import app.chatcraft.plugin.NotifyService.SendOutcome;
import app.chatcraft.plugin.NotifyService.SendOutcome.Kind;
import net.md_5.bungee.api.chat.ClickEvent;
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

/** /chatcraft notify, appeal and the notification part of status. */
public class NotifyCommandTest {

    private static final String NOT_VERIFIED =
            "[ChatCraft] This server is not verified with ChatCraft yet (/chatcraft verify).";
    private static final String OFF = "[ChatCraft] Phone notifications are not enabled on this server.";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final UUID alice = UUID.randomUUID();
    private CommandFixture f;
    private NotifyCommand command;
    private AppealCommand appeal;

    @Before
    public void setUp() throws IOException {
        f = new CommandFixture(tmp.getRoot());
        command = new NotifyCommand(f.service, () -> f.config,
                () -> new Addresses.Address("play.example.com", 25565), f::verified,
                name -> name.equalsIgnoreCase("alice") ? new NotifyCommand.Target(alice, "Alice") : null,
                f.direct, f.direct, () -> CommandFixture.NOW, f.logger);
        appeal = new AppealCommand(f.backend, f.credentials, f.direct, f.direct, f.logger);
    }

    private List<String> notify(String line) {
        Chat console = CommandFixture.console();
        assertTrue(command.onCommand(console.sender, null, "chatcraft", ("notify " + line).trim().split(" ")));
        return console.lines;
    }

    private List<String> appeal(String line) {
        Chat console = CommandFixture.console();
        assertTrue(appeal.onCommand(console.sender, null, "chatcraft", ("appeal " + line).trim().split(" ")));
        return console.lines;
    }

    private static List<String> one(String line) {
        return Collections.singletonList(line);
    }

    // ---- topic and player sends ----

    @Test
    public void notifyTopicSends() {
        assertEquals(one("[ChatCraft] Sent to Events subscribers."), notify("events Event starts now"));
        assertEquals(1, f.backend.sends.size());
        assertEquals("topic", f.backend.sends.get(0).kind);
    }

    @Test
    public void notifyPlayerSends() {
        f.list.add(alice);
        assertEquals(one("[ChatCraft] Sent to Alice."), notify("player alice Vote again"));
        assertEquals("player", f.backend.sends.get(0).kind);
    }

    @Test
    public void notifyRefusals() {
        assertEquals(one("[ChatCraft] Alice has not asked for personal notifications."), notify("player Alice hi"));
        f.list.add(alice);
        f.online.add(alice);
        assertEquals(one("[ChatCraft] Not pushed: Alice is online (skip-if-online)."), notify("player Alice hi"));
        assertEquals(one("[ChatCraft] Not sent: unknown topic (wait for the next heartbeat after a config change, or"
                + " run /chatcraft status)."), notify("nope hi"));
        f.config = CommandFixture.config(true, false);
        assertEquals(one("[ChatCraft] Not sent: personal notifications are off in config.yml."),
                notify("player Alice hi"));
        f.config = CommandFixture.config(false, true);
        assertEquals(one(OFF), notify("events hi"));
        f.config = CommandFixture.config(true, true);
        f.credentials.credentials = null;
        assertEquals(one(NOT_VERIFIED), notify("events hi"));
        assertTrue(f.backend.sends.isEmpty());
    }

    @Test
    public void networkFailureSaysItRetries() {
        f.backend.sendAnswers.add(new IOException("down"));
        assertEquals(one("[ChatCraft] Couldn't reach ChatCraft. It will retry for a few minutes."),
                notify("events hi"));
    }

    @Test
    public void notifyPlayerNeverJoinedIsRefused() {
        assertEquals(one("[ChatCraft] Bob has never joined this server."), notify("player Bob hi"));
        assertEquals(one("[ChatCraft] Bob has never joined this server."), notify("player Bob --in 24h hi"));
        assertTrue(f.backend.bodies.isEmpty());
        assertTrue(f.schedule.entries().isEmpty());
    }

    @Test
    public void notifyPlayerInParsesDuration() {
        assertEquals(86400, NotifyCommand.parseDuration("24h"));
        assertEquals(93600, NotifyCommand.parseDuration("1d2h"));
        assertEquals(5400, NotifyCommand.parseDuration("90m"));
        assertEquals(30 * 86400, NotifyCommand.parseDuration("30d"));
        assertEquals(-1, NotifyCommand.parseDuration("31d"));
        assertEquals(-1, NotifyCommand.parseDuration("30d1m"));
        assertEquals(-1, NotifyCommand.parseDuration("5x"));
        assertEquals(-1, NotifyCommand.parseDuration(""));
        assertEquals(-1, NotifyCommand.parseDuration("2h1d"));
        assertEquals(-1, NotifyCommand.parseDuration("duration"));
        assertEquals(-1, NotifyCommand.parseDuration("60s"));
        assertEquals(-1, NotifyCommand.parseDuration("1h30"));
        assertEquals(-1, NotifyCommand.parseDuration("99999999999999999999d"));
        assertEquals(-1, NotifyCommand.parseDuration("213503982334602d"));

        f.list.add(alice);
        assertEquals(one("[ChatCraft] Scheduled for Alice at " + NotifyMessages.time(CommandFixture.NOW + 93600)
                + "."), notify("player Alice --in 1d2h Vote again"));
        assertEquals(CommandFixture.NOW + 93600, f.schedule.entries().get(0).due);
        assertEquals("Vote again", f.schedule.entries().get(0).text);
        for (String bad : new String[]{"31d", "5x", "duration", "1h30", "60s"}) {
            assertEquals(bad, one("[ChatCraft] " + NotifyMessages.BAD_DELAY),
                    notify("player Alice --in " + bad + " hi"));
        }
        assertEquals(1, f.schedule.entries().size());
        assertTrue(f.backend.sends.isEmpty());
    }

    @Test
    public void incompleteCommandsPrintUsage() {
        for (String line : new String[]{"", "events", "player", "player Alice", "player Alice --in",
                "player Alice --in 1h", "link"}) {
            assertTrue(line, notify(line).get(0).startsWith("[ChatCraft] Usage: /chatcraft notify"));
        }
        assertTrue(f.backend.bodies.isEmpty());
    }

    @Test
    public void notifyLinkPrintsPublicLink() {
        assertEquals(f.service.publicTopicLink("events", "play.example.com", 25565), notify("link events").get(0).trim());
        assertEquals(f.service.publicTopicLink("hidden", "play.example.com", 25565), notify("link hidden").get(0).trim());
        Chat op = CommandFixture.player(UUID.randomUUID(), "Op", CommandAuth.NOTIFY);
        command.onCommand(op.sender, null, "chatcraft", new String[]{"notify", "link", "events"});
        assertEquals(ClickEvent.Action.OPEN_URL, op.clickable().get(0).getClickEvent().getAction());
    }

    @Test
    public void notifyLinkRefusesRestricted() {
        assertEquals(one("[ChatCraft] 'vip' is restricted: players get single-use links with /chatcraft subscribe vip."),
                notify("link vip"));
        assertEquals(one("[ChatCraft] Unknown topic 'nope'. Type /chatcraft subscribe to see the list."),
                notify("link nope"));
        f.credentials.credentials = null;
        assertEquals(one(NOT_VERIFIED), notify("link events"));
        f.config = CommandFixture.config(false, true);
        assertEquals(one(OFF), notify("link events"));
        assertTrue(f.backend.bodies.isEmpty());
    }

    // ---- rotate ----

    @Test
    public void rotateNeedsConfirm() {
        String warning = "[ChatCraft] This removes every phone subscription to this server. Players must subscribe"
                + " again. Type /chatcraft notify rotate confirm to go ahead.";
        assertEquals(one(warning), notify("rotate"));
        assertEquals(one(warning), notify("rotate yes"));
        assertEquals(0, f.backend.rotations);
        assertEquals(one("[ChatCraft] Notify secret replaced. Every subscription was removed."),
                notify("rotate confirm"));
        assertEquals(1, f.backend.rotations);
    }

    @Test
    public void rotateFailuresNeverShowTheExceptionMessage() {
        f.backend.rotateError = new BackendClient.HttpException(500, "SECRETBODY");
        assertEquals(one("[ChatCraft] Not sent: http_500."), notify("rotate confirm"));
        f.backend.rotateError = new IOException("SECRETBODY");
        assertEquals(one("[ChatCraft] Not sent: error."), notify("rotate confirm"));
        f.backend.rotateError = new BackendClient.HttpException(401, "SECRETBODY");
        assertEquals(one(NOT_VERIFIED), notify("rotate confirm"));
        assertFalse(f.logs.toString().contains("SECRETBODY"));
        f.credentials.credentials = null;
        assertEquals(one(NOT_VERIFIED), notify("rotate confirm"));
    }

    // ---- wording ----

    @Test
    public void everyReasonHasAWordingLine() {
        String[][] reasons = {
                {"topic_cap", "Events has used its notifications for the last 24 hours"},
                {"server_cap", "the server has used its topic notifications for the last 24 hours"},
                {"player_cap", "Alice has had the most personal notifications allowed for now"},
                {"rate", "too many personal notifications this hour, try again later"},
                {"paused", "notifications are paused"},
                {"off", "notifications are off"},
                {"unknown_topic", "unknown topic (wait for the next heartbeat after a config change, or run"
                        + " /chatcraft status)"},
                {"personal_disabled", "personal notifications are off in config.yml"},
                {"too_large", "the text is too long"},
                // no line in WORDING: the code itself fills the "Not sent" line
                {"schedule_full", "schedule_full"},
                {"invalid", "invalid"},
                {"http_429", "http_429"},
        };
        for (String[] r : reasons) {
            Chat console = CommandFixture.console();
            NotifyMessages.outcome(console.sender, new SendOutcome(Kind.REFUSED, r[0]), "Events", "Alice", null);
            assertEquals(r[0], one("[ChatCraft] Not sent: " + r[1] + "."), console.lines);
        }
        for (Kind kind : Kind.values()) {
            Chat console = CommandFixture.console();
            NotifyMessages.outcome(console.sender, new SendOutcome(kind, kind == Kind.REFUSED ? "rate" : null),
                    "Events", "Alice", "12:00");
            assertEquals(kind.name(), 1, console.lines.size());
            assertTrue(kind.name(), console.lines.get(0).startsWith("[ChatCraft] "));
        }
        Chat empty = CommandFixture.console();
        NotifyMessages.outcome(empty.sender, new SendOutcome(Kind.EMPTY, null), null, "Alice", null);
        assertEquals(one("[ChatCraft] Not sent: the text is empty."), empty.lines);
    }

    // ---- appeal ----

    @Test
    public void appealWarnsAboutPlayerData() {
        assertEquals(one("[ChatCraft] Usage: /chatcraft appeal <text>. Explain what your server sends and why. Don't"
                + " include player names or other player data."), appeal(""));
        assertTrue(f.backend.appeals.isEmpty());
        assertEquals(one("[ChatCraft] Appeal sent. You'll see the result in /chatcraft status."),
                appeal("We only send event alerts"));
        assertEquals(Collections.singletonList("We only send event alerts"), f.backend.appeals);
    }

    @Test
    public void appealFailures() {
        f.backend.appealError = new BackendClient.HttpException(409, "SECRETBODY", "not_paused");
        assertEquals(one("[ChatCraft] Not sent: not_paused."), appeal("x"));
        f.backend.appealError = new BackendClient.HttpException(403, "SECRETBODY", "off");
        assertEquals(one("[ChatCraft] Not sent: notifications are off."), appeal("x"));
        f.backend.appealError = new BackendClient.HttpException(401, "SECRETBODY", "bad_credentials");
        assertEquals(one(NOT_VERIFIED), appeal("x"));
        f.backend.appealError = new IOException("SECRETBODY");
        assertEquals(one("[ChatCraft] Not sent: network."), appeal("x"));
        assertFalse(f.logs.toString().contains("SECRETBODY"));
        int sent = f.backend.appeals.size();
        assertEquals(one("[ChatCraft] Not sent: the text is too long."),
                appeal(new String(new char[1001]).replace('\0', 'a')));
        f.credentials.credentials = null;
        assertEquals(one(NOT_VERIFIED), appeal("x"));
        assertEquals(sent, f.backend.appeals.size());
    }

    // ---- status ----

    private HeartbeatTask heartbeat() {
        PluginConfig config = new PluginConfig(path -> null, f.logger);
        ServerFacts facts = new ServerFacts() {
            @Override
            public String name() {
                return "My Server";
            }

            @Override
            public boolean premium() {
                return true;
            }

            @Override
            public String gameVersion() {
                return "1.21";
            }

            @Override
            public String pluginVersion() {
                return "1.0.0";
            }
        };
        return new HeartbeatTask(f.backend, f.credentials, config, facts, f.logger, () -> null);
    }

    private List<String> status() {
        DirectivesFile directivesFile = new DirectivesFile(new java.io.File(tmp.getRoot(), "directives.yml"), f.logger);
        DirectivesState directives = new DirectivesState(() -> null, directivesFile);
        StatusCommand status = new StatusCommand(heartbeat(), () -> f.config, f.credentials, f.direct, f.direct,
                new NameReminder(() -> true, () -> "My Server", () -> "command"), directives);
        Chat console = CommandFixture.console();
        status.onCommand(console.sender, null, "chatcraft", new String[]{"status"});
        return console.lines;
    }

    private BackendClient.NotifyStatus answer(String state) {
        BackendClient.NotifyStatus s = new BackendClient.NotifyStatus();
        s.state = state;
        s.serverCap = 6;
        s.serverSentToday = 1;
        BackendClient.TopicStatus topic = new BackendClient.TopicStatus();
        topic.ref = NotifyKeys.topicRef(f.secret, "events");
        topic.subscribers = 412;
        topic.sentToday = 1;
        topic.cap = 3;
        s.topics.add(topic);
        s.personalSubscribers = 87;
        s.personalSentToday = 12;
        f.backend.heartbeatAnswer.listed = true;
        f.backend.heartbeatAnswer.notifications = s;
        return s;
    }

    @Test
    public void statusShowsThePluginVersionAndAvailableUpdate() {
        answer("active");
        f.backend.heartbeatAnswer.latestPlugin = "1.3.0";
        List<String> lines = status();
        String row = null;
        for (String line : lines) {
            if (line.startsWith("  Plugin: ")) row = line;
        }
        assertTrue(lines.toString(), row != null && row.contains("1.0.0") && row.contains("update available: 1.3.0")
                && row.contains("releases/latest"));
    }

    @Test
    public void statusShowsTheNameRow() {
        answer("active");
        List<String> lines = status();
        assertTrue(lines.toString(), lines.contains("  Name: My Server (/chatcraft name)"));
    }

    @Test
    public void statusShowsCountsAndCaps() {
        answer("active");
        List<String> lines = status();
        assertEquals("a fresh heartbeat first", 1, f.backend.heartbeats);
        assertEquals(Arrays.asList(
                "Notifications: active",
                "  Events: 412 subscribers, 1/3 in the last 24 h",
                "  Personal: 87 subscribers, 12 in the last 24 h",
                "  Server: 1/6 topic notifications in the last 24 h"),
                lines.subList(lines.indexOf("Notifications: active"), lines.size()));
    }

    @Test
    public void statusPausedOffAndHalved() {
        BackendClient.NotifyStatus s = answer("paused");
        s.reason = "reports";
        s.until = CommandFixture.NOW;
        assertTrue(status().contains("Notifications: paused until " + NotifyMessages.time(CommandFixture.NOW)
                + " (reports)"));
        s = answer("off");
        s.reason = "second_pause";
        assertTrue(status().contains("Notifications: off (second_pause)"));
        s = answer("active");
        s.halfCapsUntil = CommandFixture.NOW;
        assertTrue(status().contains("  Daily limits are halved until " + NotifyMessages.time(CommandFixture.NOW) + "."));
    }

    @Test
    public void statusWithoutNotificationsSendsNoHeartbeat() {
        f.config = CommandFixture.config(false, true);
        List<String> lines = status();
        assertEquals(0, f.backend.heartbeats);
        assertFalse(lines.toString().contains("Notifications"));
        assertTrue(lines.toString().contains("Verified: yes"));
    }

    @Test
    public void statusAfterAFailedHeartbeatShowsNoCounts() {
        f.backend.heartbeatError = new IOException("down");
        List<String> lines = status();
        assertFalse(lines.toString().contains("Notifications:"));
        assertTrue(lines.toString().contains("network error"));
    }
}
