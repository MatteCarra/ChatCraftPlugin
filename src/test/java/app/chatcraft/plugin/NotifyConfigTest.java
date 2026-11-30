package app.chatcraft.plugin;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NotifyConfigTest {

    private final List<String> warnings = new ArrayList<String>();

    private Logger logger() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                warnings.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }

    private NotifyConfig parse(final YamlConfiguration yaml) {
        return new PluginConfig(new PluginConfig.ConfigSource() {
            @Override
            public Object get(String path) {
                return yaml.get(path);
            }
        }, logger()).getNotifications();
    }

    @SafeVarargs
    private final NotifyConfig withTopics(Map<String, Object>... topics) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("notifications.enabled", true);
        yaml.set("notifications.topics", java.util.Arrays.asList(topics));
        return parse(yaml);
    }

    private static Map<String, Object> topic(String id) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("id", id);
        m.put("name", "Name of " + id);
        m.put("max-per-day", 3);
        return m;
    }

    private static Map<String, Object> topic(String id, String key, Object value) {
        Map<String, Object> m = topic(id);
        m.put(key, value);
        return m;
    }

    private static List<String> ids(NotifyConfig c) {
        List<String> ids = new ArrayList<String>();
        for (NotifyConfig.Topic t : c.topics) {
            ids.add(t.id);
        }
        return ids;
    }

    private static String repeat(String s, int times) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < times; i++) {
            sb.append(s);
        }
        return sb.toString();
    }

    /** The commented example at the end of the shipped config.yml, uncommented. */
    private static String shippedExample() throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                NotifyConfigTest.class.getResourceAsStream("/config.yml"), StandardCharsets.UTF_8))) {
            boolean inside = false;
            String line;
            while ((line = in.readLine()) != null) {
                inside = (inside || line.equals("# notifications:")) && line.startsWith("# ");
                if (inside) {
                    sb.append(line.substring(2)).append('\n');
                }
            }
        }
        return sb.toString();
    }

    @Test
    public void parsesDesignExample() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(shippedExample());
        NotifyConfig c = parse(yaml);

        assertTrue(c.enabled);
        assertTrue(c.personal);
        assertTrue(c.skipIfOnline);
        assertEquals(1, c.topics.size());
        NotifyConfig.Topic t = c.find("events");
        assertNotNull(t);
        assertEquals("events", t.id);
        assertEquals("Events", t.name);
        assertEquals("When a server event starts", t.description);
        assertEquals(3, t.maxPerDay);
        assertTrue(t.listed);
        assertEquals("", t.permission);
        assertFalse(t.restricted());
        assertNull(c.find("nope"));
        assertTrue(warnings.toString(), warnings.isEmpty());
    }

    @Test
    public void shippedConfigLeavesNotificationsOff() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(new InputStreamReader(
                getClass().getResourceAsStream("/config.yml"), StandardCharsets.UTF_8));
        assertFalse(parse(yaml).enabled);
    }

    @Test
    public void defaults() {
        NotifyConfig none = parse(new YamlConfiguration());
        assertFalse(none.enabled);
        assertFalse(none.personal);
        assertTrue(none.skipIfOnline);
        assertTrue(none.topics.isEmpty());

        NotifyConfig.Topic t = withTopics(topic("a")).find("a");
        assertTrue(t.listed);
        assertEquals("", t.permission);
        assertEquals("", t.description);
        assertTrue(warnings.toString(), warnings.isEmpty());
    }

    @Test
    public void explicitFlagsAreRead() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("notifications.skip-if-online", false);
        yaml.set("notifications.topics", java.util.Collections.singletonList(topic("a", "listed", false)));
        NotifyConfig c = parse(yaml);
        assertFalse(c.skipIfOnline);
        assertFalse(c.find("a").listed);
    }

    @Test
    public void nonBooleanFlagsFallBackWithWarning() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("notifications.enabled", "yes please");
        yaml.set("notifications.personal", 1);
        yaml.set("notifications.skip-if-online", "no thanks");
        NotifyConfig c = parse(yaml);
        assertFalse(c.enabled);
        assertFalse(c.personal);
        assertTrue(c.skipIfOnline);
        assertEquals(3, warnings.size());
    }

    @Test
    public void dropsBadIdWithWarning() {
        Map<String, Object> noId = topic("x");
        noId.remove("id");
        NotifyConfig c = withTopics(topic("Events"), topic("a_b"), topic(repeat("a", 25)), topic(""), noId,
                topic("id", "id", 7), topic(repeat("a", 24)), topic("ok-1"));
        assertEquals(java.util.Arrays.asList(repeat("a", 24), "ok-1"), ids(c));
        assertEquals(6, warnings.size());
    }

    @Test
    public void reservedIdDropped() {
        NotifyConfig c = withTopics(topic("personal"), topic("player"), topic("link"), topic("rotate"), topic("ok"));
        assertEquals(java.util.Collections.singletonList("ok"), ids(c));
        assertEquals(4, warnings.size());
    }

    @Test
    public void keepsFirstTenTopics() {
        @SuppressWarnings("unchecked")
        Map<String, Object>[] topics = new Map[13];
        topics[0] = topic("BAD"); // a dropped topic does not use up one of the ten places
        for (int i = 1; i < topics.length; i++) {
            topics[i] = topic("t" + i);
        }
        NotifyConfig c = withTopics(topics);
        assertEquals(10, c.topics.size());
        assertEquals("t1", c.topics.get(0).id);
        assertEquals("t10", c.topics.get(9).id);
        assertEquals(2, warnings.size());
    }

    @Test
    public void dropsDuplicateId() {
        NotifyConfig c = withTopics(topic("a", "name", "First"), topic("a", "name", "Second"));
        assertEquals(1, c.topics.size());
        assertEquals("First", c.find("a").name);
        assertEquals(1, warnings.size());
    }

    @Test
    public void clampsNothingButRejectsMaxPerDayZero() {
        Map<String, Object> missing = topic("missing");
        missing.remove("max-per-day");
        NotifyConfig c = withTopics(topic("zero", "max-per-day", 0), topic("hundred", "max-per-day", 100),
                topic("text", "max-per-day", "3"), topic("fraction", "max-per-day", 1.5), missing,
                topic("one", "max-per-day", 1), topic("top", "max-per-day", 99));
        assertEquals(java.util.Arrays.asList("one", "top"), ids(c));
        assertEquals(1, c.find("one").maxPerDay);
        assertEquals(99, c.find("top").maxPerDay);
        assertEquals(5, warnings.size());
    }

    @Test
    public void nameAndDescriptionLengthsAreCodePoints() {
        String emoji = "😀"; // one code point, two chars
        Map<String, Object> noName = topic("no-name");
        noName.remove("name");
        NotifyConfig c = withTopics(
                topic("name-40", "name", repeat(emoji, 40)),
                topic("name-41", "name", repeat("n", 41)),
                topic("name-0", "name", ""),
                noName,
                topic("desc-100", "description", repeat(emoji, 100)),
                topic("desc-101", "description", repeat("d", 101)),
                topic("desc-0", "description", ""));
        assertEquals(java.util.Arrays.asList("name-40", "desc-100", "desc-0"), ids(c));
        assertEquals(4, warnings.size());
    }

    @Test
    public void controlCharsInNameBecomeSpaces() {
        Map<String, Object> m = topic("a", "name", "Big\nEvents\u0000\u0085!");
        m.put("description", "line1\r\n\tline2\u007f");
        NotifyConfig.Topic t = withTopics(m).find("a");
        assertEquals("Big Events  !", t.name);
        assertEquals("line1   line2 ", t.description);
    }

    @Test
    public void restrictedWhenPermissionSet() {
        NotifyConfig c = withTopics(topic("vip", "permission", "myserver.vip"), topic("open", "permission", ""));
        assertTrue(c.find("vip").restricted());
        assertEquals("myserver.vip", c.find("vip").permission);
        assertFalse(c.find("open").restricted());
    }

    /** Falling back to the default would make a restricted topic public, or list a hidden one. */
    @Test
    public void unreadableVisibilityDropsTheTopic() {
        NotifyConfig c = withTopics(topic("vip", "permission", true), topic("hidden", "listed", "nope"));
        assertTrue(c.topics.isEmpty());
        assertEquals(2, warnings.size());
    }

    @Test
    public void wrongShapesAreWarnedNotThrown() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("notifications.topics", "events");
        assertTrue(parse(yaml).topics.isEmpty());
        yaml.set("notifications.topics", java.util.Collections.singletonList("events"));
        assertTrue(parse(yaml).topics.isEmpty());
        assertEquals(2, warnings.size());
    }
}
