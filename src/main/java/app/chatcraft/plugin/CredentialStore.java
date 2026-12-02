package app.chatcraft.plugin;

import java.io.IOException;

/**
 * Persistence for the owner-program credentials (affiliation id + key) that
 * the backend hands out after a successful verification. The plugin writes
 * them to {@code plugins/ChatCraft/credentials.yml}, readable by the server
 * user only — the key is a bearer secret.
 */
public interface CredentialStore {

    int NOTIFY_SECRET_LENGTH = 32;

    /** Stores the credentials, replacing any previous ones. The notify secret is kept. */
    void save(int affiliationId, String key) throws IOException;

    /** Returns the stored credentials, or null when none were stored yet. */
    Credentials load() throws IOException;

    /**
     * Returns the server-notification secret, or null when none was stored yet. Throws when
     * one is stored but unreadable, so that nobody mistakes it for missing and replaces it.
     * Never log it.
     */
    byte[] loadNotifySecret() throws IOException;

    /** Stores a {@link #NOTIFY_SECRET_LENGTH}-byte notify secret. The credentials are kept. */
    void saveNotifySecret(byte[] secret) throws IOException;

    /** The bearer credentials for {@code POST /owner/v1/heartbeat}. */
    final class Credentials {
        public final int affiliationId;
        public final String key;

        public Credentials(int affiliationId, String key) {
            this.affiliationId = affiliationId;
            this.key = key;
        }
    }
}
