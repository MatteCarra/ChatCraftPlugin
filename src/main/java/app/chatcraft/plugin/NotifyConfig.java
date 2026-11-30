package app.chatcraft.plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * The `notifications` section of config.yml: `enabled` (default false), `topics` (at most 10 of
 * {id, name, description, max-per-day, listed, permission}), `personal` (default false) and
 * `skip-if-online` (default true). Nothing is corrected silently: a topic with an invalid or
 * repeated id or an invalid value is dropped with a console warning.
 */
public class NotifyConfig {

    public static final int MAX_TOPICS = 10;
    private static final int MAX_NAME_LENGTH = 40;
    private static final int MAX_DESCRIPTION_LENGTH = 100;
    private static final int MAX_PER_DAY = 99;
    private static final Pattern ID = Pattern.compile("[a-z0-9-]{1,24}");
    private static final Set<String> RESERVED_IDS =
            new HashSet<String>(Arrays.asList("personal", "player", "link", "rotate"));

    public static class Topic {
        public final String id;
        public final String name;
        public final String description;
        /** Permission node a player needs to subscribe, or "" for none. */
        public final String permission;
        public final int maxPerDay;
        /** False hides the topic from /chatcraft subscribe. */
        public final boolean listed;

        Topic(String id, String name, String description, String permission, int maxPerDay, boolean listed) {
            this.id = id;
            this.name = name;
            this.description = description;
            this.permission = permission;
            this.maxPerDay = maxPerDay;
            this.listed = listed;
        }

        public boolean restricted() {
            return !permission.isEmpty();
        }
    }

    public final boolean enabled;
    public final List<Topic> topics;
    public final boolean personal;
    public final boolean skipIfOnline;

    public NotifyConfig(PluginConfig.ConfigSource source, Logger logger) {
        this.enabled = readFlag(source, "notifications.enabled", false, logger);
        this.topics = readTopics(source, logger);
        this.personal = readFlag(source, "notifications.personal", false, logger);
        this.skipIfOnline = readFlag(source, "notifications.skip-if-online", true, logger);
    }

    /** The topic with this id, or null. */
    public Topic find(String id) {
        for (Topic t : topics) {
            if (t.id.equals(id)) {
                return t;
            }
        }
        return null;
    }

    private static boolean readFlag(PluginConfig.ConfigSource source, String path, boolean fallback, Logger logger) {
        Object v = source.get(path);
        if (v == null) {
            return fallback;
        }
        if (v instanceof Boolean) {
            return (Boolean) v;
        }
        logger.warning("[ChatCraft] config '" + path + "' must be true or false, got '" + v
                + "' - using default " + fallback);
        return fallback;
    }

    private static List<Topic> readTopics(PluginConfig.ConfigSource source, Logger logger) {
        Object v = source.get("notifications.topics");
        if (v == null) {
            return Collections.emptyList();
        }
        if (!(v instanceof List)) {
            logger.warning("[ChatCraft] config 'notifications.topics' must be a list - using default (empty)");
            return Collections.emptyList();
        }
        List<Topic> out = new ArrayList<Topic>();
        Set<String> seenIds = new HashSet<String>();
        for (Object item : (List<?>) v) {
            Topic topic = readTopic(item, logger);
            if (topic == null) {
                continue;
            }
            if (!seenIds.add(topic.id)) {
                logger.warning("[ChatCraft] duplicate notification topic id '" + topic.id + "' dropped");
                continue;
            }
            if (out.size() >= MAX_TOPICS) {
                logger.warning("[ChatCraft] more than " + MAX_TOPICS
                        + " notification topics configured, the rest are ignored");
                break;
            }
            out.add(topic);
        }
        return Collections.unmodifiableList(out);
    }

    /** One entry of the topics list, or null (with a warning) when it is not usable. */
    private static Topic readTopic(Object item, Logger logger) {
        if (!(item instanceof Map)) {
            logger.warning("[ChatCraft] notification topic '" + item + "' has no fields, dropped");
            return null;
        }
        Map<?, ?> raw = (Map<?, ?>) item;
        Object id = raw.get("id");
        if (!(id instanceof String) || !ID.matcher((String) id).matches() || RESERVED_IDS.contains(id)) {
            logger.warning("[ChatCraft] notification topic id '" + id + "' dropped: it must be 1 to 24 of"
                    + " a-z, 0-9 and '-', and not one of " + RESERVED_IDS);
            return null;
        }
        String name = readText(raw.get("name"), 1, MAX_NAME_LENGTH);
        if (name == null) {
            return drop(id, "'name' must be 1 to " + MAX_NAME_LENGTH + " characters", logger);
        }
        Object rawDescription = raw.get("description");
        String description = readText(rawDescription == null ? "" : rawDescription, 0, MAX_DESCRIPTION_LENGTH);
        if (description == null) {
            return drop(id, "'description' must be at most " + MAX_DESCRIPTION_LENGTH + " characters", logger);
        }
        Object maxPerDay = raw.get("max-per-day");
        if (!(maxPerDay instanceof Integer) || (Integer) maxPerDay < 1 || (Integer) maxPerDay > MAX_PER_DAY) {
            return drop(id, "'max-per-day' must be a number from 1 to " + MAX_PER_DAY, logger);
        }
        // No fallback for the two visibility fields: the default would show the topic to more players.
        Object listed = raw.get("listed");
        if (listed != null && !(listed instanceof Boolean)) {
            return drop(id, "'listed' must be true or false", logger);
        }
        Object permission = raw.get("permission");
        if (permission != null && !(permission instanceof String)) {
            return drop(id, "'permission' must be a permission node in quotes", logger);
        }
        return new Topic((String) id, name, description, permission == null ? "" : (String) permission,
                (Integer) maxPerDay, listed == null || (Boolean) listed);
    }

    private static Topic drop(Object id, String reason, Logger logger) {
        logger.warning("[ChatCraft] notification topic '" + id + "' dropped: " + reason);
        return null;
    }

    /** The string with control characters turned into spaces, or null when absent or out of range. */
    private static String readText(Object v, int min, int max) {
        if (!(v instanceof String)) {
            return null;
        }
        String s = (String) v;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            sb.append(Character.isISOControl(c) ? ' ' : c); // exactly the Cc category
        }
        int length = sb.codePointCount(0, sb.length());
        return length >= min && length <= max ? sb.toString() : null;
    }
}
