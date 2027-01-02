package app.chatcraft.plugin;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class HelpPageTest {

    private static List<String> usages(boolean reports, String... perms) {
        List<String> have = Arrays.asList(perms);
        List<String> out = new java.util.ArrayList<>();
        for (HelpPage.Entry e : HelpPage.visible(HelpPage.entries(reports, true), have::contains)) out.add(e.usage);
        return out;
    }

    @Test
    public void adminSeesEverything() {
        List<String> u = usages(true, CommandAuth.ADMIN, CommandAuth.STAFF, CommandAuth.NOTIFY, CommandAuth.SUBSCRIBE);
        assertEquals(15, u.size());
        assertTrue(u.contains("/chatcraft name [text]"));
        assertTrue(u.contains("/chatcraft directives join-announcement <on|off>"));
        assertTrue(u.contains("/chatcraft staff list"));
    }

    @Test
    public void staffSeesOnlyEnrolmentAndReport() {
        assertEquals(Arrays.asList("/chatcraft staff [host[:port]]", "/report <player> [reason]"), usages(true, CommandAuth.STAFF));
    }

    @Test
    public void playerSeesOnlyReportWhenEnabled() {
        assertEquals(Arrays.asList("/report <player> [reason]"), usages(true));
        assertTrue(usages(false).isEmpty());
    }

    @Test
    public void everyEntryOfEachListedPermissionMatchesCommandAuth() {
        for (HelpPage.Entry e : HelpPage.entries(true, true)) {
            if (e.permission == null) continue;
            String[] args = e.usage.replace("/chatcraft ", "").replaceAll("[\\[<].*", "").trim().split(" ");
            assertEquals(e.usage, e.permission, CommandAuth.required(args));
        }
    }

    @Test
    public void tabCompletionFiltersByPrefixWithoutDuplicates() {
        assertEquals(Arrays.asList("staff", "status"), ChatCraftCommand.startingWith(Arrays.asList("verify", "staff", "status", "staff"), "st"));
        assertEquals(Arrays.asList("Steve"), ChatCraftCommand.startingWith(Arrays.asList("Steve", "Alex"), "ste"));
    }

    @Test
    public void staffListNeedsAdmin() {
        assertEquals(CommandAuth.ADMIN, CommandAuth.required(new String[]{"staff", "list"}));
    }

    @Test
    public void notificationEntriesFollowTheirPermissions() {
        assertEquals(Arrays.asList("/chatcraft subscribe [topic]"), usages(false, CommandAuth.SUBSCRIBE));
        assertEquals(Arrays.asList("/chatcraft notify <topic> <text>",
                "/chatcraft notify player <name> [--in <duration>] <text>", "/chatcraft notify link <topic>"),
                usages(false, CommandAuth.NOTIFY));
        List<String> admin = usages(false, CommandAuth.ADMIN);
        assertTrue(admin.contains("/chatcraft notify rotate"));
        assertTrue(admin.contains("/chatcraft appeal <text>"));
    }

    @Test
    public void subscribeIsNotListedWhileNotificationsAreOff() {
        for (HelpPage.Entry e : HelpPage.entries(true, false)) {
            assertTrue(!e.usage.startsWith("/chatcraft subscribe"));
        }
    }

    @Test
    public void notifyPlayerRowExplainsTheDelayFormat() {
        String description = null;
        for (HelpPage.Entry e : HelpPage.entries(false, true)) {
            if (e.usage.startsWith("/chatcraft notify player ")) description = e.description;
        }
        assertNotNull(description);
        assertTrue(description, description.contains("--in 90m") && description.contains("1d12h")
                && description.contains("30d"));
    }
}
