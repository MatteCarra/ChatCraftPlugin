package app.chatcraft.plugin;

import net.md_5.bungee.api.chat.BaseComponent;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/** A real NotifyService over the fakes of NotifyServiceTest, and senders that record what they are told. */
class CommandFixture {

    static final int AFFILIATION = 42;
    static final String KEY = "bearer-key-value";
    static final long NOW = 1_796_083_200L;

    /** One sender (a player or the console): every line it got, colours removed, and every component. */
    static class Chat {
        final List<String> lines = new ArrayList<String>();
        final List<BaseComponent> components = new ArrayList<BaseComponent>();
        final Set<String> permissions = new HashSet<String>();
        boolean online = true;
        CommandSender sender;

        Player player() {
            return (Player) sender;
        }

        /** Components carrying a click action. */
        List<BaseComponent> clickable() {
            List<BaseComponent> out = new ArrayList<BaseComponent>();
            for (BaseComponent c : components) {
                if (c.getClickEvent() != null) out.add(c);
            }
            return out;
        }

        String all() {
            return String.join("\n", lines);
        }
    }

    static Chat player(final UUID uuid, final String name, String... permissions) {
        final Chat chat = new Chat();
        chat.permissions.addAll(Arrays.asList(permissions));
        final Player.Spigot spigot = new Player.Spigot() {
            @Override
            public void sendMessage(BaseComponent... parts) {
                StringBuilder line = new StringBuilder();
                for (BaseComponent part : parts) {
                    chat.components.add(part);
                    line.append(part.toPlainText());
                }
                chat.lines.add(ChatColor.stripColor(line.toString()));
            }
        };
        chat.sender = proxy(Player.class, chat, (method, args) -> {
            switch (method) {
                case "getUniqueId": return uuid;
                case "getName": return name;
                case "isOnline": return chat.online;
                case "spigot": return spigot;
                default: throw new UnsupportedOperationException(method);
            }
        });
        return chat;
    }

    static Chat console() {
        final Chat chat = new Chat();
        chat.permissions.addAll(Arrays.asList(CommandAuth.ADMIN, CommandAuth.NOTIFY, CommandAuth.SUBSCRIBE, "my.perm"));
        chat.sender = proxy(CommandSender.class, chat, (method, args) -> {
            if (method.equals("getName")) return "CONSOLE";
            throw new UnsupportedOperationException(method);
        });
        return chat;
    }

    private interface Call {
        Object call(String method, Object[] args);
    }

    private static <T> T proxy(Class<T> type, final Chat chat, final Call rest) {
        InvocationHandler handler = (self, method, args) -> {
            if (method.getName().equals("sendMessage") && args[0] instanceof String) {
                chat.lines.add(ChatColor.stripColor((String) args[0]));
                return null;
            }
            if (method.getName().equals("hasPermission") && args[0] instanceof String) {
                return chat.permissions.contains(args[0]);
            }
            return rest.call(method.getName(), args);
        };
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    static class Backend extends NotifyServiceTest.FakeBackend {
        final List<String> appeals = new ArrayList<String>();
        IOException appealError;
        IOException heartbeatError;
        HeartbeatResult heartbeatAnswer = new HeartbeatResult();
        int heartbeats;

        @Override
        public void appeal(int id, String key, String text) {
            appeals.add(text);
            if (appealError != null) {
                CommandFixture.<RuntimeException>sneaky(appealError);
            }
        }

        @Override
        public HeartbeatResult heartbeat(int id, String key, HeartbeatBody body) {
            heartbeats++;
            if (heartbeatError != null) {
                CommandFixture.<RuntimeException>sneaky(heartbeatError);
            }
            return heartbeatAnswer;
        }
    }

    /** The overridden fake methods declare no IOException. */
    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneaky(Throwable t) throws T {
        throw (T) t;
    }

    final Backend backend = new Backend();
    final NotifyServiceTest.FakeCredentials credentials = new NotifyServiceTest.FakeCredentials();
    final NotifyServiceTest.FakeScheduler scheduler = new NotifyServiceTest.FakeScheduler();
    final byte[] secret = NotifyKeys.randomBytes(32);
    final Set<UUID> online = new HashSet<UUID>();
    final List<String> logs = new ArrayList<String>();
    final Logger logger = Logger.getAnonymousLogger();
    final Executor direct = Runnable::run;
    NotifyConfig config = config(true, true);
    final PersonalLinkList list;
    final NotifySchedule schedule;
    final NotifyService service;

    CommandFixture(File folder) {
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                logs.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        credentials.save(AFFILIATION, KEY);
        credentials.secret = secret;
        list = new PersonalLinkList(new File(folder, "notify-personal.yml"), logger);
        schedule = new NotifySchedule(new File(folder, "notify-schedule.yml"), logger);
        service = new NotifyService(backend, credentials, () -> config, online::contains, list, schedule,
                new MidLog(() -> NOW), () -> NOW, scheduler, logger);
    }

    boolean verified() {
        return credentials.credentials != null;
    }

    static Map<String, Object> topic(String id, String name, String description, String permission, boolean listed) {
        Map<String, Object> t = new LinkedHashMap<String, Object>();
        t.put("id", id);
        t.put("name", name);
        t.put("description", description);
        t.put("max-per-day", 3);
        t.put("permission", permission);
        t.put("listed", listed);
        return t;
    }

    /** events (public), plain (no description), hidden (unlisted), vip (restricted to my.perm). */
    static NotifyConfig config(boolean enabled, boolean personal) {
        final Map<String, Object> values = new HashMap<String, Object>();
        values.put("notifications.enabled", enabled);
        values.put("notifications.personal", personal);
        values.put("notifications.topics", Arrays.asList(
                topic("events", "Events", "When a server event starts", "", true),
                topic("plain", "Plain", "", "", true),
                topic("hidden", "Hidden", "Not listed", "", false),
                topic("vip", "VIP", "VIP news", "my.perm", true)));
        return new NotifyConfig(values::get, Logger.getLogger("config"));
    }
}
