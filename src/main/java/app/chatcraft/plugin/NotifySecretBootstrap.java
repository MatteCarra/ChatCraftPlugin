package app.chatcraft.plugin;

import java.io.IOException;

/** Creates the notify secret the first time the plugin starts with notifications enabled. */
final class NotifySecretBootstrap {

    private NotifySecretBootstrap() {
    }

    /** An existing secret is never replaced; one that cannot be read throws instead. */
    static void ensure(CredentialStore credentials, NotifyConfig config) throws IOException {
        if (config.enabled && credentials.loadNotifySecret() == null) {
            credentials.saveNotifySecret(NotifyKeys.randomBytes(CredentialStore.NOTIFY_SECRET_LENGTH));
        }
    }
}
