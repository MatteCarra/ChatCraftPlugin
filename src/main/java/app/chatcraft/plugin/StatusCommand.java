package app.chatcraft.plugin;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * {@code /chatcraft status} — prints whether this server is verified, whether it
 * is currently listed, and the last heartbeat result; with notifications on, it
 * first sends a heartbeat and adds the notification state and counts. Owner-facing
 * diagnostic; never prints the key or any credential. The permission is checked by {@link ChatCraftCommand}.
 */
public class StatusCommand implements CommandExecutor {

    private final HeartbeatTask heartbeat;
    private final Supplier<NotifyConfig> notifications;
    private final CredentialStore credentials;
    private final Executor async;
    private final Executor mainThread;
    private final NameReminder name;
    private final DirectivesState directives;

    StatusCommand(HeartbeatTask heartbeat, Supplier<NotifyConfig> notifications, CredentialStore credentials,
                  Executor async, Executor mainThread, NameReminder name, DirectivesState directives) {
        this.heartbeat = heartbeat;
        this.notifications = notifications;
        this.credentials = credentials;
        this.async = async;
        this.mainThread = mainThread;
        this.name = name;
        this.directives = directives;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        NotifyConfig cfg = notifications.get();
        if (cfg.enabled && heartbeat.isVerified()) {
            // The counts are only as fresh as the last heartbeat.
            async.execute(() -> {
                heartbeat.run();
                mainThread.execute(() -> print(sender, label, cfg));
            });
        } else {
            print(sender, label, cfg);
        }
        return true;
    }

    private void print(CommandSender sender, String label, NotifyConfig cfg) {
        Msg.header(sender, "ChatCraft status");
        boolean verified = heartbeat.isVerified();
        Msg.row(sender, "Verified", verified ? Msg.good("yes") : Msg.bad("no"));
        BackendClient.HeartbeatResult last = heartbeat.getLastResult();
        if (last != null) {
            Msg.row(sender, "Listed in the app", last.listed ? Msg.good("yes") : Msg.bad("no")
                    + (last.disabled ? " (disabled by ChatCraft)" : ""));
        } else {
            Msg.row(sender, "Listed in the app", Msg.unknown("unknown") + " (no heartbeat answer yet)");
        }
        if (heartbeat.getLastRunAtMillis() > 0) {
            String outcome;
            if (heartbeat.getLastError() != null) {
                outcome = Msg.bad("failed") + " (" + heartbeat.getLastError() + ")";
            } else if (last != null) {
                outcome = Msg.good("ok");
            } else {
                outcome = "skipped (not verified)";
            }
            Msg.row(sender, "Last heartbeat", outcome);
        } else {
            Msg.row(sender, "Last heartbeat", Msg.unknown("not sent yet"));
        }
        String update = heartbeat.updateAvailable();
        Msg.row(sender, "Plugin", heartbeat.pluginVersion()
                + (update == null ? "" : " - " + Msg.bad("update available: " + update) + " " + HeartbeatTask.RELEASES_URL));
        Msg.row(sender, "Name", name.needed() ? Msg.bad(name.statusText()) : name.statusText());
        Msg.row(sender, "Join message", directives.statusText());
        if (cfg.enabled && verified && heartbeat.lastNotifyStatus() != null) {
            printNotifications(sender, cfg, heartbeat.lastNotifyStatus());
        }
        if (!verified) {
            Msg.warn(sender, "Run /" + label + " verify to get this server listed in the ChatCraft app.");
        }
    }

    /** The status lines of WORDING 5. */
    private void printNotifications(CommandSender sender, NotifyConfig cfg, BackendClient.NotifyStatus status) {
        String state;
        if ("paused".equals(status.state) && status.until != null) {
            state = "paused until " + NotifyMessages.time(status.until) + " ("
                    + (status.reason == null ? "reports" : status.reason) + ")";
        } else if (status.reason != null) {
            state = status.state + " (" + status.reason + ")";
        } else {
            state = status.state;
        }
        sender.sendMessage("Notifications: " + state);
        byte[] secret = secret();
        if (secret != null && status.topics != null) {
            for (NotifyConfig.Topic topic : cfg.topics) {
                String ref = NotifyKeys.topicRef(secret, topic.id);
                for (BackendClient.TopicStatus counts : status.topics) {
                    if (ref.equals(counts.ref)) {
                        sender.sendMessage("  " + topic.name + ": " + counts.subscribers + " subscribers, "
                                + counts.sentToday + "/" + counts.cap + " in the last 24 h");
                    }
                }
            }
        }
        sender.sendMessage("  Personal: " + status.personalSubscribers + " subscribers, " + status.personalSentToday
                + " in the last 24 h");
        sender.sendMessage("  Server: " + status.serverSentToday + "/" + status.serverCap
                + " topic notifications in the last 24 h");
        if (status.halfCapsUntil != null) {
            sender.sendMessage("  Daily limits are halved until " + NotifyMessages.time(status.halfCapsUntil) + ".");
        }
    }

    private byte[] secret() {
        try {
            return credentials.loadNotifySecret();
        } catch (IOException e) {
            return null; // the heartbeat already warned about credentials.yml
        }
    }
}
