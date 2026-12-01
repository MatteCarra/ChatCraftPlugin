package app.chatcraft.plugin;

import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * The chat and console lines of server notifications, copied from section 5 of docs/shared/notifications/WORDING.md
 * (the {@code [ChatCraft]} prefix is {@link Msg}'s). Links and buttons are clickable for players.
 */
final class NotifyMessages {

    static final String FEATURE_OFF = "Phone notifications are not enabled on this server.";
    static final String NOT_VERIFIED = "This server is not verified with ChatCraft yet (/chatcraft verify).";
    static final String PAUSED = "Phone notifications are paused on this server right now.";
    static final String NOTHING = "This server has no phone notifications yet.";
    static final String LIST_HEADING = "Notifications you can get on your phone:";
    static final String LINK_FAILED = "Couldn't get a link right now. Try again in a minute.";
    static final String NETWORK = "Couldn't reach ChatCraft. It will retry for a few minutes.";
    static final String BAD_DELAY = "Couldn't read that delay. Use days, hours and minutes in that order, at most"
            + " 30d: --in 90m, --in 24h, --in 1d12h.";
    static final String APPEAL_USAGE = "Usage: /chatcraft appeal <text>. Explain what your server sends and why."
            + " Don't include player names or other player data.";
    static final String APPEAL_SENT = "Appeal sent. You'll see the result in /chatcraft status.";
    static final String ROTATE_WARNING = "This removes every phone subscription to this server. Players must"
            + " subscribe again. Type /chatcraft notify rotate confirm to go ahead.";
    static final String ROTATE_DONE = "Notify secret replaced. Every subscription was removed.";
    static final String OFF_NOTICE = "Phone notifications are off for this server after a second pause."
            + " Use /chatcraft appeal <text> to ask for a review.";

    private static final String ARROW = " → ";
    private static final String BULLET = "• ";
    private static final String OPEN_LINK = "[Open link]";
    private static final String HOVER = "Opens a ChatCraft page. On a PC it shows a QR code for your phone.";
    private static final String JUST_FOR_YOU = "Just for you: works once, for 15 minutes.";

    private NotifyMessages() {
    }

    /** For the console and joining operators. */
    static String pauseNotice(long until) {
        return "Phone notifications are paused until " + time(until) + ": too many players reported them. They"
                + " resume on their own with half the daily limits for 30 days. Use /chatcraft appeal <text> if you"
                + " think this is wrong.";
    }

    /** The shorter text of the staff alert (under 200 characters). */
    static String pauseAlert(long until) {
        return "Phone notifications paused until " + time(until) + ": too many reports. They resume with half"
                + " limits for 30 days. /chatcraft appeal <text> to contest.";
    }

    static void unknownTopic(CommandSender to, String id) {
        Msg.error(to, "Unknown topic '" + id + "'. Type /chatcraft subscribe to see the list.");
    }

    static void restricted(CommandSender to, String id) {
        Msg.warn(to, "'" + id + "' is restricted: players get single-use links with /chatcraft subscribe " + id + ".");
    }

    static void neverJoined(CommandSender to, String player) {
        Msg.error(to, player + " has never joined this server.");
    }

    /**
     * The answer to a send or schedule call. {@code topic} is the topic's name, null for a personal notification;
     * {@code time} is only read for {@code SCHEDULED}.
     */
    static void outcome(CommandSender to, NotifyService.SendOutcome outcome, String topic, String player,
                        String time) {
        switch (outcome.kind) {
            case SENT:
                Msg.ok(to, topic != null ? "Sent to " + topic + " subscribers." : "Sent to " + player + ".");
                break;
            case SCHEDULED:
                Msg.ok(to, "Scheduled for " + player + " at " + time + ".");
                break;
            case NOT_ON_LIST:
                Msg.warn(to, player + " has not asked for personal notifications.");
                break;
            case SKIPPED_ONLINE:
                Msg.warn(to, "Not pushed: " + player + " is online (skip-if-online).");
                break;
            case NETWORK:
                Msg.warn(to, NETWORK);
                break;
            case NOT_VERIFIED:
                Msg.error(to, NOT_VERIFIED);
                break;
            case DISABLED:
                Msg.error(to, FEATURE_OFF);
                break;
            case EMPTY:
                notSent(to, "the text is empty");
                break;
            case TOO_LONG:
                notSent(to, "the text is too long");
                break;
            case UNKNOWN_TOPIC:
                notSent(to, reason("unknown_topic", topic, player));
                break;
            case PERSONAL_OFF:
                notSent(to, reason("personal_disabled", topic, player));
                break;
            case REFUSED:
                notSent(to, reason(outcome.backendReason, topic, player));
                break;
        }
    }

    static void notSent(CommandSender to, String reason) {
        Msg.error(to, "Not sent: " + reason + ".");
    }

    /** The words for a reason code; a code WORDING has no line for is shown as it is. */
    static String reason(String code, String topic, String player) {
        if (code == null) {
            return "error";
        }
        switch (code) {
            case "topic_cap": return topic + " has used its notifications for the last 24 hours";
            case "server_cap": return "the server has used its topic notifications for the last 24 hours";
            case "player_cap": return player + " has had the most personal notifications allowed for now";
            case "rate": return "too many personal notifications this hour, try again later";
            case "paused": return "notifications are paused";
            case "off": return "notifications are off";
            case "unknown_topic":
                return "unknown topic (wait for the next heartbeat after a config change, or run /chatcraft status)";
            case "personal_disabled": return "personal notifications are off in config.yml";
            case "too_large": return "the text is too long";
            default: return code;
        }
    }

    /** Why a player got no link ({@link NotifyService.LinkResult#errorCode}). */
    static void linkError(CommandSender to, String errorCode, String topicId) {
        switch (errorCode) {
            case "disabled":
            case "personal_disabled":
            case "off":
                Msg.error(to, FEATURE_OFF);
                break;
            case "paused":
                Msg.warn(to, PAUSED);
                break;
            case "not_verified":
                Msg.error(to, NOT_VERIFIED);
                break;
            case "unknown_topic":
                unknownTopic(to, topicId);
                break;
            default:
                Msg.error(to, LINK_FAILED);
        }
    }

    /** The offer of a link; {@code topic} null is the personal one. The console gets the plain URL. */
    static void offer(CommandSender to, String topic, boolean singleUse, String url) {
        String text = Msg.PREFIX + ChatColor.WHITE
                + (topic == null ? "Get your personal notifications on your phone"
                : "Get " + topic + " alerts on your phone")
                + ARROW;
        if (!clickable(to, text, OPEN_LINK, ClickEvent.Action.OPEN_URL, url, HOVER)) {
            to.sendMessage(text + url);
        }
        if (singleUse) {
            Msg.detail(to, JUST_FOR_YOU);
        }
    }

    /** One row of the subscribe list; clicking [Get] runs the command, so no link exists until then. */
    static void topicRow(CommandSender to, NotifyConfig.Topic topic) {
        row(to, topic.description.isEmpty() ? topic.name : topic.name + ": " + topic.description, topic.id);
    }

    static void personalRow(CommandSender to) {
        row(to, "Personal: vote reminders and messages for you", "personal");
    }

    private static void row(CommandSender to, String label, String id) {
        String text = ChatColor.GRAY + BULLET + ChatColor.WHITE + label + " ";
        String command = "/chatcraft subscribe " + id;
        if (!clickable(to, text, "[Get]", ClickEvent.Action.RUN_COMMAND, command, command)) {
            to.sendMessage(text + ChatColor.YELLOW + command);
        }
    }

    /** Server local time. */
    static String time(long epochSeconds) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date(epochSeconds * 1000L));
    }

    /** {@code text} followed by a clickable {@code button}; false when {@code to} cannot be sent one. */
    private static boolean clickable(CommandSender to, String text, String button, ClickEvent.Action action,
                                     String value, String hover) {
        if (!(to instanceof Player)) {
            return false;
        }
        try {
            TextComponent link = new TextComponent(button);
            link.setColor(net.md_5.bungee.api.ChatColor.AQUA);
            link.setUnderlined(true);
            link.setClickEvent(new ClickEvent(action, value));
            link.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, TextComponent.fromLegacyText(hover)));
            BaseComponent[] before = TextComponent.fromLegacyText(text);
            BaseComponent[] parts = new BaseComponent[before.length + 1];
            System.arraycopy(before, 0, parts, 0, before.length);
            parts[before.length] = link;
            ((Player) to).spigot().sendMessage(parts);
            return true;
        } catch (Throwable unsupported) { // CraftBukkit without the Spigot chat API: fall back to plain text
            return false;
        }
    }
}
