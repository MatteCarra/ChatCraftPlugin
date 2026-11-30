package app.chatcraft.plugin;

import org.bukkit.entity.Player;

import java.lang.reflect.Method;

/**
 * AuthMe login state via reflection — no compile dependency on AuthMe. Used to avoid
 * acting on a player who has joined but not yet authenticated (traditional AuthMe
 * login can take minutes after the join).
 */
public final class LoginCheck {

    private static final String AUTHME_API = "fr.xephi.authme.api.v3.AuthMeApi";

    private LoginCheck() {
    }

    /** True when the AuthMe API class is present on the server. */
    public static boolean hasHook() {
        try {
            Class.forName(AUTHME_API);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** True when AuthMe is present and the player is authenticated. False when there is no hook. */
    public static boolean isLoggedIn(Player player) {
        if (!hasHook()) {
            return false;
        }
        try {
            Class<?> api = Class.forName(AUTHME_API);
            Object instance = api.getMethod("getInstance").invoke(null);
            Method m = api.getMethod("isAuthenticated", Player.class);
            Object result = m.invoke(instance, player);
            return Boolean.TRUE.equals(result);
        } catch (Exception e) {
            return false;
        }
    }
}
