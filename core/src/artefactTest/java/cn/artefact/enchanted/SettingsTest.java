package cn.artefact.enchanted;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class SettingsTest {
    @TempDir Path dir;
    private Settings load(String text) throws Exception {
        return Settings.load(Files.writeString(dir.resolve("config.yml"), text));
    }
    @Test void shippedFileParses() throws Exception {
        try (var in = getClass().getResourceAsStream("/config.yml")) {
            assertNotNull(in);
            var shipped = load(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            assertEquals(8, shipped.inspectMaxLines());
            assertFalse(shipped.testMode());
        }
    }
    @Test void requiresExplicitTestSwitchAndKeepsM0ReadOnly() throws Exception {
        String old = "schema: 1\ninspect-max-lines: 8\nread-only: true";
        assertFalse(load(old).testMode());
        assertThrows(IllegalArgumentException.class, () -> load(old + "\ntest-mode: true"));
        assertThrows(IllegalArgumentException.class, () -> load(old + "\ntest-mode: 'false'"));
        assertTrue(load(old.replace("true","false") + "\ntest-mode: true").testMode());
    }
    @Test void allowsBoundaryCounts() throws Exception {
        for (int value : new int[]{0,32})
            assertEquals(value, load("schema: 1\nread-only: true\ninspect-max-lines: " + value).inspectMaxLines());
    }
    @Test void reloadRetainsLastGoodSnapshot() throws Exception {
        var file = dir.resolve("config.yml");
        var manager = new Settings.Manager(file);
        assertThrows(java.io.IOException.class, manager::reload);
        assertNull(manager.current());
        String valid = "schema: 1\nread-only: true\ninspect-max-lines: ";
        Files.writeString(file, valid + "8");
        manager.reload();
        Settings first = manager.current();
        Files.writeString(file, valid + "17");
        manager.validate();
        assertSame(first, manager.current());
        Files.writeString(file, valid + "90");
        assertThrows(IllegalArgumentException.class, manager::reload);
        assertSame(first, manager.current());
        Files.writeString(file, valid + "0");
        manager.reload();
        assertEquals(0, manager.current().inspectMaxLines());
    }
    @ParameterizedTest @ValueSource(strings = {
        "schema: 1\nread-only: false\ninspect-max-lines: 2",
        "schema: 2\nread-only: true\ninspect-max-lines: 2",
        "schema: 1\nread-only: true\ninspect-max-lines: -1",
        "schema: 1\nread-only: true\ninspect-max-lines: 33",
        "schema: 1\nread-only: 'true'\ninspect-max-lines: 1",
        "schema: 1\nread-only: true\ninspect-max-lines: '1'",
        "schema: 1\nread-only: true\ninspect-max-lines: 1\nextra: true",
        "schema: 1\nread-only: false\nread-only: true\ninspect-max-lines: 2",
        "schema: 1", "[]", "broken: ["
    })
    void rejectsInvalid(String text) { assertThrows(IllegalArgumentException.class, () -> load(text)); }
}
