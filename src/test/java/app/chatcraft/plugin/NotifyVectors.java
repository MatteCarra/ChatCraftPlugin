package app.chatcraft.plugin;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;

/** The shared server-notification test vectors (a byte copy of the hub's notify-vectors.json). */
final class NotifyVectors {

    private NotifyVectors() {
    }

    static JsonObject load() {
        try (InputStream in = NotifyVectors.class.getResourceAsStream("/notify-vectors.json");
             Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return new JsonParser().parse(reader).getAsJsonObject();
        } catch (IOException e) {
            throw new IllegalStateException("cannot read notify-vectors.json", e);
        }
    }
}
