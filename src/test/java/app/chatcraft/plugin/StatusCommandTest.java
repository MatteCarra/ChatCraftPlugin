package app.chatcraft.plugin;

import app.chatcraft.plugin.CommandFixture.Chat;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.List;

import static org.junit.Assert.assertTrue;

public class StatusCommandTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private CommandFixture f;
    private DirectivesFile directivesFile;

    @Before
    public void setUp() {
        f = new CommandFixture(tmp.getRoot());
        f.config = CommandFixture.config(false, false);
        directivesFile = new DirectivesFile(new File(tmp.getRoot(), "directives.yml"), f.logger);
    }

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
                return "1.2.0";
            }
        };
        return new HeartbeatTask(f.backend, f.credentials, config, facts, f.logger, () -> null);
    }

    private List<String> runStatus(DirectivesState directives) {
        StatusCommand status = new StatusCommand(heartbeat(), () -> f.config, f.credentials, f.direct, f.direct,
                new NameReminder(() -> true, () -> "My Server", () -> "command"), directives);
        Chat console = CommandFixture.console();
        status.onCommand(console.sender, null, "chatcraft", new String[]{"status"});
        return console.lines;
    }

    @Test
    public void statusShowsJoinMessageDefault() {
        DirectivesState directives = new DirectivesState(() -> null, directivesFile);
        List<String> lines = runStatus(directives);
        assertTrue(lines.toString(), lines.contains("  Join message: off (default)"));
    }

    @Test
    public void statusShowsJoinMessageFromCommand() throws Exception {
        directivesFile.saveJoinAnnouncement(true);
        DirectivesState directives = new DirectivesState(() -> null, directivesFile);
        List<String> lines = runStatus(directives);
        assertTrue(lines.toString(), lines.contains("  Join message: on (command)"));
    }

    @Test
    public void statusShowsJoinMessageFromConfig() {
        DirectivesState directives = new DirectivesState(() -> Boolean.TRUE, directivesFile);
        List<String> lines = runStatus(directives);
        assertTrue(lines.toString(), lines.contains("  Join message: on (config)"));
    }
}
