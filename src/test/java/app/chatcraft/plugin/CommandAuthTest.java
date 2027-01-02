package app.chatcraft.plugin;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class CommandAuthTest {

    @Test
    public void bareAndStaffNeedChatcraftStaff() {
        assertEquals("chatcraft.staff", CommandAuth.required(new String[]{}));
        assertEquals("chatcraft.staff", CommandAuth.required(new String[]{"staff"}));
        assertEquals("chatcraft.staff", CommandAuth.required(new String[]{"staff", "play.example.com"}));
    }

    @Test
    public void otherSubcommandsNeedChatcraftAdmin() {
        assertEquals("chatcraft.admin", CommandAuth.required(new String[]{"verify"}));
        assertEquals("chatcraft.admin", CommandAuth.required(new String[]{"status"}));
        assertEquals("chatcraft.admin", CommandAuth.required(new String[]{"name", "My", "Server"}));
        assertEquals("chatcraft.admin", CommandAuth.required(new String[]{"directives"}));
        assertEquals("chatcraft.admin", CommandAuth.required(new String[]{"directives", "join-announcement", "on"}));
        assertEquals("chatcraft.admin", CommandAuth.required(new String[]{"alert", "hello"}));
        assertEquals("chatcraft.admin", CommandAuth.required(new String[]{"staff", "remove", "Steve"}));
    }

    private static String required(String line) {
        return CommandAuth.required(line.split(" "));
    }

    @Test
    public void notificationSubcommands() {
        assertEquals("chatcraft.subscribe", required("subscribe"));
        assertEquals("chatcraft.subscribe", required("subscribe events"));
        assertEquals("chatcraft.subscribe", required("SUBSCRIBE personal"));
        assertEquals("chatcraft.notify", required("notify"));
        assertEquals("chatcraft.notify", required("notify events hello"));
        assertEquals("chatcraft.notify", required("notify player Steve --in 1h hello"));
        assertEquals("chatcraft.notify", required("notify link events"));
        assertEquals("chatcraft.admin", required("notify rotate"));
        assertEquals("chatcraft.admin", required("notify ROTATE confirm"));
        assertEquals("chatcraft.admin", required("appeal because"));
        assertEquals("chatcraft.admin", required("status"));
    }
}
