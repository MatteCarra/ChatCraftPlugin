package app.chatcraft.plugin;

import app.chatcraft.plugin.CommandFixture.Chat;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DirectivesCommandTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private DirectivesFile file;
    private Boolean configValue;
    private int changes;
    private DirectivesState state;
    private DirectivesCommand command;

    @Before
    public void setUp() {
        file = new DirectivesFile(new File(tmp.getRoot(), "directives.yml"), Logger.getAnonymousLogger());
        configValue = null;
        changes = 0;
        state = new DirectivesState(() -> configValue, file);
        command = new DirectivesCommand(state, file, () -> changes++);
    }

    private String run(String... args) {
        Chat chat = CommandFixture.console();
        command.onCommand(chat.sender, null, "chatcraft", args);
        return String.join("\n", chat.lines);
    }

    @Test
    public void defaultStateReportsOffDefaultAndWirePayload() {
        assertFalse(state.joinAnnouncementEnabled());
        assertEquals("default", state.joinAnnouncementSource());
        assertEquals("{\"v\":1,\"directives\":{\"join_announcement\":\"off\"}}", state.wirePayloadJson());
        assertEquals(Collections.singletonMap("join_announcement", "off"), state.heartbeatDirectives());

        String out = run("directives");
        assertTrue(out, out.contains("off (default)"));
    }

    @Test
    public void commandTogglesOnAndOffAndInvokesCallback() {
        String onOut = run("directives", "join-announcement", "on");
        assertTrue(onOut, onOut.contains("on"));
        assertEquals(Boolean.TRUE, file.loadJoinAnnouncement());
        assertEquals(1, changes);
        assertTrue(state.joinAnnouncementEnabled());
        assertEquals("command", state.joinAnnouncementSource());
        assertEquals("{\"v\":1,\"directives\":{\"join_announcement\":\"on\"}}", state.wirePayloadJson());
        assertEquals(Collections.singletonMap("join_announcement", "on"), state.heartbeatDirectives());
        assertTrue(run("directives").contains("on (command)"));

        String offOut = run("directives", "join-announcement", "off");
        assertTrue(offOut, offOut.contains("off"));
        assertEquals(Boolean.FALSE, file.loadJoinAnnouncement());
        assertEquals(2, changes);
        assertFalse(state.joinAnnouncementEnabled());
        assertEquals("command", state.joinAnnouncementSource());
        assertEquals("{\"v\":1,\"directives\":{\"join_announcement\":\"off\"}}", state.wirePayloadJson());
        assertTrue(run("directives").contains("off (command)"));
    }

    @Test
    public void configOverrideRefusesCommandAndDoesNotInvokeCallback() {
        configValue = Boolean.FALSE;
        String out = run("directives", "join-announcement", "on");
        assertTrue(out, out.contains("config.yml"));
        assertNull(file.loadJoinAnnouncement());
        assertEquals(0, changes);
        assertFalse(state.joinAnnouncementEnabled());
        assertEquals("config", state.joinAnnouncementSource());
    }

    @Test
    public void invalidArgumentsPrintUsageWithoutChangingState() {
        String out1 = run("directives", "join-announcement");
        assertTrue(out1, out1.contains("Usage:"));
        String out2 = run("directives", "join-announcement", "maybe");
        assertTrue(out2, out2.contains("Usage:"));
        String out3 = run("directives", "unknown", "on");
        assertTrue(out3, out3.contains("Usage:"));
        String out4 = run("directives", "join-announcement", "on", "extra");
        assertTrue(out4, out4.contains("Usage:"));

        assertNull(file.loadJoinAnnouncement());
        assertEquals(0, changes);
        assertEquals("default", state.joinAnnouncementSource());
    }

    @Test
    public void absentOrCommentedConfigYmlYieldsDefaultAndAllowsCommand() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("# directives:\n#   join-announcement: false\nlisting: true\n");
        PluginConfig.ConfigSource source = yaml::get;

        DirectivesState yamlState = new DirectivesState(() -> DirectivesState.readJoinAnnouncement(source), file);
        DirectivesCommand yamlCommand = new DirectivesCommand(yamlState, file, () -> changes++);

        assertNull(DirectivesState.readJoinAnnouncement(source));
        assertFalse(yamlState.joinAnnouncementEnabled());
        assertEquals("default", yamlState.joinAnnouncementSource());

        Chat chat = CommandFixture.console();
        yamlCommand.onCommand(chat.sender, null, "chatcraft", new String[]{"directives", "join-announcement", "on"});
        assertEquals(1, changes);
        assertTrue(yamlState.joinAnnouncementEnabled());
        assertEquals("command", yamlState.joinAnnouncementSource());
    }

    @Test
    public void tabCompletionSuggestsDirectivesSubcommandAndValues() {
        ChatCraftCommand router = new ChatCraftCommand(
                "1.2.0", () -> true, () -> true, Collections::emptyList,
                command, command, command, command,
                () -> CommandFixture.config(false, false), null, command, command, command, command);
        Chat admin = CommandFixture.console();

        List<String> sub = router.onTabComplete(admin.sender, null, "chatcraft", new String[]{"dir"});
        assertEquals(Collections.singletonList("directives"), sub);

        List<String> key = router.onTabComplete(admin.sender, null, "chatcraft", new String[]{"directives", ""});
        assertEquals(Collections.singletonList("join-announcement"), key);

        List<String> values = router.onTabComplete(admin.sender, null, "chatcraft",
                new String[]{"directives", "join-announcement", ""});
        assertEquals(Arrays.asList("on", "off"), values);

        Chat nonAdmin = CommandFixture.player(java.util.UUID.randomUUID(), "Player");
        assertTrue(router.onTabComplete(nonAdmin.sender, null, "chatcraft", new String[]{"dir"}).isEmpty());
        assertTrue(router.onTabComplete(nonAdmin.sender, null, "chatcraft", new String[]{"directives", ""}).isEmpty());
        assertTrue(router.onTabComplete(nonAdmin.sender, null, "chatcraft",
                new String[]{"directives", "join-announcement", ""}).isEmpty());
    }
}
