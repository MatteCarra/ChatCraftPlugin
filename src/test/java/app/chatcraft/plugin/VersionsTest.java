package app.chatcraft.plugin;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class VersionsTest {

    @Test
    public void comparesDottedNumbersNumerically() {
        assertTrue(Versions.isNewer("1.2.0", "1.1.0"));
        assertTrue(Versions.isNewer("1.10.0", "1.9.0"));
        assertTrue(Versions.isNewer("2.0", "1.9.9"));
        assertFalse(Versions.isNewer("1.2.0", "1.2.0"));
        assertFalse(Versions.isNewer("1.1.0", "1.2.0"));
    }

    @Test
    public void aMissingComponentCountsAsZeroAndASuffixIsIgnored() {
        assertFalse(Versions.isNewer("1.2", "1.2.0"));
        assertTrue(Versions.isNewer("1.2.1", "1.2"));
        assertFalse(Versions.isNewer("1.2.0", "1.2.0-SNAPSHOT"));
    }

    @Test
    public void anythingUnparseableIsNeverNewer() {
        assertFalse(Versions.isNewer("abc", "1.2.0"));
        assertFalse(Versions.isNewer("1.2.0", "unknown"));
        assertFalse(Versions.isNewer(null, "1.2.0"));
        assertFalse(Versions.isNewer("1.2.0", null));
        assertFalse(Versions.isNewer("", "1.2.0"));
        assertFalse(Versions.isNewer("1..2", "1.0.0"));
    }
}
