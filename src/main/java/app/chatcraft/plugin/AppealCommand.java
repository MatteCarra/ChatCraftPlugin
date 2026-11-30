package app.chatcraft.plugin;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.logging.Logger;

/** {@code /chatcraft appeal <text>}: asks ChatCraft to review a pause. The text is never logged. */
class AppealCommand implements CommandExecutor {

    private static final int MAX_LENGTH = 1000;

    private final BackendClient backend;
    private final CredentialStore credentials;
    private final Executor async;
    private final Executor mainThread;
    private final Logger logger;

    AppealCommand(BackendClient backend, CredentialStore credentials, Executor async, Executor mainThread,
                  Logger logger) {
        this.backend = backend;
        this.credentials = credentials;
        this.async = async;
        this.mainThread = mainThread;
        this.logger = logger;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String text = NotifyText.clean(NotifyCommand.join(args, 1), Integer.MAX_VALUE);
        if (text.isEmpty()) {
            Msg.warn(sender, NotifyMessages.APPEAL_USAGE);
            return true;
        }
        if (text.codePointCount(0, text.length()) > MAX_LENGTH) {
            NotifyMessages.notSent(sender, "the text is too long");
            return true;
        }
        async.execute(() -> {
            String failure = send(text);
            mainThread.execute(() -> {
                if (failure == null) {
                    Msg.ok(sender, NotifyMessages.APPEAL_SENT);
                } else if (failure.equals("bad_credentials")) {
                    Msg.error(sender, NotifyMessages.NOT_VERIFIED);
                } else {
                    NotifyMessages.notSent(sender, NotifyMessages.reason(failure, null, null));
                }
            });
        });
        return true;
    }

    /** Null when sent, else the reason code. Blocks. */
    private String send(String text) {
        try {
            CredentialStore.Credentials creds = credentials.load();
            if (creds == null) {
                return "bad_credentials";
            }
            backend.appeal(creds.affiliationId, creds.key, text);
            return null;
        } catch (BackendClient.HttpException e) {
            // Never getMessage(): it quotes the answer's body.
            logger.warning("[ChatCraft] the appeal was not accepted: HTTP " + e.getStatus());
            return NotifyCommand.failureCode(e);
        } catch (IOException e) {
            logger.warning("[ChatCraft] the appeal was not sent: network or credentials.yml error");
            return "network";
        }
    }
}
