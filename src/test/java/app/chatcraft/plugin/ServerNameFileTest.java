package app.chatcraft.plugin;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class ServerNameFileTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private ServerNameFile file() {
        return new ServerNameFile(new File(tmp.getRoot(), "server-name.yml"), Logger.getAnonymousLogger());
    }

    @Test
    public void savedNameIsLoadedAgain() throws Exception {
        file().save("Café Bar");
        assertEquals("Café Bar", file().load());
    }

    @Test
    public void aMissingFileLoadsNull() {
        assertNull(file().load());
    }

    @Test
    public void anInvalidNameInTheFileLoadsNull() throws Exception {
        Files.write(new File(tmp.getRoot(), "server-name.yml").toPath(),
                "name: \"&6Gold\"\n".getBytes(StandardCharsets.UTF_8));
        assertNull(file().load());
    }

    @Test
    public void aCorruptFileLoadsNull() throws Exception {
        Files.write(new File(tmp.getRoot(), "server-name.yml").toPath(), "name: [unclosed".getBytes(StandardCharsets.UTF_8));
        assertNull(file().load());
    }
}
