package app.chatcraft.plugin;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Whether a login plugin says a player has logged in. AuthMe's API, reached through reflection: no dependency on it.
 * Call from the main thread.
 */
class LoginCheck {

    private static final String AUTHME_API = "fr.xephi.authme.api.v3.AuthMeApi";

    /** The class of that name from the plugin that provides it, or null when that plugin is not there. */
    interface ClassSource {
        Class<?> find(String name);
    }

    private final ClassSource classes;

    LoginCheck() {
        this(name -> {
            Plugin authMe = Bukkit.getPluginManager().getPlugin("AuthMe");
            if (authMe == null || !authMe.isEnabled()) {
                return null;
            }
            try {
                return Class.forName(name, true, authMe.getClass().getClassLoader());
            } catch (ClassNotFoundException | LinkageError e) {
                return null; // an AuthMe without the v3 API
            }
        });
    }

    LoginCheck(ClassSource classes) {
        this.classes = classes;
    }

    boolean hasHook() {
        return classes.find(AUTHME_API) != null;
    }

    /** False without a hook, and when the hook cannot be asked. */
    boolean isLoggedIn(Player player) {
        Class<?> api = classes.find(AUTHME_API);
        if (api == null) {
            return false;
        }
        try {
            Object instance = api.getMethod("getInstance").invoke(null);
            return Boolean.TRUE.equals(api.getMethod("isAuthenticated", Player.class).invoke(instance, player));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return false;
        }
    }
}
